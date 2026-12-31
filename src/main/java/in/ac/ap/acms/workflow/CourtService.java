package in.ac.ap.acms.workflow;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.registration.FieldReader;
import in.ac.ap.acms.registration.InvalidForm;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Types;
import java.time.Clock;
import java.util.*;

/** What the court decided, and the municipality of a case. The reports about convictions and municipalities count these. */
@Service
public class CourtService {
    private static final Set<String> RESULTS = Set.of("convicted", "acquitted", "other");
    /** The day of the judgement is the day on which the case entered that stage. */
    private static final String JUDGED_ON = "select (max(g.started_at) at time zone 'Asia/Kolkata')::date::text from casework.cases c join ref.lifecycle_stages s on s.stage_id = c.current_stage_id and s.code = 'JUDGEMENT' join workflow.case_stages g on g.case_id = c.case_id and g.stage_id = c.current_stage_id where c.case_id = :id having count(*) > 0";

    private final NamedParameterJdbcTemplate jdbc;
    private final CaseAccess access;
    private final AuditLog audit;
    private final Clock clock;

    CourtService(NamedParameterJdbcTemplate jdbc, CaseAccess access, AuditLog audit, Clock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
    }

    /** For the case page. The caller has checked that the user can read the case. */
    public Map<String, Object> view(UUID userId, UUID caseId) {
        Map<String, Object> values = Map.of("id", caseId), page = new LinkedHashMap<>();
        String judgedOn = judgedOn(caseId);
        page.put("judgedOn", judgedOn);
        // A case that was reopened has no result until the next judgement.
        page.put("result", judgedOn == null ? null : one("select x.result, x.court, x.note, u.display_name \"by\", to_char(x.recorded_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') \"at\" from casework.court_results x join iam.users u on u.user_id = x.recorded_by where x.case_id = :id", values));
        page.put("municipality", one("select x.municipality code, l.label name from casework.case_municipalities x left join ref.lookup_values l on l.lookup_type = 'municipality' and l.locale = 'en' and l.code = x.municipality where x.case_id = :id", values));
        boolean place = access.canEditCase(userId, caseId);
        page.put("canSetResult", judgedOn != null && access.mayChangeCase(userId, caseId));
        page.put("canSetMunicipality", place);
        page.put("municipalities", place ? jdbc.queryForList("select code, label name from ref.lookup_values where lookup_type = 'municipality' and locale = 'en' and is_active order by sort_order, label", Map.of()) : List.of());
        return page;
    }

    private Map<String, Object> one(String sql, Map<String, Object> values) {
        return jdbc.queryForList(sql, values).stream().findFirst().orElse(null);
    }

    private String judgedOn(UUID caseId) {
        return jdbc.queryForList(JUDGED_ON, Map.of("id", caseId), String.class).stream().findFirst().orElse(null);
    }

    /** Only after judgement. The case is read-only by then, so this is the one thing that its officers can still add. A change needs a reason. */
    @Transactional
    public void setResult(UUID userId, UUID caseId, Map<String, Object> data) {
        access.requireReader(userId, caseId);
        if (!access.mayChangeCase(userId, caseId)) throw new Problem(HttpStatus.FORBIDDEN, "case_read_only", "You can view this case but not change it");
        jdbc.queryForList("select 1 from casework.cases where case_id = :id for update", Map.of("id", caseId));
        if (judgedOn(caseId) == null) throw new Problem(HttpStatus.CONFLICT, "no_judgement_yet", "The court result can be recorded when the case is at Judgement");
        Map<String, Object> before = one("select result, court, note from casework.court_results where case_id = :id", Map.of("id", caseId));
        FieldReader form = new FieldReader(clock);
        String result = form.text("result", data.get("result"), true, 20), court = form.text("court", data.get("court"), false, 200), note = form.text("note", data.get("note"), false, 1000), reason = form.text("reason", data.get("reason"), before != null, 1000);
        if (result != null && !RESULTS.contains(result)) form.errors.put("result", "unknown_choice");
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        jdbc.update("""
                insert into casework.court_results(case_id, result, court, note, recorded_by) values (:id, :result, :court, :note, :user)
                on conflict (case_id) do update set result = excluded.result, court = excluded.court, note = excluded.note, recorded_by = excluded.recorded_by, recorded_at = now()""",
                new MapSqlParameterSource("id", caseId).addValue("result", result).addValue("court", court, Types.VARCHAR).addValue("note", note, Types.VARCHAR).addValue("user", userId));
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("result", result);
        after.put("court", court);
        after.put("note", note);
        audit.record(userId, "court_result", "case", caseId, caseId, before, after, reason == null ? "Court result recorded" : reason);
    }

    @Transactional
    public void setMunicipality(UUID userId, UUID caseId, Map<String, Object> data) {
        access.requireEditor(userId, caseId);
        access.requireNotAwaitingClosure(caseId);
        FieldReader form = new FieldReader(clock);
        String code = form.text("municipality", data.get("municipality"), true, 60);
        if (code != null && jdbc.queryForList("select 1 from ref.lookup_values where lookup_type = 'municipality' and is_active and code = :code", Map.of("code", code)).isEmpty()) form.errors.put("municipality", "unknown_choice");
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        Map<String, Object> before = one("select municipality from casework.case_municipalities where case_id = :id", Map.of("id", caseId));
        jdbc.update("""
                insert into casework.case_municipalities(case_id, municipality, recorded_by) values (:id, :code, :user)
                on conflict (case_id) do update set municipality = excluded.municipality, recorded_by = excluded.recorded_by, recorded_at = now()""", Map.of("id", caseId, "code", code, "user", userId));
        audit.record(userId, "case_municipality", "case", caseId, caseId, before, Map.of("municipality", code), "Municipality recorded");
    }
}
