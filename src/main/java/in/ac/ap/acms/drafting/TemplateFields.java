package in.ac.ap.acms.drafting;

import in.ac.ap.acms.drafting.CaseRecord.Details;
import in.ac.ap.acms.drafting.CaseRecord.Item;
import in.ac.ap.acms.drafting.CaseRecord.Person;

import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** The fields of a Word template, such as {{case_number}}. The database fills them. A field that begins with ai_ marks a paragraph that the AI can write later. */
final class TemplateFields {
    static final Pattern FIELD = Pattern.compile("\\{\\{\\s*([A-Za-z][A-Za-z0-9_ ]{0,59}?)\\s*}}"), ANY = Pattern.compile("\\{\\{[^{}]{0,80}}}");
    /** Known only at approval, so they stay in the text until then. */
    static final String SIGNATORY = "signatory", NUMBER = "document_number";
    private static final Set<String> LATE = Set.of(SIGNATORY, NUMBER);
    /** A press note must not reveal these. */
    private static final Set<String> NOT_IN_PRESS = Set.of("complainant_names", "witness_names", "evidence_list");
    /** A notice tells the witness nothing about the case. */
    private static final Set<String> IN_NOTICE = Set.of("case_number", "unit", "district", "officer_name", "registered_on", "today", "document_title", SIGNATORY, NUMBER);
    /** Every template may ask for a short summary. The other AI paragraphs are those of the kind of document. */
    static final DraftText.Section SUMMARY = new DraftText.Section("summary", "Summary", "the case in short: what is alleged, who is concerned, the main events in order of date, and what was done", "a summary of the case", 4);

    /** code: as in the template. label: the end of the label code of this detail on the page. */
    record Field(String code, String label) {
    }

    private TemplateFields() {
    }

    private static final Map<String, String> CASE = new LinkedHashMap<>();

    static {
        CASE.put("case_number", "caseNo");
        CASE.put("case_type", "type");
        CASE.put("unit", "unit");
        CASE.put("district", "district");
        CASE.put("officer_name", "officer");
        CASE.put("registered_on", "registeredOn");
        CASE.put("stage", "stage");
        CASE.put("accused_names", "accused");
        CASE.put("accused_details", "accusedDetails");
        CASE.put("complainant_names", "complainant");
        CASE.put("witness_names", "witnesses");
        CASE.put("legal_sections", "legalSections");
        CASE.put("evidence_list", "evidenceItems");
        CASE.put("incident_date", "incidentDate");
        CASE.put("incident_place", "incidentPlace");
        CASE.put("case_summary", "summary");
        CaseRecord.ownFields().keySet().forEach(code -> CASE.putIfAbsent(snake(code), code));
        CASE.put("today", "today");
        CASE.put("document_title", "documentTitle");
        CASE.put(NUMBER, "documentNumber");
        CASE.put(SIGNATORY, "signatory");
    }

    private static String snake(String code) {
        return code.replaceAll("(\\p{Lu})", "_$1").toLowerCase(Locale.ROOT);
    }

    static List<DraftText.Section> sections(DraftType type) {
        if (type == DraftType.WITNESS_NOTICE) return List.of();
        List<DraftText.Section> all = new ArrayList<>(DraftText.sections(type));
        all.add(SUMMARY);
        return all;
    }

    /** The full list for one kind of document. */
    static List<Field> of(DraftType type) {
        List<Field> fields = CASE.entrySet().stream().filter(e -> allowed(type, e.getKey())).map(e -> new Field(e.getKey(), e.getValue())).collect(Collectors.toCollection(ArrayList::new));
        sections(type).forEach(s -> fields.add(new Field("ai_" + s.key(), "ai")));
        return fields;
    }

    private static boolean allowed(DraftType type, String code) {
        return switch (type) {
            case PRESS_NOTE -> !NOT_IN_PRESS.contains(code);
            case WITNESS_NOTICE -> IN_NOTICE.contains(code);
            default -> true;
        };
    }

    /** Null if the field can be used. */
    static String problem(DraftType type, String code) {
        if (of(type).stream().anyMatch(f -> f.code().equals(code))) return null;
        return CASE.containsKey(code) || code.startsWith("ai_") && Arrays.stream(DraftType.values()).flatMap(t -> sections(t).stream()).anyMatch(s -> code.equals("ai_" + s.key())) ? "field_not_here" : "field_unknown";
    }

    static String code(String written) {
        return written.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", "_");
    }

    static boolean isLate(String code) {
        return LATE.contains(code);
    }

    static Optional<DraftText.Section> section(DraftType type, String code) {
        return sections(type).stream().filter(s -> code.equals("ai_" + s.key())).findFirst();
    }

