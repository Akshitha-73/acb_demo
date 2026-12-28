package in.ac.ap.acms.search;

import in.ac.ap.acms.search.SourceChecker.Checked;
import in.ac.ap.acms.search.SourceChecker.Source;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SourceCheckerTest {
    private static final Source TRAP = new Source("Trap proceedings", "DEMO-014", "The office assistant asked for the money and took it from the complainant.\n\nThe marked notes were recovered from the desk drawer of the office assistant.");
    private static final Source PREPARATION = new Source("Trap proceedings", "DEMO-014", "Date: 15 October 2026, 9:00 am\nThe complainant brought ₹10,000 in twenty notes of ₹500. Marking powder was applied to the notes.\nThe complainant was told to hand over the money only if the office assistant asked for it again.");
    private static final Source WITNESSES = new Source("Witness list", "DEMO-014", "Status of statements on 18 November 2026\nWitness 1: statement recorded on 17 October 2026\nWitness 3: no statement recorded\nWitness 5: no statement recorded");
    private static final Source NOTICE = new Source("Notice", "DEMO-014", "Date: 4 November 2026\nTo: Witness 5\n\nYou are called to give a statement. Please come within seven days of this notice.\n\nOffice note, 18 November 2026: No reply is on file.");
    private static final Source NOTICE_WITHOUT_NOTE = new Source("Notice", "DEMO-014", "Date: 4 November 2026\nTo: Witness 5\n\nYou are called to give a statement. Please come within seven days of this notice.");
    private static final Source ASSETS = new Source("Asset statement", "DEMO-012", "Income declared by the employee: ₹40 lakh\nValue of assets found: ₹95 lakh");
    private static final Source TELUGU = new Source("Witness 4 statement", "DEMO-014", "తేదీ: 30 అక్టోబర్ 2026\n20 సెప్టెంబర్ 2026 నాటికి అన్ని పత్రాలు సరిగ్గా ఉన్నాయి. ఆ రోజే ఫైల్‌ను ఆఫీస్ అసిస్టెంట్‌కు ఇచ్చాను.\n\nఫైల్ ఎందుకు ఆగిపోయిందో ఆఫీస్ అసిస్టెంట్ నాకు చెప్పలేదు.");

    private static String check(String sentence, Source... sources) {
        return new SourceChecker(List.of(sources)).check(sentence).map(Checked::text).orElse(null);
    }

    @Test
    void movesTheCitationToThePassageThatSaysIt() {
        assertThat(check("The marked notes were found in the desk drawer of the office assistant [2].", TRAP, PREPARATION))
                .isEqualTo("The marked notes were found in the desk drawer of the office assistant [1].");
        assertThat(check("Marking powder was applied to the notes [2].", TRAP, PREPARATION)).endsWith("[2].");
    }

    @Test
    void figuresMustBeInThePassage() {
        assertThat(check("The complainant brought ₹10,000 [1].", PREPARATION)).isNotNull();
        assertThat(check("The complainant brought ₹20,000 [1].", PREPARATION)).isNull();
        assertThat(check("The value of assets found is ₹95,00,000 [1].", ASSETS)).isNotNull();
        assertThat(check("The value of assets found is ₹40 crore [1].", ASSETS)).isNull();
    }

    @Test
    void datesMayBeWrittenDifferently() {
        for (String date : List.of("15 October 2026", "October 15, 2026", "15/10/2026", "2026-10-15", "15th October", "15 Oct 2026"))
            assertThat(check("The complainant brought notes on " + date + " [1].", PREPARATION)).as(date).isNotNull();
        assertThat(check("The complainant brought notes on 16 October 2026 [1].", PREPARATION)).isNull();
        assertThat(check("The complainant brought notes on 15 November 2026 [1].", PREPARATION)).isNull();
    }

    @Test
    void englishSentenceCanCiteATeluguPassage() {
        assertThat(check("The clerk handed over the file to the office assistant on 20 September 2026 [1].", TELUGU)).endsWith("[1].");
        assertThat(check("The clerk handed over the file to the office assistant on 21 September 2026 [1].", TELUGU)).isNull();
        assertThat(check("The clerk was unhappy with the office assistant [1].", TELUGU)).isNull();
    }

    @Test
    void teluguSentenceCanCiteATeluguPassage() {
        assertThat(check("అన్ని పత్రాలు 20 సెప్టెంబర్ 2026 నాటికి సరిగ్గా ఉన్నాయి [1].", TELUGU)).endsWith("[1].");
        assertThat(check("అన్ని పత్రాలు 25 సెప్టెంబర్ 2026 నాటికి సరిగ్గా ఉన్నాయి [1].", TELUGU)).isNull();
    }

    @Test
    void namesPeopleAndCaseNumbersMustBeInThePassage() {
        assertThat(check("The marked notes were recovered from the desk drawer of Ravi Kumar [1].", TRAP)).isNull();
        assertThat(check("Witness 3 has no statement recorded [1].", WITNESSES)).isNotNull();
        assertThat(check("Witness 3 and Witness 5 have no statement recorded [1].", WITNESSES)).isEqualTo("Witness 3 and Witness 5 have no statement recorded [1].");
        assertThat(check("Witness 3: no statement recorded, Witness 5: no statement recorded [1].", WITNESSES)).contains("Witness 5");
        assertThat(check("Witness 2 has no statement recorded [1].", WITNESSES)).isNull();
        assertThat(check("In DEMO-013 the marked notes were recovered from the desk drawer [1].", TRAP)).isNull();
    }

    @Test
    void oppositesAreRejected() {
        assertThat(check("The statement of Witness 3 was recorded [1].", WITNESSES)).isNull();
        assertThat(check("The marked notes were not recovered from the desk drawer [1].", TRAP)).isNull();
    }

    @Test
    void aNegativeClauseDoesNotSpoilTheRestOfTheLine() {
        Source diary = new Source("Case diary", "DEMO-014", "The file did not move from 16 September to 12 October 2026. This is a delay of 26 days, and no reason was written in the register.");
        assertThat(check("There was a delay of 26 days [1].", diary)).isNotNull();
        assertThat(check("The file did not move from 16 September to 12 October 2026 [1].", diary)).isNotNull();
        assertThat(check("The file moved from 16 September to 12 October 2026 [1].", diary)).isNull();
        assertThat(check("A reason was written in the register [1].", diary)).isNull();
    }

    @Test
    void noStatementIsNotTheSameAsNoReply() {
        assertThat(check("Witness 5 did not reply to the notice [1].", WITNESSES)).isNull();
        assertThat(check("Witness 5 did not reply to the notice [2].", NOTICE, WITNESSES)).isEqualTo("Notice: \"Office note, 18 November 2026: No reply is on file\" [1].");
        assertThat(check("Witness 5 did not reply to the notice [1].", NOTICE_WITHOUT_NOTE, WITNESSES)).isNull();
        assertThat(check("Witness 5 replied to the notice [1].", NOTICE, WITNESSES)).isNull();
    }

    @Test
    void mayAlsoSayThatTheDocumentsAreSilentButOnlyWhenTheyAre() {
        String sentence = "The passages do not say whether Witness 5 replied.";
        assertThat(new SourceChecker(List.of(NOTICE_WITHOUT_NOTE, WITNESSES)).checkSaysNothing(sentence)).contains("The documents do not say whether Witness 5 replied.");
        assertThat(new SourceChecker(List.of(NOTICE, WITNESSES)).checkSaysNothing(sentence)).isEmpty();
        assertThat(new SourceChecker(List.of(TRAP)).checkSaysNothing("The notes were blue.")).isEmpty();
    }

    @Test
    void quotesTheDocumentWhenItSaysThatNothingIsOnFile() {
        String question = "Did Witness 5 reply to the notice?";
        assertThat(new SourceChecker(question, List.of(WITNESSES, NOTICE)).recordedAbsence(question).map(Checked::text)).contains("Notice: \"Office note, 18 November 2026: No reply is on file\" [2].");
        assertThat(new SourceChecker(question, List.of(WITNESSES, NOTICE_WITHOUT_NOTE)).recordedAbsence(question)).isEmpty();
        String other = "Did Witness 4 reply to the notice?";
        assertThat(new SourceChecker(other, List.of(WITNESSES, NOTICE)).recordedAbsence(other)).isEmpty();
        String statement = "Was the statement of Witness 1 recorded?";
        assertThat(new SourceChecker(statement, List.of(WITNESSES, NOTICE)).recordedAbsence(statement)).isEmpty();
    }

    @Test
    void sayingThatTheDocumentsAreSilentIsNotAnOrdinaryFact() {
        assertThat(check("The documents do not say whether Witness 5 replied to the notice [1].", NOTICE)).isNull();
    }

    @Test
    void trueSentencesAboutSomethingElseAreRejected() {
        String sentence = "The complainant brought ₹10,000 [1].";
        assertThat(new SourceChecker("What sentence did the court give?", List.of(PREPARATION)).check(sentence)).isEmpty();
        assertThat(new SourceChecker("How much money did the complainant bring?", List.of(PREPARATION)).check(sentence)).isPresent();
    }

    @Test
    void inventedContentIsRejected() {
        assertThat(check("The car was parked near the market [1].", TRAP, PREPARATION)).isNull();
        assertThat(check("The court gave the sentence \"The complainant brought ₹10,000\" [2].", TRAP, PREPARATION)).isNull();
    }

    @Test
    void headingsAndConclusionsAreTidied() {
        assertThat(check("Therefore, Answer: the marked notes were recovered from the desk drawer [1].", TRAP)).isEqualTo("The marked notes were recovered from the desk drawer [1].");
        assertThat(check("Trap proceedings, case DEMO-014: The marked notes were recovered from the desk drawer [1].", TRAP)).isEqualTo("The marked notes were recovered from the desk drawer [1].");
    }
}
