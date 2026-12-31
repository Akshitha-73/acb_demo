package in.ac.ap.acms.access;

import in.ac.ap.acms.Problem;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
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
 *   <li>Discreet Enquiries are narrower: only DG, ADG, the assigned officer and that officer's recorded supervisors
 *       (iam.user_supervisors). A unit grant is not enough.</li>
 *   <li>Editing: the assigned officer, and DSP to SP for cases they can read.</li>
 *   <li>Registering: Inspector, DSP, Additional SP and SP, for their own home unit only.</li>
 * </ul>
 *
 * DEMO ASSUMPTIONS: who may register, who may edit and who sees Discreet Enquiries were agreed for the demo. ACB has not confirmed them.
 * <p>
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
                where c.import_undone_at is null and exists (select 1 from reader_roles)
                  and (exists (select 1 from reader_roles where code in ('DG', 'ADG'))
                    or (c.primary_unit_id in (select unit_id from granted_units)
                        and c.case_type_id not in (select case_type_id from ref.case_types where code = 'DISCREET_ENQUIRY'))
                    or (c.case_type_id in (select case_type_id from ref.case_types where code = 'DISCREET_ENQUIRY')
                        and exists (select 1 from casework.case_assignments a
                                    join iam.user_supervisors s on s.user_id = a.user_id and s.supervisor_id = :userId
                                     and s.valid_from <= now() and (s.valid_to is null or s.valid_to > now())
                                    where a.case_id = c.case_id and a.status = 'active'
                                      and a.effective_from <= now() and (a.effective_to is null or a.effective_to > now())))
                    or exists (select 1 from casework.case_assignments a
                               where a.case_id = c.case_id and a.user_id = :userId and a.status = 'active'
                                 and a.effective_from <= now() and (a.effective_to is null or a.effective_to > now())))
            )
            """;

    /** Users who may register cases or be the investigating officer. Join on user_id. */
    public static final String REGISTERING_OFFICERS = """
            (select u.user_id, u.display_name, u.home_unit_id from iam.users u
             where u.is_active and u.home_unit_id is not null and exists (
                select 1 from iam.user_roles ur join iam.roles r on r.role_id = ur.role_id and r.is_active
                join iam.role_permissions rp on rp.role_id = r.role_id
                join iam.permissions p on p.permission_id = rp.permission_id and p.resource = 'case' and p.action = 'create'
                where ur.user_id = u.user_id and ur.valid_from <= now() and (ur.valid_to is null or ur.valid_to > now())
                  and r.code in ('INSPECTOR', 'DSP', 'ADDITIONAL_SP', 'SP')))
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

    /** A closed case is read-only for everybody until it is reopened. */
    public boolean isClosed(UUID caseId) {
        return !jdbc.queryForList("select 1 from casework.cases where case_id = :id and status in ('closed', 'disposed')", Map.of("id", caseId)).isEmpty();
    }

    public boolean canEditCase(UUID userId, UUID caseId) {
        return !isClosed(caseId) && mayEdit(userId, caseId);
    }

    /** The rank and the assignment of an editor, also after the case is closed. Only for what is recorded then, such as the court result. */
    public boolean mayChangeCase(UUID userId, UUID caseId) {
        return mayEdit(userId, caseId);
    }

    private boolean mayEdit(UUID userId, UUID caseId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(WITH_VISIBLE_CASES + """
                select exists (select 1 from visible_cases where case_id = :caseId)
                   and (exists (select 1 from reader_roles where code in ('DSP', 'ADDITIONAL_SP', 'SP'))
                     or exists (select 1 from casework.case_assignments a where a.case_id = :caseId and a.user_id = :userId and a.status = 'active'
                                and a.effective_from <= now() and (a.effective_to is null or a.effective_to > now())))
                """, Map.of("userId", userId, "caseId", caseId), Boolean.class));
    }

    public boolean hasRank(UUID userId, String... ranks) {
        return Boolean.TRUE.equals(jdbc.queryForObject(WITH_VISIBLE_CASES + "select exists (select 1 from reader_roles where code in (:ranks))", Map.of("userId", userId, "ranks", List.of(ranks)), Boolean.class));
    }

    public boolean isSeniorOfficer(UUID userId) {
        return hasRank(userId, "DSP", "ADDITIONAL_SP", "SP");
    }

    public record Person(UUID userId, String name) {
    }

    /** The DG first, then the ADGs. They can open every case. */
    public List<Person> directors() {
        return jdbc.query("""
                select u.user_id, u.display_name from iam.users u where u.is_active and exists (select 1 from iam.user_roles ur join iam.roles r on r.role_id = ur.role_id and r.is_active and r.code in ('DG', 'ADG')
                    where ur.user_id = u.user_id and ur.valid_from <= now() and (ur.valid_to is null or ur.valid_to > now()))
                order by not exists (select 1 from iam.user_roles ur join iam.roles r using (role_id) where ur.user_id = u.user_id and r.code = 'DG'), u.display_name
                """, Map.of(), (r, i) -> new Person(r.getObject("user_id", UUID.class), r.getString("display_name")));
    }

    /** The DSP, Additional SP and SP officers who can open this case by rank, without its investigating officer. The same rules as visible_cases, for all users at once. */
    public List<Person> seniorOfficers(UUID caseId) {
        return jdbc.query("""
                with recursive granted_units(user_id, unit_id, scope_mode) as (
                    select j.user_id, j.unit_id, j.scope_mode from iam.user_jurisdictions j where j.valid_from <= now() and (j.valid_to is null or j.valid_to > now())
                    union
                    select g.user_id, child.unit_id, g.scope_mode from granted_units g join org.units child on child.parent_unit_id = g.unit_id where g.scope_mode = 'descendants'
                ), officer as (
                    select a.user_id from casework.case_assignments a where a.case_id = :id and a.status = 'active' and a.effective_from <= now() and (a.effective_to is null or a.effective_to > now())
                )
                select u.user_id, u.display_name from casework.cases c join ref.case_types t using (case_type_id) cross join iam.users u
                where c.case_id = :id and u.is_active and u.user_id not in (select user_id from officer)
                  and exists (select 1 from iam.user_roles ur join iam.roles r on r.role_id = ur.role_id and r.is_active and r.code in ('DSP', 'ADDITIONAL_SP', 'SP')
                              join iam.role_permissions rp on rp.role_id = r.role_id join iam.permissions p on p.permission_id = rp.permission_id and p.resource = 'document' and p.action = 'read'
                              where ur.user_id = u.user_id and ur.valid_from <= now() and (ur.valid_to is null or ur.valid_to > now()))
                  and case when t.code = 'DISCREET_ENQUIRY'
                      then exists (select 1 from iam.user_supervisors s where s.supervisor_id = u.user_id and s.user_id in (select user_id from officer)
                                   and s.valid_from <= now() and (s.valid_to is null or s.valid_to > now()))
                      else exists (select 1 from granted_units g where g.user_id = u.user_id and g.unit_id = c.primary_unit_id) end
                order by u.display_name
                """, Map.of("id", caseId), (r, i) -> new Person(r.getObject("user_id", UUID.class), r.getString("display_name")));
    }

    /** A case they cannot see looks like a missing one. */
    public void requireReader(UUID userId, UUID caseId) {
        if (!canReadCase(userId, caseId)) throw new Problem(HttpStatus.NOT_FOUND, "case_not_found", "Case not found");
    }

    public void requireEditor(UUID userId, UUID caseId) {
        requireReader(userId, caseId);
        if (!mayEdit(userId, caseId)) throw new Problem(HttpStatus.FORBIDDEN, "case_read_only", "You can view this case but not change it");
        requireOpen(userId, caseId);
    }

    /** For actions that are not only for editors, such as confirming evidence. */
    public void requireOpen(UUID userId, UUID caseId) {
        requireReader(userId, caseId);
        if (isClosed(caseId)) throw new Problem(HttpStatus.CONFLICT, "case_closed", "This case is closed");
    }

    /** Nothing that was checked for closure may change while a senior officer decides. */
    public void requireNotAwaitingClosure(UUID caseId) {
        if (!jdbc.queryForList("select 1 from workflow.closure_requests where case_id = :id and status = 'pending'", Map.of("id", caseId)).isEmpty())
            throw new Problem(HttpStatus.CONFLICT, "closure_pending", "Closure is waiting for a decision. Until then this cannot be changed.");
    }

    /** SP or above. Who decides about the closure of a case is also never its officer or the person who asked: see ClosureService. */
    public static final String[] CLOSURE_RANKS = {"SP", "DIG", "IG", "ADG", "DG"};

    /** Whom a closure request is sent to: the SPs who can open the case, or else the DG and the ADGs. */
    public List<Person> closureApprovers(UUID caseId) {
        List<Person> officers = seniorOfficers(caseId).stream().filter(p -> hasRank(p.userId(), "SP")).toList();
        return officers.isEmpty() ? directors() : officers;
    }

    /** The only unit this user may register cases for, or empty if they may not register at all. */
    public Optional<UUID> registrationUnit(UUID userId) {
        return jdbc.queryForList("select o.home_unit_id from " + REGISTERING_OFFICERS + " o join org.units n on n.unit_id = o.home_unit_id and n.is_active where o.user_id = :userId",
                Map.of("userId", userId), UUID.class).stream().findFirst();
    }

    /** What this user may do now, such as "report:read", or empty if the account is not active. */
    public Optional<Account> account(UUID userId) {
        Map<String, Object> user = Map.of("userId", userId);
        List<Map<String, Object>> active = jdbc.queryForList("""
                select coalesce(s.must_change, false) must_change, coalesce(s.session_version, 0) session_version
                from iam.users u left join iam.login_state s on s.user_id = u.user_id where u.user_id = :userId and u.is_active""", user);
        if (active.isEmpty()) return Optional.empty();
        Set<String> permissions = new TreeSet<>(jdbc.queryForList("""
                select p.resource || ':' || p.action
                from iam.user_roles ur
                join iam.roles r on r.role_id = ur.role_id and r.is_active
                join iam.role_permissions rp on rp.role_id = r.role_id
                join iam.permissions p on p.permission_id = rp.permission_id
                where ur.user_id = :userId and ur.valid_from <= now() and (ur.valid_to is null or ur.valid_to > now())
                union
                select 'director' from iam.user_roles ur join iam.roles r on r.role_id = ur.role_id and r.is_active and r.code = 'DG'
                where ur.user_id = :userId and ur.valid_from <= now() and (ur.valid_to is null or ur.valid_to > now())
                union
                select 'own-agent' from iam.user_roles ur join iam.roles r on r.role_id = ur.role_id and r.is_active and r.code in ('INSPECTOR', 'DSP', 'DG')
                where ur.user_id = :userId and ur.valid_from <= now() and (ur.valid_to is null or ur.valid_to > now())
                """, user, String.class));
        if (registrationUnit(userId).isPresent()) permissions.add(Needs.REGISTRAR);
        return Optional.of(new Account(permissions, (Boolean) active.getFirst().get("must_change"), (Integer) active.getFirst().get("session_version")));
    }
}
