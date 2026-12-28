package in.ac.ap.acms.access;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;

/**
 * The one place that decides whose case files a user may read.
 *
 * <ul>
 *   <li>Everyone needs the document:read permission. Administrators do not have it.</li>
 *   <li>DG and ADG read every case.</li>
 *   <li>IG, DIG, SP, Additional SP and DSP read cases in the units granted to them.</li>
 *   <li>Every rank reads the cases assigned to them. For Inspectors and Sub-Inspectors that is all they read,
 *       even if they also hold a unit grant.</li>
 * </ul>
 *
 * The rules run inside each query, on the live tables, so a reassignment takes effect immediately.
 */
@Component
public class CaseAccess {
    /**
     * Put this at the start of a query, then join or filter on visible_cases(case_id). Needs the :userId parameter.
     */
    public static final String WITH_VISIBLE_CASES = """
            with recursive reader_roles as (
                select r.code
                from iam.users u
                join iam.user_roles ur on ur.user_id = u.user_id and ur.valid_from <= now() and (ur.valid_to is null or ur.valid_to > now())
                join iam.roles r on r.role_id = ur.role_id and r.is_active
                join iam.role_permissions rp on rp.role_id = r.role_id
                join iam.permissions p on p.permission_id = rp.permission_id and p.resource = 'document' and p.action = 'read'
                where u.user_id = :userId and u.is_active
            ), granted_units(unit_id, scope_mode) as (
                select j.unit_id, j.scope_mode
                from iam.user_jurisdictions j
                where j.user_id = :userId and j.valid_from <= now() and (j.valid_to is null or j.valid_to > now())
                  and exists (select 1 from reader_roles where code in ('IG', 'DIG', 'SP', 'ADDITIONAL_SP', 'DSP'))
                union
                select child.unit_id, g.scope_mode
                from granted_units g
                join org.units child on child.parent_unit_id = g.unit_id
                where g.scope_mode = 'descendants'
            ), visible_cases as (
                select c.case_id
                from casework.cases c
                where exists (select 1 from reader_roles)
                  and (exists (select 1 from reader_roles where code in ('DG', 'ADG'))
                    or c.primary_unit_id in (select unit_id from granted_units)
                    or exists (select 1 from casework.case_assignments a
                               where a.case_id = c.case_id and a.user_id = :userId and a.status = 'active'
                                 and a.effective_from <= now() and (a.effective_to is null or a.effective_to > now())))
            )
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public CaseAccess(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean canReadCase(UUID userId, UUID caseId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(WITH_VISIBLE_CASES
                        + "select exists (select 1 from visible_cases where case_id = :caseId)",
                Map.of("userId", userId, "caseId", caseId), Boolean.class));
    }

    public boolean hasPermission(UUID userId, String resource, String action) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (
                    select 1 from iam.users u
                    join iam.user_roles ur on ur.user_id = u.user_id and ur.valid_from <= now() and (ur.valid_to is null or ur.valid_to > now())
                    join iam.roles r on r.role_id = ur.role_id and r.is_active
                    join iam.role_permissions rp on rp.role_id = r.role_id
                    join iam.permissions p on p.permission_id = rp.permission_id
                    where u.user_id = :userId and u.is_active and p.resource = :resource and p.action = :action)
                """, Map.of("userId", userId, "resource", resource, "action", action), Boolean.class));
    }
}
