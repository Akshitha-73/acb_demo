package in.ac.ap.acms;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** One stage at a time, with no way to jump. */
class StageTest extends RegistrationForms {
    private static final String TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata")).toString();

    private HttpResponse<String> move(String login, String id, Object... body) throws Exception {
        return signedInAs(login).post("/api/cases/" + id + "/stage", mapper.writeValueAsString(map(body)));
    }

    private HttpResponse<String> forward(String login, String id) throws Exception {
        return move(login, id, "move", "forward", "from", stage(id), "date", TODAY, "note", "Fictional note");
    }

    private HttpResponse<String> back(String login, String id) throws Exception {
        return move(login, id, "move", "back", "from", stage(id), "reason", "Fictional reason");
    }

    private String stage(String id) {
        return jdbc.queryForObject("select s.code from casework.cases c join ref.lifecycle_stages s on s.stage_id=c.current_stage_id where c.case_id=?::uuid", String.class, id);
    }

    private void putAt(String id, String stage) {
        jdbc.update("update workflow.case_stages set status='completed' where case_id=?::uuid", id);
        jdbc.update("insert into workflow.case_stages(case_id,stage_id,status,started_at) select ?::uuid,stage_id,'in_progress',now()-interval '3 days' from ref.lifecycle_stages where code=?", id, stage);
        jdbc.update("update casework.cases set current_stage_id=(select stage_id from ref.lifecycle_stages where code=?) where case_id=?::uuid", stage, id);
    }

    String register(String type) throws Exception {
        return readyToMove(json(register(signedInAs("demo.io1"), form(type, "demo.io1")), "$.caseId"));
    }

    @Test
    void aTrapCaseMovesOneStageAtATimeAndStopsAtInvestigation() throws Exception {
        String id = register("TRAP");
        for (String next : List.of("PRESS_NOTE_RELEASE", "GOVERNMENT_ACTION", "INVESTIGATION")) {
            assertThat(forward("demo.io1", id).statusCode()).isEqualTo(200);
            assertThat(stage(id)).isEqualTo(next);
        }
        for (HttpResponse<String> answer : List.of(forward("demo.io1", id), forward("demo.range.a", id), back("demo.range.a", id))) {
            assertThat(answer.statusCode()).isEqualTo(409);
            assertThat(answer.body()).contains("investigation_needs_closure");
        }
        assertThat(count("select count(*) from workflow.case_stages where case_id=?::uuid and status='in_progress'", id)).isEqualTo(1);
        assertThat(count("select count(*) from workflow.case_stages where case_id=?::uuid and status='completed' and (started_at is null or completed_at is null)", id)).as("start and end times").isZero();
        assertThat(count("select count(*) from audit.events where case_id=?::uuid and action='stage_change' and reason='Fictional note' and before_data ? 'stage'".replace("? 'stage'", "?? 'stage'"), id)).isEqualTo(3);
    }

    @Test
    void thereIsNoWayToAskForAJump() throws Exception {
        String id = register("TRAP");
        assertThat(move("demo.io1", id, "stage", "Judgement").body()).contains("one_stage_at_a_time");
        assertThat(move("demo.io1", id, "move", "forward", "from", "GOVERNMENT_ACTION", "date", TODAY, "note", "x").body()).as("old page").contains("stage_changed");
        assertThat(move("demo.io1", id, "move", "forward", "from", "CASE_REGISTRATION", "date", TODAY, "note", "x", "stage", "JUDGEMENT", "to", "JUDGEMENT").statusCode()).isEqualTo(200);
        assertThat(stage(id)).as("the target is not taken from the request").isEqualTo("PRESS_NOTE_RELEASE");
    }

