package in.ac.ap.acms.registration;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CaseAccess;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.sql.Types;
import java.time.Clock;
import java.time.LocalDate;
import java.util.*;

/**
 * Opening and correcting a complaint. A complaint linked to a case is protected like the case.
 * Other linked cases are never mentioned to someone who cannot open them. Demo assumption, not confirmed by ACB.
 */
@Service
public class ComplaintService {
    /**
     * Linked to a case: only for those who can open one of its cases.
     * Not linked yet: for the person who entered it, the receiving unit or area, and DG and ADG. Needs :userId.
     */
    static final String VISIBLE_COMPLAINTS = CaseAccess.WITH_VISIBLE_CASES + """
            , visible_complaints as (
                select m.* from casework.complaints m
                where exists (select 1 from reader_roles)
                  and (exists (select 1 from casework.case_complaints l join visible_cases v using (case_id) where l.complaint_id = m.complaint_id)
                    or (not exists (select 1 from casework.case_complaints l where l.complaint_id = m.complaint_id)
                        and (m.submitted_by = :userId
                          or exists (select 1 from reader_roles where code in ('DG', 'ADG'))
                          or exists (select 1 from casework.receipts r where r.complaint_id = m.complaint_id
                                     and (r.receiving_unit_id in (select unit_id from granted_units) or r.receiving_unit_id = (select home_unit_id from iam.users where user_id = :userId))))))
            )
            """;
    private static final Set<String> EDITABLE = Set.of("source", "reference", "receivedOn", "allegation");

    private final NamedParameterJdbcTemplate jdbc;
    private final CaseAccess access;
    private final AuditLog audit;
    private final ObjectMapper json;
    private final Clock clock = Clock.systemUTC();

    public ComplaintService(NamedParameterJdbcTemplate jdbc, CaseAccess access, AuditLog audit, ObjectMapper json) {
        this.jdbc = jdbc;
        this.access = access;
        this.audit = audit;
        this.json = json;
    }

    /** Opening a complaint is recorded. If that fails, nothing is returned. */
    @Transactional
    public Map<String, Object> open(UUID userId, UUID id) {
        Map<String, Object> result = view(userId, id);
        audit.record(userId, "view", "complaint", id, null, null, null, "Opened in ACMS");
        return result;
    }

    private Map<String, Object> view(UUID userId, UUID id) {
        requireVisible(userId, id);
        Map<String, Object> params = Map.of("userId", userId, "id", id);
        Map<String, Object> result = new LinkedHashMap<>(jdbc.queryForMap("select complaint_id::text id, complaint_no \"complaintNo\", version from casework.complaints where complaint_id = :id", params));
        Map<String, Object> values = values(id);
        result.putAll(values);
        List<Map<String, Object>> sources = new ArrayList<>(jdbc.queryForList("select code, label from ref.lookup_values where lookup_type = 'complaint_source' and locale = 'en' and is_active order by sort_order, label", Map.of()));
        // An older complaint can have a source that is not on the list. The browser has the wording for it.
        if (values.get("source") != null && sources.stream().noneMatch(s -> s.get("code").equals(values.get("source")))) sources.addFirst(Map.of("code", values.get("source")));
        result.put("sources", sources);
        result.put("receipts", jdbc.queryForList("""
                select r.receipt_no "receiptNo", (r.received_at at time zone 'Asia/Kolkata')::date::text "receivedOn", u.unit_name unit
                from casework.receipts r left join org.units u on u.unit_id = r.receiving_unit_id where r.complaint_id = :id order by r.receipt_no
                """, params));
        List<Map<String, Object>> cases = jdbc.queryForList(CaseAccess.WITH_VISIBLE_CASES + """
                select c.case_id::text "caseId", c.case_no "caseNo", t.name category from casework.case_complaints l join visible_cases using (case_id)
                join casework.cases c using (case_id) join ref.case_types t using (case_type_id) where l.complaint_id = :id order by c.case_no
                """, params);
        result.put("cases", cases);
        result.put("canCorrect", canCorrect(userId, id));
        result.put("history", history(userId, id, cases.stream().map(c -> UUID.fromString((String) c.get("caseId"))).toList()));
        return result;
    }

    /** The number can never change. Everything else needs a reason, and the audit log keeps the old values. */
    @Transactional
    public Map<String, Object> correct(UUID userId, UUID id, Map<String, Object> data) {
        requireVisible(userId, id);
        if (!canCorrect(userId, id)) throw new Problem(HttpStatus.FORBIDDEN, "complaint_read_only", "You can view this complaint but not correct it");
        if (data.containsKey("complaintNo")) throw new Problem(HttpStatus.BAD_REQUEST, "complaint_number_fixed", "A complaint number cannot be changed");
        int version = jdbc.queryForObject("select version from casework.complaints where complaint_id = :id for update", Map.of("id", id), Integer.class);
        if (!String.valueOf(version).equals(String.valueOf(data.get("version"))))
            throw new Problem(HttpStatus.CONFLICT, "complaint_changed", "Someone else corrected this complaint. Open it again to see the latest details.");

        Map<String, Object> before = values(id);
        FieldReader form = new FieldReader(clock);
        String source = form.text("source", data.get("source"), true, 100);
        String reference = form.text("reference", data.get("reference"), false, 200);
        LocalDate received = form.date("receivedOn", data.get("receivedOn"), true, true);
        String allegation = form.text("allegation", data.get("allegation"), true, FieldReader.LONG_TEXT);
        String reason = form.text("reason", data.get("reason"), true, 500);
        if (source != null && !source.equals(before.get("source")) && jdbc.queryForList("""
                select 1 from ref.lookup_values where lookup_type = 'complaint_source' and locale = 'en' and is_active and code = :code""", Map.of("code", source)).isEmpty())
            form.errors.put("source", "unknown_choice");
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);

