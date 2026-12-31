package in.ac.ap.acms.migration;

import java.util.List;
import java.util.Locale;

/** What a column of the old file can be. words: headings that mean this, for the first suggestion. A person confirms every one. */
enum ImportField {
    OLD_NUMBER(true, "old number", "old case number", "case number", "case no", "crime no", "fir no", "file no", "పాత సంఖ్య", "కేసు సంఖ్య"),
    CASE_TYPE(true, "case type", "type", "type of case", "category", "కేసు రకం"),
    UNIT(true, "unit", "range", "range or unit", "office", "యూనిట్", "రేంజ్"),
    DISTRICT(true, "district", "జిల్లా"),
    REGISTERED_ON(true, "registered on", "registration date", "date of registration", "registered", "fir date", "నమోదైన తేదీ"),
    SUMMARY(true, "summary", "facts", "brief facts", "description", "gist", "సారాంశం"),
    STAGE(false, "stage", "present stage", "current stage", "దశ"),
    CLOSED_ON(false, "closed on", "closing date", "date of closure", "disposed on", "judgement date", "ముగిసిన తేదీ"),
    PRIORITY(false, "priority", "ప్రాధాన్యత"),
    OFFICER(false, "officer", "investigating officer", "io", "io name", "దర్యాప్తు అధికారి"),
    MUNICIPALITY(false, "municipality", "corporation", "మున్సిపాలిటీ"),
    ACCUSED_NAME(false, "accused", "accused name", "name of accused", "accused officer", "నిందితుడు"),
    ACCUSED_DESIGNATION(false, "designation", "accused designation", "హోదా"),
    ACCUSED_DEPARTMENT(false, "department", "accused department", "శాఖ"),
    COURT_RESULT(false, "court result", "result", "judgement", "కోర్టు ఫలితం");

    final boolean required;
    private final List<String> words;

    ImportField(boolean required, String... words) {
        this.required = required;
        this.words = List.of(words);
    }

    String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    boolean fits(String heading) {
        return words.contains(heading.toLowerCase(Locale.ROOT).replaceAll("[._/()-]+", " ").replaceAll("\\s+", " ").strip());
    }
}
