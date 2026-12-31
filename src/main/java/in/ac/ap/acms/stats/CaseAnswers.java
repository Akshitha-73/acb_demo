package in.ac.ap.acms.stats;

import in.ac.ap.acms.search.RecordAnswers;
import in.ac.ap.acms.stats.CaseField.Kind;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static in.ac.ap.acms.stats.QuestionReader.p;

/**
 * Reads a question about the recorded details of one case, such as "Who is the supervisor of DEMO-014?".
 * Every word must be used. "What did the witness say about the amount?" has words that no detail explains, so it goes to the document search.
 */
@Service
class CaseAnswers implements RecordAnswers {
    private static final Pattern CASE_NUMBER = p("\\b(?:ACB/\\d{4}/\\d+|ACB-\\d{4}-[0-9A-F]{8}|DEMO-\\d+)(?![\\dA-F])");
    private static final String END = "[\\p{L}\\p{M}\\u200C\\u200D]*";

    private static final Pattern SUMMARY = p("\\bsummar(?:y|ies|i[sz]e[sd]?|i[sz]ing)\\b|\\bexplain\\b|\\bdescribe\\b|\\bdescription\\b|\\boverview\\b|\\babout\\b|\\bwhat happened\\b|సారాంశ" + END + "|సంక్షిప్త" + END + "|సంగ్రహ" + END + "|వివరించ" + END + "|వివరణ" + END + "|గురించి");
    private static final Pattern THIS_CASE = p("\\b(?:this|the|that) (?:case|matter|file|enquiry)\\b|\\bthis\\b|ఈ కేసు");
    private static final Pattern PLAIN = p("\\b(?:a|an|the|this|that|these|of|in|on|at|for|from|to|and|or|with|by|as|is|are|was|were|be|been|has|have|had|having|do|does|did|it|its|there|here|case|cases|file|no|number|show|tell|give|get|make|write|create|prepare|find|list|see|know|me|us|my|our|we|i|you|your|please|kindly|can|could|would|want|need|what|which|whats|s|all|any|each|every|full|whole|complete|short|brief|quick|details?|recorded|names?|value|exact|current|currently|present|now|so|far|yet|spend|spent|apply|applied|applies|under|involved|trap(?= case)|say how|on record|record)\\b");
    private static final Pattern PLAIN_TELUGU = Pattern.compile("(?:కేస|ఈ$|ఆ$|యొక్క|ఇవ్వ|ఇవ్వండి|చెప్ప|చూప|తెలప|తెలియ|నాకు|దయచేసి|మొత్తం|పూర్తి|ఏమి|ఏమిట|ఏది|ఏవి|ఏ$|లో$|లోని|కి$|ని$|లు$|ఉన్న|ఉంది|ఉన్నా|మరియు|వివరా|పేర|రాయ|రాస|చేయ|చేస|నమోద|కలిగి|గల).*");
    /** The question words, and the kinds of detail that can answer them. "Where" is not answered by an amount. */
    private static final Pattern WHO = p("\\b(?:who|whom|whose|holds?|holding|held by|responsible)\\b|ఎవరు|ఎవరి" + END), WHEN = p("\\b(?:when|what (?:date|day|time)|on which (?:date|day)|time|dates?)\\b|ఎప్పుడు|తేదీ" + END), WHERE = p("\\b(?:where|places?)\\b|ఎక్కడ|స్థల" + END),
            MUCH = p("\\bhow much\\b|\\bamounts?\\b|\\bmoney\\b|\\btotal\\b|₹|ఎంత|మొత్తం|సొమ్ము"), MANY = p("\\bhow (?:many|long)\\b|\\bdays?\\b|\\bcount\\b|ఎన్ని|రోజు" + END + "|ఎంత కాలం");
    private static final Set<String> PEOPLE = Set.of("officer", "supervisor", "complainant", "witnesses", "accused", "team", "enquiryOfficer", "evidence", "evidenceHolder", "escalations", "reassignments", "accusedName"),
            PLACES = Set.of("incidentPlace", "trapPlace", "office", "evidencePlace", "district", "unit"), COUNTS = Set.of("stageHistory", "stageDays", "overdueDays", "ageDays", "quietDays", "evidenceCount", "documentCount", "taskCount", "accusedCount"),
            DATED = Set.of("stageHistory", "overdueDays", "escalations", "reassignments", "documents", "tasks", "evidence", "progressNotes");