    @Test
    void aForwardMoveNeedsADateAndANoteAndAMoveBackNeedsASeniorOfficerAndAReason() throws Exception {
        String id = register("TRAP");
        String from = "CASE_REGISTRATION";
        assertThat(move("demo.io1", id, "move", "forward", "from", from).body()).contains("\"date\":\"required\"", "\"note\":\"required\"");
        assertThat(move("demo.io1", id, "move", "forward", "from", from, "date", "2099-01-01", "note", "x").body()).contains("future_date");
        assertThat(move("demo.io1", id, "move", "forward", "from", from, "date", "2020-01-01", "note", "x").body()).contains("before_stage_start");
        assertThat(stage(id)).isEqualTo(from);
        forward("demo.io1", id);
        assertThat(back("demo.io1", id).statusCode()).isEqualTo(403);
        assertThat(move("demo.range.a", id, "move", "back", "from", "PRESS_NOTE_RELEASE", "reason", " ").body()).contains("\"reason\":\"required\"");
        assertThat(back("demo.range.a", id).statusCode()).isEqualTo(200);
        assertThat(stage(id)).isEqualTo(from);
        for (String login : List.of("demo.io2", "demo.io3", "acb.harika.020")) assertThat(forward(login, id).statusCode()).as(login).isEqualTo(blockedStatus(login));
        assertThat(forward("demo.dg", id).statusCode()).isEqualTo(403);
    }

    @ParameterizedTest
    @CsvSource({"TRAP,PRESS_NOTE_RELEASE,TRAP_CASE_INITIATION", "DA,PRESS_NOTE_RELEASE,RECEIPT", "CRIMINAL_MISCONDUCT,PRESS_NOTE_RELEASE,RECEIPT", "REGULAR_ENQUIRY,GOVERNMENT_ACTION,RECEIPT",
            "SURPRISE_CHECK,GOVERNMENT_ACTION,", "DISCREET_ENQUIRY,GOVERNMENT_ACTION,"})
    void stagesThatDoNotApplyAreSkipped(String type, String next, String previous) throws Exception {
        String id = register(type);
        if (previous == null) assertThat(back("demo.range.a", id).body()).as("no complaint, so nothing comes before").contains("first_stage");
        else {
            assertThat(back("demo.range.a", id).statusCode()).isEqualTo(200);
            assertThat(stage(id)).isEqualTo(previous);
            putAt(id, "CASE_REGISTRATION");
        }
        assertThat(forward("demo.io1", id).statusCode()).isEqualTo(200);
        assertThat(stage(id)).isEqualTo(next);
    }

    @Test
    void aCaseAlreadyAtAStageThatDoesNotApplyStaysAndCanMoveOn() throws Exception {
        String id = register("SURPRISE_CHECK");
        putAt(id, "PRESS_NOTE_RELEASE");
        assertThat(forward("demo.io1", id).statusCode()).isEqualTo(200);
        assertThat(stage(id)).isEqualTo("GOVERNMENT_ACTION");
        putAt(id, "COURT_FILING");
        assertThat(forward("demo.io1", id).body()).contains("last_stage");
    }

    @Test
    void theStatusFollowsTheStage() throws Exception {
        String id = register("TRAP"), values = "select status, closed_at is not null closed from casework.cases where case_id=?::uuid";
        putAt(id, "COURT_FILING");
        assertThat(forward("demo.io1", id).statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForMap(values, id)).isEqualTo(Map.of("status", "disposed", "closed", true));
        for (String login : List.of("demo.io1", "demo.range.a")) assertThat(back(login, id).body()).as("a closed case is read-only").contains("case_closed");
        assertThat(jdbc.queryForMap(values, id)).isEqualTo(Map.of("status", "disposed", "closed", true));
    }

    @Test
    void aSeniorOfficerCannotMoveACaseBackIntoInvestigation() throws Exception {
        String id = register("TRAP");
        putAt(id, "CHARGESHEET_FILING");
        assertThat(back("demo.range.a", id).body()).contains("needs_reopening");
        assertThat((Object) json(signedInAs("demo.range.a").get("/api/cases/" + id), "$.workflow.moves.back")).isNull();
        assertThat(stage(id)).isEqualTo("CHARGESHEET_FILING");
    }

    @Test
    void everyStageHasALabel() throws Exception {
        String labels = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/resources/static/labels.js"));
        assertThat(jdbc.queryForList("select code from ref.lifecycle_stages", String.class)).hasSize(10).allSatisfy(code -> assertThat(labels).contains("'stage." + code + "': '"));
    }
}
