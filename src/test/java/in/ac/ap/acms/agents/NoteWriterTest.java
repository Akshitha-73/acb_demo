package in.ac.ap.acms.agents;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class NoteWriterTest {
    private static final NoteWriter.Facts FACTS = new NoteWriter.Facts("overdue cases", "overdue", 12, 41, "Guntur Range 004", 5);

    @ParameterizedTest
    @ValueSource(strings = {"Found 12 overdue cases.", "Found 12 overdue cases. The longest is 41 days overdue, and Guntur Range 004 has the most, 5 cases.", "There are 12 overdue cases. The longest is overdue by 41 days."})
    void aTrueNoteIsKept(String text) {
        assertThat(NoteWriter.isTrue(text, FACTS)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "Overdue cases were found.", "Found 13 overdue cases.", "Found 12 overdue cases. The longest is 14 days overdue.", "Found 12 overdue cases, 41 days overdue.", "Found 41 overdue cases.",
            "Found 12 overdue cases. Guntur Range 004 has the most, 12 cases.", "Found 12 overdue cases. Kurnool Range 006 has the most, 5 cases.", "Found 12 overdue cases. Officers must act at once.", "Found 12 overdue cases because of delays.",
            "Found 12 overdue cases. All are overdue.", "Found 5 overdue cases."})
    void aNoteThatSaysAnythingElseIsNotUsed(String text) {
        assertThat(NoteWriter.isTrue(text, FACTS)).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"daily,,8,2026-12-30T02:29:00Z,2026-12-30T02:30:00Z", "daily,,8,2026-12-30T02:30:00Z,2026-12-31T02:30:00Z", "weekly,1,8,2026-12-30T00:00:00Z,2027-01-04T02:30:00Z", "weekly,3,8,2026-12-30T03:00:00Z,2027-01-06T02:30:00Z",
            "monthly,5,0,2026-12-30T00:00:00Z,2027-01-04T18:30:00Z", "monthly,28,23,2027-01-29T00:00:00Z,2027-02-28T17:30:00Z"})
    void theNextRunIsInIndianTime(String every, Integer day, Integer hour, String now, String next) {
        assertThat(new Timing(every, day, hour).next(Instant.parse(now))).isEqualTo(Instant.parse(next));
    }

    @Test
    void byHandHasNoNextRun() {
        assertThat(new Timing("manual", null, null).next(Instant.now())).isNull();
    }
}
