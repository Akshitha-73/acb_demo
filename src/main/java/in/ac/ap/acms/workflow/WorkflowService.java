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
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

/**
 * The only place that changes the stage or status of a registered case. Registration sets the first stage.
 * One stage at a time, skipping the stages that do not apply. The rules are in docs/decisions.md.
 */
@Service
public class WorkflowService {
    static final String INVESTIGATION = "INVESTIGATION";

    /** The current stage is where the case is. A case can be at a stage that does not apply to it, if it was there before these rules. */
    public record Stage(UUID id, String code, String name, int sequence, boolean applies, boolean current) {
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final CaseAccess access;
    private final AuditLog audit;
    private final Clock clock = Clock.systemUTC();

    public WorkflowService(NamedParameterJdbcTemplate jdbc, CaseAccess access, AuditLog audit) {
        this.jdbc = jdbc;
        this.access = access;
        this.audit = audit;
    }

    /** All stages in order. Complaint and Receipt apply only if the case has a linked complaint. */
    public List<Stage> stages(UUID caseId) {
        return jdbc.query("""
                select s.stage_id, s.code, s.name, s.sequence_no, s.stage_id = c.current_stage_id is_current,
                       not exists (select 1 from workflow.stages_not_used n where n.case_type = t.code and n.stage_code = s.code)
                       and (s.code not in ('COMPLAINT', 'RECEIPT') or exists (select 1 from casework.case_complaints l where l.case_id = c.case_id)) applies
                from casework.cases c join ref.case_types t using (case_type_id) cross join ref.lifecycle_stages s
                where c.case_id = :id and s.is_active order by s.sequence_no
                """, Map.of("id", caseId), (r, i) -> new Stage(r.getObject("stage_id", UUID.class), r.getString("code"), r.getString("name"), r.getInt("sequence_no"), r.getBoolean("applies"), r.getBoolean("is_current")));
    }

    static Optional<Stage> current(List<Stage> stages) {
        return stages.stream().filter(Stage::current).findFirst();
    }

    static Optional<Stage> next(List<Stage> stages) {
        int now = current(stages).map(Stage::sequence).orElse(0);
        return stages.stream().filter(s -> s.applies() && s.sequence() > now).findFirst();
    }

    static Optional<Stage> previous(List<Stage> stages) {
        int now = current(stages).map(Stage::sequence).orElse(0);
        return stages.stream().filter(s -> s.applies() && s.sequence() < now).reduce((a, b) -> b);
    }

    /**
     * data: move ("forward" or "back"), from (the code of the stage the user was looking at), and either date and note, or reason.
     * The target is never taken from the user, so there is no way to ask for a jump.
     */
    @Transactional
    public void move(UUID userId, UUID caseId, Map<String, Object> data) {
        access.requireEditor(userId, caseId);
        jdbc.queryForList("select 1 from casework.cases where case_id = :id for update", Map.of("id", caseId));
        boolean back = "back".equals(data.get("move"));
        if (!back && !"forward".equals(data.get("move"))) throw new Problem(HttpStatus.BAD_REQUEST, "one_stage_at_a_time", "A case moves one stage forward or back at a time");
        if (back && !access.isSeniorOfficer(userId)) throw new Problem(HttpStatus.FORBIDDEN, "senior_moves_back", "Only a DSP, Additional SP or SP can move a case back");
        List<Stage> stages = stages(caseId);
        Stage from = current(stages).orElseThrow(() -> new Problem(HttpStatus.CONFLICT, "no_stage", "This case has no stage"));
        if (!from.code().equals(data.get("from"))) throw new Problem(HttpStatus.CONFLICT, "stage_changed", "The stage has changed since you opened this page. Open the case again.");
        if (from.code().equals(INVESTIGATION)) throw new Problem(HttpStatus.CONFLICT, "investigation_needs_closure", "A case can leave Investigation only through approved closure, which is not available yet");
        Stage to = (back ? previous(stages) : next(stages)).orElseThrow(() -> back
                ? new Problem(HttpStatus.CONFLICT, "first_stage", "This is the first stage of this case")
                : new Problem(HttpStatus.CONFLICT, "last_stage", "This is the last stage of this case"));

        FieldReader form = new FieldReader(clock);
        String text = form.text(back ? "reason" : "note", data.get(back ? "reason" : "note"), true, 1000);
        LocalDate today = LocalDate.now(clock.withZone(FieldReader.INDIA)), date = back ? today : form.date("date", data.get("date"), true, true);
        OffsetDateTime started = jdbc.queryForList("select max(started_at) from workflow.case_stages where case_id = :id and stage_id = :stage",
                Map.of("id", caseId, "stage", from.id()), OffsetDateTime.class).getFirst();
        if (!back && form.errors.isEmpty() && started != null && date.isBefore(started.atZoneSameInstant(FieldReader.INDIA).toLocalDate())) form.errors.put("date", "before_stage_start");
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);