    /** Words in questions about one case, besides the names in CaseField. The first one that fits is used, so the long ones come first. */
    private static final Map<Pattern, List<String>> ASKED = new LinkedHashMap<>();
    /** Details with more than one value for each row. A row of the query is a list of kind and value. */
    private static final Map<String, String> ROWS = new HashMap<>();

    static {
        String who = "(select u.display_name from iam.users u where u.user_id = %s)", day = "(%s at time zone 'Asia/Kolkata')::date", day2 = "cast(:today as date)";
        ROWS.put("caseNo", list("c.case_no", "from casework.cases c where c.case_id = :id", "text"));
        ROWS.put("caseType", list("t.name", "from casework.cases c join ref.case_types t using (case_type_id) where c.case_id = :id", "name"));
        ROWS.put("unit", list("u.unit_name", "from casework.cases c join org.units u on u.unit_id = c.primary_unit_id where c.case_id = :id", "name"));
        ROWS.put("district", list("(select l.label from ref.lookup_values l where l.lookup_type = 'district' and l.locale = 'en' and l.code = z.district)", "from facts z where z.case_id = :id", "name"));
        ROWS.put("department", list("(select d.name from org.departments d where d.department_id = z.department_id)", "from facts z where z.case_id = :id", "name"));
        ROWS.put("officer", list(who.formatted("z.officer_id"), "from facts z where z.case_id = :id", "name"));
        // The highest rank, as in the assignment screens. The administrator is no rank.
        String rank = "(select r.name from iam.user_roles ur join iam.roles r using (role_id) where ur.user_id = %s and ur.valid_from <= now() and (ur.valid_to is null or ur.valid_to > now()) and r.code <> 'ADMINISTRATOR' order by array_position(array['DG','ADG','IG','DIG','SP','ADDITIONAL_SP','DSP','INSPECTOR','SUB_INSPECTOR'], r.code::text) limit 1)";
        ROWS.put("officerRank", list(rank.formatted("z.officer_id"), "from facts z where z.case_id = :id", "name"));
        ROWS.put("supervisorRank", list(rank.formatted("s.supervisor_id"), "from facts z join iam.user_supervisors s on s.user_id = z.officer_id where z.case_id = :id and (s.valid_to is null or s.valid_to > now())", "name"));
        ROWS.put("stage", list("z.stage", "from facts z where z.case_id = :id", "stage"));
        ROWS.put("stageHistory", "select jsonb_build_array(" + part("stage", "l.code") + "," + part("date", day.formatted("g.started_at")) + "," + part("date", day.formatted("g.completed_at")) + "," + part("days", "greatest(0, coalesce(" + day.formatted("g.completed_at") + ", " + day2 + ") - " + day.formatted("g.started_at") + ")")
                + ") from workflow.case_stages g join ref.lifecycle_stages l using (stage_id) where g.case_id = :id and g.started_at is not null order by g.started_at, l.sequence_no");
        ROWS.put("overdueDays", "select case when not z.pending then jsonb_build_array(" + part("state", "'closed'") + ") when z.overdue then jsonb_build_array(" + part("days", day2 + " - z.due") + ") when z.due is not null then jsonb_build_array(" + part("state", "'not_overdue'") + "," + part("due", "z.due") + ") end from facts z where z.case_id = :id");
        ROWS.put("due", list("z.due", "from facts z where z.case_id = :id and z.pending", "date"));
        for (String code : List.of("closedOn", "outcome")) ROWS.put(code, "select case when z.pending then jsonb_build_array(" + part("state", "'still_open'") + ") else (select jsonb_build_array(" + part(code.equals("outcome") ? "outcome" : "date", "q.v") + ") from (" + CaseField.of(code).orElseThrow().query("cast(:id as uuid)") + ") q where q.v is not null) end from facts z where z.case_id = :id");
        for (String code : List.of("stageDays", "ageDays", "quietDays")) ROWS.put(code, "select case when not z.pending then jsonb_build_array(" + part("state", "'closed'") + ") else (select jsonb_build_array(" + part("days", "q.v") + ") from (" + CaseField.of(code).orElseThrow().query("cast(:id as uuid)") + ") q where q.v is not null) end from facts z where z.case_id = :id");
        ROWS.put("trapAt", list("to_char(x.trap_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI')", "from casework.trap_details x where x.case_id = :id", "time"));
        ROWS.put("checkedAt", list("to_char(x.checked_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI')", "from casework.surprise_check_details x where x.case_id = :id", "time"));
        for (String[] role : new String[][]{{"complainant", "complainant", "complainant"}, {"witnesses", "witnesses", "witness"}})
            ROWS.put(role[0], "select jsonb_build_array(" + part("text", "n") + ") from (select x." + role[1] + " n from casework.trap_details x where x.case_id = :id and x." + role[1] + " ~ '\\S' union all select coalesce(p.person_name, p.organization_name) from casework.case_parties p where p.case_id = :id and p.role_in_case = '" + role[2]
                    + "' and not exists (select 1 from casework.trap_details x where x.case_id = :id and position(lower(coalesce(p.person_name, p.organization_name)) in lower(x." + role[1] + ")) > 0)) names where n is not null");
        ROWS.put("accused", "select jsonb_build_array(" + part("text", "coalesce(p.person_name, p.organization_name)") + "," + part("text", "p.designation") + "," + part("name", "(select d.name from org.departments d where d.department_id = p.department_id)") + ") from casework.case_parties p where p.case_id = :id and p.role_in_case in ('accused', 'subject') order by p.created_at, p.person_name");
        ROWS.put("evidence", "select jsonb_build_array(" + part("text", "e.evidence_no") + "," + part("name", "coalesce((select l.label from ref.lookup_values l where l.lookup_type = 'evidence_type' and l.locale = 'en' and l.code = e.evidence_type), e.evidence_type)") + "," + part("text", "e.description") + "," + part("collected", day.formatted("e.collected_at")) + "," + part("holder", who.formatted("e.current_custodian_id")) + "," + part("evidenceStatus", "e.custody_status")
                + ") from docs.evidence_items e where e.case_id = :id and e.set_aside_at is null and e.custody_status <> 'withdrawn' order by e.evidence_no nulls last, e.created_at");
        ROWS.put("documents", "select jsonb_build_array(" + part("text", "d.title") + "," + part("documentType", "d.document_type") + ") from docs.documents d where d.case_id = :id and d.status = 'active' order by d.created_at, d.title");
        ROWS.put("tasks", "select jsonb_build_array(" + part("text", "k.title") + "," + part("taskStatus", "k.status") + "," + part("due", day.formatted("k.due_at")) + ") from workflow.tasks k where k.case_id = :id and k.set_aside_at is null order by k.created_at, k.title");
        ROWS.put("escalations", "select jsonb_build_array(" + part("date", day.formatted("e.triggered_at")) + "," + part("name", who.formatted("e.escalated_to")) + "," + part("state", "e.status") + ") from workflow.escalations e where e.case_id = :id order by e.triggered_at");
        ROWS.put("reassignments", "select jsonb_build_array(" + part("date", day.formatted("a.effective_to")) + "," + part("name", who.formatted("a.user_id")) + ") from casework.case_assignments a where a.case_id = :id and a.status = 'reassigned' order by a.effective_to");
        // Only the linked cases that this user can open.
        ROWS.put("linkedCases", "select jsonb_build_array(" + part("text", "c.case_no") + ") from casework.case_links l join casework.cases c on c.case_id in (l.from_case_id, l.to_case_id) and c.case_id <> :id join visible_cases v on v.case_id = c.case_id where :id in (l.from_case_id, l.to_case_id) order by c.case_no");
        ROWS.put("progressNotes", "select jsonb_build_array(" + part("date", "n.noted_on") + "," + part("text", "n.note_text") + ") from workflow.progress_notes n where n.case_id = :id and n.set_aside_at is null order by n.noted_on, n.written_at");
        ROWS.put("statement", "select jsonb_build_array(" + part("text", "s") + ") from (select d.title s from docs.documents d where d.case_id = :id and d.status = 'active' and d.document_type = 'statement' union all select concat_ws(' ', e.evidence_no, e.description) from docs.evidence_items e where e.case_id = :id and e.set_aside_at is null and e.custody_status <> 'withdrawn' and e.evidence_type in ('statement', 'OPT_04')) x order by s");

        ask("status(?:es)?(?= of (?:the |its )?(?:tasks?|evidence|documents?))");
        ask("ఫిర్యాదుదారు" + END, "complainant");
        ask("(?:(?:how )?long|(?:how many )?days)\\b[^?]{0,25}\\b(?:in|at) (?:this|the|its) (?:current |present )?stage", "stageDays");
        ask("(?:how many )?days?(?: (?:has|have) (?:it )?(?:been|passed))? since (?:the )?registration", "ageDays");
        ask("(?:days?|time|long)\\b.{0,30}\\b(?:in |at )?(?:each|every) stages?|stage history|(?:ప్రతి|ఒక్కో) దశలో(?: ఎన్ని రోజులు)?", "stageHistory");
        ask("summary of (?:the )?facts?|facts? of (?:the |this )?case", "summary");
        ask("(?:check )?period(?: of (?:the )?check)?|తనిఖీ కాలం", "periodStart", "periodEnd");
        ask("opening and closing assets", "openingAssets", "closingAssets");
        ask("percent(?:age)?", "excessPercentage");
        ask("escalat\\w*|(?:sent|referred) to (?:the |a |his |her |their )?supervis\\w+|పర్యవేక్షణ అధికారికి పంప" + END, "escalations");
        ask("(?:re-?assign\\w*|chang\\w+)(?: (?:from|to|of) (?:the |an?)?\\s*(?:other|another|new)?\\s*(?:investigating )?officers?)?|అధికారి మార" + END, "reassignments");
        ask("(?<!accused )(?<!enquiry )(?:investigating )?officer(?:['’]s)? (?:designation|rank)|(?:designation|rank) of (?:the )?(?:investigating )?officer|దర్యాప్తు అధికారి హోదా", "officerRank");
        ask("supervisor(?:['’]s)? (?:designation|rank)|(?:designation|rank) of (?:the )?supervisor|పర్యవేక్షణ అధికారి హోదా", "supervisorRank");
        ask("supervis(?:or|ors|ing officer|ed)|పర్యవేక్షణ అధికారి" + END + "|పర్యవేక్షక" + END, "supervisor");
        ask("(?:accused|suspects?)(?: officers?| persons?)?(?:['’]s)? designations?|designations? of (?:the )?accused(?: officers?)?", "designation");
        ask("(?:accused|suspects?)(?: officers?| persons?)?(?:['’]s)? departments?|departments? of (?:the )?accused(?: officers?)?|నిందిత" + END + " (?:అధికారి )?శాఖ", "accusedDepartment");
        ask("(?:how many|number of) accused(?: officers?| persons?)?", "accusedCount");
        ask("(?:accused|suspects?)(?: officers?| persons?)?(?=.*\\b(?:designation|department)\\b).*\\b(?:designation|department)\\b|accused(?: officers?| persons?)?|suspects?|నిందిత" + END + "(?: అధికారి" + END + ")?", "accused");
        ask("how many (?:evidence|items of evidence|pieces of evidence)(?: items?)?", "evidenceCount");
        ask("how many documents?|ఎన్ని పత్రా" + END, "documentCount");
        ask("how many tasks?", "taskCount");
        ask("(?:witness )?statements?|(?:సాక్షు?ల? ?)?వాంగ్మూల" + END, "statement");
        ask("evidence(?: items?)?(?: and (?:its|their) holders?)?|items of evidence|exhibits?|సాక్ష్య" + END, "evidence");
        ask("documents?(?: types?)?|papers|పత్రా" + END + "|పత్రం", "documents");
        ask("tasks?|to-?do|పను" + END, "tasks");
        ask("chemical (?:tests?|reports?)(?: results?)?|results? of (?:the )?chemical tests?", "chemicalTestResult");
        for (String[] event : new String[][]{{"traps?(?: was| were)?(?: laid| conducted| done| take place| took place| happen(?:ed)?)?|ట్రాప్", "trapAt", "trapPlace"}, {"incidents?(?: happened| happen| take place| took place| occurred)?|సంఘటన", "incidentDate", "incidentPlace"}}) {
            ask("(?:when|dates?|what time|time)\\b[^?]{0,12}\\b(?:and|&) (?:where|places?)\\b[^?]{0,20}\\b(?:" + event[0] + ")(?: (?:laid|happened|happen))?|(?:" + event[0] + ") dates? and places?", event[1], event[2]);
            ask("(?:when|dates?|what time|time)\\b[^?]{0,15}\\b(?:" + event[0] + ")(?! places?| case)(?: dates?)?|(?:" + event[0] + ") (?:dates?|time|ఎప్పుడు|తేదీ)", event[1]);
            ask("(?:where|places?)\\b[^?]{0,15}\\b(?:" + event[0] + ")(?! dates?| case)(?: places?)?|(?:" + event[0] + ") (?:places?|location|ఎక్కడ|స్థలం)", event[2]);
        }
        ask("offices?(?: that)?(?: was| were)? (?:checked|inspected)\\b[^?]{0,30}\\bwhen\\b", "office", "checkedAt");
        ask("offices?(?: that)?(?: was| were)? (?:checked|inspected)|checked offices?|offices? checked", "office");
        ask("(?:surprise )?check(?:ed)? (?:dates?|time)|when\\b[^?]{0,15}\\bcheck(?:ed)?|dates? of (?:the )?(?:surprise )?check", "checkedAt");
        ask("(?:when\\b[^?]{0,10}\\b)?(?:closed|closing(?! assets)|closure)(?: on| dates?)?|మూసివే" + END, "closedOn");
        ask("(?:when\\b[^?]{0,10}\\b)?(?:registered|registration)(?: on| dates?)?|నమోదైన తేదీ|ఎప్పుడు నమోద" + END, "registeredOn");
        ask("(?:court|judge?ment) results?|convict\\w*|acquit\\w*|what did the court (?:decide|say)|(?:కోర్టు|తీర్పు) ఫలిత" + END + "|శిక్ష పడి" + END, "courtResult");
        ask("outcomes?|how did it end|ఫలిత" + END, "outcome");
        ask("(?:days? )?over-?due(?: by)?(?: days?)?|\\blate\\b|గడువు దాట" + END, "overdueDays");
        ask("(?:days?|long) (?:in|at) (?:this|the|its) (?:current |present )?stage|ఈ దశలో ఎన్ని రోజు" + END, "stageDays");
        ask("stages?|దశ" + END, "stage");
        ask("(?:enquiry|order) due dates?", "dueDate");
        ask("stage due dates?", "stageDue");
        ask("due(?: dates?| on)?|deadlines?|గడువు" + END, "due");
        ask("order (?:references?|numbers?) and (?:order )?dates?(?: of (?:the )?order)?", "orderReference", "orderDate");
        ask("enquiry officers?", "enquiryOfficer");
        ask("(?:investigating|investigation) officers?|\\bio\\b|(?:handling|handled|investigating|in charge|assigned)(?: by| to| of)?|officers?|దర్యాప్తు అధికారి" + END + "|అధికారి" + END, "officer");
        ask("case types?|types? of (?:the |this )?case|(?:what )?kind of case|కేసు రకం", "caseType");
        ask("case numbers?|కేసు సంఖ్య", "caseNo");
        ask("ranges?|units?|రేంజ్" + END + "|యూనిట్" + END, "unit");
        ask("(?:legal )?sections?|\\bacts?\\b|law|సెక్షన్" + END, "sections");
        ask("linked(?: cases?)?|related cases?", "linkedCases");
    }

