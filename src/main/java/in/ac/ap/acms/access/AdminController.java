package in.ac.ap.acms.access;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

/** Users and their supervisors. For administrators, who see no case content here or anywhere else. */
@RestController
@RequestMapping("/api/admin/users")
public class AdminController {
    record SupervisorRequest(UUID supervisorId) {
    }

    private static final String CURRENT_ROLE = """
            left join lateral (select ur.role_id, ur.unit_id from iam.user_roles ur
                               where ur.user_id = u.user_id and ur.valid_from <= now() and (ur.valid_to is null or ur.valid_to > now())
                               order by ur.valid_from desc limit 1) ur on true
            left join iam.roles r on r.role_id = ur.role_id
            """;
    /** 1 is the highest rank. Administrators have no rank. */
    private static final String RANK = "array_position(array['DG','ADG','IG','DIG','SP','ADDITIONAL_SP','DSP','INSPECTOR','SUB_INSPECTOR'], r.code)";
    private final NamedParameterJdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final AuditLog audit;

    public AdminController(NamedParameterJdbcTemplate jdbc, CurrentUser currentUser, AuditLog audit) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.audit = audit;
    }

    @GetMapping
    @Needs("user:read")
    public List<Map<String, Object>> users() {
        return jdbc.queryForList("select u.user_id::text id, u.login_name login, u.display_name name, coalesce(r.name, 'Unassigned') role, " + RANK + " rank, " + """
                       coalesce(un.unit_name, 'Unassigned') unit, case when u.is_active then 'Active' else 'Inactive' end status,
                       s.user_id::text "supervisorId", s.display_name supervisor,
                       case when u.password_hash is null then 'Not set up' when la.locked_until > now() then 'Locked'
                            when ls.must_change and ls.temporary_until <= now() then 'Temporary password expired' when ls.must_change then 'Temporary password' else 'Ready' end "signIn"
                from iam.users u
                left join iam.login_state ls on ls.user_id = u.user_id
                left join iam.login_attempts la on la.name_key = lower(u.login_name)
                """ + CURRENT_ROLE + """
                left join org.units un on un.unit_id = coalesce(ur.unit_id, u.home_unit_id)
                left join lateral (select x.supervisor_id from iam.user_supervisors x
                                   where x.user_id = u.user_id and x.valid_from <= now() and (x.valid_to is null or x.valid_to > now())
                                   order by x.valid_from desc limit 1) sv on true
                left join iam.users s on s.user_id = sv.supervisor_id and s.archived_at is null
                where u.archived_at is null
                order by u.display_name, u.login_name
                """, Map.of());
    }

    /**
     * One supervisor per officer, active and of higher rank. This also lets the supervisor see the officer's Discreet Enquiries,
     * so every change is in the audit log for DG and ADG to see.
     */
    @PutMapping("/{id}/supervisor")
    @Needs("user:update")
    @Transactional
    public List<Map<String, Object>> setSupervisor(@PathVariable UUID id, @RequestBody SupervisorRequest request) {
        jdbc.queryForList("select user_id from iam.users where user_id = :id for update", Map.of("id", id));
        List<Map<String, Object>> all = users();
        Map<String, Object> officer = find(all, id);
        if (officer.get("rank") == null) throw bad("Only officers with a rank have a supervisor");
        UUID chosen = request.supervisorId();
        String name = null;
        if (chosen != null) {
            Map<String, Object> supervisor = find(all, chosen);
            if (supervisor.get("rank") == null || (Integer) supervisor.get("rank") >= (Integer) officer.get("rank")) throw bad("Choose an officer of higher rank");
            if (!"Active".equals(supervisor.get("status"))) throw bad("Choose an active officer");
            name = (String) supervisor.get("name");
        }
        if (Objects.equals(officer.get("supervisorId"), chosen == null ? null : chosen.toString())) return all;
        jdbc.update("update iam.user_supervisors set valid_to = now() where user_id = :id and (valid_to is null or valid_to > now())", Map.of("id", id));
        if (chosen != null) jdbc.update("""
                insert into iam.user_supervisors(user_id, supervisor_id) values (:id, :chosen)
                on conflict (user_id, supervisor_id) do update set valid_from = now(), valid_to = null
                """, Map.of("id", id, "chosen", chosen));
        audit.record(currentUser.requireId(), "set_supervisor", "user", id, null, supervisorValue(officer.get("supervisor")), supervisorValue(name), "Supervisor changed");
        return users();
    }

    private static Map<String, Object> supervisorValue(Object name) {
        return Map.of("supervisor", name == null ? "None" : name);
    }

    private static Map<String, Object> find(List<Map<String, Object>> users, UUID id) {
        return users.stream().filter(u -> id.toString().equals(u.get("id"))).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
