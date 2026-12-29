package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The monthly chart on the overview. */
class TrendTest extends RegistrationForms {
    private List<Integer> months(String column) throws Exception {
        return JsonPath.read(signedInAs("demo.dg").get("/api/dashboard").body(), "$.trend[*]." + column);
    }

    @Test
    void aCaseCountsAsDisposedInTheMonthItWasClosed() throws Exception {
        String id = json(register(signedInAs("demo.io1"), form("TRAP", "demo.io1")), "$.caseId");
        List<Integer> registered = months("registered"), disposed = months("disposed");
        assertThat(disposed).hasSize(6);
        // Registered four months ago, closed last month.
        jdbc.update("update casework.cases set registered_at=now()-interval '4 months', closed_at=now()-interval '1 month', status='closed' where case_id=?::uuid", id);
        assertThat(months("disposed")).containsExactly(disposed.get(0), disposed.get(1), disposed.get(2), disposed.get(3), disposed.get(4) + 1, disposed.get(5));
        assertThat(months("registered")).containsExactly(registered.get(0), registered.get(1) + 1, registered.get(2), registered.get(3), registered.get(4), registered.get(5) - 1);
    }

    @Test
    void aCaseThatWasRegisteredBeforeTheChartStartsStillCountsWhenItIsClosed() throws Exception {
        String id = json(register(signedInAs("demo.io1"), form("TRAP", "demo.io1")), "$.caseId");
        List<Integer> disposed = months("disposed");
        jdbc.update("update casework.cases set registered_at=now()-interval '3 years', closed_at=now(), status='disposed' where case_id=?::uuid", id);
        assertThat(months("disposed").getLast()).isEqualTo(disposed.getLast() + 1);
        jdbc.update("update casework.cases set status='investigation' where case_id=?::uuid", id);
        assertThat(months("disposed").getLast()).as("a reopened case is not disposed").isEqualTo(disposed.getLast());
    }
}