        Map<String, Object> after = new LinkedHashMap<>();
        after.put("source", source);
        after.put("reference", reference);
        after.put("receivedOn", received.toString());
        after.put("allegation", allegation);
        if (after.equals(before)) throw new Problem(HttpStatus.UNPROCESSABLE_CONTENT, "nothing_changed", "Nothing was changed");
        // The short text in lists is made from the allegation. It must not keep the old wording.
        boolean newDate = !after.get("receivedOn").equals(before.get("receivedOn"));
        jdbc.update("""
                update casework.complaints set source_type = :source, source_reference = :reference, allegation = :allegation, version = version + 1,
                    received_at = case when :newDate then :received else received_at end, summary = case when summary = :oldTitle then :title else summary end
                where complaint_id = :id
                """, new MapSqlParameterSource("id", id).addValue("source", source).addValue("reference", reference, Types.VARCHAR).addValue("allegation", allegation)
                .addValue("newDate", newDate).addValue("received", received.atStartOfDay(FieldReader.INDIA).toOffsetDateTime(), Types.TIMESTAMP_WITH_TIMEZONE)
                .addValue("oldTitle", before.get("allegation") == null ? null : RegistrationService.title((String) before.get("allegation")), Types.VARCHAR)
                .addValue("title", RegistrationService.title(allegation)));
        audit.record(userId, "update", "complaint", id, null, before, after, reason);
        return view(userId, id);
    }

    private Map<String, Object> values(UUID id) {
        return jdbc.queryForMap("""
                select source_type source, source_reference reference, (received_at at time zone 'Asia/Kolkata')::date::text "receivedOn", allegation
                from casework.complaints where complaint_id = :id""", Map.of("id", id));
    }

    /** A hidden complaint and a missing one look the same: 404. */
    private void requireVisible(UUID userId, UUID id) {
        if (jdbc.queryForList(VISIBLE_COMPLAINTS + "select 1 from visible_complaints where complaint_id = :id", Map.of("userId", userId, "id", id)).isEmpty())
            throw new Problem(HttpStatus.NOT_FOUND, "complaint_not_found", "Complaint not found");
    }

    /** Linked: whoever may edit one of its cases. Not linked: the person who entered it, or a registering officer of the receiving unit. */
    private boolean canCorrect(UUID userId, UUID id) {
        List<UUID> cases = jdbc.queryForList("select case_id from casework.case_complaints where complaint_id = :id", Map.of("id", id), UUID.class);
        if (!cases.isEmpty()) return cases.stream().anyMatch(c -> access.canEditCase(userId, c));
        UUID unit = access.registrationUnit(userId).orElse(null);
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from casework.complaints where complaint_id = :id and submitted_by = :user)
                    or exists (select 1 from casework.receipts where complaint_id = :id and receiving_unit_id = cast(:unit as uuid))
                """, new MapSqlParameterSource("id", id).addValue("user", userId).addValue("unit", unit == null ? null : unit.toString(), Types.VARCHAR), Boolean.class));
    }

    /**
     * Earlier corrections, read from the audit log. A name is given only if that person can open a case listed on this page.
     * Otherwise the name could show that the complaint also belongs to a hidden case.
     */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> history(UUID userId, UUID id, List<UUID> cases) {
        boolean linked = !jdbc.queryForList("select 1 from casework.case_complaints where complaint_id = :id limit 1", Map.of("id", id)).isEmpty();
        return jdbc.queryForList("""
                select e.actor_user_id, u.display_name, to_char(e.occurred_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') "time", e.reason, e.before_data::text old, e.after_data::text new
                from audit.events e left join iam.users u on u.user_id = e.actor_user_id
                where e.resource_type = 'complaint' and e.resource_id = :id and e.action = 'update' order by e.occurred_at desc limit 50
                """, Map.of("id", id)).stream().map(e -> {
            UUID actor = (UUID) e.get("actor_user_id");
            Map<String, Object> old = json.readValue((String) e.get("old"), Map.class), changed = json.readValue((String) e.get("new"), Map.class);
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("time", e.get("time"));
            entry.put("actor", !linked || userId.equals(actor) || cases.stream().anyMatch(c -> access.canReadCase(actor, c)) ? e.get("display_name") : null);
            entry.put("reason", e.get("reason"));
            entry.put("changes", changed.keySet().stream().filter(EDITABLE::contains).map(field -> {
                Map<String, Object> change = new LinkedHashMap<>();
                change.put("field", field);
                change.put("before", old.get(field));
                change.put("after", changed.get(field));
                return change;
            }).toList());
            return entry;
        }).toList();
    }
}
