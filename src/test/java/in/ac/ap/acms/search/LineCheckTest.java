package in.ac.ap.acms.search;

import in.ac.ap.acms.search.SectionWriter.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The wrong sentences were written by the real model on 29 December 2026 from the fictional papers of DEMO-014, and passed the first check. */
class LineCheckTest {
    private static final List<Source> SOURCES = List.of(
            new Source(null, "Case record", null, """
                    Case number: DEMO-014.
                    Case type: Trap.
                    Unit: Demo Range A.
                    Investigating officer: Arjun Kiran Naidu.
                    Registered on: 13 October 2026.
                    Date of the incident: 15 October 2026.
                    Place of the incident: Permit office, Sample Town.
                    Amount demanded: Rs 10,000.
                    Purpose of the demand: To release a building permit.
                    Date and time of the trap: 15 October 2026, 11:20.
                    Summary: Bribe demanded to release a building permit. Fictional demo case.
                    Accused: Fictional Officer Kappa, Office assistant, Education Department Division 006.
                    Evidence DEMO-EV-1: Marked notes, ₹10,000, collected on 15 October 2026.
                    Evidence DEMO-EV-2: Sealed hand-wash sample, collected on 15 October 2026.
                    Evidence DEMO-EV-3: Permit register, collected on 18 November 2026.
                    """),
            page("Complaint", "Date: 13 October 2026\nComplainant: Sample complainant (Witness 1)\nAgainst: Office assistant, permit office\n\nI applied for a building permit on 16 September 2026. All papers were given on that day.\n\nOn 12 October 2026 I went to the permit office to ask about my application. The office assistant asked me for ₹10,000 to release the permit. He said the file would not move without the money."),
            page("Trap proceedings", "Preparation\nDate: 15 October 2026, 9:00 am\nPlace: Range A office\n\nThe complainant brought ₹10,000 in twenty notes of ₹500. The numbers of the notes were written down in front of two mediators, Witness 2 and Witness 3. Marking powder was applied to the notes."),
            page("Trap proceedings", "The trap\nThe trap was laid on 15 October 2026 at 11:20 am at the permit office.\n\nThe office assistant asked for the money and took it from the complainant. After the signal, the team entered the room.\n\nThe marked notes were recovered from the desk drawer of the office assistant. The note numbers matched the list made earlier. A hand-wash sample was taken and sealed."),
            page("Case diary", "Entry 3\nDate: 19 October 2026\n\nThe statement of Witness 2 was recorded. Witness 3 was travelling and could not come.\nEntry 4\nDate: 21 October 2026\n\nThe sealed hand-wash sample was sent to the laboratory.\nEntry 7\nDate: 30 October 2026\n\nThe statement of Witness 4 was recorded in Telugu.\nEntry 11\nDate: 18 November 2026\n\nThe permit register was seized and compared with the complaint. The file did not move from 16 September to 12 October 2026. This is a delay of 26 days, and no reason was written in the register."),
            page("Witness list", "Status of statements on 18 November 2026\nFive witnesses are listed.\n\nWitness 1: statement recorded on 17 October 2026\nWitness 2: statement recorded on 19 October 2026\nWitness 3: no statement recorded\nWitness 4: statement recorded on 30 October 2026"),
            page("Test report", "Date: 27 October 2026\nSample: hand-wash sample of the office assistant, sealed on 15 October 2026\n\nResult: The hand-wash test of the office assistant was positive for the marking powder."));
    private static final LineCheck CHECK = new LineCheck(SOURCES, Map.of("accused", List.of("Fictional Officer Kappa", "Office assistant"), "complainant", List.of("Fictional Complainant Rho"), "investigator", List.of("Arjun Kiran Naidu")), false);

    private static Source page(String title, String text) {
        return new Source(UUID.randomUUID(), title, 1, text);
    }

