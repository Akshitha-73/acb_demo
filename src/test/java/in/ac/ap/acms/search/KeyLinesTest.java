package in.ac.ap.acms.search;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class KeyLinesTest {
    private static final String TRAP = "Preparation\nDate: 15 October 2026, 9:00 am\nPlace: Range A office\n\nThe room has two windows on the left side. The trap was laid on 15 October 2026 at 11:20 am at the permit office. The team waited near the door of the building. The marked notes were recovered from the desk drawer.";

    @Test
    void whatHappenedComesBeforeHeadings() {
        assertThat(KeyLines.of(List.of(TRAP), 2, "")).containsExactly("The trap was laid on 15 October 2026 at 11:20 am at the permit office.", "The marked notes were recovered from the desk drawer.");
    }

    @Test
    void whatIsAlreadySaidIsNotRepeated() {
        assertThat(KeyLines.of(List.of(TRAP), 1, "The trap was laid at the permit office on 15 October 2026 at 11:20 am.")).containsExactly("The marked notes were recovered from the desk drawer.");
    }

    @Test
    void teluguLinesAreChosenToo() {
        assertThat(KeyLines.of(List.of("సాక్షి 1 కార్యాలయంలో ఉన్న ఫిర్యాదుదారుడు\n12 అక్టోబర్ 2026న ఆఫీస్ అసిస్టెంట్ నన్ను ₹10,000 అడిగాడు. అప్పుడు గదిలో మరెవరూ లేరు."), 1, "")).containsExactly("12 అక్టోబర్ 2026న ఆఫీస్ అసిస్టెంట్ నన్ను ₹10,000 అడిగాడు.");
    }

    @Test
    void anEmptyPaperGivesNothing() {
        assertThat(KeyLines.of(List.of("", " \n "), 3, "")).isEmpty();
    }
}
