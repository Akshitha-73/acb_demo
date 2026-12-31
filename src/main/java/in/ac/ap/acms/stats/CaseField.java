package in.ac.ap.acms.stats;

import java.util.*;
import java.util.regex.Pattern;

/**
 * The shared list of the fields of a case that can be asked about: docs/ask-fields.md. Each has its words in English and Telugu, and the one query that reads it.
 * Neither a question nor the AI can put anything of its own into a query: they only name a field from this list.
 *
 * @param types the case types whose form has this field. Empty for every case.
 * @param sql   one column v, for the case %s. No row, or null, means that nothing is recorded.
 */
public record CaseField(String code, Kind kind, List<String> types, String sql, Pattern words) {
    /** FLAG: only whether there is one. FREE: free text, or the name of a private person. It is read in AI search and never counted by value. */
    public enum Kind {
        MONEY, NUMBER, PERCENT, DATE, CHOICE, TEXT, FLAG, FREE;

        public boolean isNumber() {
            return this == MONEY || this == NUMBER || this == PERCENT;
        }
    }

    private static final Map<String, CaseField> ALL = new LinkedHashMap<>();
    /** What may be added up or compared alone, and never with another kind of amount. */
    public static final List<String> AMOUNTS = List.of("amountDemanded", "amountRecovered", "openingAssets", "closingAssets", "income", "expenditure", "excess", "estimatedLoss", "unaccountedCash");
    private static final String EVIDENCE = "from docs.evidence_items e where e.case_id = %s and e.set_aside_at is null and e.custody_status <> 'withdrawn'", DOCUMENTS = "from docs.documents d where d.case_id = %s and d.status = 'active'",
            TASKS = "from workflow.tasks k where k.case_id = %s and k.set_aside_at is null", ACCUSED = "from casework.case_parties p where p.case_id = %s and p.role_in_case in ('accused', 'subject')", END = "[\\p{L}\\p{M}]*";

