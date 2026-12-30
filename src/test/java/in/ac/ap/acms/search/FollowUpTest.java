package in.ac.ap.acms.search;

import in.ac.ap.acms.search.FollowUp.Case;
import in.ac.ap.acms.search.FollowUp.Earlier;
import in.ac.ap.acms.search.FollowUp.Reading;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class FollowUpTest {
    private static final Case A = new Case(UUID.randomUUID(), "DEMO-013"), B = new Case(UUID.randomUUID(), "DEMO-014"), C = new Case(UUID.randomUUID(), "DEMO-012");
    private static final Map<String, Case> ALL = Map.of("DEMO-013", A, "DEMO-014", B, "DEMO-012", C);

    private static Reading read(String question, Case topic, String last, Case... known) {
        return FollowUp.read(question, topic, ALL, new Earlier(last, null, List.of(known)), false);
    }

    private static String person(String question, String person) {
        return FollowUp.read(question, B, ALL, new Earlier("Who?", person, List.of(B)), false).asked();
    }

    @Test
    void theCaseOfTheChatIsUsedForTheNextQuestion() {
        Reading r = read("And the supervisor?", B, "Who is the officer?", B);
        assertThat(r.asked()).isEqualTo("The supervisor?");
        assertThat(r.within()).isEqualTo(B);
        assertThat(r.switched()).isFalse();
        assertThat(r.choices()).isNull();
    }

    @Test
    void anotherCaseNumberSwitches() {
        Reading r = read("Who is the officer of demo-013?", B, "Who is the officer?", B);
        assertThat(r.topic()).isEqualTo(A);
        assertThat(r.switched()).isTrue();
        assertThat(read("Who is the officer of DEMO-౦౧౩?", B, null).topic()).as("Telugu digits").isEqualTo(A);
    }

    @Test
    void whatAboutAnotherCaseAsksTheSameAgain() {
        for (String question : List.of("What about DEMO-013?", "And DEMO-013?", "DEMO-013", "And in DEMO-013?", "మరి DEMO-013 లో?", "DEMO-013 సంగతి ఏమిటి?")) {
            Reading r = read(question, B, "Is it overdue?", B);
            assertThat(r.asked()).as(question).isEqualTo("Is it overdue?");
            assertThat(r.topic()).as(question).isEqualTo(A);
            assertThat(r.rewritten()).as(question).isTrue();
        }
        assertThat(read("What about DEMO-013?", B, "Who is the officer of DEMO-014?", B).asked()).isEqualTo("Who is the officer of DEMO-013?");
    }

    @Test
    void anotherQuestionWord() {
        assertThat(read("And when?", B, "Where was the trap laid?", B).asked()).isEqualTo("When was the trap laid?");
        assertThat(read("ఎప్పుడు?", B, "ట్రాప్ ఎక్కడ జరిగింది?", B).asked()).isEqualTo("ట్రాప్ ఎప్పుడు జరిగింది?");
    }

    @Test
    void anUnclearCaseIsAskedFor() {
        for (String question : List.of("Who is its supervisor?", "Is it overdue?", "When?", "And the supervisor?", "Is this case overdue?", "ఈ కేసు ఏ దశలో ఉంది?", "దాని గడువు ఎప్పుడు?"))
            assertThat(read(question, null, "x", A, B).choices()).as(question).containsExactly(A, B);
        assertThat(read("Is it overdue?", null, null).choices()).as("a new chat").isEmpty();
        assertThat(read("Is that case overdue?", B, "x", B, A).choices()).as("two cases were talked about").containsExactly(B, A);
        assertThat(read("Is that case overdue?", B, "x", B).choices()).as("only one case").isNull();
        assertThat(read("Was it recovered from the other case?", B, "x", B, A, C).choices()).containsExactly(A, C);
    }

    @Test
    void theOtherCaseIsClearWithTwoCases() {
        Reading r = read("What about the other case?", B, "Who is the officer?", B, A);
        assertThat(r.topic()).isEqualTo(A);
        assertThat(r.asked()).isEqualTo("Who is the officer?");
    }

    @Test
    void twoCasesLeaveItOpen() {
        Reading r = read("Compare DEMO-013 and DEMO-014", C, "x", C);
        assertThat(r.topic()).isNull();
        assertThat(r.within()).isNull();
    }

    @Test
    void aQuestionAboutAllCasesIsNotLimitedToOne() {
        for (String question : List.of("Which cases have marked notes?", "How many cases are overdue?", "ఏ కేసుల్లో నోట్లు దొరికాయి?")) {
            Reading r = read(question, B, "x", B);
            assertThat(r.within()).as(question).isNull();
            assertThat(r.topic()).as(question).isEqualTo(B);
        }
    }

    @Test
    void aCaseThatCannotBeOpenedIsLikeOneThatDoesNotExist() {
        Earlier earlier = new Earlier("Who?", null, List.of(B));
        assertThat(FollowUp.read("Who handles DEMO-099?", B, Map.of(), earlier, false)).isEqualTo(new Reading("Who handles DEMO-099?", false, B, false, null, null));
    }

    @Test
    void hisAndHer() {
        assertThat(person("What is his designation?", "accused")).isEqualTo("What is the accused's designation?");
        assertThat(person("What is her rank?", "officer")).isEqualTo("What is the investigating officer's rank?");
        assertThat(person("ఆమె హోదా ఏమిటి?", "officer")).isEqualTo("దర్యాప్తు అధికారి హోదా ఏమిటి?");
        assertThat(person("What is his designation?", null)).as("nobody was asked about").isEqualTo("What is his designation?");
    }
}
