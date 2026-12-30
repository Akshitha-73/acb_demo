package in.ac.ap.acms.search;

import in.ac.ap.acms.search.PassageSearch.Result;
import in.ac.ap.acms.search.SourceLines.Shown;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class SourceLinesTest {
    private static final UUID CASE = UUID.randomUUID();
    private static final String DOOR = "At about 11:20 I was standing at the door and saw the officer take the envelope with his right hand.";

    private static Result passage(UUID caseId, String title, String text) {
        return new Result(UUID.randomUUID(), title, "statement", caseId, "CASE", "Trap", null, null, 1, 1, text, text, null, false, false, 0, "[]");
    }

    private static Shown shown(String answer, String... texts) {
        List<Result> results = java.util.stream.IntStream.range(0, texts.length).mapToObj(i -> passage(CASE, "Document " + (i + 1), texts[i])).toList();
        return SourceLines.of(answer, results);
    }

    private static List<String> values(Shown shown) {
        return shown.differences().stream().flatMap(d -> d.values().stream()).map(v -> v.n() + " " + v.text()).toList();
    }

    @Test
    void findsTheLineBehindEachSentence() {
        Shown shown = shown("Witness 4 was standing at the door [1]. The seal was not broken [2].", "I waited near the entrance.\n\n" + DOOR + "\n\nThe team entered.", "Date: 27 October 2026\nCondition of the seal: not broken");
        assertThat(shown.sources()).extracting(SourceLines.Lines::n).containsExactly(1, 2);
        assertThat(shown.sources().getFirst().lines()).containsExactly(DOOR);
        assertThat(shown.sources().getLast().lines()).containsExactly("Condition of the seal: not broken");
    }

    @Test
    void showsDifferentTimesEvenIfTheAnswerNamesOnlyOneDocument() {
        Shown shown = shown("The officer took the envelope at 11:20 [1].", DOOR, "At 11:35 am the officer took the envelope inside the room.");
        assertThat(shown.differences()).extracting(SourceLines.Difference::kind).containsExactly("time");
        assertThat(values(shown)).containsExactly("1 11:20", "2 11:35 am");
        assertThat(shown.sources()).extracting(SourceLines.Lines::n).containsExactly(1, 2);
    }

    @Test
    void showsDifferentAmounts() {
        assertThat(values(shown("The complainant paid ₹10,000 to the assistant [1].", "The complainant paid ₹10,000 to the assistant.", "The complainant paid Rs. 15,000 to the assistant.")))
                .containsExactly("1 ₹10,000", "2 Rs. 15,000");
        assertThat(shown("The complainant paid ₹1,00,000 to the assistant [1].", "The complainant paid ₹1,00,000 to the assistant.", "The complainant paid ₹1 lakh to the assistant.").differences()).isEmpty();
    }

    @Test
    void theSameTimeInAnotherFormIsNoDifference() {
        for (String same : List.of("At 11:20 am", "At 11.20 a.m.", "At 11:20"))
            assertThat(shown("The officer took the envelope at 11:20 [1].", DOOR, same + " the officer took the envelope inside the room.").differences()).as(same).isEmpty();
        assertThat(shown("The team left at 2:30 pm [1].", "The team left the office at 2:30 pm.", "The team left the office at 14:30.").differences()).isEmpty();
    }

    @Test
    void differentEventsPeopleAndCasesAreNotCompared() {
        assertThat(shown("The officer took the envelope at 11:20 [1].", DOOR, "The team left the Range A office at 10:30 am.").differences()).isEmpty();
        assertThat(shown("Witness 2 signed the statement at 11:20 [1].", "Witness 2 signed the statement at 11:20.", "Witness 3 signed the statement at 12:40.").differences()).isEmpty();
        List<Result> two = List.of(passage(CASE, "A", DOOR), passage(UUID.randomUUID(), "B", "At 11:35 the officer took the envelope inside the room."));
        assertThat(SourceLines.of("The officer took the envelope at 11:20 [1].", two).differences()).isEmpty();
    }

    @Test
    void noAnswerGivesNothing() {
        assertThat(shown(null, DOOR)).isEqualTo(Shown.NOTHING);
        assertThat(shown("Nothing is cited here.", DOOR).sources()).isEmpty();
        assertThat(shown("A wrong number [7].", DOOR).sources()).isEmpty();
    }
}
