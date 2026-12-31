package in.ac.ap.acms.registration;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.workflow.WorkflowService;
import in.ac.ap.acms.registration.CaseForm.Field;
import in.ac.ap.acms.registration.CaseForm.Kind;
import in.ac.ap.acms.registration.FormReader.Accused;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.sql.Types;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/** Drafts, checks, submission and later editing of registered cases. Every method takes the signed-in user and applies the access rules itself. */
@Service
public class RegistrationService {
    private static final int MAX_DRAFT = 200_000;
    private static final String OFFICERS = CaseAccess.REGISTERING_OFFICERS;

    private final NamedParameterJdbcTemplate jdbc;
    private final CaseAccess access;
    private final Numbers numbers;
    private final AuditLog audit;
    private final WorkflowService workflow;
    private final ObjectMapper json;
    private final Clock clock;

    public RegistrationService(NamedParameterJdbcTemplate jdbc, CaseAccess access, Numbers numbers, AuditLog audit, WorkflowService workflow, ObjectMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.numbers = numbers;
        this.audit = audit;
        this.workflow = workflow;
        this.json = json;
        this.clock = clock;
    }

    /** What the form needs: the field definitions and the lists to choose from. */
    public Map<String, Object> options(UUID userId) {
        Optional<UUID> unit = access.registrationUnit(userId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("canRegister", unit.isPresent());
        result.put("unit", unit.map(id -> jdbc.queryForObject("select unit_name from org.units where unit_id = :id", Map.of("id", id), String.class)).orElse(null));
        result.put("today", LocalDate.now(clock.withZone(FormReader.INDIA)).toString());
        Map<String, String> names = jdbc.queryForList("select code, name from ref.case_types where is_active", Map.of()).stream()
                .collect(Collectors.toMap(r -> (String) r.get("code"), r -> (String) r.get("name")));
        result.put("types", Arrays.stream(CaseForm.values()).filter(f -> names.containsKey(f.name())).map(f -> Map.of(
                "code", f.name(), "name", names.get(f.name()), "complaintRequired", f.complaintRequired, "accusedRequired", f.accusedRequired,
                "sectionsRequired", f.sectionsRequired, "incidentRequired", f.incidentRequired, "canLeadToCase", f.canLeadToCase(), "fields", f.fields)).toList());
        for (String type : List.of("complaint_source", "district", "confidentiality", "legal_section"))
            result.put(type, jdbc.queryForList("select code, label from ref.lookup_values where lookup_type = :type and locale = 'en' and is_active order by sort_order, label", Map.of("type", type)));
        result.put("departments", jdbc.queryForList("select department_id::text code, name label from org.departments where is_active order by name", Map.of()));
        // Registration offers officers of the user's own unit.
        result.put("officers", jdbc.queryForList("select o.user_id::text code, o.display_name || ' · ' || n.unit_name label, o.home_unit_id = cast(:unit as uuid) \"sameUnit\" from " + OFFICERS
                + " o join org.units n on n.unit_id = o.home_unit_id order by o.display_name", new MapSqlParameterSource().addValue("unit", unit.map(UUID::toString).orElse(null), Types.VARCHAR)));
        return result;
    }

    // ---------- Drafts ----------

    public List<Map<String, Object>> drafts(UUID userId) {
        return jdbc.queryForList("""
                select d.draft_id::text id, t.name type, coalesce(left(d.data ->> 'summary', 80), '') summary,
                       to_char(d.updated_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') updated
                from casework.registration_drafts d join ref.case_types t on t.code = d.case_type
                where d.created_by = :user and d.submitted_case_id is null and d.discarded_at is null order by d.updated_at desc
                """, Map.of("user", userId));
    }

    public Map<String, Object> openDraft(UUID userId, UUID draftId) {
        return draftForBrowser(ownDraft(userId, draftId));
    }

    @Transactional
    public Map<String, Object> createDraft(UUID userId, Map<String, Object> data, UUID originCaseId) {
        requireRegistrar(userId);
        CaseForm form = formOf(data);
        if (originCaseId != null) requireOrigin(userId, originCaseId);
        UUID id = jdbc.queryForObject("""
                insert into casework.registration_drafts(created_by, case_type, data, origin_case_id)
                values (:user, :type, cast(:data as jsonb), cast(:origin as uuid)) returning draft_id
                """, new MapSqlParameterSource("user", userId).addValue("type", form.name()).addValue("data", write(data))
                .addValue("origin", originCaseId == null ? null : originCaseId.toString(), Types.VARCHAR), UUID.class);
        audit.record(userId, "create", "registration_draft", id, null, null, data, "Draft saved");
        return openDraft(userId, id);
    }

    @Transactional
    public Map<String, Object> saveDraft(UUID userId, UUID draftId, int version, Map<String, Object> data) {
        requireRegistrar(userId);
        CaseForm form = formOf(data);
        Map<String, Object> draft = ownDraft(userId, draftId);
        requireOpen(draft, version);
        Map<String, Object> before = read(draft);
        jdbc.update("update casework.registration_drafts set case_type = :type, data = cast(:data as jsonb), version = version + 1, updated_at = now() where draft_id = :id",
                Map.of("type", form.name(), "data", write(data), "id", draftId));
        if (!before.equals(json.readValue(write(data), Map.class))) audit.record(userId, "update", "registration_draft", draftId, null, before, data, "Draft saved");
        return openDraft(userId, draftId);
    }

    @Transactional
    public void discardDraft(UUID userId, UUID draftId) {
        Map<String, Object> draft = ownDraft(userId, draftId);
        if (draft.get("submitted_case_id") != null) throw new Problem(HttpStatus.CONFLICT, "draft_submitted", "This draft was already submitted");
        jdbc.update("update casework.registration_drafts set discarded_at = now() where draft_id = :id", Map.of("id", draftId));
        audit.record(userId, "discard", "registration_draft", draftId, null, read(draft), null, "Draft discarded");
    }

    /** Locks the draft, so a double click or two open tabs cannot submit it twice. Another user's draft looks like a missing one. */
    private Map<String, Object> ownDraft(UUID userId, UUID draftId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select draft_id, case_type, data::text as data, origin_case_id, version, submitted_case_id from casework.registration_drafts
                where draft_id = :id and created_by = :user and discarded_at is null for update
                """, Map.of("id", draftId, "user", userId));
        if (rows.isEmpty()) throw new Problem(HttpStatus.NOT_FOUND, "draft_not_found", "Draft not found");
        return rows.getFirst();
    }

    private static void requireOpen(Map<String, Object> draft, int version) {
        if (draft.get("submitted_case_id") != null) throw new Problem(HttpStatus.CONFLICT, "draft_submitted", "This draft was already submitted");
        if ((Integer) draft.get("version") != version)
            throw new Problem(HttpStatus.CONFLICT, "draft_changed", "This draft was changed in another window. Open it again from the case register.");
    }

    private Map<String, Object> draftForBrowser(Map<String, Object> draft) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", draft.get("draft_id").toString());
        result.put("version", draft.get("version"));
        result.put("submitted", draft.get("submitted_case_id") != null);
        result.put("originCaseId", draft.get("origin_case_id") == null ? null : draft.get("origin_case_id").toString());
        result.put("data", read(draft));
        return result;
    }

    // ---------- Checking ----------

    /** Everything the review step shows. With a caseId, checks an edit of that case instead of a new registration. */
    public Map<String, Object> check(UUID userId, Map<String, Object> data, UUID originCaseId, UUID caseId) {
        if (caseId != null) access.requireEditor(userId, caseId);
        else requireRegistrar(userId);
        if (originCaseId != null) requireOrigin(userId, originCaseId);
        FormReader form = new FormReader(caseId == null ? formOf(data) : formOfCase(caseId), data, caseId == null, originCaseId != null, clock);
        checkChoices(userId, form, caseId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("errors", form.errors);
        result.put("calculation", form.assetCalculation());
        result.put("warnings", form.warnings());
        result.put("duplicates", duplicates(userId, form, caseId));
        return result;
    }

    /** Values that must come from a list, checked against the live lists. An unchanged value on an existing case stays allowed. */
    private void checkChoices(UUID userId, FormReader form, UUID caseId) {
        Map<String, Object> current = caseId == null ? Map.of() : snapshot(caseId);
        lookup(form, "source", form.source, "complaint_source", current.get("source"));
        lookup(form, "district", form.district, "district", current.get("district"));
        Set<String> oldSections = caseId == null ? Set.of() : new HashSet<>(jdbc.queryForList(
                "select section_code from casework.case_legal_sections where case_id = :id", Map.of("id", caseId), String.class));
        for (String code : form.legalSections) if (!oldSections.contains(code)) lookup(form, "legalSections", code, "legal_section", null);
        for (int i = 0; i < form.accused.size(); i++) {
            UUID department = form.accused.get(i).departmentId();
            if (department != null && !exists("select 1 from org.departments where is_active and department_id = :id", Map.of("id", department)))
                form.errors.put("accused." + i + ".departmentId", "unknown_choice");
        }
        officer(userId, form, "officerId", form.officerId, caseId, current.get("officerId"));
        Map<?, ?> oldDetails = current.get("details") instanceof Map<?, ?> m ? m : Map.of();
        form.details.forEach((field, value) -> {
            if (field.kind() == Kind.OFFICER) officer(userId, form, "details." + field.name(), (UUID) value, caseId, oldDetails.get(field.name()));
            if (field.kind() == Kind.CONFIDENTIALITY) lookup(form, "details." + field.name(), (String) value, "confidentiality", oldDetails.get(field.name()));
        });
        if (form.complaint.id() != null && !exists(ComplaintService.VISIBLE_COMPLAINTS + "select 1 from visible_complaints where complaint_id = :id", Map.of("userId", userId, "id", form.complaint.id())))
            form.errors.put("complaint.id", "complaint_not_found");
    }

    private void lookup(FormReader form, String at, String code, String type, Object current) {
        if (code != null && !code.equals(current) && !exists("select 1 from ref.lookup_values where lookup_type = :type and locale = 'en' and is_active and code = :code", Map.of("type", type, "code", code)))
            form.errors.putIfAbsent(at, "unknown_choice");
    }

    private void officer(UUID userId, FormReader form, String at, UUID officer, UUID caseId, Object current) {
        if (officer == null || officer.toString().equals(current)) return;
        String sql = "select 1 from " + OFFICERS + " o where o.user_id = :id";
        boolean allowed = caseId != null ? exists(sql + " and o.home_unit_id = (select primary_unit_id from casework.cases where case_id = :case)", Map.of("id", officer, "case", caseId))
                : exists(sql + " and o.home_unit_id = :unit", Map.of("id", officer, "unit", requireRegistrar(userId)));
        if (!allowed) form.errors.put(at, "officer_not_allowed");
    }

    /**
     * Cases with the same complaint, or the same person in the same department or case type.
     * A match the user cannot open is only counted as "in another unit". A hidden Discreet Enquiry is not mentioned at all.
     */
    private Map<String, Object> duplicates(UUID userId, FormReader form, UUID caseId) {
        List<String> people = new ArrayList<>(form.accused.stream().map(Accused::name).filter(Objects::nonNull).map(RegistrationService::sameName).toList());
        if (form.detail("subject") instanceof String subject) people.add(sameName(subject));
        List<UUID> departments = form.accused.stream().map(Accused::departmentId).filter(Objects::nonNull).toList();
        List<Map<String, Object>> rows = jdbc.queryForList(CaseAccess.WITH_VISIBLE_CASES + """
                        , matches as (
                            select cc.case_id, 'complaint' reason from casework.case_complaints cc join casework.complaints m using (complaint_id)
                            where m.complaint_id = cast(:complaint as uuid) or (cast(:reference as text) is not null and lower(m.source_reference) = lower(:reference))
                            union
                            select p.case_id, 'person' from casework.case_parties p join casework.cases c using (case_id) join ref.case_types t using (case_type_id)
                            where p.role_in_case in ('accused', 'subject') and lower(regexp_replace(trim(p.person_name), '\\s+', ' ', 'g')) in (:people)
                              and (t.code = :type or p.department_id in (:departments))
                            union
                            select case_id, 'person' from casework.discreet_enquiry_details where lower(regexp_replace(trim(subject), '\\s+', ' ', 'g')) in (:people)
                        )
                        select c.case_id::text "caseId", c.case_no "caseNo", t.name category, m.reason, c.case_id in (select case_id from visible_cases) visible
                        from matches m join casework.cases c using (case_id) join ref.case_types t using (case_type_id)
                        where c.import_undone_at is null and (cast(:self as uuid) is null or c.case_id <> cast(:self as uuid))
                          and (t.code <> 'DISCREET_ENQUIRY' or c.case_id in (select case_id from visible_cases))
                        order by c.case_no limit 50
                        """, new MapSqlParameterSource("userId", userId).addValue("type", form.form.name())
                .addValue("people", people.isEmpty() ? List.of("") : people).addValue("departments", departments.isEmpty() ? List.of(new UUID(0, 0)) : departments)
                .addValue("complaint", form.complaint.id() == null ? null : form.complaint.id().toString(), Types.VARCHAR)
                .addValue("reference", form.complaint.reference(), Types.VARCHAR).addValue("self", caseId == null ? null : caseId.toString(), Types.VARCHAR));
        List<Map<String, Object>> open = rows.stream().filter(r -> (Boolean) r.get("visible")).peek(r -> r.remove("visible")).toList();
        return Map.of("cases", open, "inOtherUnits", open.size() < rows.size());
    }

    private static String sameName(String name) {
        return name.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    // ---------- Complaints ----------

    public List<Map<String, Object>> findComplaints(UUID userId, String query) {
        requireRegistrar(userId);
        String like = "%" + query.strip().replaceAll("([\\\\%_])", "\\\\$1") + "%";
        return jdbc.queryForList(ComplaintService.VISIBLE_COMPLAINTS + """
                select m.complaint_id::text id, m.complaint_no "complaintNo", coalesce(r.receipt_no, '') "receiptNo", coalesce(m.source_reference, '') reference,
                       (m.received_at at time zone 'Asia/Kolkata')::date::text "receivedOn", left(coalesce(m.summary, m.allegation, ''), 200) summary,
                       exists (select 1 from casework.case_complaints l where l.complaint_id = m.complaint_id) linked
                from visible_complaints m
                left join lateral (select receipt_no from casework.receipts r where r.complaint_id = m.complaint_id order by received_at limit 1) r on true
                where concat_ws(' ', m.complaint_no, r.receipt_no, m.source_reference, m.summary, m.allegation) ilike :query
                order by m.received_at desc, m.complaint_no desc limit 20
                """, Map.of("userId", userId, "query", like));
    }

    // ---------- Submitting ----------

    @Transactional
    public Map<String, Object> submit(UUID userId, UUID draftId, int version, boolean acknowledged) {
        Map<String, Object> draft = ownDraft(userId, draftId);
        if (draft.get("submitted_case_id") != null) return submitted(userId, (UUID) draft.get("submitted_case_id"));
        requireOpen(draft, version);
        UUID unit = requireRegistrar(userId);
        UUID origin = (UUID) draft.get("origin_case_id");
        if (origin != null) requireOrigin(userId, origin);
        Map<String, Object> data = read(draft);
        FormReader form = new FormReader(formOf(data), data, true, origin != null, clock);
        checkChoices(userId, form, null);
        stopIfNotReady(userId, form, null, acknowledged);

        int year = LocalDate.now(clock.withZone(FormReader.INDIA)).getYear();
        // Numbers are always taken in the same order, so two submissions cannot block each other.
        String caseNo = numbers.next(Numbers.Series.CASE, year);
        UUID typeId = jdbc.queryForObject("select case_type_id from ref.case_types where code = :code", Map.of("code", form.form.name()), UUID.class);
        UUID stageId = jdbc.queryForObject("select stage_id from ref.lifecycle_stages where code = 'CASE_REGISTRATION'", Map.of(), UUID.class);
        UUID caseId = jdbc.queryForObject("""
                insert into casework.cases(case_no, case_type_id, primary_unit_id, department_id, registered_at, current_stage_id, status, priority, title, summary, case_attributes, created_by, updated_by)
                values (:no, :type, :unit, cast(:department as uuid), now(), :stage, 'registered', :priority, :title, :summary, '{"source": "ACMS UI"}', :user, :user) returning case_id
                """, new MapSqlParameterSource("no", caseNo).addValue("type", typeId).addValue("unit", unit).addValue("stage", stageId).addValue("priority", form.priority)
                .addValue("department", form.accused.isEmpty() ? null : form.accused.getFirst().departmentId().toString(), Types.VARCHAR)
                .addValue("title", title(form.summary)).addValue("summary", form.summary).addValue("user", userId), UUID.class);
        saveDetails(userId, caseId, form);
        assign(userId, caseId, unit, form.officerId, "Suggested during case registration");
        linkComplaint(userId, caseId, unit, form, year);
        if (origin != null) {
            jdbc.update("insert into casework.case_links(from_case_id, to_case_id, linked_by) values (:from, :to, :user)", Map.of("from", origin, "to", caseId, "user", userId));
            audit.record(userId, "link", "case", origin, origin, null, Map.of("ledToCase", caseNo), "A new case was registered from this record");
        }
        Map<String, Object> ids = Map.of("case", caseId, "type", typeId, "stage", stageId, "officer", form.officerId, "unit", unit, "user", userId, "no", caseNo);
        jdbc.update("""
                insert into workflow.case_stages(case_id, step_id, stage_id, status, started_at, due_at, owner_user_id, owner_unit_id)
                select :case, d.step_id, :stage, 'in_progress', now(), now() + d.default_sla, :officer, :unit from (select 1) one
                left join lateral (select s.step_id, s.default_sla from workflow.definition_steps s join workflow.definitions w on w.workflow_id = s.workflow_id
                               where s.stage_id = :stage and (w.applies_to_case_type_id = :type or w.applies_to_case_type_id is null) and w.is_active
                               order by (w.applies_to_case_type_id is null), w.version desc, w.code limit 1) d on true
                """, ids);
        jdbc.update("""
                insert into workflow.events(case_id, event_type, to_status, actor_id, reason, details)
                values (:case, 'case_registered', 'in_progress', :user, 'Registered from ACMS UI', jsonb_build_object('case_no', cast(:no as text)))
                """, ids);
        // The draft's content is cleared: the case now holds it, under the case's own access rules.
        jdbc.update("update casework.registration_drafts set submitted_case_id = :case, data = '{}', updated_at = now() where draft_id = :draft", Map.of("case", caseId, "draft", draftId));
        Map<String, Object> after = snapshot(caseId);
        after.put("caseNo", caseNo);
        audit.record(userId, "submit", "case", caseId, caseId, null, after, "Case registered");
        return submitted(userId, caseId);
    }

    @Transactional
    public void update(UUID userId, UUID caseId, String version, Map<String, Object> data, boolean acknowledged) {
        access.requireEditor(userId, caseId);
        access.requireNotAwaitingClosure(caseId);
        jdbc.queryForList("select 1 from casework.cases where case_id = :id for update", Map.of("id", caseId));
        Map<String, Object> before = snapshot(caseId);
        if (!Objects.equals(version, before.get("version")))
            throw new Problem(HttpStatus.CONFLICT, "case_changed", "Someone else changed this case. Open it again to see the latest details.");
        FormReader form = new FormReader(formOfCase(caseId), data, false, false, clock);
        checkChoices(userId, form, caseId);
        boolean newOfficer = form.officerId != null && !form.officerId.toString().equals(before.get("officerId"));
        if (newOfficer && !isSuggestion(caseId)) form.errors.put("officerId", "use_assignment");
        stopIfNotReady(userId, form, caseId, acknowledged);

        jdbc.update("update casework.cases set summary = :summary, priority = :priority, updated_at = clock_timestamp(), updated_by = :user where case_id = :id",
                Map.of("summary", form.summary, "priority", form.priority, "user", userId, "id", caseId));
        saveDetails(userId, caseId, form);
        if (newOfficer) suggest(userId, caseId, form.officerId);
        Map<String, Object> after = snapshot(caseId);
        before.remove("version");
        after.remove("version");
        audit.record(userId, "update", "case", caseId, caseId, before, after, "Case details updated");
    }

    /**
     * Changes single fields (PATCH /api/cases/{id}) by the form's own rules. The stage and status are left to WorkflowService.
     * Unlike the form it does not ask for the other required fields, because cases from before the form do not have them.
     */
    @Transactional
    public void change(UUID userId, UUID caseId, Map<String, Object> data) {
        access.requireEditor(userId, caseId);
        access.requireNotAwaitingClosure(caseId);
        if (data.containsKey("status") || data.containsKey("stage"))
            throw new Problem(HttpStatus.BAD_REQUEST, "use_workflow", "The stage and status can only be changed through the workflow");
        for (String key : data.keySet())
            if (!Set.of("priority", "description", "officer").contains(key)) throw new Problem(HttpStatus.BAD_REQUEST, "field_not_editable", "This field cannot be changed here: " + key, Map.of("field", key));
        jdbc.queryForList("select 1 from casework.cases where case_id = :id for update", Map.of("id", caseId));
        Map<String, Object> before = snapshot(caseId);

        FieldReader form = new FieldReader(clock);
        String priority = data.containsKey("priority") ? form.priority("priority", data.get("priority"), true) : (String) before.get("priority");
        String summary = data.containsKey("description") ? form.text("description", data.get("description"), true, FieldReader.LONG_TEXT) : (String) before.get("summary");
        String officerId = (String) before.get("officerId");
        if (data.containsKey("officer")) {
            String name = form.text("officer", data.get("officer"), true, 200);
            if (name != null && !name.equals(before.get("officerName"))) {
                // Two officers can have the same name. Then only the form, which uses their IDs, can choose between them.
                List<String> found = jdbc.queryForList("select o.user_id::text from " + OFFICERS + " o where o.display_name = :name and o.home_unit_id = (select primary_unit_id from casework.cases where case_id = :id)", Map.of("name", name, "id", caseId), String.class);
                if (found.size() != 1) form.errors.put("officer", "officer_not_allowed");
                else if (!isSuggestion(caseId)) form.errors.put("officer", "use_assignment");
                else officerId = found.getFirst();
            }
        }
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);

        jdbc.update("update casework.cases set summary = :summary, priority = :priority, updated_at = clock_timestamp(), updated_by = :user where case_id = :id",
                new MapSqlParameterSource("summary", summary).addValue("priority", priority).addValue("user", userId).addValue("id", caseId));
        if (!Objects.equals(officerId, before.get("officerId"))) suggest(userId, caseId, UUID.fromString(officerId));
        Map<String, Object> after = snapshot(caseId);
        before.remove("version");
        after.remove("version");
        audit.record(userId, "update", "case", caseId, caseId, before, after, "Case details updated");
    }

    /** Only a suggestion can be changed here. Once a senior officer has confirmed it, AssignmentService does it. */
    private boolean isSuggestion(UUID caseId) {
        return !exists("select 1 from casework.case_assignments where case_id = :id and effective_to is null and status = 'active' and not is_suggestion", Map.of("id", caseId));
    }

    /** Replaces the suggested officer. Access moves with it immediately. */
    private void suggest(UUID userId, UUID caseId, UUID officerId) {
        UUID unit = jdbc.queryForList("select primary_unit_id from casework.cases where case_id = :id", Map.of("id", caseId), UUID.class).getFirst();
        jdbc.update("update casework.case_assignments set effective_to = now(), status = 'replaced' where case_id = :id and effective_to is null and status = 'active'", Map.of("id", caseId));
        assign(userId, caseId, unit, officerId, "Suggested before confirmation");
    }

    private void stopIfNotReady(UUID userId, FormReader form, UUID caseId, boolean acknowledged) {
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        Map<String, Object> duplicates = duplicates(userId, form, caseId);
        boolean warn = !form.warnings().isEmpty() || (Boolean) duplicates.get("inOtherUnits") || !((List<?>) duplicates.get("cases")).isEmpty();
        if (warn && !acknowledged)
            throw new InvalidForm(409, Map.of("code", "check_warnings", "message", "Please check the warnings first", "needsConfirmation", true, "warnings", form.warnings(), "duplicates", duplicates));
    }

    private Map<String, Object> submitted(UUID userId, UUID caseId) {
        return Map.of("caseId", caseId.toString(), "caseNo", jdbc.queryForObject("select case_no from casework.cases where case_id = :id", Map.of("id", caseId), String.class),
                "canOpen", access.canReadCase(userId, caseId));
    }

    private void assign(UUID userId, UUID caseId, UUID unit, UUID officerId, String reason) {
        jdbc.update("""
                insert into casework.case_assignments(case_id, user_id, assignment_role, assigned_unit_id, assigned_by, reason, is_suggestion)
                values (:case, :officer, 'investigating_officer', cast(:unit as uuid), :user, :reason, true)
                """, new MapSqlParameterSource("case", caseId).addValue("officer", officerId).addValue("unit", unit == null ? null : unit.toString(), Types.VARCHAR)
                .addValue("user", userId).addValue("reason", reason));
    }

    private void linkComplaint(UUID userId, UUID caseId, UUID unit, FormReader form, int year) {
        UUID complaintId = form.complaint.id();
        if (form.complaint.mode().equals("create")) {
            Map<String, Object> values = new HashMap<>();
            values.put("no", numbers.next(Numbers.Series.COMPLAINT, year));
            values.put("received", form.complaint.receivedOn().atStartOfDay(FormReader.INDIA).toOffsetDateTime());
            values.put("source", form.source);
            values.put("reference", form.complaint.reference());
            values.put("allegation", form.complaint.allegation());
            values.put("summary", title(form.complaint.allegation()));
            values.put("user", userId);
            values.put("unit", unit);
            complaintId = jdbc.queryForObject("""
                    insert into casework.complaints(complaint_no, received_at, source_type, source_reference, summary, allegation, submitted_by)
                    values (:no, :received, :source, :reference, :summary, :allegation, :user) returning complaint_id
                    """, new MapSqlParameterSource(values), UUID.class);
            values.put("complaint", complaintId);
            values.put("receipt", numbers.next(Numbers.Series.RECEIPT, year));
            jdbc.update("""
                    insert into casework.receipts(receipt_no, complaint_id, received_at, receiving_unit_id, received_by, status, notes)
                    values (:receipt, :complaint, :received, :unit, :user, 'registered', 'Created during case registration')
                    """, values);
        }
        if (complaintId == null) return;
        Map<String, Object> link = Map.of("case", caseId, "complaint", complaintId, "user", userId);
        jdbc.update("insert into casework.case_complaints(case_id, complaint_id, link_type, linked_by) values (:case, :complaint, 'originating', :user)", link);
        jdbc.update("insert into casework.case_receipts(case_id, receipt_id, link_type, linked_by) select :case, receipt_id, 'initial', :user from casework.receipts where complaint_id = :complaint", link);
    }

    private void saveDetails(UUID userId, UUID caseId, FormReader form) {
        jdbc.update("""
                insert into casework.case_registrations(case_id, source, source_details, district, incident_date, incident_place)
                values (:case, :source, :sourceDetails, :district, :incidentDate, :incidentPlace)
                on conflict (case_id) do update set source = excluded.source, source_details = excluded.source_details, district = excluded.district,
                    incident_date = excluded.incident_date, incident_place = excluded.incident_place
                """, new MapSqlParameterSource("case", caseId).addValue("source", form.source).addValue("sourceDetails", form.sourceDetails).addValue("district", form.district)
                .addValue("incidentDate", form.incidentDate, Types.DATE).addValue("incidentPlace", form.incidentPlace));

        // Rows this form wrote earlier are replaced. The audit log keeps the old values. Other parties on older cases are not touched.
        jdbc.update("delete from casework.case_parties where case_id = :case and role_in_case = 'accused'", Map.of("case", caseId));
        for (Accused person : form.accused)
            jdbc.update("""
                    insert into casework.case_parties(case_id, party_type, role_in_case, person_name, designation, department_id, created_by, created_at)
                    values (:case, 'public_servant', 'accused', :name, :designation, :department, :user, clock_timestamp())
                    """, Map.of("case", caseId, "name", person.name(), "designation", person.designation(), "department", person.departmentId(), "user", userId));

        Map<String, String> kept = new HashMap<>();
        jdbc.queryForList("select section_code, section_label from casework.case_legal_sections where case_id = :case", Map.of("case", caseId))
                .forEach(r -> kept.put((String) r.get("section_code"), (String) r.get("section_label")));
        jdbc.update("delete from casework.case_legal_sections where case_id = :case", Map.of("case", caseId));
        for (String code : form.legalSections)
            jdbc.update("""
                    insert into casework.case_legal_sections(case_id, section_code, section_label)
                    select :case, code, coalesce(cast(:kept as text), label) from ref.lookup_values where lookup_type = 'legal_section' and locale = 'en' and code = :code
                    """, new MapSqlParameterSource("case", caseId).addValue("code", code).addValue("kept", kept.get(code), Types.VARCHAR));

        MapSqlParameterSource values = new MapSqlParameterSource("case_id", caseId);
        form.details.forEach((field, value) -> {
            switch (field.kind()) {
                case DATE, PAST_DATE -> values.addValue(field.column(), value, Types.DATE);
                case DATE_TIME, PAST_DATE_TIME -> values.addValue(field.column(), value == null ? null : ((LocalDateTime) value).atZone(FormReader.INDIA).toOffsetDateTime(), Types.TIMESTAMP_WITH_TIMEZONE);
                case MONEY -> values.addValue(field.column(), value, Types.NUMERIC);
                default -> values.addValue(field.column(), value);
            }
        });
        List<String> columns = form.form.fields.stream().map(Field::column).toList();
        jdbc.update("insert into " + form.form.table + "(case_id, " + String.join(", ", columns) + ") values (:case_id, :" + String.join(", :", columns) + ") on conflict (case_id) do update set "
                + String.join(", ", columns.stream().map(c -> c + " = excluded." + c).toList()), values);
    }

    // ---------- Reading ----------

    /** The registration part of a case the user can open, in the shape the form uses, plus names for display. */
    public Map<String, Object> view(UUID userId, UUID caseId) {
        access.requireReader(userId, caseId);
        Map<String, Object> result = new LinkedHashMap<>();
        CaseForm form = CaseForm.of(typeCode(caseId)).orElse(null);
        result.put("registration", snapshot(caseId));
        result.put("fields", form == null ? List.of() : form.fields);
        result.put("oldNumber", jdbc.queryForList("select legacy_key from casework.cases where case_id = :id and legacy_source = 'import'", Map.of("id", caseId), String.class).stream().findFirst().orElse(null));
        result.put("canChangeOfficer", isSuggestion(caseId));
        result.put("canEdit", form != null && access.canEditCase(userId, caseId));
        result.put("canRegisterLinked", form != null && form.canLeadToCase() && endedWithNewCase(caseId) && access.registrationUnit(userId).isPresent());
        Map<String, Object> params = Map.of("userId", userId, "id", caseId);
        result.put("complaints", jdbc.queryForList(ComplaintService.VISIBLE_COMPLAINTS + """
                select m.complaint_id::text id, m.complaint_no "complaintNo", coalesce(string_agg(r.receipt_no, ', '), '') "receiptNo" from casework.case_complaints l join visible_complaints m using (complaint_id)
                left join casework.receipts r using (complaint_id) where l.case_id = :id group by m.complaint_id, m.complaint_no order by m.complaint_no
                """, params));
        result.put("linkedCases", jdbc.queryForList(CaseAccess.WITH_VISIBLE_CASES + """
                select c.case_id::text "caseId", c.case_no "caseNo", t.name category, l.from_case_id = :id "cameFromThis"
                from casework.case_links l join casework.cases c on c.case_id = case when l.from_case_id = :id then l.to_case_id else l.from_case_id end
                join visible_cases v on v.case_id = c.case_id join ref.case_types t using (case_type_id)
                where :id in (l.from_case_id, l.to_case_id) order by c.case_no
                """, params));
        return result;
    }

    private Map<String, Object> snapshot(UUID caseId) {
        Map<String, Object> id = Map.of("id", caseId);
        Map<String, Object> result = new LinkedHashMap<>(jdbc.queryForMap("""
                select t.code type, r.case_id is not null recorded, r.source, s.label "sourceName", r.source_details "sourceDetails", r.district, d.label "districtName",
                       r.incident_date::text "incidentDate", r.incident_place "incidentPlace", c.summary, c.priority, c.updated_at::text "version"
                from casework.cases c join ref.case_types t using (case_type_id) left join casework.case_registrations r using (case_id)
                left join ref.lookup_values s on s.lookup_type = 'complaint_source' and s.locale = 'en' and s.code = r.source
                left join ref.lookup_values d on d.lookup_type = 'district' and d.locale = 'en' and d.code = r.district
                where c.case_id = :id
                """, id));
        List<Map<String, Object>> officer = jdbc.queryForList("""
                select a.user_id::text id, u.display_name name from casework.case_assignments a join iam.users u using (user_id)
                where a.case_id = :id and a.effective_to is null and a.status = 'active' order by a.assigned_at desc limit 1
                """, id);
        result.put("officerId", officer.isEmpty() ? null : officer.getFirst().get("id"));
        result.put("officerName", officer.isEmpty() ? null : officer.getFirst().get("name"));
        result.put("legalSections", jdbc.queryForList("select section_code code, section_label label from casework.case_legal_sections where case_id = :id order by section_label", id));
        result.put("accused", jdbc.queryForList("""
                select p.person_name name, p.designation, p.department_id::text "departmentId", d.name department from casework.case_parties p
                left join org.departments d using (department_id) where p.case_id = :id and p.role_in_case = 'accused' order by p.created_at
                """, id));
        CaseForm.of(result.get("type")).ifPresent(form -> {
            List<String> columns = new ArrayList<>(form.fields.stream().map(f -> switch (f.kind()) {
                case DATE, PAST_DATE, OFFICER -> f.column() + "::text";
                case DATE_TIME, PAST_DATE_TIME -> "to_char(" + f.column() + " at time zone 'Asia/Kolkata', 'YYYY-MM-DD\"T\"HH24:MI')";
                default -> f.column();
            } + " \"" + f.name() + "\"").toList());
            if (form == CaseForm.DA) columns.addAll(List.of("excess", "excess_percentage \"percentage\""));
            if (form == CaseForm.REGULAR_ENQUIRY) columns.add("(select display_name from iam.users where user_id = enquiry_officer_id) \"enquiryOfficerName\"");
            if (form == CaseForm.DISCREET_ENQUIRY) columns.add("(select label from ref.lookup_values where lookup_type = 'confidentiality' and locale = 'en' and code = confidentiality) \"confidentialityName\"");
            result.put("details", jdbc.queryForList("select " + String.join(", ", columns) + " from " + form.table + " where case_id = :id", id).stream().findFirst().orElse(null));
        });
        return result;
    }

    // ---------- Helpers ----------

    private UUID requireRegistrar(UUID userId) {
        return access.registrationUnit(userId).orElseThrow(() -> new Problem(HttpStatus.FORBIDDEN, "cannot_register", "Your rank cannot register cases"));
    }

    private void requireOrigin(UUID userId, UUID caseId) {
        access.requireReader(userId, caseId);
        if (!CaseForm.of(typeCode(caseId)).map(CaseForm::canLeadToCase).orElse(false))
            throw new Problem(HttpStatus.BAD_REQUEST, "cannot_lead_to_case", "Only an enquiry or a surprise check can lead to a new case");
        if (!endedWithNewCase(caseId)) throw new Problem(HttpStatus.CONFLICT, "closure_first", "A new case can be registered from this record after its closure is approved with \"Register a case\"");
    }

    private boolean endedWithNewCase(UUID caseId) {
        return workflow.closure(caseId).filter(c -> c.status().equals("approved") && c.outcome().equals("register_case")).isPresent();
    }

    private String typeCode(UUID caseId) {
        return jdbc.queryForObject("select t.code from casework.cases c join ref.case_types t using (case_type_id) where c.case_id = :id", Map.of("id", caseId), String.class);
    }

    private CaseForm formOfCase(UUID caseId) {
        return CaseForm.of(typeCode(caseId)).orElseThrow(() -> new Problem(HttpStatus.BAD_REQUEST, "no_form", "This case type has no form"));
    }

    private static CaseForm formOf(Map<String, Object> data) {
        return CaseForm.of(data == null ? null : data.get("type")).orElseThrow(() -> new Problem(HttpStatus.BAD_REQUEST, "choose_type", "Choose a case type"));
    }

    static String title(String text) {
        String line = text.replaceAll("\\s+", " ");
        return line.length() <= 120 ? line : line.substring(0, 119) + "…";
    }

    private boolean exists(String sql, Map<String, ?> params) {
        return !jdbc.queryForList(sql, params).isEmpty();
    }

    private String write(Map<String, Object> data) {
        // PostgreSQL cannot store a zero character in JSON.
        String text = json.writeValueAsString(data).replace("\\u0000", "");
        if (text.length() > MAX_DRAFT) throw new Problem(HttpStatus.CONTENT_TOO_LARGE, "form_too_large", "The form is too large");
        return text;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> read(Map<String, Object> draft) {
        return json.readValue((String) draft.get("data"), Map.class);
    }
}