    private static void ask(String words, String... codes) {
        ASKED.put(p("(?<![\\p{L}\\p{M}])(?:" + words + ")(?![a-z])"), List.of(codes));
    }

    private static String part(String kind, String value) {
        return "jsonb_build_array('" + kind + "', " + value + ")";
    }

    private static String list(String value, String from, String kind) {
        return "select jsonb_build_array(" + part(kind, value) + ") " + from;
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final StatsService stats;
    private final ObjectMapper json;

    CaseAnswers(NamedParameterJdbcTemplate jdbc, StatsService stats, ObjectMapper json) {
        this.jdbc = jdbc;
        this.stats = stats;
        this.json = json;
    }

    @Override
    public Optional<Answer> of(UUID userId, String asked, UUID chosen) {
        StringBuilder digits = new StringBuilder();
        asked.chars().forEach(c -> digits.append(c >= 0x0C66 && c <= 0x0C6F ? (char) ('0' + c - 0x0C66) : (char) c));
        Set<String> numbers = CASE_NUMBER.matcher(digits).results().map(m -> m.group().toUpperCase(Locale.ROOT)).collect(Collectors.toSet());
        if (numbers.size() > 1) return Optional.empty();
        String typed = CASE_NUMBER.matcher(digits).replaceAll(" ").replaceAll("\\s+", " ").strip(), question = QuestionReader.corrected(typed, Set.of());
        boolean summary = isSummary(question);
        List<String> codes = summary ? List.of() : fields(question);
        if (!summary && codes.isEmpty()) return Optional.empty();
        String corrected = question.equals(typed) ? null : question;
        if (numbers.isEmpty() && chosen == null) return summary || THIS_CASE.matcher(question).find() ? Optional.of(new Answer("which_case", null, null, List.of(), corrected)) : Optional.empty();
        // A number in the question comes before the case that is chosen on the page. A case that this user cannot open is the same as no case.
        List<Map<String, Object>> found = jdbc.queryForList(StatsService.FACTS + "select case_id, case_no, case_type from facts where " + (numbers.isEmpty() ? "case_id = :id" : "upper(case_no) = :no"),
                values(userId, chosen).addValue("no", numbers.stream().findFirst().orElse("")));
        if (found.size() != 1) return Optional.empty();
        UUID id = (UUID) found.getFirst().get("case_id");
        String no = (String) found.getFirst().get("case_no"), type = (String) found.getFirst().get("case_type");
        if (summary) return Optional.of(new Answer("summary", id, no, List.of(), corrected));
        // "The amount" is every kind of amount that the form of this case has, each on its own line.
        List<String> shown = codes.contains("amounts") ? CaseField.AMOUNTS.stream().filter(a -> CaseField.of(a).orElseThrow().types().contains(type)).toList() : codes;
        if (shown.isEmpty()) return Optional.empty();
        return Optional.of(new Answer("record", id, no, shown.stream().map(code -> line(userId, id, type, code)).toList(), corrected));
    }

    private org.springframework.jdbc.core.namedparam.MapSqlParameterSource values(UUID userId, UUID id) {
        return new org.springframework.jdbc.core.namedparam.MapSqlParameterSource("userId", userId).addValue("today", stats.today()).addValue("id", id, java.sql.Types.OTHER);
    }

    private Line line(UUID userId, UUID id, String type, String code) {
        CaseField field = CaseField.of(code).orElse(null);
        if (field != null && !field.types().isEmpty() && !field.types().contains(type)) return new Line(code, "other_type", List.of());
        String sql = ROWS.get(code) != null ? ROWS.get(code) : list("q.v", "from (" + Objects.requireNonNull(field).query("cast(:id as uuid)") + ") q", field.kind() == Kind.DATE ? "date" : code);
        List<List<Part>> rows = jdbc.query(StatsService.FACTS + sql, values(userId, id), (r, i) -> r.getString(1)).stream().filter(Objects::nonNull).map(this::parts).filter(x -> !x.isEmpty()).toList();
        // The database keeps the choices of a list without an order, and an item twice is shown once.
        return new Line(code, rows.isEmpty() ? "missing" : "recorded", field != null && field.kind() == Kind.CHOICE ? rows.stream().distinct().sorted(Comparator.comparing(x -> x.getFirst().value())).toList() : rows);
    }

    private List<Part> parts(String row) {
        List<Part> parts = new ArrayList<>();
        for (List<?> x : json.readValue(row, List[].class)) if (x.get(1) != null && !x.get(1).toString().isBlank()) parts.add(new Part((String) x.get(0), x.get(1) instanceof Number n ? new java.math.BigDecimal(n.toString()).toPlainString() : x.get(1).toString().strip()));
        return parts;
    }

    // ---------- Reading ----------

    private static boolean isSummary(String question) {
        if (p("\\bsummary of (?:the )?facts?\\b").matcher(question).find()) return false;
        QuestionReader.Rest rest = new QuestionReader.Rest(question);
        // "What is this case?" and "Show DEMO-014" ask for nothing in particular.
        return (rest.drop(SUMMARY) || p("\\b(?:what|show|tell|open|find)\\b|ఏమిటి|చూప").matcher(question).find()) && left(rest).isEmpty();
    }

    /** The details that the question asks for, in its order. Empty if any word is not understood. */
    private static List<String> fields(String question) {
        // Of these people ACMS stores no such detail. The rank of the officer and the supervisor is their role.
        if (p("\\b(?:(?:complainant|witness|enquiry officer)(?:['’]s) (?:designation|department|rank)|(?:officer|supervisor)(?:['’]s) department)").matcher(question).find() && !p("\\baccused\\b").matcher(question).find()) return List.of();
        QuestionReader.Rest rest = new QuestionReader.Rest(question);
        TreeMap<Integer, List<String>> at = new TreeMap<>();
        ASKED.forEach((words, codes) -> take(rest, words, codes, at));
        for (CaseField f : CaseField.all()) take(rest, f.words(), List.of(f.code()), at);
        if (at.isEmpty() && rest.drop(p("\\b(?:how much|amounts?|money)\\b(?: (?:is |was |were )?(?:received|involved|taken|paid))?|డబ్బు|సొమ్ము|మొత్తం"))) at.put(0, List.of("amounts"));
        List<String> codes = at.values().stream().flatMap(List::stream).distinct().toList();
        if (codes.stream().anyMatch(PEOPLE::contains)) rest.drop(WHO);
        if (codes.stream().anyMatch(c -> DATED.contains(c) || CaseField.of(c).filter(f -> f.kind() == Kind.DATE).isPresent() || c.equals("due"))) rest.drop(WHEN);
        if (codes.stream().anyMatch(PLACES::contains)) rest.drop(WHERE);
        if (codes.stream().anyMatch(c -> c.equals("amounts") || CaseField.of(c).filter(f -> f.kind() == Kind.MONEY || f.kind() == Kind.PERCENT).isPresent())) rest.drop(MUCH);
        if (codes.stream().anyMatch(COUNTS::contains)) rest.drop(MANY);
        if (codes.contains("irregularities") || codes.contains("evidence") || codes.contains("unaccountedCash")) rest.drop(p("\\b(?:found|collected)\\b"));
        rest.drop(p("\\bexplain\\b|\\bdescribe\\b"));
        return left(rest).isEmpty() ? codes : List.of();
    }

    private static void take(QuestionReader.Rest rest, Pattern words, List<String> codes, TreeMap<Integer, List<String>> at) {
        Matcher m = words.matcher(rest.text);
        if (!m.find()) return;
        at.merge(m.start(), codes, (a, b) -> Stream.concat(a.stream(), b.stream()).toList());
        rest.drop(words);
    }

    private static String left(QuestionReader.Rest rest) {
        Matcher m = Pattern.compile("[\\p{L}\\p{M}\\p{Nd}\\u200C\\u200D%₹]+").matcher(PLAIN.matcher(rest.text.replace("’", "'").replaceAll("(?i)\\bnot?\\b(?= )", "¬")).replaceAll(" "));
        List<String> left = new ArrayList<>();
        while (m.find()) if (!PLAIN_TELUGU.matcher(m.group()).matches()) left.add(m.group());
        if (rest.text.matches("(?is).*\\b(?:not|never|without|except)\\b.*")) left.add("not");
        return String.join(", ", left);
    }
}