    static {
        // Long names come before the short ones they contain.
        form("excessPercentage", Kind.PERCENT, "da_details", "excess_percentage", "excess (?:percent\\w*|share)|percent\\w* of excess|excess as a share of income|అదనపు ఆస్తుల శాతం", "DA");
        form("openingAssets", Kind.MONEY, "da_details", "opening_assets", "(?:opening|starting|initial) assets|assets at the (?:start|beginning)|ప్రారంభ" + END + " ఆస్తు" + END, "DA");
        form("closingAssets", Kind.MONEY, "da_details", "closing_assets", "(?:closing|final) assets|assets at the end|చివరి" + END + " ఆస్తు" + END, "DA");
        form("excess", Kind.MONEY, "da_details", "excess", "excess(?: assets?| amounts?)?|disproportionate amounts?|అదనపు ఆస్తు" + END, "DA");
        form("income", Kind.MONEY, "da_details", "income", "incomes?(?: in the period)?|ఆదాయం" + END, "DA");
        form("expenditure", Kind.MONEY, "da_details", "expenditure", "expenditures?|expenses?|ఖర్చు" + END, "DA");
        form("amountDemanded", Kind.MONEY, "trap_details", "amount_demanded", "(?:amounts?|money|bribes?|cash) (?:of |that was |was |were )?demand(?:ed|s)?|demand(?:ed)? (?:amounts?|money|bribes?)|demanded|demands?|(?:లంచం )?డిమాండ్" + END + "(?: చేసిన)?(?: (?:మొత్తం|సొమ్ము|డబ్బు|లంచం)" + END + ")?", "TRAP");
        form("amountRecovered", Kind.MONEY, "trap_details", "amount_recovered", "(?:amounts?|money|bribes?|cash) (?:of |that was |was |were )?(?:recover(?:ed|y)|seized)|(?:recovered|seized) (?:amounts?|money|cash|bribes?)|recovered|recover(?:y|ies)|seized|స్వాధీనం" + END + "(?: చేసుకున్న)?(?: (?:మొత్తం|సొమ్ము|డబ్బు)" + END + ")?", "TRAP");
        form("estimatedLoss", Kind.MONEY, "misconduct_details", "estimated_loss", "(?:estimated )?loss(?:es)?(?: to (?:the )?government)?|(?:అంచనా )?నష్టం" + END, "CRIMINAL_MISCONDUCT");
        form("unaccountedCash", Kind.MONEY, "surprise_check_details", "unaccounted_cash", "unaccounted(?: cash| money| amounts?)?|లెక్క ?చూపని (?:నగదు|డబ్బు|సొమ్ము)" + END, "SURPRISE_CHECK");

        add("overdueDays", Kind.NUMBER, "select cast(:today as date) - z.due v from facts z where z.case_id = %s and z.overdue", "days? (?:over-?due|late)|over-?due days?|గడువు దాటిన రోజు" + END);
        add("stageDays", Kind.NUMBER, "select cast(:today as date) - z.stage_since v from facts z where z.case_id = %s and z.pending", "days? (?:in|at) (?:this|the|its|their) (?:current |present )?stage|ఈ దశలో రోజు" + END);
        add("ageDays", Kind.NUMBER, "select cast(:today as date) - z.registered v from facts z where z.case_id = %s and z.pending", "days? since registration|నమోదైనప్పటి నుండి రోజు" + END);
        add("quietDays", Kind.NUMBER, "select cast(:today as date) - z.touched v from facts z where z.case_id = %s and z.pending", "days? without activity|కదలిక లేని రోజు" + END);
        add("evidenceCount", Kind.NUMBER, "select count(*) v " + EVIDENCE, "(?:number of )?(?:evidence items?|items? of evidence|pieces? of evidence)|సాక్ష్యాల సంఖ్య");
        add("documentCount", Kind.NUMBER, "select count(*) v " + DOCUMENTS, "number of documents|పత్రాల సంఖ్య");
        add("taskCount", Kind.NUMBER, "select count(*) v " + TASKS, "number of tasks|పనుల సంఖ్య");
        add("accusedCount", Kind.NUMBER, "select count(*) v " + ACCUSED, "number of accused(?: officers?| persons?)?|నిందితుల సంఖ్య|నిందిత అధికారుల సంఖ్య");

        // Witness statements are kept as documents and as evidence. Both count.
        add("statement", Kind.FLAG, "select 'yes' v " + DOCUMENTS + " and d.document_type = 'statement' union all select 'yes' " + EVIDENCE.replace("%s", "%1$s") + " and e.evidence_type in ('statement', 'OPT_04')", "(?:witness(?:es)?['’]? )?statements?|(?:సాక్షు?ల? ?)?వాంగ్మూల" + END);
        add("openTasks", Kind.FLAG, "select 'yes' v " + TASKS + " and k.status <> 'completed'", "(?:open|unfinished|pending) tasks?|పూర్తి కాని పను" + END);
        add("linkedCases", Kind.FLAG, "select 'yes' v from casework.case_links l join visible_cases w on w.case_id in (l.from_case_id, l.to_case_id) and w.case_id <> %1$s where %1$s in (l.from_case_id, l.to_case_id)", "linked cases?|అనుసంధానించిన కేసు" + END);
        add("evidenceType", Kind.CHOICE, "select coalesce((select l.label from ref.lookup_values l where l.lookup_type = 'evidence_type' and l.code = e.evidence_type), e.evidence_type) v " + EVIDENCE, "evidence|సాక్ష్య" + END + "|సాక్ష్యాధార" + END);
        add("evidenceStatus", Kind.CHOICE, "select e.custody_status v " + EVIDENCE, "evidence status|సాక్ష్యం స్థితి");
        add("evidenceCollected", Kind.DATE, "select min((e.collected_at at time zone 'Asia/Kolkata')::date) v " + EVIDENCE, "evidence (?:was |were )?collect(?:ed|ion)|collected evidence|సాక్ష్యం సేకరించిన(?: తేదీ)?");
        add("documentType", Kind.CHOICE, "select d.document_type v " + DOCUMENTS, "documents?|పత్రా" + END + "|పత్రం");
        add("taskStatus", Kind.CHOICE, "select k.status v " + TASKS, "tasks?|పను" + END);
        add("progressNotes", Kind.FREE, "select n.note_text v from workflow.progress_notes n where n.case_id = %s and n.set_aside_at is null", "progress notes?|పురోగతి గమనిక" + END);
        add("evidenceDescription", Kind.FREE, "select e.description v " + EVIDENCE, "evidence descriptions?");
        add("evidencePlace", Kind.FREE, "select e.collected_place v " + EVIDENCE, "evidence place|where (?:the )?evidence was collected");
        add("evidenceHolder", Kind.CHOICE, "select u.display_name v from docs.evidence_items e join iam.users u on u.user_id = e.current_custodian_id where e.case_id = %s and e.set_aside_at is null and e.custody_status <> 'withdrawn'", "evidence holders?|holders? of (?:the )?evidence");

        add("priority", Kind.CHOICE, "select c.priority v from casework.cases c where c.case_id = %s", "priorit(?:y|ies)|ప్రాధాన్య" + END);
        add("status", Kind.CHOICE, "select case when z.pending then 'active' else 'disposed' end v from facts z where z.case_id = %s", "status(?:es)?|స్థితి");
        add("outcome", Kind.CHOICE, "select g.outcome v from workflow.case_stages g where g.case_id = %s and g.outcome in ('chargesheet', 'no_action', 'register_case', 'judgement') order by g.completed_at desc nulls last limit 1", "outcomes?|results? of (?:the )?cases?|ఫలిత" + END);
        // A reopened case has no result until its next judgement.
        add("courtResult", Kind.CHOICE, "select x.result v from casework.court_results x join facts z on z.case_id = x.case_id and z.stage = 'JUDGEMENT' where x.case_id = %s", "court results?|results? (?:in|of the) court|judge?ment results?|కోర్టు ఫలిత" + END + "|తీర్పు ఫలిత" + END);
        add("municipality", Kind.CHOICE, "select coalesce((select l.label from ref.lookup_values l where l.lookup_type = 'municipality' and l.locale = 'en' and l.code = x.municipality), x.municipality) v from casework.case_municipalities x where x.case_id = %s", "municipalit(?:y|ies)|municipal corporations?|మున్సిపాలిటీ" + END + "|పురపాలక" + END);
        add("closedOn", Kind.DATE, "select z.closed v from facts z where z.case_id = %s", "clos(?:ing|ed on|ure) dates?|date of closure|మూసివేసిన తేదీ");
        add("registeredOn", Kind.DATE, "select z.registered v from facts z where z.case_id = %s", "registration dates?|registered on|నమోదైన తేదీ");
        add("stageDue", Kind.DATE, "select (g.due_at at time zone 'Asia/Kolkata')::date v from workflow.case_stages g where g.case_id = %s and g.status = 'in_progress'", "stage due dates?|దశ గడువు తేదీ");
        add("officerDue", Kind.DATE, "select a.due_on v from casework.case_assignments a where a.case_id = %s and a.assignment_role = 'investigating_officer' and a.status = 'active' and a.effective_to is null", "officer(?:['’]s)? due dates?|అధికారి గడువు తేదీ");
        add("source", Kind.CHOICE, "select coalesce((select l.label from ref.lookup_values l where l.lookup_type = 'complaint_source' and l.code = r.source), r.source) v from casework.case_registrations r where r.case_id = %s", "sources?|సమాచార మూల" + END + "|మూలం");
        add("sourceDetails", Kind.FREE, "select r.source_details v from casework.case_registrations r where r.case_id = %s", "source details|మూలం వివరా" + END);
        add("incidentDate", Kind.DATE, "select r.incident_date v from casework.case_registrations r where r.case_id = %s", "incident dates?|dates? of (?:the )?incidents?|incidents?(?: happened| took place)?|సంఘటన(?:ల)?(?: తేదీ)?(?: జరిగిన)?");
        add("incidentPlace", Kind.TEXT, "select r.incident_place v from casework.case_registrations r where r.case_id = %s", "incident places?|places? of (?:the )?incidents?|సంఘటన స్థల" + END);
        add("summary", Kind.FREE, "select c.summary v from casework.cases c where c.case_id = %s", "summar(?:y|ies)|సారాంశ" + END);
        add("district", Kind.CHOICE, "select z.district v from facts z where z.case_id = %s", "districts?|జిల్లా");
        add("department", Kind.CHOICE, "select z.department_id::text v from facts z where z.case_id = %s", "departments?|శాఖ");
        add("officer", Kind.CHOICE, "select z.officer_id::text v from facts z where z.case_id = %s", "(?:investigating )?officers?|దర్యాప్తు అధికారి");

        add("supervisor", Kind.CHOICE, "select u.display_name v from facts z join iam.user_supervisors s on s.user_id = z.officer_id join iam.users u on u.user_id = s.supervisor_id where z.case_id = %s and (s.valid_to is null or s.valid_to > now())", "supervisors?|పర్యవేక్షణ అధికారి");
        add("accusedDepartment", Kind.CHOICE, "select o.name v from casework.case_parties p join org.departments o on o.department_id = p.department_id where p.case_id = %s and p.role_in_case in ('accused', 'subject')", "accused(?: officers?['’]?s?)? departments?|departments? of (?:the )?accused(?: officers?)?|నిందిత" + END + "(?: అధికారి)? శాఖ" + END);
        add("designation", Kind.CHOICE, "select p.designation v " + ACCUSED, "designations?|హోదా" + END);
        add("accusedName", Kind.TEXT, "select p.person_name v " + ACCUSED, "accused(?: officers?| persons?)?|నిందిత" + END + "(?: అధికారి" + END + ")?|నిందితు" + END);
        add("sections", Kind.CHOICE, "select s.section_label v from casework.case_legal_sections s where s.case_id = %s", "(?:legal )?sections?|చట్ట సెక్షన్" + END + "|సెక్షన్" + END);
        add("complaintReceived", Kind.DATE, "select min((m.received_at at time zone 'Asia/Kolkata')::date) v from casework.case_complaints l join casework.complaints m using (complaint_id) where l.case_id = %s", "complaints? (?:dates?|(?:was |were )?received|came in)|received complaints?|ఫిర్యాదు" + END + " (?:అంది" + END + "|వచ్చిన)(?: తేదీ)?");
        add("receiptDate", Kind.DATE, "select min((m.received_at at time zone 'Asia/Kolkata')::date) v from casework.case_receipts l join casework.receipts m using (receipt_id) where l.case_id = %s", "receipt dates?|dates? of (?:the )?receipts?|రసీదు తేదీ");
        add("complaintReference", Kind.FREE, "select m.source_reference v from casework.case_complaints l join casework.complaints m using (complaint_id) where l.case_id = %s", "complaint references?");
        add("complaintAllegation", Kind.FREE, "select m.allegation v from casework.case_complaints l join casework.complaints m using (complaint_id) where l.case_id = %s", "what the complaints? says?|complaint text");
        add("complaintNo", Kind.TEXT, "select m.complaint_no v from casework.case_complaints l join casework.complaints m using (complaint_id) where l.case_id = %s", "complaint numbers?|(?:linked )?complaints?|ఫిర్యాదు(?!దారు)" + END);
        add("receiptNo", Kind.TEXT, "select m.receipt_no v from casework.case_receipts l join casework.receipts m using (receipt_id) where l.case_id = %s", "receipt numbers?|receipts?|రసీదు" + END);

        form("complainant", Kind.FREE, "trap_details", "complainant", "complainants?|ఫిర్యాదుదారు" + END, "TRAP");
        form("purpose", Kind.FREE, "trap_details", "purpose", "purposes?(?: of (?:the )?demands?)?", "TRAP");
        form("trapAt", Kind.DATE, "trap_details", "trap_at", "trap dates?|dates? of (?:the )?traps?|traps? (?:laid|happened|took place)|ట్రాప్ తేదీ", "TRAP");
        form("trapPlace", Kind.TEXT, "trap_details", "trap_place", "trap places?|places? of (?:the )?traps?|ట్రాప్ స్థల" + END, "TRAP");
        form("witnesses", Kind.FREE, "trap_details", "witnesses", "witness(?:es)?|సాక్షు" + END, "TRAP");
        form("chemicalTestResult", Kind.FREE, "trap_details", "chemical_test_result", "chemical tests?(?: results?)?|రసాయన పరీక్ష" + END + "(?: ఫలిత" + END + ")?", "TRAP");
        add("periodStart", Kind.DATE, "select x.period_start v from casework.da_details x where x.case_id = %1$s union all select y.period_start from casework.misconduct_details y where y.case_id = %1$s", "period starts?|start of the period|కాలం ప్రారంభం", "DA", "CRIMINAL_MISCONDUCT");
        add("periodEnd", Kind.DATE, "select x.period_end v from casework.da_details x where x.case_id = %1$s union all select y.period_end from casework.misconduct_details y where y.case_id = %1$s", "period ends?|end of the period|కాలం ముగింపు", "DA", "CRIMINAL_MISCONDUCT");
        form("nature", Kind.FREE, "misconduct_details", "nature", "nature(?: of (?:the )?misconduct)?", "CRIMINAL_MISCONDUCT");
        form("recordsInvolved", Kind.FREE, "misconduct_details", "records_involved", "records involved", "CRIMINAL_MISCONDUCT");
        form("office", Kind.TEXT, "surprise_check_details", "office", "offices? checked|checked offices?|తనిఖీ చేసిన కార్యాలయ" + END, "SURPRISE_CHECK");
        form("checkedAt", Kind.DATE, "surprise_check_details", "checked_at", "check dates?|dates? of (?:the )?(?:surprise )?checks?|తనిఖీ తేదీ", "SURPRISE_CHECK");
        form("team", Kind.FREE, "surprise_check_details", "team", "teams?", "SURPRISE_CHECK");
        form("irregularities", Kind.FREE, "surprise_check_details", "irregularities", "irregularit(?:y|ies)|అవకతవక" + END, "SURPRISE_CHECK");
        form("orderReference", Kind.TEXT, "regular_enquiry_details", "order_reference", "order references?|ఆదేశం సూచిక సంఖ్య", "REGULAR_ENQUIRY");
        form("orderDate", Kind.DATE, "regular_enquiry_details", "order_date", "order dates?|dates? of (?:the )?orders?|ఆదేశం తేదీ", "REGULAR_ENQUIRY");
        form("allegations", Kind.FREE, "regular_enquiry_details", "allegations", "allegations|ఆరోపణలు", "REGULAR_ENQUIRY");
        add("enquiryOfficer", Kind.CHOICE, "select u.display_name v from casework.regular_enquiry_details x join iam.users u on u.user_id = x.enquiry_officer_id where x.case_id = %s", "enquiry officers?|విచారణ అధికారి", "REGULAR_ENQUIRY");
        form("dueDate", Kind.DATE, "regular_enquiry_details", "due_date", "enquiry due dates?|విచారణ గడువు తేదీ", "REGULAR_ENQUIRY");
        form("findings", Kind.FREE, "regular_enquiry_details", "findings", "findings?|తేలిన విషయా" + END, "REGULAR_ENQUIRY");
        form("subject", Kind.FREE, "discreet_enquiry_details", "subject", "subjects?(?: of the enquiry)?", "DISCREET_ENQUIRY");
        form("allegation", Kind.FREE, "discreet_enquiry_details", "allegation", "allegation|ఆరోపణ", "DISCREET_ENQUIRY");
        add("confidentiality", Kind.CHOICE, "select coalesce((select l.label from ref.lookup_values l where l.lookup_type = 'confidentiality' and l.code = x.confidentiality), x.confidentiality) v from casework.discreet_enquiry_details x where x.case_id = %s", "confidentialit(?:y|ies)|గోప్యత" + END, "DISCREET_ENQUIRY");
    }

    private static void form(String code, Kind kind, String table, String column, String words, String type) {
        String value = column.endsWith("_at") ? "(x." + column + " at time zone 'Asia/Kolkata')::date" : "x." + column;
        add(code, kind, "select " + value + " v from casework." + table + " x where x.case_id = %s", words, type);
    }

    private static void add(String code, Kind kind, String sql, String words, String... types) {
        ALL.put(code, new CaseField(code, kind, List.of(types), sql.contains("%1$s") ? sql.replaceAll("%s", "%1\\$s") : sql, QuestionReader.p("(?<![\\p{L}\\p{M}])(?:" + words + ")(?![a-z\\p{M}])")));
    }

    /** The name of a complainant or a witness. Figures never count, group, filter or list by it. Only an answer about one case shows it, to somebody who can open that case. */
    private static final Set<String> PRIVATE = Set.of("complainant", "witnesses");

    boolean isPrivate() {
        return PRIVATE.contains(code);
    }

    public static Collection<CaseField> all() {
        return ALL.values();
    }

    public static Optional<CaseField> of(String code) {
        return Optional.ofNullable(ALL.get(code == null ? "" : code));
    }

    /** The query for the case in this column. */
    String query(String column) {
        return sql.formatted(column);
    }
}
