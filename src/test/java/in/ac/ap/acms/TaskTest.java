package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Tasks, and progress notes that are corrected only by adding a new one. */
class TaskTest extends RegistrationForms {
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));
    private String id;

    @BeforeEach
    void aCaseThatHasStarted() throws Exception {
        id = readyToMove(json(register(signedInAs("demo.io1"), form("TRAP", "demo.io1")), "$.caseId"));
    }

    private HttpResponse<String> add(String login, Object... more) throws Exception {
        Map<String, Object> body = map("title", "Record a fictional statement", "ownerId", userId("demo.io1").toString(), "dueOn", TODAY.plusDays(5).toString(), "priority", "high");
        body.putAll(map(more));
        return signedInAs(login).post("/api/cases/" + id + "/tasks", mapper.writeValueAsString(body));
    }

    private HttpResponse<String> change(String login, String task, Object... body) throws Exception {
        return signedInAs(login).send("PATCH", "/api/tasks/" + task, mapper.writeValueAsString(map(body)));
    }

    private HttpResponse<String> note(String login, Object... body) throws Exception {
        return signedInAs(login).post("/api/cases/" + id + "/notes", mapper.writeValueAsString(map(body)));
    }

    private String task() {
        return jdbc.queryForObject("select task_id::text from workflow.tasks where case_id=?::uuid order by created_at desc limit 1", String.class, id);
    }

    private HttpResponse<String> open(String login) throws Exception {
        return signedInAs(login).get("/api/cases/" + id);
    }

    @Test
    void theOfficerAndTheirSeniorCanAddATaskAndNobodyElse() throws Exception {
        assertThat(add("demo.io1").statusCode()).isEqualTo(204);
        assertThat(add("demo.range.a", "ownerId", userId("demo.range.a").toString()).statusCode()).isEqualTo(204);
        for (String login : List.of("demo.io2", "demo.io3", "acb.harika.020")) assertThat(add(login).statusCode()).as(login).isEqualTo(blockedStatus(login));
        assertThat(add("demo.dg").statusCode()).as("can read, not change").isEqualTo(403);
        HttpResponse<String> page = open("demo.io1");
        assertThat((List<String>) json(page, "$.work.tasks[*].status")).containsExactly("open", "open");
        assertThat((String) json(page, "$.work.tasks[0].dueOn")).isEqualTo(TODAY.plusDays(5).toString());
        assertThat((String) json(page, "$.work.tasks[0].priority")).isEqualTo("high");
        assertThat(count("select count(*) from audit.events where case_id=?::uuid and action='create_task' and after_data->>'owner' is not null", id)).isEqualTo(2);
    }

    @Test
    void aTaskNeedsATitleAnOwnerWhoCanOpenTheCaseAndADateThatIsNotPast() throws Exception {
        assertThat(add("demo.io1", "title", " ", "ownerId", "", "dueOn", "", "priority", "").body()).contains("\"title\":\"required\"", "\"ownerId\":\"required\"", "\"dueOn\":\"required\"", "\"priority\"");
        assertThat(add("demo.io1", "dueOn", TODAY.minusDays(1).toString()).body()).contains("date_in_past");
        assertThat(add("demo.io1", "ownerId", userId("demo.io2").toString()).body()).as("another officer cannot open the case").contains("\"ownerId\":\"unknown_choice\"");
        assertThat(count("select count(*) from workflow.tasks where case_id=?::uuid", id)).isZero();
    }

    @Test
    void theOwnerChangesTheStatusAndOnlyASeniorOfficerMovesTheDate() throws Exception {
        add("demo.io1");
        String task = task(), later = TODAY.plusDays(9).toString(), officer = userId("demo.io1").toString();
        assertThat(change("demo.io1", task, "status", "in_progress").statusCode()).isEqualTo(204);
        assertThat(change("demo.io1", task, "status", "thrown_away").body()).contains("\"status\":\"unknown_choice\"");
        assertThat(change("demo.io1", task, "ownerId", officer, "dueOn", later, "priority", "low", "reason", "x").body()).contains("senior_changes_task");
        assertThat(change("demo.range.a", task, "ownerId", officer, "dueOn", later, "priority", "low", "reason", "").body()).contains("\"reason\":\"required\"");
        assertThat(change("demo.range.a", task, "ownerId", officer, "dueOn", later, "priority", "low", "reason", "Fictional delay").statusCode()).isEqualTo(204);
        assertThat(count("select count(*) from audit.events where resource_id=?::uuid and reason='Fictional delay' and before_data->>'dueOn'=? and after_data->>'dueOn'=?", task, TODAY.plusDays(5).toString(), later)).isEqualTo(1);
        assertThat(change("demo.io1", task, "status", "completed").statusCode()).isEqualTo(204);
        assertThat((String) json(open("demo.io1"), "$.work.tasks[0].completedOn")).isEqualTo(TODAY.toString());
        assertThat(change("demo.range.a", task, "ownerId", officer, "dueOn", later, "priority", "low", "reason", "x").body()).contains("task_completed");
        for (String login : List.of("demo.io2", "demo.io3", "acb.harika.020")) assertThat(change(login, task, "status", "open").statusCode()).as(login).isEqualTo(blockedStatus(login));
    }

    @Test
    void unfinishedTasksGoToTheNewOfficer() throws Exception {
        add("demo.io1");
        assertThat(assign("demo.range.a", id, "demo.io2", map("reason", "Fictional leave", "handover", "Fictional notes")).statusCode()).isEqualTo(200);
        assertThat((String) json(open("demo.io2"), "$.work.tasks[0].ownerId")).isEqualTo(userId("demo.io2").toString());
        assertThat(change("demo.io1", task(), "status", "completed").statusCode()).isEqualTo(404);
    }

    @Test
    void aNoteIsCorrectedOnlyByANewNote() throws Exception {
        assertThat(note("demo.io1", "on", TODAY.toString(), "text", "Fictional note with a mistake").statusCode()).isEqualTo(204);
        String wrong = json(open("demo.io1"), "$.work.notes[0].id");
        assertThat(note("demo.io1", "on", TODAY.toString(), "text", "Fictional corrected note", "corrects", wrong).statusCode()).isEqualTo(204);
        assertThat(note("demo.io1", "on", TODAY.toString(), "text", "Again", "corrects", wrong).body()).contains("note_corrected");
        assertThat(note("demo.io1", "on", TODAY.plusDays(1).toString(), "text", " ").body()).contains("future_date", "\"text\":\"required\"");
        List<Map<String, Object>> notes = JsonPath.read(open("demo.range.a").body(), "$.work.notes");
        assertThat(notes).extracting(n -> n.get("text"), n -> n.get("corrected")).containsExactly(
                org.assertj.core.groups.Tuple.tuple("Fictional corrected note", false), org.assertj.core.groups.Tuple.tuple("Fictional note with a mistake", true));
        for (String login : List.of("demo.io2", "demo.dg", "acb.harika.020")) assertThat(note(login, "on", TODAY.toString(), "text", "x").statusCode()).as(login).isIn(403, 404);
        assertThat(count("select count(*) from audit.events where case_id=?::uuid and action='correct_note' and before_data->>'text'='Fictional note with a mistake'", id)).isEqualTo(1);
    }

    @Test
    void theDatabaseRefusesToChangeOrDeleteANote() {
        var app = new org.springframework.jdbc.core.JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(System.getenv("TEST_DB_URL"), "acms_app", System.getenv("TEST_DB_APP_PASSWORD")));
        for (String sql : List.of("update workflow.progress_notes set note_text='x'", "delete from workflow.progress_notes", "delete from workflow.tasks"))
            assertThatThrownBy(() -> app.execute(sql)).as(sql).hasStackTraceContaining("permission denied");
    }

    @Test
    void nothingCanBeAddedBeforeTheOfficerIsConfirmed() throws Exception {
        id = json(register(signedInAs("demo.io1"), form("TRAP", "demo.io1")), "$.caseId");
        assertThat(add("demo.io1").body()).contains("assignment_pending");
        assertThat(note("demo.io1", "on", TODAY.toString(), "text", "x").body()).contains("assignment_pending");
        assertThat((Boolean) json(open("demo.io1"), "$.work.canAdd")).isFalse();
    }
}
