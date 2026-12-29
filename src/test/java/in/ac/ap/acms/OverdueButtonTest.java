package in.ac.ap.acms;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** "Run overdue check now", when it is switched on. */
@TestPropertySource(properties = "acms.overdue-check.button=true")
class OverdueButtonTest extends RegistrationForms {
    @Test
    void aSeniorOfficerCanRunTheCheckNow() throws Exception {
        String id = readyToMove(json(register(signedInAs("demo.io1"), form("TRAP", "demo.io1")), "$.caseId"));
        clock.ahead = Duration.ofDays(31);
        assertThat((Boolean) json(signedInAs("demo.range.a").get("/api/meta"), "$.overdueCheck")).isTrue();
        for (String login : java.util.List.of("demo.io1", "acb.harika.020")) assertThat(signedInAs(login).post("/api/workflow/overdue-check", null).statusCode()).as(login).isEqualTo(403);
        var answer = signedInAs("demo.range.a").post("/api/workflow/overdue-check", null);
        assertThat(answer.statusCode()).isEqualTo(204);
        assertThat(answer.body()).isEmpty();
        assertThat(count("select count(*) from workflow.escalations where case_id=?::uuid and deadline='officer' and status='open'", id)).isEqualTo(1);
        assertThat((java.util.List<String>) json(signedInAs("demo.range.a").get("/api/workflow"), "$.escalations[*].caseId")).contains(id);
    }
}
