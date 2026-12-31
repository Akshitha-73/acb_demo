package in.ac.ap.acms.drafting;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.drafting.CaseRecord.Details;
import in.ac.ap.acms.drafting.CaseRecord.Item;
import in.ac.ap.acms.registration.FieldReader;
import in.ac.ap.acms.registration.InvalidForm;
import in.ac.ap.acms.search.SectionWriter;
import in.ac.ap.acms.search.SectionWriter.*;
import in.ac.ap.acms.workflow.WorkflowService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.regex.Pattern;
import java.util.regex.Matcher;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Writing a document from a case: starting it, saving it, its versions, and the help of the AI. DraftReview does the rest.
 * A draft is seen by its author, by the reviewer and the signatory once it was sent, and by the investigating officer if its author can no longer change the case.
 * An approved document is seen by everyone who can open the case.
 */
@Service
public class DraftService {
    static final String CASE_RECORD = "Case record", FIXED = "fixed";
    /** Not "Witness 5: no statement recorded". */
    private static final Pattern WITNESS_LINE = Pattern.compile("(Witness \\d+)\\s*[:–-]\\s*(?!.*\\bstatement).{3,190}");
    private static final Duration AUTOSAVE_VERSION = Duration.ofMinutes(10);

    record Draft(UUID id, UUID caseId, DraftType type, String title, String request, String status, List<Map<String, Object>> content, int revision, Map<String, Object> seen,
                 UUID author, UUID sentBy, UUID reviewer, UUID decidedBy, UUID documentId, String documentNo, OffsetDateTime createdAt,
                 UUID signatory, UUID signatoryOfficer, boolean signatoryConfirmed, String signatoryLine, Integer fileNo) {
        boolean open() {
            return status.equals("draft") || status.equals("returned");
        }
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final CaseAccess access;
    private final AuditLog audit;
    private final ObjectMapper json;
    private final Clock clock;
    private final WorkflowService workflow;
    private final CaseRecord records;
    private final DraftCheck check;
    private final SectionWriter writer;
    private final WordFile word;
    private final TemplateService templates;

    DraftService(NamedParameterJdbcTemplate jdbc, CaseAccess access, AuditLog audit, ObjectMapper json, Clock clock, WorkflowService workflow, CaseRecord records, DraftCheck check, SectionWriter writer, WordFile word, TemplateService templates) {
        this.jdbc = jdbc;
        this.access = access;
        this.audit = audit;
        this.json = json;
        this.clock = clock;
        this.workflow = workflow;
        this.records = records;
        this.check = check;
        this.writer = writer;
        this.word = word;
        this.templates = templates;
    }

    // ---------- Who may do what ----------

    /** The people who can change the case. The DG cannot, but may write documents: an ADG reviews them. */
    boolean mayWrite(UUID userId, UUID caseId) {
        return access.canEditCase(userId, caseId) || access.hasRank(userId, "DG") && access.canReadCase(userId, caseId) && !access.isClosed(caseId);
    }

    private boolean isOfficer(UUID userId, UUID caseId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from casework.case_assignments a where a.case_id = :case and a.user_id = :user and a.status = 'active' and a.effective_from <= now() and (a.effective_to is null or a.effective_to > now()))",
                Map.of("case", caseId, "user", userId), Boolean.class));
    }

    /** The author, or the present officer of the case if the author can no longer change it. */
    boolean isWriter(UUID userId, Draft d) {
        return userId.equals(d.author()) || isOfficer(userId, d.caseId()) && !mayWrite(d.author(), d.caseId());
    }

    boolean mayEdit(UUID userId, Draft d) {
        return d.open() && isWriter(userId, d) && mayWrite(userId, d.caseId());
    }

    /** Blocked, set aside and missing ones look the same. */
    Draft open(UUID userId, UUID draftId) {
        Problem missing = new Problem(HttpStatus.NOT_FOUND, "draft_not_found", "Draft not found");
        Draft d = find(draftId, false).orElseThrow(() -> missing);
        boolean reviews = !d.status().equals("draft") && userId.equals(d.reviewer()) || d.status().equals("in_review") && (isReviewer(userId, d) || userId.equals(d.signatory()));
        if (!access.canReadCase(userId, d.caseId()) || !d.status().equals("approved") && !isWriter(userId, d) && !reviews) throw missing;
        return d;
    }

    Draft requireEditor(UUID userId, UUID draftId) {
        Draft d = open(userId, draftId);
        if (d.status().equals("approved")) throw new Problem(HttpStatus.CONFLICT, "document_locked", "This document is approved and locked");
        if (d.status().equals("in_review")) throw new Problem(HttpStatus.CONFLICT, "document_in_review", "This document is with the reviewer. It cannot be changed now.");
        access.requireOpen(userId, d.caseId());
        if (!mayEdit(userId, d)) throw new Problem(HttpStatus.FORBIDDEN, "document_read_only", "You can read this document but not change it");
        return d;
    }

    /** The stored reviewer, or whoever would get it now if that person can no longer open the case. Never someone who worked on the text. */
    boolean isReviewer(UUID userId, Draft d) {
        if (wroteOn(userId, d)) return false;
        if (userId.equals(d.reviewer())) return true;
        if (d.reviewer() != null && access.canReadCase(d.reviewer(), d.caseId())) return access.hasRank(d.reviewer(), "DG") && access.hasRank(userId, "DG");
        return d.sentBy() != null && reviewerFor(d.sentBy(), d.caseId()).filter(p -> p.userId().equals(userId)).isPresent();
    }

    boolean wroteOn(UUID userId, Draft d) {
        return userId.equals(d.author()) || userId.equals(d.sentBy()) || !jdbc.queryForList("select 1 from docs.draft_versions where draft_id = :id and created_by = :user limit 1", Map.of("id", d.id(), "user", userId)).isEmpty();
    }

    /** An Inspector's or Sub-Inspector's document goes to a DSP, or to the DG if there is none. Everybody else's goes to the DG, and the DG's to an ADG. */
    Optional<CaseAccess.Person> reviewerFor(UUID sender, UUID caseId) {
        List<CaseAccess.Person> directors = access.directors().stream().filter(p -> !p.userId().equals(sender)).toList();
        if (access.hasRank(sender, "DG")) return directors.stream().filter(p -> access.hasRank(p.userId(), "ADG")).findFirst();
        if (access.hasRank(sender, "INSPECTOR", "SUB_INSPECTOR") && !access.isSeniorOfficer(sender)) {
            List<CaseAccess.Person> supervisors = jdbc.query("select u.user_id, u.display_name from iam.user_supervisors s join iam.users u on u.user_id = s.supervisor_id and u.is_active where s.user_id = :user and s.valid_from <= now() and (s.valid_to is null or s.valid_to > now()) order by 2",
                    Map.of("user", sender), (r, i) -> new CaseAccess.Person(r.getObject(1, UUID.class), r.getString(2)));
            Optional<CaseAccess.Person> dsp = java.util.stream.Stream.concat(supervisors.stream(), access.seniorOfficers(caseId).stream())
                    .filter(p -> !p.userId().equals(sender) && access.hasRank(p.userId(), "DSP") && access.canReadCase(p.userId(), caseId)).findFirst();
            if (dsp.isPresent()) return dsp;
        }
        return directors.stream().filter(p -> access.hasRank(p.userId(), "DG")).findFirst();
    }

    // ---------- Reading ----------

    @SuppressWarnings("unchecked")
    Optional<Draft> find(UUID draftId, boolean lock) {
        return jdbc.query("select * from docs.drafts where draft_id = :id and set_aside_at is null" + (lock ? " for update" : ""), Map.of("id", draftId), (r, i) -> new Draft(draftId, r.getObject("case_id", UUID.class), DraftType.of(r.getString("draft_type")).orElseThrow(),
                r.getString("title"), r.getString("request"), r.getString("status"), json.readValue(r.getString("content"), List.class), r.getInt("revision"), json.readValue(r.getString("case_seen"), Map.class), r.getObject("author_id", UUID.class),
                r.getObject("sent_by", UUID.class), r.getObject("reviewer_id", UUID.class), r.getObject("decided_by", UUID.class), r.getObject("document_id", UUID.class), r.getString("document_no"), r.getObject("created_at", OffsetDateTime.class),
                r.getObject("signatory_id", UUID.class), r.getObject("signatory_officer_id", UUID.class), r.getObject("signatory_confirmed_at") != null, r.getString("signatory_line"), r.getObject("file_no", Integer.class))).stream().findFirst();
    }

    /** The documents part of the case page. The caller has checked that the user can open the case. */
    public Map<String, Object> view(UUID userId, UUID caseId) {
        List<Map<String, Object>> items = rows(userId, jdbc.queryForList("select draft_id from docs.drafts where case_id = :id and set_aside_at is null order by created_at desc", Map.of("id", caseId), UUID.class));
        boolean canCreate = mayWrite(userId, caseId) && jdbc.queryForList("select 1 from workflow.closure_requests where case_id = :id and status = 'pending'", Map.of("id", caseId)).isEmpty();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", items);
        result.put("types", canCreate ? types(caseId) : List.of());
        return result;
    }

    /** The menu page: the newest documents of every case this user can open, and the cases they can write for. */
    public Map<String, Object> overview(UUID userId) {
        Map<String, Object> user = Map.of("userId", userId);
        List<UUID> newest = jdbc.queryForList(CaseAccess.WITH_VISIBLE_CASES + "select d.draft_id from docs.drafts d join visible_cases using (case_id) where d.set_aside_at is null and (d.status <> 'draft' or d.author_id = :userId or exists (select 1 from casework.case_assignments a where a.case_id = d.case_id and a.user_id = :userId and a.status = 'active')) order by d.updated_at desc limit 200", user, UUID.class);
        List<UUID> open = jdbc.queryForList(CaseAccess.WITH_VISIBLE_CASES + "select c.case_id from casework.cases c join visible_cases using (case_id) where not exists (select 1 from workflow.closure_requests q where q.case_id = c.case_id and q.status = 'pending') order by c.case_no", user, UUID.class);
        List<Map<String, Object>> cases = open.stream().filter(id -> mayWrite(userId, id)).map(id -> jdbc.queryForMap("select c.case_id::text id, c.case_no \"caseNo\", t.name type, left(c.summary, 90) summary from casework.cases c join ref.case_types t using (case_type_id) where c.case_id = :id", Map.of("id", id))).toList();
        return Map.of("items", rows(userId, newest), "cases", cases);
    }

    private List<Map<String, Object>> rows(UUID userId, List<UUID> drafts) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (UUID id : drafts) {
            try {
                Draft d = open(userId, id);
                Map<String, Object> row = summary(d);
                row.put("canEdit", mayEdit(userId, d));
                row.put("canDecide", d.status().equals("in_review") && isReviewer(userId, d));
                row.put("canConfirm", awaitsSignatory(userId, d));
                items.add(row);
            } catch (Problem e) {
                // Somebody else's draft: it is not listed.
            }
        }
        return items;
    }

    private Map<String, Object> summary(Draft d) {
        return new LinkedHashMap<>(jdbc.queryForMap("""
                select d.draft_id::text id, d.case_id::text "caseId", c.case_no "caseNo", d.draft_type type, d.title, d.status, d.document_no "documentNo", d.document_id::text "documentId", a.display_name author, r.display_name reviewer, x.display_name "decidedBy",
                       to_char(d.updated_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') "updatedAt", to_char(d.sent_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') "sentAt", to_char(d.decided_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') "decidedAt", d.decision_comments "decisionComments"
                from docs.drafts d join casework.cases c using (case_id) join iam.users a on a.user_id = d.author_id left join iam.users r on r.user_id = d.reviewer_id left join iam.users x on x.user_id = d.decided_by where d.draft_id = :id
                """, Map.of("id", d.id())));
    }

    private List<String> types(UUID caseId) {
        String caseType = jdbc.queryForObject("select t.code from casework.cases c join ref.case_types t using (case_type_id) where c.case_id = :id", Map.of("id", caseId), String.class);
        List<WorkflowService.Stage> stages = workflow.stages(caseId);
        return Arrays.stream(DraftType.values()).filter(t -> t.suits(caseType, stages)).map(t -> t.code).toList();
    }

    @Transactional
    public Map<String, Object> page(UUID userId, UUID draftId) {
        Draft d = open(userId, draftId);
        Map<String, Object> page = summary(d);
        boolean insider = isWriter(userId, d) || isReviewer(userId, d) || userId.equals(d.reviewer());
        page.put("content", d.content());
        page.put("revision", d.revision());
        page.put("request", insider ? d.request() : null);
        page.put("canEdit", mayEdit(userId, d));
        page.put("canDecide", d.status().equals("in_review") && isReviewer(userId, d));
        page.put("template", d.fileNo() == null ? null : jdbc.queryForObject("select t.name from docs.drafts d join docs.template_versions v on v.version_id = d.template_version_id join docs.templates t using (template_id) where d.draft_id = :id", Map.of("id", draftId), String.class));
        page.put("sections", sectionsOf(d).stream().map(s -> Map.of("key", s.key(), "heading", s.heading())).toList());
        page.put("decisions", DraftText.DECISIONS);
        page.put("documents", jdbc.queryForList(CaseAccess.WITH_VISIBLE_CASES + "select o.document_id::text id, o.title from docs.draft_documents x join docs.documents o using (document_id) join visible_cases v on v.case_id = o.case_id where x.draft_id = :id order by o.title", Map.of("userId", userId, "id", draftId)));
        page.put("sentences", sentences(d));
        page.put("comments", insider ? jdbc.queryForList("""
                select m.comment_id::text id, m.block_id "blockId", m.quote, m.body, u.display_name author, to_char(m.written_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') "time", m.resolved_at is not null resolved
                from docs.draft_comments m join iam.users u on u.user_id = m.written_by where m.draft_id = :id order by m.written_at
                """, Map.of("id", draftId)) : List.of());
        page.put("nextReviewer", mayEdit(userId, d) ? reviewerFor(userId, d.caseId()).map(CaseAccess.Person::name).orElse(null) : null);
        page.put("fingerprints", d.documentId() == null ? List.of() : jdbc.queryForList("select case when mime_type = 'application/pdf' then 'PDF' else 'Word' end kind, sha256 from docs.document_versions where document_id = :id order by version_no desc", Map.of("id", d.documentId())));
        if (d.status().equals("approved")) audit.record(userId, "view", "document_draft", draftId, d.caseId(), null, null, "Opened in ACMS");
        return page;
    }

    /** With a template, only the paragraphs that it has. */
    private static List<DraftText.Section> sectionsOf(Draft d) {
        if (d.fileNo() == null) return DraftText.sections(d.type());
        return TemplateFields.sections(d.type()).stream().filter(s -> d.content().stream().anyMatch(b -> s.key().equals(b.get("key")))).toList();
    }

    /** Only the AI sentences that are still in the text. */
    private Map<String, Object> sentences(Draft d) {
        Set<String> used = Blocks.aiSentences(d.content());
        Map<String, Object> result = new LinkedHashMap<>();
        jdbc.query("select sentence_id::text id, text, sources::text sources from docs.draft_sentences where draft_id = :id", Map.of("id", d.id()), r -> {
            if (used.contains(r.getString("id"))) result.put(r.getString("id"), json.readValue(r.getString("sources"), List.class));
        });
        return result;
    }

    // ---------- Starting ----------

    /** What the new document could use: which details of the case are there, and which documents and evidence the user can choose. */
    public Map<String, Object> options(UUID userId, UUID caseId, String typeCode) {
        DraftType type = requireType(userId, caseId, typeCode);
        Details c = records.read(caseId);
        List<Map<String, Object>> checklist = new ArrayList<>();
        for (String code : needed(type, c)) {
            boolean present = switch (code) {
                case "accused" -> !c.accused().isEmpty();
                case "legalSections" -> !c.sections().isEmpty();
                case "witnesses" -> !c.witnesses().isEmpty();
                case "evidenceItems" -> !c.evidence().isEmpty();
                default -> c.value(code).isPresent();
            };
            checklist.add(Map.of("code", code, "present", present, "link", switch (code) {
                case "evidenceItems" -> "evidence";
                case "officer" -> "assignment";
                default -> "edit";
            }));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("checklist", checklist);
        result.put("canEditCase", access.canEditCase(userId, caseId));
        result.put("documents", jdbc.queryForList("""
                select d.document_id::text id, d.title, d.document_type type, d.created_at::date::text "date", exists (select 1 from docs.text_chunks t where t.document_version_id = d.current_version_id and length(t.text_content) > 0) readable
                from docs.documents d where d.case_id = :id and d.status = 'active' and d.document_type <> 'evidence' order by d.title
                """, Map.of("id", caseId)));
        result.put("evidence", c.evidence().stream().map(e -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", e.id().toString());
            item.put("number", e.number());
            item.put("type", e.type());
            item.put("description", e.description());
            return item;
        }).toList());
        return result;
    }

    private static List<String> needed(DraftType type, Details c) {
        List<String> codes = new ArrayList<>(List.of("officer", "registeredOn", "accused", "legalSections"));
        // The details of this case type, as the registration form has them.
        List<String> own = c.facts().stream().map(CaseRecord.Fact::code).filter(f -> !Set.of("caseNo", "type", "unit", "officer", "registeredOn", "stage", "district", "incidentDate", "incidentPlace", "summary").contains(f)).toList();
        switch (type) {
            case PRESS_NOTE -> codes.addAll(List.of("incidentDate", "incidentPlace"));
            case WITNESS_NOTICE -> codes.add("witnesses");
            case OTHER_DOCUMENT -> codes.addAll(List.of("incidentDate", "incidentPlace"));
            default -> {
                codes.addAll(List.of("incidentDate", "incidentPlace"));
                codes.addAll(own);
                if (type == DraftType.CHARGESHEET_DRAFT) codes.add("witnesses");
                codes.add("evidenceItems");
            }
        }
        if (type == DraftType.PRESS_NOTE && c.caseTypeCode().equals("TRAP")) codes.addAll(List.of("amountDemanded", "trapAt", "amountRecovered"));
        return codes;
    }

    private DraftType requireType(UUID userId, UUID caseId, Object code) {
        access.requireOpen(userId, caseId);
        if (!mayWrite(userId, caseId)) throw new Problem(HttpStatus.FORBIDDEN, "cannot_write_documents", "You can view this case but not write documents for it");
        access.requireNotAwaitingClosure(caseId);
        return DraftType.of(code).filter(t -> types(caseId).contains(t.code)).orElseThrow(() -> new Problem(HttpStatus.BAD_REQUEST, "document_type_not_offered", "This document does not suit the type or stage of the case"));
    }

    /** data: type, title, request, documents, evidence, and template: the ID of a Word template, or nothing for the plain layout. */
    @Transactional
    public UUID create(UUID userId, UUID caseId, Map<String, Object> data) {
        DraftType type = requireType(userId, caseId, data.get("type"));
        FieldReader form = new FieldReader(clock);
        String title = form.text("title", data.get("title"), true, 150), request = form.text("request", data.get("request"), type == DraftType.OTHER_DOCUMENT, 1000);
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        Details c = records.read(caseId);
        Set<UUID> documents = ids(data.get("documents")), evidence = ids(data.get("evidence"));
        List<String> titles = documents.isEmpty() ? List.of() : jdbc.queryForList("select title from docs.documents where case_id = :case and status = 'active' and document_id in (:ids) order by title", Map.of("case", caseId, "ids", documents), String.class);
        List<Item> items = c.evidence().stream().filter(e -> evidence.contains(e.id())).toList();
        // Something of another case, or withdrawn in the meantime.
        if (titles.size() != documents.size() || items.size() != evidence.size()) throw new Problem(HttpStatus.BAD_REQUEST, "source_not_available", "A document or evidence item you chose is no longer available. Choose again.");
        LocalDate today = LocalDate.now(clock.withZone(FieldReader.INDIA));
        TemplateService.Version template = null;
        WordTemplate.Filled filled = null;
        if (data.get("template") instanceof String chosen && !chosen.isBlank()) {
            try {
                template = templates.usable(userId, UUID.fromString(chosen));
            } catch (IllegalArgumentException e) {
                throw new Problem(HttpStatus.NOT_FOUND, "template_not_found", "This template was not found");
            }
            if (template.type() != type) throw new Problem(HttpStatus.BAD_REQUEST, "template_other_type", "This template is for another kind of document");
            filled = WordTemplate.fill(template.ready(), type, code -> TemplateFields.value(code, title, c, items, today));
        }
        List<Map<String, Object>> content = filled == null ? DraftText.build(type, title, c, items, titles, today) : WordTemplate.blocks(filled.file(), filled.keys());
        UUID id = jdbc.queryForObject("insert into docs.drafts(case_id, draft_type, title, request, content, case_seen, author_id) values (:case, :type, :title, :request, cast(:content as jsonb), cast(:seen as jsonb), :user) returning draft_id",
                new MapSqlParameterSource("case", caseId).addValue("type", type.code).addValue("title", title).addValue("request", request, Types.VARCHAR).addValue("content", json.writeValueAsString(content)).addValue("seen", json.writeValueAsString(c.seen())).addValue("user", userId), UUID.class);
        documents.forEach(d -> jdbc.update("insert into docs.draft_documents values (:draft, :id)", Map.of("draft", id, "id", d)));
        evidence.forEach(e -> jdbc.update("insert into docs.draft_evidence values (:draft, :id)", Map.of("draft", id, "id", e)));
        if (filled != null) {
            addFile(userId, id, 1, filled.file());
            jdbc.update("update docs.drafts set template_version_id = :version where draft_id = :id", Map.of("id", id, "version", template.id()));
        }
        addVersion(userId, id, "created");
        audit.record(userId, "create_draft", "document_draft", id, caseId, null, Map.of("type", type.code, "title", title, "template", template == null ? "" : template.name() + ", version " + template.no(), "documents", titles, "evidence", items.stream().map(e -> Objects.toString(e.number(), e.description())).toList()), "Document started");
        return id;
    }

    private void addFile(UUID userId, UUID draftId, int no, byte[] file) {
        jdbc.update("insert into docs.draft_files(draft_id, file_no, file, sha256, created_by) values (:id, :no, :file, :sha, :user)", Map.of("id", draftId, "no", no, "file", file, "sha", TemplateService.sha256(file), "user", userId));
        jdbc.update("update docs.drafts set file_no = :no where draft_id = :id", Map.of("id", draftId, "no", no));
    }

    private byte[] layout(Draft d) {
        return jdbc.queryForObject("select file from docs.draft_files where draft_id = :id and file_no = :no", Map.of("id", d.id(), "no", d.fileNo()), byte[].class);
    }

    /** The writer changed the layout in Word and uploads the file. It becomes a new version, and the final check runs again. */
    @Transactional
    public List<DraftCheck.Finding> upload(UUID userId, UUID draftId, Object revision, byte[] file) {
        Draft d = requireEditor(userId, draftId);
        if (d.fileNo() == null) throw new Problem(HttpStatus.CONFLICT, "document_no_template", "This document was not started from a Word template, so a Word file cannot be put in its place");
        WordTemplate.requireSafe(file);
        byte[] clean = WordTemplate.withoutMarks(file);
        // Fields that the writer has added in Word are filled too.
        Map<String, String> problems = WordTemplate.check(clean, d.type()).problems();
        if (!problems.isEmpty()) throw InvalidForm.wrong(new LinkedHashMap<>(problems));
        Details c = records.read(d.caseId());
        Set<UUID> chosen = new HashSet<>(jdbc.queryForList("select evidence_id from docs.draft_evidence where draft_id = :id", Map.of("id", draftId), UUID.class));
        LocalDate today = LocalDate.now(clock.withZone(FieldReader.INDIA));
        WordTemplate.Filled filled = WordTemplate.fill(clean, d.type(), code -> TemplateFields.value(code, d.title(), c, c.evidence().stream().filter(e -> chosen.contains(e.id())).toList(), today));
        List<Map<String, Object>> content = WordTemplate.blocks(filled.file(), filled.keys());
        keepKeys(d, content);
        Map<String, String> sentences = new LinkedHashMap<>();
        jdbc.query("select sentence_id::text id, text from docs.draft_sentences where draft_id = :id", Map.of("id", draftId), r -> {
            sentences.put(r.getString("id"), r.getString("text"));
        });
        Blocks.markAi(content, sentences);
        addVersion(userId, draftId, "saved");
        store(d, d.title(), Blocks.clean(content, sentences::get), revision);
        int no = 1 + jdbc.queryForObject("select max(file_no) from docs.draft_files where draft_id = :id", Map.of("id", draftId), Integer.class);
        addFile(userId, draftId, no, filled.file());
        addVersion(userId, draftId, "uploaded");
        audit.record(userId, "upload_draft_file", "document_draft", draftId, d.caseId(), Map.of("file", d.fileNo()), Map.of("file", no, "sha256", TemplateService.sha256(file)), "Changed Word file uploaded");
        return findings(userId, find(draftId, false).orElseThrow());
    }

    /** The paragraphs for the AI are found again by their text, or by what they still ask for. */
    private static void keepKeys(Draft d, List<Map<String, Object>> content) {
        Set<Object> there = content.stream().map(b -> b.get("key")).filter(Objects::nonNull).collect(Collectors.toSet());
        for (DraftText.Section s : TemplateFields.sections(d.type())) {
            Optional<Map<String, Object>> old = d.content().stream().filter(b -> s.key().equals(b.get("key"))).findFirst();
            if (old.isEmpty() || there.contains(s.key())) continue;
            content.stream().filter(b -> "paragraph".equals(b.get("type")) && !b.containsKey("key") && (Blocks.plain(b).strip().equals(Blocks.plain(old.get()).strip()) || Blocks.plain(b).strip().equals(Blocks.toBeCompleted(s.missing())))).findFirst().ifPresent(b -> b.put("key", s.key()));
        }
    }

    private static Problem fixedLayout() {
        return new Problem(HttpStatus.BAD_REQUEST, "document_layout", "The layout comes from the Word template. Change the text here. To add or remove a paragraph, download the Word file, change it and upload it again.");
    }

    private static Set<UUID> ids(Object sent) {
        if (sent == null) return Set.of();
        if (!(sent instanceof List<?> list) || list.size() > 200) throw new Problem(HttpStatus.BAD_REQUEST, "source_not_available", "A document or evidence item you chose is no longer available. Choose again.");
        try {
            return list.stream().map(x -> UUID.fromString(String.valueOf(x))).collect(Collectors.toCollection(LinkedHashSet::new));
        } catch (IllegalArgumentException e) {
            throw new Problem(HttpStatus.BAD_REQUEST, "source_not_available", "A document or evidence item you chose is no longer available. Choose again.");
        }
    }

    // ---------- Saving and versions ----------

    /** data: content, title, and the revision that the browser started from. Returns the new revision. */
    @Transactional
    public int save(UUID userId, UUID draftId, Map<String, Object> data) {
        Draft d = requireEditor(userId, draftId);
        FieldReader form = new FieldReader(clock);
        String title = form.text("title", data.getOrDefault("title", d.title()), true, 150);
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        Map<String, String> texts = new HashMap<>();
        jdbc.query("select sentence_id::text, text from docs.draft_sentences where draft_id = :id", Map.of("id", draftId), r -> {
            texts.put(r.getString(1), r.getString(2));
        });
        List<Map<String, Object>> content = Blocks.clean(data.get("content"), texts::get);
        if (d.fileNo() != null) {
            if (!WordTemplate.sameLayout(d.content(), content)) throw fixedLayout();
            for (int i = 0; i < content.size(); i++) {
                content.get(i).remove("key");
                if (d.content().get(i).get("key") != null) content.get(i).put("key", d.content().get(i).get("key"));
            }
        }
        int revision = store(d, title, content, data.get("revision"));
        Map<String, Object> last = jdbc.queryForMap("select created_by, created_at from docs.draft_versions where draft_id = :id order by version_no desc limit 1", Map.of("id", draftId));
        boolean old = ((java.sql.Timestamp) last.get("created_at")).toInstant().isBefore(clock.instant().minus(AUTOSAVE_VERSION));
        if (old || !userId.equals(last.get("created_by"))) {
            addVersion(userId, draftId, "autosave");
        }
        // The page saves every few seconds, so the audit log gets one entry for ten minutes of writing.
        if (jdbc.queryForList("select 1 from audit.events where resource_id = :id and actor_user_id = :user and action = 'edit_draft' and occurred_at > :since limit 1", Map.of("id", draftId, "user", userId, "since", java.sql.Timestamp.from(clock.instant().minus(AUTOSAVE_VERSION)))).isEmpty())
            audit.record(userId, "edit_draft", "document_draft", draftId, d.caseId(), Map.of("revision", d.revision(), "title", d.title()), Map.of("revision", revision, "title", title), "Document edited");
        return revision;
    }

    private int store(Draft d, String title, List<Map<String, Object>> content, Object revision) {
        List<Integer> stored = jdbc.queryForList("""
                update docs.drafts set title = :title, content = cast(:content as jsonb), revision = revision + 1, updated_at = now()
                where draft_id = :id and revision = :revision and status in ('draft', 'returned') returning revision
                """, new MapSqlParameterSource("id", d.id()).addValue("title", title).addValue("content", json.writeValueAsString(content)).addValue("revision", revision instanceof Number n ? n.intValue() : -1), Integer.class);
        if (stored.isEmpty()) throw changed();
        return stored.getFirst();
    }

    static Problem changed() {
        return new Problem(HttpStatus.CONFLICT, "document_changed", "This document was changed in another window. Open it again to see the latest text.");
    }

    void addVersion(UUID userId, UUID draftId, String reason) {
        jdbc.update("insert into docs.draft_versions(draft_id, version_no, reason, title, content, created_by, file_no) select draft_id, 1 + coalesce((select max(version_no) from docs.draft_versions v where v.draft_id = d.draft_id), 0), :reason, title, content, :user, file_no from docs.drafts d where draft_id = :id",
                Map.of("id", draftId, "reason", reason, "user", userId));
    }

    public List<Map<String, Object>> versions(UUID userId, UUID draftId) {
        requireInsider(userId, draftId);
        return jdbc.queryForList("select v.version_no \"no\", v.reason, u.display_name author, to_char(v.created_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') \"time\" from docs.draft_versions v join iam.users u on u.user_id = v.created_by where v.draft_id = :id order by v.version_no desc", Map.of("id", draftId));
    }

    public Map<String, Object> version(UUID userId, UUID draftId, int no) {
        requireInsider(userId, draftId);
        return Map.of("no", no, "content", versionContent(draftId, no));
    }

    /** The history of a draft is not for everyone who can read the approved document. */
    private Draft requireInsider(UUID userId, UUID draftId) {
        Draft d = open(userId, draftId);
        if (!isWriter(userId, d) && !isReviewer(userId, d) && !userId.equals(d.reviewer())) throw new Problem(HttpStatus.NOT_FOUND, "draft_not_found", "Draft not found");
        return d;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> versionContent(UUID draftId, int no) {
        return jdbc.queryForList("select content::text from docs.draft_versions where draft_id = :id and version_no = :no", Map.of("id", draftId, "no", no), String.class).stream().findFirst().map(c -> (List<Map<String, Object>>) json.readValue(c, List.class))
                .orElseThrow(() -> new Problem(HttpStatus.NOT_FOUND, "version_not_found", "Version not found"));
    }

    /** data: reason ("saved" by the user, or "ai" after the AI has written). */
    @Transactional
    public void saveVersion(UUID userId, UUID draftId, Map<String, Object> data) {
        Draft d = requireEditor(userId, draftId);
        String reason = "ai".equals(data.get("reason")) ? "ai" : "saved";
        addVersion(userId, draftId, reason);
        audit.record(userId, "edit_draft", "document_draft", draftId, d.caseId(), null, Map.of("version", reason, "revision", d.revision()), "Version saved");
    }

    /** The present text becomes a version first, so nothing is lost. */
    @Transactional
    public void restore(UUID userId, UUID draftId, int no, Map<String, Object> data) {
        Draft d = requireEditor(userId, draftId);
        List<Map<String, Object>> content = versionContent(draftId, no);
        addVersion(userId, draftId, "before_restore");
        store(d, d.title(), content, data.get("revision"));
        // The text belongs to the Word file of that time.
        jdbc.update("update docs.drafts set file_no = (select file_no from docs.draft_versions where draft_id = :id and version_no = :no) where draft_id = :id", Map.of("id", draftId, "no", no));
        addVersion(userId, draftId, "restored");
        audit.record(userId, "restore_draft_version", "document_draft", draftId, d.caseId(), null, Map.of("version", no), "Older version restored");
    }

    // ---------- The AI ----------

    /** Everything that is needed before the first word is sent to the browser, so that a refusal is a normal error. */
    record Work(Draft draft, UUID userId, String what, java.util.function.Function<Consumer<Sentence>, Result> run) {
    }

    Work writeSection(UUID userId, UUID draftId, String key) {
        Draft d = requireEditor(userId, draftId);
        DraftText.Section section = sectionsOf(d).stream().filter(s -> s.key().equals(key)).findFirst().orElseThrow(() -> new Problem(HttpStatus.NOT_FOUND, "section_not_in_document", "This document has no such section"));
        Details c = records.read(d.caseId());
        String topic = section.topic() + (d.type() == DraftType.OTHER_DOCUMENT ? ": " + d.request() : "");
        return new Work(d, userId, key, onSentence -> {
            List<Source> sources = new ArrayList<>(List.of(new Source(null, CASE_RECORD, null, c.text(d.type() == DraftType.PRESS_NOTE))));
            sources.addAll(writer.passages(userId, sourceDocuments(draftId), topic + (d.request() == null ? "" : ". " + d.request())));
            String others = Blocks.all(d.content().stream().filter(b -> b.get("key") != null && !key.equals(b.get("key"))).toList());
            return writer.write(topic, d.request(), others, section.sentences(), sources, roles(c), check.allowed(d.type(), c), onSentence);
        });
    }

    /** What could go into one blank, "[To be completed: what]". First from the case record, and only if it has nothing, from the papers with AI. */
    Work suggest(UUID userId, UUID draftId, String what) {
        Draft d = requireEditor(userId, draftId);
        if (what == null || !Blocks.unfinished(Blocks.all(d.content())).contains(Blocks.toBeCompleted(what))) throw new Problem(HttpStatus.NOT_FOUND, "blank_not_in_document", "This blank is not in the document any more");
        if (DraftText.DECISIONS.contains(what)) throw new Problem(HttpStatus.BAD_REQUEST, "blank_for_officer", "Only an officer can decide this. The AI makes no suggestion.");
        Details c = records.read(d.caseId());
        return new Work(d, userId, "blank", onSentence -> {
            List<Sentence> known = switch (what) {
                case DraftText.WITNESS -> witnesses(c, writer.passages(userId, sourceDocuments(draftId), null), Objects.toString(d.request(), ""));
                case DraftText.PLACE -> c.value("unit").map(u -> new Sentence(u, List.of(new Found(null, CASE_RECORD, null, "Unit: " + u, false)))).stream().toList();
                default -> List.of();
            };
            known.forEach(onSentence);
            if (!known.isEmpty()) return new Result("written", known.size(), 0);
            List<Source> sources = new ArrayList<>(List.of(new Source(null, CASE_RECORD, null, c.text(d.type() == DraftType.PRESS_NOTE))));
            sources.addAll(writer.passages(userId, sourceDocuments(draftId), what + (d.request() == null ? "" : ". " + d.request())));
            return writer.find(what, d.request(), sources, check.allowed(d.type(), c), onSentence);
        });
    }

    /** "Witness 5: owner of a shop" in a paper, and the witnesses in the case record. Those the user asked for come first. */
    private static List<Sentence> witnesses(Details c, List<Source> papers, String request) {
        Map<String, Sentence> found = new LinkedHashMap<>();
        c.witnesses().forEach(w -> found.put(w, new Sentence(w, List.of(new Found(null, CASE_RECORD, null, "Witness: " + w, false)))));
        for (Source paper : papers)
            for (String line : paper.text().split("\\n+")) {
                Matcher witness = WITNESS_LINE.matcher(line.strip());
                if (witness.matches()) found.putIfAbsent(witness.group(1), new Sentence(line.strip(), List.of(new Found(paper.documentId(), paper.title(), paper.page(), line.strip(), false))));
            }
        return found.entrySet().stream().sorted(Comparator.comparing(e -> !Pattern.compile("(?i)\\b" + Pattern.quote(e.getKey()) + "\\b").matcher(request).find())).limit(8).map(Map.Entry::getValue).toList();
    }

    /** data: action (rewrite, shorten or expand), text, and sentences: the IDs of AI sentences in that text, which keep their sources. */
    Work change(UUID userId, UUID draftId, Map<String, Object> data) {
        Draft d = requireEditor(userId, draftId);
        Change change = Arrays.stream(Change.values()).filter(a -> a.name().equalsIgnoreCase(String.valueOf(data.get("action")))).findFirst().orElseThrow(() -> new Problem(HttpStatus.BAD_REQUEST, "choose_text", "Select the text to change first"));
        String text = Objects.toString(data.get("text"), "").strip();
        if (text.isEmpty()) throw new Problem(HttpStatus.BAD_REQUEST, "choose_text", "Select the text to change first");
        if (text.length() > 3000) throw new Problem(HttpStatus.BAD_REQUEST, "choose_less_text", "Select at most 3,000 characters");
        if (!Blocks.unfinished(text).isEmpty()) throw new Problem(HttpStatus.BAD_REQUEST, "text_unfinished", "Fill in [To be completed] first. The AI must not guess what is missing.");
        Details c = records.read(d.caseId());
        List<Found> earlier = new ArrayList<>();
        if (data.get("sentences") instanceof List<?> ids && !ids.isEmpty())
            jdbc.query("select sources::text from docs.draft_sentences where draft_id = :id and sentence_id::text in (:ids)", Map.of("id", draftId, "ids", ids.stream().limit(200).map(String::valueOf).toList()), r -> {
                earlier.addAll(Arrays.asList(json.readValue(r.getString(1), Found[].class)));
            });
        return new Work(d, userId, change.name().toLowerCase(Locale.ROOT), onSentence -> {
            List<Source> sources = new ArrayList<>();
            if (change == Change.EXPAND) {
                sources.addAll(writer.passages(userId, sourceDocuments(draftId), text));
                sources.add(Math.min(2, sources.size()), new Source(null, CASE_RECORD, null, c.text(d.type() == DraftType.PRESS_NOTE)));
            }
            return writer.change(change, text, sources, roles(c), check.allowed(d.type(), c), s -> {
                // The user's own text is not a source. What it was based on is.
                List<Found> found = s.sources().stream().flatMap(f -> f.documentId() == null && f.title().isEmpty() && !earlier.isEmpty() ? earlier.stream() : java.util.stream.Stream.of(f)).distinct().limit(4).toList();
                onSentence.accept(new Sentence(s.text(), found));
            });
        });
    }

    /** The papers often say "office assistant" where the case record has a name. */
    static Map<String, List<String>> roles(Details c) {
        Map<String, List<String>> roles = new LinkedHashMap<>();
        roles.put("accused", c.accused().stream().flatMap(a -> java.util.stream.Stream.of(a.name(), a.designation())).filter(Objects::nonNull).toList());
        roles.put("complainant", c.complainants());
        roles.put("investigator", c.value("officer").stream().toList());
        return roles;
    }

    private Set<UUID> sourceDocuments(UUID draftId) {
        return new LinkedHashSet<>(jdbc.queryForList("select document_id from docs.draft_documents where draft_id = :id union select e.document_id from docs.draft_evidence x join docs.evidence_items e using (evidence_id) where x.draft_id = :id and e.document_id is not null and e.set_aside_at is null and e.custody_status <> 'withdrawn'",
                Map.of("id", draftId), UUID.class));
    }

    String keepSentence(UUID draftId, Sentence s) {
        return jdbc.queryForObject("insert into docs.draft_sentences(draft_id, text, sources) values (:draft, :text, cast(:sources as jsonb)) returning sentence_id::text", Map.of("draft", draftId, "text", s.text(), "sources", json.writeValueAsString(s.sources())), String.class);
    }

    void recordAi(Work work, String outcome, int sentences, int removed) {
        jdbc.update("insert into ai.interactions(case_id, user_id, request_type, status, started_at, finished_at, model_name) values (:case, :user, 'acms_document_draft', 'completed', now(), now(), 'configured-ollama')", Map.of("case", work.draft().caseId(), "user", work.userId()));
        audit.record(work.userId(), "ai_draft", "document_draft", work.draft().id(), work.draft().caseId(), null, Map.of("part", work.what(), "outcome", outcome, "sentences", sentences, "removed", removed), "AI text for a document. The text is not in the audit log.");
    }

    // ---------- Checking and files ----------

    List<DraftCheck.Finding> findings(UUID userId, Draft d) {
        Map<String, String> documents = new LinkedHashMap<>();
        Set<UUID> ids = sourceDocuments(d.id());
        if (!ids.isEmpty()) jdbc.query(CaseAccess.WITH_VISIBLE_CASES + "select o.title, t.text_content from docs.documents o join visible_cases using (case_id) join docs.text_chunks t on t.document_version_id = o.current_version_id where o.document_id in (:ids) and o.status = 'active' order by o.title, t.chunk_no",
                Map.of("userId", userId, "ids", ids), r -> {
                    documents.merge(r.getString(1), r.getString(2), (a, b) -> a + "\n" + b);
                });
        List<String> people = jdbc.queryForList("select display_name from iam.users where user_id in (:ids)", Map.of("ids", java.util.stream.Stream.of(userId, d.author(), d.sentBy(), d.reviewer()).filter(Objects::nonNull).toList()), String.class);
        List<Map<String, Object>> content = new ArrayList<>(d.content());
        // Headers, text boxes and notes of the Word file are read too, so that nothing hides there.
        String fixed = d.fileNo() == null ? "" : WordTemplate.fixedText(layout(d));
        if (!fixed.isEmpty()) {
            Map<String, Object> block = Blocks.text("heading", fixed);
            block.put("id", FIXED);
            content.add(block);
        }
        List<DraftCheck.Finding> found = new ArrayList<>(check.run(d.type(), content, records.read(d.caseId()), d.seen(), documents, people, List.of(CaseRecord.day(d.createdAt().atZoneSameInstant(FieldReader.INDIA).toLocalDate()), CaseRecord.day(LocalDate.now(clock.withZone(FieldReader.INDIA))))));
        found.replaceAll(f -> FIXED.equals(f.blockId()) ? new DraftCheck.Finding(f.code(), null, f.text(), f.expected(), f.blocks()) : f);
        if (d.fileNo() != null) for (Map<String, Object> block : d.content()) for (Matcher m = TemplateFields.ANY.matcher(Blocks.plain(block)); m.find(); )
            if (!TemplateFields.isLate(TemplateFields.code(m.group().replaceAll("[{}]", "")))) found.add(new DraftCheck.Finding("unfinished", (String) block.get("id"), m.group(), null, "send"));
        signatureInText(d).ifPresent(block -> found.add(new DraftCheck.Finding("signature_in_text", (String) block.get("id"), Blocks.plain(block).lines().findFirst().orElse(""), null, "send")));
        return found;
    }

    /** A last paragraph that begins with the name of a user. Names are printed only after that person has agreed, see DraftSigning. */
    private Optional<Map<String, Object>> signatureInText(Draft d) {
        if (d.content().isEmpty() || !"paragraph".equals(d.content().getLast().get("type"))) return Optional.empty();
        String first = Blocks.plain(d.content().getLast()).strip().lines().findFirst().orElse("").strip().replaceAll("[.,]+$", "");
        return first.isEmpty() || jdbc.queryForList("select 1 from iam.users where lower(display_name) = lower(:name) limit 1", Map.of("name", first)).isEmpty() ? Optional.empty() : Optional.of(d.content().getLast());
    }

    /** Older drafts have the name of the author as their last paragraph. */
    void dropOldSignature(Draft d) {
        if (d.fileNo() != null) return;
        signatureInText(d).ifPresent(block -> jdbc.update("update docs.drafts set content = cast(:content as jsonb), revision = revision + 1, updated_at = now() where draft_id = :id",
                Map.of("id", d.id(), "content", json.writeValueAsString(d.content().subList(0, d.content().size() - 1)))));
    }

    public List<DraftCheck.Finding> check(UUID userId, UUID draftId) {
        return findings(userId, requireInsider(userId, draftId));
    }

    /** The user has read what changed in the case, so the warning ends. */
    @Transactional
    public void caseSeen(UUID userId, UUID draftId) {
        Draft d = requireEditor(userId, draftId);
        Map<String, Object> now = records.read(d.caseId()).seen();
        jdbc.update("update docs.drafts set case_seen = cast(:seen as jsonb) where draft_id = :id", Map.of("id", draftId, "seen", json.writeValueAsString(now)));
        audit.record(userId, "draft_case_seen", "document_draft", draftId, d.caseId(), d.seen(), now, "The writer has read what changed in the case");
    }

    /** The signatory neither wrote this document nor decides about it, and has not agreed yet. */
    boolean awaitsSignatory(UUID userId, Draft d) {
        return d.status().equals("in_review") && userId.equals(d.signatory()) && !d.signatoryConfirmed() && !userId.equals(d.author()) && !isReviewer(userId, d);
    }

    /** signature: name and rank, or null as long as the signatory has not agreed. */
    byte[] word(Draft d, String documentNo, String signature) {
        // While it can still be changed, the file has the place of the name and not the name, so that it can be uploaded again.
        if (d.fileNo() != null) return WordTemplate.write(layout(d), d.content(), documentNo, d.open() ? null : signature);
        List<Map<String, Object>> content = new ArrayList<>(d.content());
        // Documents approved before there was a signatory have the name in their text.
        if (signature != null || documentNo == null) content.add(Blocks.text("paragraph", signature == null ? "Signatory: not confirmed yet" : signature));
        return word.write(content, documentNo);
    }
}