    /** A short first part used to stop the check, and in a longer sentence one part was not checked at all. */
    @org.junit.jupiter.api.Test
    void aShortFirstPartIsCheckedToo() {
        assertThat(CHECK.support("Witness 2 and Witness 3 went to Paris, and the marked notes were burnt.")).isEmpty();
        assertThat(CHECK.support("The complainant and the marked notes were recovered in Paris.")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "The complainant requested ₹10,000 to release a building permit, and the office assistant refused to comply.",
            "The complainant asked for ₹10,000 to release the permit.",
            "The office assistant requested ₹10,000 in twenty notes of ₹500, which were marked with marking powder.",
            "The office assistant brought ₹10,000 in twenty notes of ₹500.",
            "The accused, Office assistant, was asked for the money and took it from the complainant.",
            "The complainant took the money from the office assistant.",
            "The trap was set on 15 October 2026 at 11:20 am, and the investigating officer, Arjun Kiran Naidu, was present.",
            "The statements of Witnesses 1, 2, 3, and 4 were recorded.",
            "The statement of Witness 3 was recorded.",
            "On 30 October 2026, the sealed hand-wash sample was sent to the laboratory.",
            "On 18 November 2026, the permit register was seized and compared with the complaint, resulting in a delay of 26 days without a reason being recorded.",
            "Evidence DEMO-EV-1 shows the marked notes and the sealed hand-wash sample.",
            "On 15 October 2026, a bribe of ₹10,000 was demanded to release a building permit.",
            "The trap was laid on 12 October 2026.",
            "The marked notes were recovered from the complainant.",
            "The hand-wash test of the office assistant was negative for the marking powder.",
            "The sealed hand-wash sample was destroyed at the laboratory.",
            "The permit register was burnt and compared with the complaint.",
            "The office assistant asked the team for the money.",
            "The marked notes were recovered from the desk drawer of the clerk.",
            "On 15 October 2026, the sealed hand-wash sample was collected and tested positive for marking powder.",
            "On 30 October 2026, the statement of Witness 4 was recorded and the hand-wash test was positive for the marking powder.",
            "He took the money.",
            "The mediators took the money."})
    void wrongSentencesAreLeftOut(String sentence) {
        assertThat(CHECK.support(sentence)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "The trap was laid on 15 October 2026 at 11:20 am at the permit office.",
            "The marked notes were recovered from the desk drawer of the office assistant.",
            "The marked notes were recovered from the desk drawer of the accused.",
            "The office assistant asked for the money and took it from the complainant.",
            "Fictional Officer Kappa took the money from the complainant.",
            "On 12 October 2026, the office assistant asked the complainant for ₹10,000 to release the permit.",
            "The complainant brought ₹10,000 in twenty notes of ₹500.",
            "On 21 October 2026, the sealed hand-wash sample was sent to the laboratory.",
            "The statement of Witness 2 was recorded on 19 October 2026.",
            "The statements of Witness 1, 2 and 4 were recorded.",
            "No statement of Witness 3 was recorded.",
            "The permit register was seized on 18 November 2026 and compared with the complaint.",
            "The accused demanded Rs 10,000 to release a building permit.",
            "The hand-wash test of the office assistant was positive for the marking powder.",
            "No reason was written in the register for the delay of 26 days.",
            "The sealed hand-wash sample was collected on 15 October 2026."})
    void trueSentencesAreKeptWithTheirLine(String sentence) {
        assertThat(CHECK.support(sentence)).isNotEmpty().allSatisfy(place -> assertThat(place.getValue()).isNotBlank());
    }

    @Test
    void theLineShownIsTheOneThatSaysIt() {
        assertThat(CHECK.support("On 21 October 2026, the sealed hand-wash sample was sent to the laboratory.").getFirst()).isEqualTo(Map.entry(4, "The sealed hand-wash sample was sent to the laboratory."));
    }

    @Test
    void whenATextIsRewordedNobodyChangesPlaces() {
        LineCheck check = new LineCheck(List.of(new Source(null, "", null, "The office assistant asked the complainant for ₹10,000 and took it on 15 October 2026. No receipt was given.")), Map.of("accused", List.of("Office assistant")), true);
        assertThat(check.support("On 15 October 2026 the office assistant asked for ₹10,000 and took it.")).isNotEmpty();
        assertThat(check.support("The complainant asked the office assistant for ₹10,000.")).isEmpty();
        assertThat(check.support("A receipt was given.")).isEmpty();
    }
}
