package in.ac.ap.acms;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What someone could do with the app's own database password. */
class DatabaseUserTest extends ApiTest {
    private static final String LOGS = "('audit.events','iam.auth_events','docs.document_access_events')";
    private final JdbcTemplate app = new JdbcTemplate(new DriverManagerDataSource(System.getenv("TEST_DB_URL"), "acms_app", System.getenv("TEST_DB_APP_PASSWORD")));
    @org.springframework.beans.factory.annotation.Autowired
    JdbcTemplate running;

    @Test
    void theAppSignsInAsAUserThatOwnsNothing() {
        assertThat(running.queryForObject("select current_user::text", String.class)).isEqualTo("acms_app");
        for (String role : List.of("acms_app", "acms_owner"))
            assertThat(jdbc.queryForObject("select rolsuper or rolcreaterole or rolcreatedb or rolreplication or rolbypassrls from pg_roles where rolname=?", Boolean.class, role)).as(role).isFalse();
        assertThat(jdbc.queryForObject("select count(*) from pg_auth_members where member='acms_app'::regrole", Integer.class)).as("groups").isZero();
        assertThat(jdbc.queryForObject("select count(*) from pg_shdepend where refobjid='acms_app'::regrole and deptype='o'", Integer.class)).as("things owned").isZero();
        assertThat(jdbc.queryForList("select n.nspname||'.'||c.relname from pg_class c join pg_namespace n on n.oid=c.relnamespace where c.relkind in ('r','p') and pg_get_userbyid(c.relowner)<>'acms_owner' "
                + "and n.nspname not in ('pg_catalog','information_schema') and n.nspname not like 'pg_%'", String.class)).as("tables with another owner").isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"audit.events", "iam.auth_events", "docs.document_access_events"})
    void theAppCannotChangeOrRemoveALogEntryOrItsProtection(String log) {
        String count = "select count(*) from " + log;
        int before = jdbc.queryForObject(count, Integer.class);
        assertThat(before).isPositive();
        for (String sql : List.of("update " + log + " set occurred_at=now()", "delete from " + log, "truncate " + log, "drop table " + log,
                "alter table " + log + " disable trigger no_change", "alter table " + log + " disable trigger all", "drop trigger no_change on " + log, "drop trigger set_time on " + log,
                "alter table " + log + " owner to acms_app",
                "create or replace function audit.refuse_change() returns trigger language plpgsql as 'begin return null; end'",
                "set session_replication_role=replica", "set role acms_owner", "set role postgres",
                // Backdating
                "insert into audit.events(action,resource_type,result,occurred_at) values ('x','x','success','2020-01-01')",
                "insert into iam.auth_events(event_type,success,occurred_at) values ('x',true,'2020-01-01')",
                "insert into docs.document_access_events(document_id,action,occurred_at) select document_id,'x','2020-01-01' from docs.documents limit 1",
                "insert into audit.demo_entries select audit_event_id from audit.events"))
            assertThatThrownBy(() -> app.execute(sql)).as(sql).isInstanceOf(DataAccessException.class).hasStackTraceContaining("ERROR:")
                    .satisfies(e -> assertThat(e.getCause().getMessage()).containsAnyOf("permission denied", "must be owner"));
        // PostgreSQL answers this one with a warning only, and grants nothing.
        app.execute("grant update, delete, truncate on " + log + " to acms_app");
        for (String right : List.of("UPDATE", "DELETE", "TRUNCATE", "TRIGGER"))
            assertThat(jdbc.queryForObject("select has_table_privilege('acms_app', ?, ?)", Boolean.class, log, right)).as(right).isFalse();
        assertThat(jdbc.queryForObject(count, Integer.class)).isEqualTo(before);
    }

    @Test
    void theAppAddsAndReadsEntriesAndTheDatabaseSetsTheTime() {
        app.update("insert into audit.events(action,resource_type,result) values ('test_time','test','success')");
        OffsetDateTime time = app.queryForObject("select occurred_at from audit.events where action='test_time'", OffsetDateTime.class);
        assertThat(time).isBetween(OffsetDateTime.now().minusMinutes(1), OffsetDateTime.now().plusMinutes(1));
        // Even the owner cannot choose the time while the protection is on.
        jdbc.update("insert into audit.events(action,resource_type,result,occurred_at) values ('test_owner_time','test','success','2020-01-01')");
        assertThat(jdbc.queryForObject("select occurred_at>now()-interval '1 minute' from audit.events where action='test_owner_time'", Boolean.class)).isTrue();
    }

    @Test
    void theAppMayDeleteOnlyWhatItReplaces() {
        assertThat(jdbc.queryForList("select t.schemaname||'.'||t.tablename from pg_tables t where t.schemaname not in ('pg_catalog','information_schema') "
                + "and has_table_privilege('acms_app',format('%I.%I',t.schemaname,t.tablename),'DELETE') order by 1", String.class))
                .containsExactlyInAnyOrder("ai.chat_turns", "ai.chats", "casework.case_legal_sections", "casework.case_parties", "docs.search_index_state", "docs.search_passages", "iam.login_attempts");
        assertThat(jdbc.queryForObject("select count(*) from information_schema.column_privileges where grantee='acms_app' and table_schema||'.'||table_name in " + LOGS + " and privilege_type='UPDATE'", Integer.class)).isZero();
        for (String sql : List.of("update iam.user_roles set valid_to=now()", "insert into iam.role_permissions select * from iam.role_permissions limit 1", "create table casework.x(a int)", "create table public.x(a int)", "create schema x"))
            assertThatThrownBy(() -> app.execute(sql)).as(sql).hasStackTraceContaining("permission denied");
    }

    @Test
    void theSchemaUpdateCanRunAgain() throws Exception {
        int before = jdbc.queryForObject("select count(*) from audit.demo_entries", Integer.class);
        assertThat(before).isEqualTo(200);
        SchemaUpdate.run(System.getenv("TEST_DB_URL"), "acms_owner", System.getenv("TEST_DB_OWNER_PASSWORD"));
        assertThat(jdbc.queryForObject("select count(*) from audit.demo_entries", Integer.class)).isEqualTo(before);
    }
}
