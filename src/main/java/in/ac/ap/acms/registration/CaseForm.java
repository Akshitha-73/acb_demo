package in.ac.ap.acms.registration;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * The form for each case type: its table, its fields and what must be filled in. The browser gets the same definitions,
 * so both sides check the same rules. A field's column is its name in snake_case.
 */
public enum CaseForm {
    TRAP("trap_details", true, true, true, true, List.of(
            Field.required("complainant", Kind.TEXT), Field.required("amountDemanded", Kind.MONEY), Field.required("purpose", Kind.LONG_TEXT),
            Field.optional("trapAt", Kind.DATE_TIME), Field.optional("trapPlace", Kind.TEXT), Field.optional("amountRecovered", Kind.MONEY),
            Field.optional("witnesses", Kind.LONG_TEXT), Field.optional("chemicalTestResult", Kind.LONG_TEXT))),
    DA("da_details", true, true, true, false, List.of(
            Field.required("periodStart", Kind.PAST_DATE), Field.required("periodEnd", Kind.PAST_DATE),
            Field.required("openingAssets", Kind.MONEY), Field.required("closingAssets", Kind.MONEY),
            Field.required("income", Kind.MONEY), Field.required("expenditure", Kind.MONEY))),
    CRIMINAL_MISCONDUCT("misconduct_details", true, true, true, true, List.of(
            Field.required("nature", Kind.LONG_TEXT), Field.required("periodStart", Kind.PAST_DATE), Field.required("periodEnd", Kind.PAST_DATE),
            Field.optional("estimatedLoss", Kind.MONEY), Field.optional("recordsInvolved", Kind.LONG_TEXT))),
    SURPRISE_CHECK("surprise_check_details", false, false, false, false, List.of(
            Field.required("office", Kind.TEXT), Field.required("checkedAt", Kind.PAST_DATE_TIME), Field.required("team", Kind.LONG_TEXT),
            Field.optional("irregularities", Kind.LONG_TEXT), Field.optional("unaccountedCash", Kind.MONEY))),
    DISCREET_ENQUIRY("discreet_enquiry_details", false, false, false, false, List.of(
            Field.required("subject", Kind.TEXT), Field.required("allegation", Kind.LONG_TEXT), Field.required("confidentiality", Kind.CONFIDENTIALITY))),
    REGULAR_ENQUIRY("regular_enquiry_details", true, true, false, false, List.of(
            Field.required("orderReference", Kind.TEXT), Field.required("orderDate", Kind.PAST_DATE), Field.required("allegations", Kind.LONG_TEXT),
            Field.required("enquiryOfficerId", Kind.OFFICER), Field.optional("dueDate", Kind.DATE), Field.optional("findings", Kind.LONG_TEXT)));

    public enum Kind {TEXT, LONG_TEXT, MONEY, DATE, PAST_DATE, DATE_TIME, PAST_DATE_TIME, OFFICER, CONFIDENTIALITY}

    public record Field(String name, Kind kind, boolean required) {
        static Field required(String name, Kind kind) {
            return new Field(name, kind, true);
        }

        static Field optional(String name, Kind kind) {
            return new Field(name, kind, false);
        }

        String column() {
            return name.replaceAll("([A-Z])", "_$1").toLowerCase(java.util.Locale.ROOT);
        }
    }

    public final String table;
    public final boolean complaintRequired, accusedRequired, sectionsRequired, incidentRequired;
    public final List<Field> fields;

    CaseForm(String table, boolean complaintRequired, boolean accusedRequired, boolean sectionsRequired, boolean incidentRequired, List<Field> fields) {
        this.table = "casework." + table;
        this.complaintRequired = complaintRequired;
        this.accusedRequired = accusedRequired;
        this.sectionsRequired = sectionsRequired;
        this.incidentRequired = incidentRequired;
        this.fields = fields;
    }

    /** An enquiry or a surprise check can lead to a new case. */
    public boolean canLeadToCase() {
        return this == SURPRISE_CHECK || this == DISCREET_ENQUIRY || this == REGULAR_ENQUIRY;
    }

    public static Optional<CaseForm> of(Object code) {
        return Arrays.stream(values()).filter(f -> f.name().equals(code)).findFirst();
    }
}
