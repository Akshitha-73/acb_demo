package in.ac.ap.acms.drafting;

import in.ac.ap.acms.drafting.CaseRecord.Details;
import in.ac.ap.acms.drafting.CaseRecord.Item;

import java.time.LocalDate;
import java.util.*;

import static in.ac.ap.acms.drafting.Blocks.*;

/** The first text of each document type. The case record fills in the facts. The AI may write only the sections. What is missing says "[To be completed: ...]". */
final class DraftText {
    /** topic tells the AI what the paragraph is about, and finds the passages for it. */
    record Section(String key, String heading, String topic, String missing, int sentences) {
    }

    private static final Map<DraftType, List<Section>> SECTIONS = Map.of(
            DraftType.PRESS_NOTE, List.of(
                    new Section("facts", "Facts of the case", "what the accused public servant is alleged to have done, when and where, without naming or describing the complainant or any witness", "the facts of the case", 3),
                    new Section("action", "Action taken", "what the Bureau did: the trap, search or arrest, and what was recovered, without naming the complainant or any witness", "the action taken by the Bureau", 3)),
            DraftType.WITNESS_NOTICE, List.of(new Section("reason", "Reason for this notice", "what the enquiry is about, and which papers or facts the witness is asked about", "why the witness is needed", 3)),
            DraftType.ENQUIRY_REPORT, List.of(
                    new Section("allegation", "Allegation", "the complaint and the allegation: who is said to have done what, and when", "the allegation", 4),
                    new Section("steps", "Enquiry carried out", "what was done in the enquiry, in order of date: statements, checks, notices, searches and tests", "the steps of the enquiry", 5),
                    new Section("findings", "What the papers show", "what the statements, papers, tests and evidence show, and what is still missing", "what the papers show", 5)),
            DraftType.GOVERNMENT_LETTER, List.of(
                    new Section("background", "Background", "the case in short: the allegation, the public servant concerned and the main events", "the background of the case", 4),
                    new Section("material", "Material on record", "the statements, papers, test results and evidence on record", "the material on record", 4)),
            DraftType.CHARGESHEET_DRAFT, List.of(
                    new Section("facts", "Facts of the case", "the events in order of date: the demand, the complaint, the trap or search, and what was found", "the facts of the case", 5),
                    new Section("material", "Material collected", "the statements, papers, recovered items and laboratory results that were collected", "the material collected", 5)),
            DraftType.OTHER_DOCUMENT, List.of(new Section("main", "Text", "the subject that the officer asked for", "the text of the document", 5)));

    static final String WITNESS = "name and address of the witness", PLACE = "place";
    /** Blanks that no paper can answer. An officer decides, so the AI makes no suggestion. */
    static final List<String> DECISIONS = List.of("date and time", "papers to bring, or none", "legal provision", "recommendation of the officer", "what the Government is asked to do", "opinion of the investigating officer");

    private DraftText() {
    }

    static List<Section> sections(DraftType type) {
        return SECTIONS.get(type);
    }

    static Optional<Section> section(DraftType type, String key) {
        return sections(type).stream().filter(s -> s.key().equals(key)).findFirst();
    }

    /** Fixed words of the documents, so the final check does not take them for names. */
    static final Set<String> FIXED_WORDS = new HashSet<>(List.of(("press note notice to a witness enquiry report letter government draft chargesheet subject reference date place name address signature rank unit case number type registered on investigating "
            + "officer stage accused legal sections evidence documents number description collected department designation the principal secretary director general anti corruption bureau andhra pradesh acb facts of action taken reason for this "
            + "allegation carried out what papers show background material record text recommendation opinion request witnesses list details item sir madam yours faithfully to from in summary amount demanded recovered inspector deputy superintendent "
            + "police sub additional incident district january february march april may june july august september october november december monday tuesday wednesday thursday friday saturday sunday india telugu english rs inr prevention corruption act "
            + "section trap disproportionate assets criminal misconduct surprise check discreet regular registration investigation filing court judgement release complaint receipt initiation be completed completed witness complainant laboratory forensic "
            + "science it he she they on at by an and or if no not when after before during as with there these those his her their its").split(" ")));

    record Writer(String name, String rank, String unit) {
    }

