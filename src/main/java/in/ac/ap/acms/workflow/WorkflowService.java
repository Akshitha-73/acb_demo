package in.ac.ap.acms.workflow;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CaseAccess;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Types;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The only place that changes the stage or status of a registered case. Registration sets the first stage.
 * It does not check the order of the stages yet: a case can still jump to any stage. That belongs to the investigation workflow.
 */
@Service
public class WorkflowService {
    private final NamedParameterJdbcTemplate jdbc;
    private final CaseAccess access;
    private final AuditLog audit;

    public WorkflowService(NamedParameterJdbcTemplate jdbc, CaseAccess access, AuditLog audit) {
        this.jdbc = jdbc;
        this.access = access;
        this.audit = audit;
    }

    @Transactional
    public void moveToStage(UUID userId, UUID caseId, String stageName) {
        access.requireEditor(userId, caseId);
        Map<String, Object> before = jdbc.queryForMap("""
                select s.name from casework.cases c left join ref.lifecycle_stages s on s.stage_id = c.current_stage_id where c.case_id = :id for update of c
                """, Map.of("id", caseId));
        List<Map<String, Object>> stages = jdbc.queryForList("select stage_id, name from ref.lifecycle_stages where name = :name and is_active", Map.of("name", stageName));
        if (stages.isEmpty()) throw new Problem(HttpStatus.BAD_REQUEST, "unknown_stage", "Unknown lifecycle stage");

        MapSqlParameterSource values = new MapSqlParameterSource("id", caseId).addValue("stage", stages.getFirst().get("stage_id")).addValue("user", userId)
                .addValue("name", stageName).addValue("old", before.get("name"), Types.VARCHAR).addValue("ends", stageName.equalsIgnoreCase("Judgement"));
        jdbc.update("update workflow.case_stages set status = 'completed', completed_at = now() where case_id = :id and status = 'in_progress'", values);
        jdbc.update("""
                update casework.cases set current_stage_id = :stage, status = case when :ends then 'disposed' else status end,
                    closed_at = case when :ends then now() else closed_at end, updated_at = clock_timestamp(), updated_by = :user where case_id = :id
                """, values);
        jdbc.update("""
                insert into workflow.case_stages(case_id, step_id, stage_id, status, started_at, completed_at, owner_user_id, owner_unit_id)
                select c.case_id, (select d.step_id from workflow.definition_steps d join workflow.definitions w using (workflow_id)
                                   where d.stage_id = s.stage_id and (w.applies_to_case_type_id = c.case_type_id or w.applies_to_case_type_id is null) and w.is_active
                                   order by (w.applies_to_case_type_id is null), w.version desc limit 1),
                       s.stage_id, case when s.is_terminal then 'completed' else 'in_progress' end, now(), case when s.is_terminal then now() end,
                       (select a.user_id from casework.case_assignments a where a.case_id = c.case_id and a.effective_to is null and a.status = 'active' order by a.assigned_at desc limit 1),
                       c.primary_unit_id
                from casework.cases c cross join ref.lifecycle_stages s where c.case_id = :id and s.stage_id = :stage
                """, values);
        jdbc.update("""
                insert into workflow.events(case_id, event_type, from_status, to_status, reason, details, actor_id)
                values (:id, 'stage_changed', :old, 'in_progress', 'Updated from ACMS UI', jsonb_build_object('stage', cast(:name as text)), :user)
                """, values);
        audit.record(userId, "stage_change", "case", caseId, caseId, before.get("name") == null ? Map.of() : Map.of("stage", before.get("name")), Map.of("stage", stageName), "Lifecycle stage changed");
    }
}