        // Today means now. An earlier day means its beginning, but never before the present stage began.
        OffsetDateTime at = date.equals(today) ? OffsetDateTime.now(clock) : date.atStartOfDay(FieldReader.INDIA).toOffsetDateTime();
        if (started != null && at.isBefore(started) && !date.equals(today)) at = started;
        MapSqlParameterSource values = new MapSqlParameterSource("id", caseId).addValue("stage", to.id()).addValue("user", userId).addValue("text", text)
                .addValue("at", at, Types.TIMESTAMP_WITH_TIMEZONE).addValue("from", from.code()).addValue("to", to.code()).addValue("event", back ? "stage_moved_back" : "stage_changed")
                .addValue("date", date.toString());
        jdbc.update("update workflow.case_stages set status = 'completed', completed_at = :at where case_id = :id and status = 'in_progress'", values);
        jdbc.update("""
                update casework.cases set current_stage_id = :stage, updated_at = clock_timestamp(), updated_by = :user,
                    status = case :to when 'INVESTIGATION' then 'investigation' when 'CHARGESHEET_FILING' then 'chargesheet_preparation' when 'COURT_FILING' then 'court_filing'
                             when 'JUDGEMENT' then 'disposed' else 'registered' end,
                    closed_at = case when :to = 'JUDGEMENT' then cast(:at as timestamptz) end where case_id = :id
                """, values);
        jdbc.update("""
                insert into workflow.case_stages(case_id, step_id, stage_id, status, started_at, completed_at, due_at, owner_user_id, owner_unit_id, notes)
                select c.case_id, d.step_id, s.stage_id, case when s.is_terminal then 'completed' else 'in_progress' end, :at, case when s.is_terminal then cast(:at as timestamptz) end,
                       case when not s.is_terminal then cast(:at as timestamptz) + d.default_sla end,
                       (select a.user_id from casework.case_assignments a where a.case_id = c.case_id and a.effective_to is null and a.status = 'active' order by a.assigned_at desc limit 1),
                       c.primary_unit_id, :text
                from casework.cases c cross join ref.lifecycle_stages s
                left join lateral (select d.step_id, d.default_sla from workflow.definition_steps d join workflow.definitions w using (workflow_id)
                                   where d.stage_id = s.stage_id and (w.applies_to_case_type_id = c.case_type_id or w.applies_to_case_type_id is null) and w.is_active
                                   order by (w.applies_to_case_type_id is null), w.version desc, w.code limit 1) d on true
                where c.case_id = :id and s.stage_id = :stage
                """, values);
        jdbc.update("""
                insert into workflow.events(case_id, event_type, from_status, to_status, reason, details, actor_id)
                values (:id, :event, :from, :to, :text, jsonb_build_object('stage', cast(:to as text), 'date', cast(:date as text)), :user)
                """, values);
        audit.record(userId, back ? "stage_back" : "stage_change", "case", caseId, caseId, Map.of("stage", from.name()), Map.of("stage", to.name(), "date", date.toString()), text);
    }
}
