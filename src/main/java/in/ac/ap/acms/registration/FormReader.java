package in.ac.ap.acms.registration;

import in.ac.ap.acms.registration.CaseForm.Field;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.util.*;

/**
 * Reads a submitted form into typed values and collects a problem code for each wrong field. The wording for each code is in labels.js.
 * It does not touch the database: choices from a list are checked by RegistrationService.
 */
final class FormReader extends FieldReader {
    private static final int MAX_ROWS = 50;

    record Accused(String name, String designation, UUID departmentId) {
    }

    record Complaint(String mode, UUID id, String reference, LocalDate receivedOn, String allegation) {
    }

    final CaseForm form;
    final String source, sourceDetails, district, incidentPlace, summary, priority;
    final LocalDate incidentDate;
    final UUID officerId;
    final List<String> legalSections = new ArrayList<>();
    final List<Accused> accused = new ArrayList<>();
    final Complaint complaint;
    final Map<Field, Object> details = new LinkedHashMap<>();

    /** With checkComplaint false (editing a registered case) the complaint part is ignored. */
    FormReader(CaseForm form, Map<String, Object> data, boolean checkComplaint, boolean hasOriginCase, Clock clock) {
        super(clock);
        this.form = form;
        source = text("source", data.get("source"), true, 100);
        sourceDetails = text("sourceDetails", data.get("sourceDetails"), form == CaseForm.DISCREET_ENQUIRY, 500);
        district = text("district", data.get("district"), true, 100);
        incidentDate = date("incidentDate", data.get("incidentDate"), form.incidentRequired, true);
        incidentPlace = text("incidentPlace", data.get("incidentPlace"), form.incidentRequired, 200);
        summary = text("summary", data.get("summary"), true, LONG_TEXT);
        officerId = id("officerId", data.get("officerId"), true);
        priority = priority("priority", data.get("priority"), false);

        for (Object code : list("legalSections", data.get("legalSections"))) {
            String section = code == null ? "" : code.toString();
            if (!legalSections.contains(section)) legalSections.add(section);
        }
        if (form.sectionsRequired && legalSections.isEmpty()) errors.putIfAbsent("legalSections", "choose_one");

        List<?> people = list("accused", data.get("accused"));
        for (int i = 0; i < people.size(); i++) {
            Map<?, ?> person = people.get(i) instanceof Map<?, ?> m ? m : Map.of();
            String at = "accused." + i + ".";
            accused.add(new Accused(text(at + "name", person.get("name"), true, 200), text(at + "designation", person.get("designation"), true, 200),
                    id(at + "departmentId", person.get("departmentId"), true)));
        }
        if (form.accusedRequired && accused.isEmpty()) errors.putIfAbsent("accused", "add_one");

        complaint = checkComplaint ? complaint(data.get("complaint") instanceof Map<?, ?> m ? m : Map.of(), hasOriginCase) : new Complaint("none", null, null, null, null);

        Map<?, ?> given = data.get("details") instanceof Map<?, ?> m ? m : Map.of();
        for (Field field : form.fields) details.put(field, read(field, given.get(field.name())));
        checkTogether();
    }

    private Complaint complaint(Map<?, ?> given, boolean hasOriginCase) {
        String mode = given.get("mode") == null ? "none" : given.get("mode").toString();
        switch (mode) {
            case "link" -> {
                return new Complaint(mode, id("complaint.id", given.get("id"), true), null, null, null);
            }
            case "create" -> {
                return new Complaint(mode, null, text("complaint.reference", given.get("reference"), false, 200),
                        date("complaint.receivedOn", given.get("receivedOn"), true, true), text("complaint.allegation", given.get("allegation"), true, LONG_TEXT));
            }
            default -> {
                if (form.complaintRequired && !hasOriginCase) errors.put("complaint", "complaint_needed");
                return new Complaint("none", null, null, null, null);
            }
        }
    }

    private Object read(Field field, Object value) {
        String at = "details." + field.name();
        return switch (field.kind()) {
            case TEXT -> text(at, value, field.required(), 200);
            case LONG_TEXT -> text(at, value, field.required(), LONG_TEXT);
            case CONFIDENTIALITY -> text(at, value, field.required(), 100);
            case MONEY -> money(at, value, field.required());
            case DATE -> date(at, value, field.required(), false);
            case PAST_DATE -> date(at, value, field.required(), true);
            case DATE_TIME -> dateTime(at, value, field.required(), false);
            case PAST_DATE_TIME -> dateTime(at, value, field.required(), true);
            case OFFICER -> id(at, value, field.required());
        };
    }

    private void checkTogether() {
        if (detail("periodStart") instanceof LocalDate start && detail("periodEnd") instanceof LocalDate end && !end.isAfter(start))
            errors.put("details.periodEnd", "end_before_start");
        if (detail("orderDate") instanceof LocalDate ordered && detail("dueDate") instanceof LocalDate due && due.isBefore(ordered))
            errors.put("details.dueDate", "due_before_order");
        if (detail("amountDemanded") instanceof BigDecimal demanded && demanded.signum() == 0) errors.put("details.amountDemanded", "not_zero");
        // A trap can be planned for later, but nothing can be recovered before it takes place.
        if (detail("trapAt") instanceof LocalDateTime trap && trap.isAfter(now) && detail("amountRecovered") != null)
            errors.put("details.trapAt", "trap_not_yet_done");
    }

    Object detail(String name) {
        return details.entrySet().stream().filter(e -> e.getKey().name().equals(name) && e.getValue() != null).map(Map.Entry::getValue).findFirst().orElse(null);
    }

    /** Warnings never stop a registration. They must be acknowledged. */
    List<String> warnings() {
        List<String> warnings = new ArrayList<>();
        if (detail("amountRecovered") instanceof BigDecimal recovered && detail("amountDemanded") instanceof BigDecimal demanded && recovered.compareTo(demanded) > 0)
            warnings.add("recovered_above_demanded");
        Map<String, Object> result = assetCalculation();
        if (result != null && ((BigDecimal) result.get("excess")).signum() <= 0) warnings.add("no_excess");
        if (result != null && result.get("percentage") == null) warnings.add("zero_income");
        return warnings;
    }

    /** Null unless this is a DA form with all four amounts. The percentage is null when income is zero. */
    Map<String, Object> assetCalculation() {
        if (!(detail("openingAssets") instanceof BigDecimal opening && detail("closingAssets") instanceof BigDecimal closing
                && detail("income") instanceof BigDecimal income && detail("expenditure") instanceof BigDecimal spent)) return null;
        BigDecimal excess = closing.subtract(opening).add(spent).subtract(income);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("excess", excess);
        result.put("percentage", income.signum() == 0 ? null : excess.multiply(BigDecimal.valueOf(100)).divide(income, 2, RoundingMode.HALF_UP));
        return result;
    }

    private List<?> list(String at, Object value) {
        if (!(value instanceof List<?> items)) return List.of();
        if (items.size() <= MAX_ROWS) return items;
        errors.put(at, "too_many");
        return List.of();
    }
}
