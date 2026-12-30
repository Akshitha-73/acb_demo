package in.ac.ap.acms;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessException;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Sign-in and rank rules that the route table cannot show. */
class AccessControlTest extends ApiTest {
    private static final String ADMIN = "acb.harika.020";

    private HttpResponse<String> setSupervisor(String officer, String supervisor) throws Exception {
        return signedInAs(ADMIN).send("PUT", "/api/admin/users/" + userId(officer) + "/supervisor",
                "{\"supervisorId\":" + (supervisor == null ? "null" : "\"" + userId(supervisor) + "\"") + "}");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator", "/actuator/health", "/actuator/info", "/api/not-a-route", "/not-a-page", "/error", "/", "/index.html", "/app.js", "/labels.js", "/telugu.js", "/icons.js", "/styles.css", "/login.html"})
    void anythingNotListedIsBlockedBeforeSignIn(String path) throws Exception {
        HttpResponse<String> blocked = new Browser().get(path);
        if (path.startsWith("/api/")) assertThat(blocked.statusCode()).isEqualTo(401);
        else assertThat(blocked.headers().firstValue("Location").orElse("")).endsWith("/login");
    }

    @Test
    void theHealthCheckRevealsNothing() throws Exception {
        assertThat(new Browser().get("/api/health").body()).isEqualTo("{\"status\":\"UP\"}");
        assertThat(signedInAs("demo.dg").get("/actuator/health").statusCode()).isEqualTo(404);
    }

    @Test
    void loginNamesAreNotSentToEveryone() throws Exception {
        assertThat(signedInAs("acb.rajesh.009").get("/api/meta").body()).doesNotContain("demo.dg").doesNotContain("acb.harika");
    }

    @Test
    void disablingAUserWorksOnTheirNextRequestAndTheOldSessionStaysDead() throws Exception {
        Browser officer = signedInAs("demo.io4");
        assertThat(officer.get("/api/meta").statusCode()).isEqualTo(200);
        jdbc.update("update iam.users set is_active = false where login_name = 'demo.io4'");
        try {
            assertThat(officer.get("/api/meta").statusCode()).isEqualTo(401);
            assertThat((Boolean) json(officer.get("/api/auth/me"), "$.signedIn")).isFalse();
        } finally {
            jdbc.update("update iam.users set is_active = true where login_name = 'demo.io4'");
        }
        assertThat(officer.get("/api/meta").statusCode()).isEqualTo(401);
    }

    @Test
    void changingARankWorksOnTheNextRequest() throws Exception {
        Browser user = signedInAs("demo.io4");
        String setRole = "update iam.user_roles set role_id = (select role_id from iam.roles where code = ?) where user_id = ?";
        assertThat(user.get("/api/admin/users").statusCode()).isEqualTo(403);
        jdbc.update(setRole, "ADMINISTRATOR", userId("demo.io4"));
        try {
            assertThat(user.get("/api/admin/users").statusCode()).isEqualTo(200);
            assertThat(user.get("/api/cases").statusCode()).isEqualTo(403);
        } finally {
            jdbc.update(setRole, "INSPECTOR", userId("demo.io4"));
        }
        assertThat(user.get("/api/admin/users").statusCode()).isEqualTo(403);
    }

    /** The SP holds a grant for the unit, so only the Discreet Enquiry rule keeps this case out of the totals. */
    @Test
    void aDiscreetEnquiryChangesNoTotalOrListForSomeoneWhoMayNotSeeIt() throws Exception {
        UUID caseId = jdbc.queryForObject("""
                select c.case_id from casework.cases c join casework.case_assignments a on a.case_id = c.case_id and a.status = 'active' join iam.users u on u.user_id = a.user_id
                where u.login_name = 'demo.io1' and c.primary_unit_id = u.home_unit_id
                  and c.case_type_id <> (select case_type_id from ref.case_types where code = 'DISCREET_ENQUIRY') order by c.case_no limit 1""", UUID.class);
        UUID type = jdbc.queryForObject("select case_type_id from casework.cases where case_id = ?", UUID.class, caseId);
        String caseNo = jdbc.queryForObject("select case_no from casework.cases where case_id = ?", String.class, caseId);
        assertThat(setSupervisor("demo.io1", null).statusCode()).isEqualTo(200);
        try {
            Browser sp = signedInAs("demo.range.a"), dg = signedInAs("demo.dg");
            int before = json(sp.get("/api/dashboard"), "$.total"), all = json(dg.get("/api/dashboard"), "$.total");
            assertThat(sp.get("/api/cases").body()).contains(caseNo);
            jdbc.update("update casework.cases set case_type_id = (select case_type_id from ref.case_types where code = 'DISCREET_ENQUIRY') where case_id = ?", caseId);

            for (String route : List.of("/api/dashboard", "/api/reports", "/api/cases", "/api/workflow", "/api/documents", "/api/ai/search/filters"))
                assertThat(sp.get(route).body()).as(route).doesNotContain(caseNo).doesNotContain(caseId.toString());
            HttpResponse<String> dashboard = sp.get("/api/dashboard"), report = sp.post("/api/reports/run", "{\"name\":\"" + reportName() + "\"}");
            assertThat((Integer) json(dashboard, "$.total")).isEqualTo(before - 1);
            assertThat((Integer) json(report, "$.summary.total")).isEqualTo(before - 1);
            assertThat((List<?>) json(sp.get("/api/cases"), "$[*].caseId")).hasSize(before - 1);
            for (String chart : List.of("categoryCounts", "unitCounts", "stageCounts")) {
                java.util.Map<String, Integer> counts = json(dashboard, "$." + chart);
                assertThat(counts.values().stream().mapToInt(Integer::intValue).sum()).as(chart).isEqualTo(before - 1);
            }
            assertThat((Integer) json(dg.get("/api/dashboard"), "$.total")).isEqualTo(all);

            // As the officer's supervisor the SP sees it, from the next request on.
            assertThat(setSupervisor("demo.io1", "demo.range.a").statusCode()).isEqualTo(200);
            assertThat((Integer) json(sp.get("/api/dashboard"), "$.total")).isEqualTo(before);
            assertThat(sp.get("/api/cases/" + caseId).statusCode()).isEqualTo(200);
        } finally {
            jdbc.update("update casework.cases set case_type_id = ? where case_id = ?", type, caseId);
            setSupervisor("demo.io1", "demo.range.a");
        }
    }

    private String reportName() {
        return jdbc.queryForObject("select name from reporting.report_definitions where is_active order by name limit 1", String.class);
    }

    @Test
    void aSupervisorMustBeActiveAndOfHigherRank() throws Exception {
        for (String wrong : List.of("demo.io1", "demo.io2", "acb.rajesh.009", ADMIN))
            assertThat(setSupervisor("demo.io1", wrong).statusCode()).as(wrong).isEqualTo(400);
        assertThat(setSupervisor(ADMIN, "demo.dg").statusCode()).isEqualTo(400);
        jdbc.update("update iam.users set is_active = false where login_name = 'acb.arun.007'");
        try {
            assertThat(setSupervisor("demo.io1", "acb.arun.007").statusCode()).isEqualTo(400);
        } finally {
            jdbc.update("update iam.users set is_active = true where login_name = 'acb.arun.007'");
        }
        String current = "select s.login_name from iam.user_supervisors x join iam.users s on s.user_id = x.supervisor_id where x.user_id = ? and (x.valid_to is null or x.valid_to > now())";
        assertThat(jdbc.queryForList(current, String.class, userId("demo.io1"))).containsExactly("demo.range.a");
    }

    @Test
    void anOfficerHasOneSupervisorAndTheChangeIsAuditedForTheDirector() throws Exception {
        String current = "select s.login_name from iam.user_supervisors x join iam.users s on s.user_id = x.supervisor_id where x.user_id = ? and (x.valid_to is null or x.valid_to > now())";
        try {
            assertThat(setSupervisor("demo.io2", "acb.arun.007").statusCode()).isEqualTo(200);
            assertThat(jdbc.queryForList(current, String.class, userId("demo.io2"))).containsExactly("acb.arun.007");
            for (String reader : List.of("demo.dg", ADMIN)) {
                HttpResponse<String> audit = signedInAs(reader).get("/api/audit?action=set_supervisor");
                assertThat((String) json(audit, "$[0].detail")).contains("Demo Investigating Officer 2");
                assertThat((String) json(audit, "$[0].before")).contains("Demo Range Officer A");
            }
        } finally {
            assertThat(setSupervisor("demo.io2", "demo.range.a").statusCode()).isEqualTo(200);
        }
        assertThat(jdbc.queryForList(current, String.class, userId("demo.io2"))).containsExactly("demo.range.a");
    }

    @Test
    void theAdministratorsAuditViewNamesNoCase() throws Exception {
        String id = caseId("DEMO-012");
        signedInAs("demo.io3").send("PATCH", "/api/cases/" + id, "{\"priority\":\"high\"}");
        signedInAs("demo.dg").post("/api/ai/search", "{\"question\":\"notes\"}");
        assertThat(signedInAs("demo.dg").get("/api/audit").body()).contains("DEMO-012");
        String admin = signedInAs(ADMIN).get("/api/audit").body();
        for (String number : jdbc.queryForList("select case_no from casework.cases", String.class)) assertThat(admin).doesNotContain(number);
        assertThat(admin).doesNotContain("document_search").doesNotContain("registration_draft").doesNotContain("ai_interaction");
    }

    @Test
    void auditEntriesCannotBeChangedOrRemoved() {
        for (String table : List.of("audit.events", "iam.auth_events", "docs.document_access_events"))
            for (String sql : List.of("update " + table + " set occurred_at = now()", "delete from " + table, "truncate " + table))
                assertThatThrownBy(() -> jdbc.update(sql)).as(sql).isInstanceOf(DataAccessException.class).hasStackTraceContaining("cannot be changed or removed");
    }

    @Test
    void onlyAnAdministratorCreatesAnAgentAndItIsAudited() throws Exception {
        assertThat(signedInAs("demo.dg").post("/api/agents", "{\"name\":\"X\"}").statusCode()).isEqualTo(403);
        assertThat(signedInAs(ADMIN).post("/api/agents", "{\"name\":\"Checklist helper\",\"job\":{\"check\":\"overdue\"},\"timing\":{\"every\":\"manual\"},\"confirmed\":true}").statusCode()).isEqualTo(201);
        assertThat(jdbc.queryForObject("select count(*) from audit.events where resource_type = 'agent' and after_data->>'name' = 'Checklist helper'", Integer.class)).isEqualTo(1);
    }
}
