package in.ac.ap.acms.drafting;

import in.ac.ap.acms.search.CaseText;
import in.ac.ap.acms.search.Mentions;
import in.ac.ap.acms.registration.FieldReader;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** What the database says about a case, for its documents. Names, dates, amounts, sections and evidence in a document come from here, never from the AI. */
@Component
class CaseRecord implements CaseText {
    static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH), TIME = DateTimeFormatter.ofPattern("d MMMM yyyy, HH:mm", Locale.ENGLISH);

    /** code ends the label code field.*. value is null if it is not recorded. */
    record Fact(String code, String label, String value) {
    }

    record Person(String name, String designation, String department) {
        String line() {
            return String.join(", ", java.util.stream.Stream.of(name, designation, department).filter(Objects::nonNull).toList());
        }
    }

    record Item(UUID id, String number, String type, String description, String collectedOn, UUID documentId) {
    }

    /** hidden: names and places that a press note must never give away. */
    record Details(UUID caseId, String caseNo, String caseTypeCode, List<Fact> facts, List<Person> accused, List<String> complainants, List<String> witnesses, List<String> sections, List<Item> evidence,
                   List<String> linkedCaseNos, List<String> otherWords, Map<String, Object> amounts, List<String> hiddenPlaces) {
        Optional<String> value(String code) {
            return facts.stream().filter(f -> f.code().equals(code) && f.value() != null).map(Fact::value).findFirst();
        }

        /** For the AI and for the source check. A press note is written without what it must not reveal. */
        String text(boolean forPress) {
            StringBuilder text = new StringBuilder();
            for (Fact f : facts) if (f.value() != null && !(forPress && Set.of("complainant", "witnesses").contains(f.code()))) text.append(f.label()).append(": ").append(f.value()).append(f.value().matches("(?s).*[.!?]") ? "\n" : ".\n");
            accused.forEach(a -> text.append("Accused: ").append(a.line()).append(".\n"));
            if (!forPress) complainants.forEach(c -> text.append("Complainant: ").append(c).append(".\n"));
            if (!forPress) witnesses.forEach(w -> text.append("Witness: ").append(w).append(".\n"));
            sections.forEach(s -> text.append("Legal section: ").append(s).append(".\n"));
            if (!forPress) evidence.forEach(e -> text.append("Evidence ").append(Objects.toString(e.number(), "without a number")).append(": ").append(Objects.toString(e.description(), "")).append(e.collectedOn() == null ? "" : ", collected on " + e.collectedOn()).append(".\n"));
            return text.toString();
        }

        /** To see later whether the case has changed. */
        Map<String, Object> seen() {
            Map<String, Object> seen = new TreeMap<>();
            facts.forEach(f -> seen.put(f.code(), Objects.toString(f.value(), "")));
            seen.put("accused", String.join("; ", accused.stream().map(Person::line).sorted().toList()));
            seen.put("complainant", String.join("; ", complainants.stream().sorted().toList()));
            seen.put("witnesses", String.join("; ", witnesses.stream().sorted().toList()));
            seen.put("legalSections", String.join("; ", sections));
            seen.put("evidenceItems", String.join("; ", evidence.stream().map(e -> Objects.toString(e.number(), "-") + " " + Objects.toString(e.description(), "")).sorted().toList()));
            return seen;
        }
    }

    private final NamedParameterJdbcTemplate jdbc;

    CaseRecord(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String of(UUID caseId) {
        return read(caseId).text(false);
    }

    /** The caller has checked that the user can open the case. */
    Details read(UUID caseId) {
        Map<String, Object> id = Map.of("id", caseId);
        Map<String, Object> c = jdbc.queryForMap("""
                select c.case_no, t.code type_code, t.name type_name, u.unit_name, s.name stage, c.registered_at, c.summary, r.incident_date, r.incident_place, l.label district,
                       (select o.display_name from casework.case_assignments a join iam.users o on o.user_id = a.user_id where a.case_id = c.case_id and a.status = 'active' and a.effective_to is null order by a.assigned_at desc limit 1) officer
                from casework.cases c join ref.case_types t using (case_type_id) left join org.units u on u.unit_id = c.primary_unit_id left join ref.lifecycle_stages s on s.stage_id = c.current_stage_id
                left join casework.case_registrations r on r.case_id = c.case_id left join ref.lookup_values l on l.lookup_type = 'district' and l.locale = 'en' and l.code = r.district where c.case_id = :id
                """, id);
        List<Fact> facts = new ArrayList<>();
        Map<String, Object> amounts = new HashMap<>();
        add(facts, "caseNo", "Case number", c.get("case_no"));
        add(facts, "type", "Case type", c.get("type_name"));
        add(facts, "unit", "Unit", c.get("unit_name"));
        add(facts, "officer", "Investigating officer", c.get("officer"));
        add(facts, "registeredOn", "Registered on", c.get("registered_at"));
        add(facts, "stage", "Stage", c.get("stage"));
        add(facts, "district", "District", c.get("district"));
        add(facts, "incidentDate", "Date of the incident", c.get("incident_date"));
        add(facts, "incidentPlace", "Place of the incident", c.get("incident_place"));
        add(facts, "summary", "Summary", c.get("summary"));

        List<String> complainants = names(id, "complainant"), witnesses = names(id, "witness");
        String type = (String) c.get("type_code");
        details(type, id).ifPresent(d -> {
            for (String[] field : FIELDS.getOrDefault(type, List.of())) {
                Object value = d.get(field[1]);
                if (value instanceof BigDecimal amount) {
                    amounts.put(field[0], amount);
                    add(facts, field[0], field[2], field[1].endsWith("percentage") ? amount.stripTrailingZeros().toPlainString() + "%" : money(amount));
                } else add(facts, field[0], field[2], value);
            }
            addLines(complainants, d.get("complainant"));
            addLines(witnesses, d.get("witnesses"));
        });

        List<Person> accused = jdbc.query("""
                select coalesce(p.person_name, p.organization_name) name, p.designation, d.name from casework.case_parties p left join org.departments d on d.department_id = p.department_id
                where p.case_id = :id and p.role_in_case in ('accused', 'subject') and coalesce(p.person_name, p.organization_name) is not null order by p.created_at, 1
                """, id, (r, i) -> new Person(r.getString(1), r.getString(2), r.getString(3)));
        List<Item> evidence = jdbc.query("""
                select e.evidence_id, e.evidence_no, coalesce(l.label, e.evidence_type) type, e.description, (e.collected_at at time zone 'Asia/Kolkata')::date collected_on, e.document_id
                from docs.evidence_items e left join ref.lookup_values l on l.lookup_type = 'evidence_type' and l.locale = 'en' and l.code = e.evidence_type
                where e.case_id = :id and e.set_aside_at is null and e.custody_status <> 'withdrawn' order by e.evidence_no nulls last, e.created_at
                """, id, (r, i) -> new Item(r.getObject(1, UUID.class), r.getString(2), r.getString(3), r.getString(4), r.getDate(5) == null ? null : DAY.format(r.getDate(5).toLocalDate()), r.getObject(6, UUID.class)));
        List<String> places = new ArrayList<>(jdbc.queryForList("select distinct p from docs.evidence_items e cross join lateral (values (e.storage_location), (e.collected_place)) v(p) where e.case_id = :id and length(p) >= 4", id, String.class));
        // The place of the incident is known to the public, even if evidence was collected there.
        places.removeIf(p -> facts.stream().anyMatch(f -> Set.of("incidentPlace", "trapPlace", "office").contains(f.code()) && f.value() != null && f.value().equalsIgnoreCase(p)));
        List<String> words = jdbc.queryForList("""
                select display_name from iam.users u where exists (select 1 from casework.case_assignments a where a.case_id = :id and a.user_id = u.user_id)
                   or exists (select 1 from casework.case_assignments a join iam.user_supervisors s on s.user_id = a.user_id where a.case_id = :id and s.supervisor_id = u.user_id)
                union select coalesce(person_name, organization_name) from casework.case_parties where case_id = :id and coalesce(person_name, organization_name) is not null
                union select title from docs.documents where case_id = :id
                """, id, String.class);
        return new Details(caseId, (String) c.get("case_no"), type, facts, accused, complainants, witnesses,
                jdbc.queryForList("select section_label from casework.case_legal_sections where case_id = :id order by 1", id, String.class), evidence,
                jdbc.queryForList("select c.case_no from casework.case_links l join casework.cases c on c.case_id in (l.from_case_id, l.to_case_id) and c.case_id <> :id where :id in (l.from_case_id, l.to_case_id)", id, String.class), words, amounts, places);
    }

    /** code, column, wording in the document. The code is also the end of the label code. */
    private static final Map<String, List<String[]>> FIELDS = Map.of(
            "TRAP", List.of(f("amountDemanded", "amount_demanded", "Amount demanded"), f("purpose", "purpose", "Purpose of the demand"), f("trapAt", "trap_at", "Date and time of the trap"), f("trapPlace", "trap_place", "Place of the trap"),
                    f("amountRecovered", "amount_recovered", "Amount recovered"), f("chemicalTestResult", "chemical_test_result", "Result of the chemical test")),
            "DA", List.of(f("periodStart", "period_start", "Check period from"), f("periodEnd", "period_end", "Check period to"), f("openingAssets", "opening_assets", "Assets at the start"), f("closingAssets", "closing_assets", "Assets at the end"),
                    f("income", "income", "Known income"), f("expenditure", "expenditure", "Known expenditure"), f("excess", "excess", "Excess assets"), f("excessPercentage", "excess_percentage", "Excess as a share of income")),
            "CRIMINAL_MISCONDUCT", List.of(f("nature", "nature", "Nature of the misconduct"), f("periodStart", "period_start", "Period from"), f("periodEnd", "period_end", "Period to"), f("estimatedLoss", "estimated_loss", "Estimated loss"), f("recordsInvolved", "records_involved", "Records involved")),
            "SURPRISE_CHECK", List.of(f("office", "office", "Office checked"), f("checkedAt", "checked_at", "Date and time of the check"), f("team", "team", "Team"), f("irregularities", "irregularities", "Irregularities found"), f("unaccountedCash", "unaccounted_cash", "Unaccounted cash")),
            "DISCREET_ENQUIRY", List.of(f("subject", "subject", "Subject"), f("allegation", "allegation", "Allegation")),
            "REGULAR_ENQUIRY", List.of(f("orderReference", "order_reference", "Order reference"), f("orderDate", "order_date", "Order date"), f("allegations", "allegations", "Allegations"), f("dueDate", "due_date", "Enquiry due on"), f("findings", "findings", "Findings recorded")));
    private static final Map<String, String> TABLES = Map.of("TRAP", "trap_details", "DA", "da_details", "CRIMINAL_MISCONDUCT", "misconduct_details", "SURPRISE_CHECK", "surprise_check_details",
            "DISCREET_ENQUIRY", "discreet_enquiry_details", "REGULAR_ENQUIRY", "regular_enquiry_details");

    /** The details of the registration forms: code and wording. */
    static Map<String, String> ownFields() {
        Map<String, String> all = new LinkedHashMap<>();
        for (String type : List.of("TRAP", "DA", "CRIMINAL_MISCONDUCT", "SURPRISE_CHECK", "DISCREET_ENQUIRY", "REGULAR_ENQUIRY")) for (String[] field : FIELDS.get(type)) all.putIfAbsent(field[0], field[2]);
        return all;
    }

    private static String[] f(String... parts) {
        return parts;
    }

    private Optional<Map<String, Object>> details(String type, Map<String, Object> id) {
        List<Map<String, Object>> rows = TABLES.containsKey(type) ? jdbc.queryForList("select * from casework." + TABLES.get(type) + " where case_id = :id", id) : List.of();
        // Without a row the fields are still listed, as missing.
        return Optional.of(rows.isEmpty() ? Map.of() : rows.getFirst());
    }

    private List<String> names(Map<String, Object> id, String role) {
        return new ArrayList<>(jdbc.queryForList("select distinct coalesce(person_name, organization_name) from casework.case_parties where case_id = :id and role_in_case = '" + role + "' and coalesce(person_name, organization_name) is not null", id, String.class));
    }

    private static void addLines(List<String> names, Object text) {
        if (text != null) for (String line : text.toString().split("[\\n;,]+")) if (!line.isBlank() && !names.contains(line.strip())) names.add(line.strip());
    }

    private static void add(List<Fact> facts, String code, String label, Object value) {
        String text = switch (value) {
            case null -> null;
            case java.sql.Date date -> DAY.format(date.toLocalDate());
            case Timestamp time -> (code.endsWith("On") ? DAY : TIME).format(time.toInstant().atZone(FieldReader.INDIA));
            default -> value.toString().isBlank() ? null : Mentions.rupees(value.toString().strip());
        };
        facts.add(new Fact(code, label, text));
    }

    static String money(BigDecimal amount) {
        BigDecimal paise = amount.remainder(BigDecimal.ONE);
        return "₹" + Mentions.indian(amount.toBigInteger().toString()) + (paise.signum() == 0 ? "" : new DecimalFormat(".00", DecimalFormatSymbols.getInstance(Locale.ENGLISH)).format(paise));
    }

    static String day(LocalDate date) {
        return DAY.format(date);
    }
}