    /** The lines of a field. A detail that is not recorded says "[To be completed: ...]". */
    static List<String> value(String code, String title, Details c, List<Item> evidence, LocalDate today) {
        List<String> lines = switch (code) {
            case "accused_names" -> c.accused().stream().map(Person::name).toList();
            case "accused_details" -> c.accused().stream().map(Person::line).toList();
            case "complainant_names" -> c.complainants();
            case "witness_names" -> c.witnesses();
            case "legal_sections" -> c.sections();
            case "evidence_list" -> evidence.isEmpty() ? List.of("No evidence item was chosen for this document.") : evidence.stream().map(e -> String.join(", ", java.util.stream.Stream.of(e.number(), e.type(), e.description()).filter(Objects::nonNull).toList())).toList();
            case "today" -> List.of(CaseRecord.day(today));
            case "document_title" -> List.of(title);
            default -> c.value(CASE.get(code)).stream().toList();
        };
        if (lines.isEmpty()) lines = List.of(Blocks.toBeCompleted(missing(code)));
        // Text of a case is only text: it can never bring a field of its own.
        return lines.stream().map(l -> l.replace("{{", "{ {").replace("}}", "} }")).toList();
    }

    private static String missing(String code) {
        return switch (code) {
            case "accused_names" -> "name of the accused";
            case "accused_details" -> "name and designation of the accused";
            case "complainant_names" -> "name of the complainant";
            case "witness_names" -> "list of witnesses";
            default -> Optional.ofNullable(CaseRecord.ownFields().get(CASE.get(code))).orElse(code.replace('_', ' ')).toLowerCase(Locale.ROOT);
        };
    }

    // ---------- Suggestions for a file without fields ----------

    private static final Map<Pattern, String> LABELS = new LinkedHashMap<>();

    private static void label(String words, String field) {
        LABELS.put(Pattern.compile("(?iu)(?:" + words + ")"), field);
    }

    static {
        label("(?:our |your )?(?:case|crime|cr|file|reference|ref|fir)\\.?\\s*(?:no|number|ref|reference)?\\.?|కేసు (?:నంబర్|నంబరు|సంఖ్య)", "case_number");
        label("(?:type|nature|kind) of (?:the )?case|case type|కేసు రకం", "case_type");
        label("(?:acb )?(?:unit|range)(?: name)?|name of (?:the )?unit|యూనిట్|రేంజ్", "unit");
        label("district|జిల్లా", "district");
        label("(?:name of (?:the )?)?investigating officer|name of (?:the )?i\\.?o\\.?|i\\.?o\\.?|దర్యాప్తు అధికారి(?: పేరు)?", "officer_name");
        label("(?:date of registration|registered on|registration date)|నమోదు(?:ైన)? తేదీ", "registered_on");
        label("(?:names? (?:and designations? )?of (?:the )?)?(?:accused|suspects?)(?: officers?| persons?| names?)?(?: \\(?a[o0-9]*\\)?)?|నిందితు(?:డు|ల|ని)(?: పేర్లు| పేరు)?", "accused_details");
        label("(?:names? of (?:the )?)?complainants?(?: names?)?|ఫిర్యాదుదారు(?:డు|ల|ని)?(?: పేరు)?", "complainant_names");
        label("(?:names? of |list of )?(?:the )?witness(?:es)?|సాక్షుల (?:జాబితా|పేర్లు)", "witness_names");
        label("(?:under )?(?:sections?|legal sections?|sections? of law|provisions? of law)|(?:చట్ట )?సెక్షన్లు", "legal_sections");
        label("(?:list of )?(?:evidence|exhibits|material objects)|సాక్ష్యాధారాలు", "evidence_list");
        label("(?:date (?:and time )?of (?:the )?(?:incident|offence|occurrence)|incident date)|(?:సంఘటన|నేరం) (?:జరిగిన )?తేదీ", "incident_date");
        label("(?:place (?:of (?:the )?(?:incident|offence|occurrence))|scene of offence)|(?:సంఘటన|నేరం) (?:జరిగిన )?(?:స్థలం|ప్రదేశం)", "incident_place");
        label("(?:bribe )?amount (?:of bribe )?demanded|లంచం మొత్తం", "amount_demanded");
        label("amount recovered", "amount_recovered");
        label("(?:date|dated|date of (?:issue|report|this (?:letter|report|notice)))|తేదీ", "today");
        label("subject|sub|విషయం", "document_title");
        label("(?:brief )?(?:facts|summary|history)(?: of (?:the )?case)?|కేసు (?:వివరాలు|సారాంశం)", "ai_summary");
        label("(?:signature|name and (?:rank|designation)(?: of (?:the )?(?:officer|signatory))?|signed by)|సంతకం", SIGNATORY);
    }

    /** What a line such as "Name of the accused: ........" asks for, if this kind of document may have it. */
    static Optional<String> asked(DraftType type, String label) {
        String words = label.replaceAll("^[\\s\\d.()]+", "").replaceAll("[\\s:.–-]+$", "").strip();
        if (words.isEmpty() || words.length() > 60) return Optional.empty();
        return LABELS.entrySet().stream().filter(e -> e.getKey().matcher(words).matches()).map(Map.Entry::getValue).filter(f -> problem(type, f) == null).findFirst();
    }
}