    static List<Map<String, Object>> build(DraftType type, String title, Details c, List<Item> evidence, List<String> documents, Writer writer, LocalDate today) {
        List<Map<String, Object>> blocks = new ArrayList<>();
        String caseNo = c.caseNo();
        blocks.add(text("title", title));
        if (type != DraftType.OTHER_DOCUMENT) blocks.add(text("paragraph", "Date: " + CaseRecord.day(today)));
        switch (type) {
            case PRESS_NOTE -> {
                blocks.add(text("paragraph", "Case " + caseNo + " (" + value(c, "type", "the case type") + ") of " + value(c, "unit", "the unit") + ", registered on " + value(c, "registeredOn", "the date of registration") + "."));
                blocks.add(text("paragraph", "Accused: " + accusedLine(c)));
                blocks.add(text("paragraph", "Legal sections: " + (c.sections().isEmpty() ? toBeCompleted("legal sections") : String.join("; ", c.sections()))));
                sections(blocks, type);
                blocks.add(text("paragraph", "The case is under investigation. No court has decided about it."));
            }
            case WITNESS_NOTICE -> {
                blocks.add(text("paragraph", "To: " + toBeCompleted(WITNESS)));
                blocks.add(text("paragraph", "Subject: Case " + caseNo + " of " + value(c, "unit", "the unit") + ". Request to appear as a witness."));
                blocks.add(text("paragraph", "You are asked to appear before " + value(c, "officer", "the investigating officer") + " on " + toBeCompleted("date and time") + " at " + toBeCompleted(PLACE) + "."));
                sections(blocks, type);
                blocks.add(text("paragraph", "Please bring: " + toBeCompleted("papers to bring, or none")));
                blocks.add(text("paragraph", "Legal provision for this notice: " + toBeCompleted("legal provision")));
            }
            case ENQUIRY_REPORT -> {
                caseTable(blocks, c);
                people(blocks, c);
                sections(blocks, type);
                evidence(blocks, evidence);
                documents(blocks, documents);
                heading(blocks, "Recommendation");
                blocks.add(text("paragraph", toBeCompleted("recommendation of the officer")));
            }
            case GOVERNMENT_LETTER -> {
                blocks.add(text("paragraph", "To: " + toBeCompleted("office and address in the Government")));
                blocks.add(text("paragraph", "Subject: Case " + caseNo + " (" + value(c, "type", "the case type") + ") of " + value(c, "unit", "the unit")));
                blocks.add(text("paragraph", "Reference: " + toBeCompleted("earlier letter or order, or none")));
                people(blocks, c);
                sections(blocks, type);
                evidence(blocks, evidence);
                heading(blocks, "Request");
                blocks.add(text("paragraph", toBeCompleted("what the Government is asked to do")));
            }
            case CHARGESHEET_DRAFT -> {
                caseTable(blocks, c);
                people(blocks, c);
                heading(blocks, "Legal sections");
                blocks.add(c.sections().isEmpty() ? text("paragraph", toBeCompleted("legal sections")) : list(c.sections()));
                sections(blocks, type);
                heading(blocks, "Witnesses");
                blocks.add(c.witnesses().isEmpty() ? text("paragraph", toBeCompleted("list of witnesses")) : list(c.witnesses()));
                evidence(blocks, evidence);
                documents(blocks, documents);
                heading(blocks, "Opinion of the investigating officer");
                blocks.add(text("paragraph", toBeCompleted("opinion of the investigating officer")));
            }
            case OTHER_DOCUMENT -> {
                blocks.add(text("paragraph", "Case " + caseNo + " of " + value(c, "unit", "the unit") + ". Date: " + CaseRecord.day(today)));
                sections(blocks, type);
            }
        }
        blocks.add(text("paragraph", writer.name() + "\n" + String.join(", ", java.util.stream.Stream.of(writer.rank(), writer.unit()).filter(Objects::nonNull).toList())));
        return blocks;
    }

    private static String value(Details c, String code, String missing) {
        return c.value(code).orElse(toBeCompleted(missing));
    }

    private static void heading(List<Map<String, Object>> blocks, String heading) {
        blocks.add(text("heading", heading));
    }

    private static void sections(List<Map<String, Object>> blocks, DraftType type) {
        for (Section s : sections(type)) {
            heading(blocks, s.heading());
            blocks.add(Blocks.section(s.key(), toBeCompleted(s.missing())));
        }
    }

    private static String accusedLine(Details c) {
        return c.accused().isEmpty() ? toBeCompleted("name and designation of the accused") : String.join("; ", c.accused().stream().map(CaseRecord.Person::line).toList());
    }

    private static final Set<String> NOT_IN_TABLE = Set.of("complainant", "witnesses", "summary", "allegation", "allegations", "findings", "irregularities");

    private static void caseTable(List<Map<String, Object>> blocks, Details c) {
        List<List<String>> rows = new ArrayList<>(List.of(List.of("Case detail", "Recorded")));
        c.facts().stream().filter(f -> !NOT_IN_TABLE.contains(f.code())).forEach(f -> rows.add(List.of(f.label(), f.value() == null ? toBeCompleted(f.label().toLowerCase(Locale.ROOT)) : f.value())));
        blocks.add(table(rows));
    }

    private static void people(List<Map<String, Object>> blocks, Details c) {
        heading(blocks, "Accused");
        if (c.accused().isEmpty()) blocks.add(text("paragraph", toBeCompleted("name and designation of the accused")));
        else {
            List<List<String>> rows = new ArrayList<>(List.of(List.of("Name", "Designation", "Department")));
            c.accused().forEach(a -> rows.add(List.of(a.name(), Objects.requireNonNullElse(a.designation(), toBeCompleted("designation")), Objects.requireNonNullElse(a.department(), toBeCompleted("department")))));
            blocks.add(table(rows));
        }
    }

    private static void evidence(List<Map<String, Object>> blocks, List<Item> evidence) {
        heading(blocks, "Evidence");
        if (evidence.isEmpty()) blocks.add(text("paragraph", "No evidence item was chosen for this document."));
        else {
            List<List<String>> rows = new ArrayList<>(List.of(List.of("Number", "Type", "Description", "Collected on")));
            evidence.forEach(e -> rows.add(List.of(Objects.requireNonNullElse(e.number(), toBeCompleted("evidence number")), Objects.requireNonNullElse(e.type(), ""), Objects.requireNonNullElse(e.description(), ""), Objects.requireNonNullElse(e.collectedOn(), toBeCompleted("date")))));
            blocks.add(table(rows));
        }
    }

    private static void documents(List<Map<String, Object>> blocks, List<String> documents) {
        heading(blocks, "Documents read");
        blocks.add(documents.isEmpty() ? text("paragraph", "No document was chosen for this document.") : list(documents));
    }
}
