package in.ac.ap.acms.account;

import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.registration.FieldReader;
import in.ac.ap.acms.registration.InvalidForm;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Types;
import java.time.Clock;
import java.util.*;

/** Adds a user with a rank, a unit and a supervisor. The username, rank and unit cannot be changed afterwards. The account has no password yet. */
@Service
public class NewUsers {
    /** From the highest rank down. An administrator has no rank. */
    static final List<String> RANKS = List.of("DG", "ADG", "IG", "DIG", "SP", "ADDITIONAL_SP", "DSP", "INSPECTOR", "SUB_INSPECTOR");
    /** Ranks that see the cases of their unit and of the units below it. Others see only what is assigned to them, or everything. */
    private static final Set<String> SEE_THEIR_UNIT = Set.of("IG", "DIG", "SP", "ADDITIONAL_SP", "DSP");

    private final NamedParameterJdbcTemplate jdbc;
    private final AuditLog audit;
    private final Clock clock;

    public NewUsers(NamedParameterJdbcTemplate jdbc, AuditLog audit, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
    }

    /** The lists of the form. The browser offers only supervisors of a higher rank, and create() checks it again. */
    Map<String, Object> options() {
        List<Map<String, Object>> ranks = new ArrayList<>(jdbc.queryForList("select code, name from iam.roles where is_active", Map.of()));
        ranks.sort(Comparator.comparingInt(r -> RANKS.contains(r.get("code")) ? RANKS.indexOf(r.get("code")) : RANKS.size()));
        return Map.of("ranks", ranks,
                "units", jdbc.queryForList("select unit_id::text code, unit_name name from org.units where is_active order by unit_name", Map.of()));
    }

    /** data: name, username, rank, unitId, supervisorId, email and phone. Every rank below DG needs a supervisor, because an officer without one cannot start work on a case. */
    @Transactional
    public UUID create(UUID recordedBy, Map<String, Object> data, String reason) {
        FieldReader form = new FieldReader(clock);
        String name = form.text("name", data.get("name"), true, 100), username = username(form, data.get("username"));
        String rank = form.text("rank", data.get("rank"), true, 50);
        UUID unit = form.id("unitId", data.get("unitId"), true);
        boolean supervised = rank != null && RANKS.indexOf(rank) > 0;
        UUID supervisor = form.id("supervisorId", supervised ? data.get("supervisorId") : null, supervised);
        ContactDetails contact = ContactDetails.read(form, data);

        List<UUID> role = rank == null ? List.of() : jdbc.queryForList("select role_id from iam.roles where code = :rank and is_active", Map.of("rank", rank), UUID.class);
        if (rank != null && role.isEmpty()) form.errors.put("rank", "unknown_choice");
        List<String> unitName = unit == null ? List.of() : jdbc.queryForList("select unit_name from org.units where unit_id = :id and is_active", Map.of("id", unit), String.class);
        if (unit != null && unitName.isEmpty()) form.errors.put("unitId", "unknown_choice");
        List<String> supervisorName = supervisor == null ? List.of() : jdbc.queryForList("""
                select u.display_name from iam.users u join iam.user_roles ur on ur.user_id = u.user_id and ur.valid_from <= now() and (ur.valid_to is null or ur.valid_to > now()) join iam.roles r using (role_id)
                where u.user_id = :id and u.is_active and r.code in (:higher) limit 1
                """, Map.of("id", supervisor, "higher", supervised ? RANKS.subList(0, RANKS.indexOf(rank)) : List.of("")), String.class);
        if (supervisor != null && supervisorName.isEmpty()) form.errors.put("supervisorId", "supervisor_not_higher");
        // An archived user keeps the username, because the old audit entries belong to it.
        if (username != null && !jdbc.queryForList("select 1 from iam.users where lower(login_name) = :name", Map.of("name", username)).isEmpty()) form.errors.put("username", "username_taken");
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);

        UUID id = insert(name, username, unit, contact);
        Map<String, Object> values = new HashMap<>(Map.of("id", id, "role", role.getFirst(), "unit", unit, "by", recordedBy));
        jdbc.update("insert into iam.user_roles(user_id, role_id, unit_id, granted_by) values (:id, :role, :unit, :by)", values);
        if (SEE_THEIR_UNIT.contains(rank)) jdbc.update("insert into iam.user_jurisdictions(user_id, unit_id, scope_mode, granted_by) values (:id, :unit, 'descendants', :by)", values);
        values.put("supervisor", supervisor);
        if (supervisor != null) jdbc.update("insert into iam.user_supervisors(user_id, supervisor_id) values (:id, :supervisor)", values);
        audit.record(recordedBy, "create", "user", id, null, null, Map.of("name", name, "username", username, "rank", rank, "unit", unitName.getFirst(), "supervisor", supervisorName.isEmpty() ? "None" : supervisorName.getFirst()), reason);
        return id;
    }

    private UUID insert(String name, String username, UUID unit, ContactDetails contact) {
        try {
            return jdbc.queryForObject("insert into iam.users(login_name, display_name, email, phone, home_unit_id) values (:username, :name, :email, :phone, :unit) returning user_id",
                    new MapSqlParameterSource("username", username).addValue("name", name).addValue("email", contact.email(), Types.VARCHAR).addValue("phone", contact.phone(), Types.VARCHAR).addValue("unit", unit), UUID.class);
        } catch (DuplicateKeyException e) {
            throw InvalidForm.wrong(Map.of("username", "username_taken")); // two administrators at the same moment
        }
    }

    private static String username(FieldReader form, Object value) {
        String username = form.text("username", value, true, 50);
        if (username == null) return null;
        username = username.toLowerCase(Locale.ROOT);
        if (!username.matches("[a-z][a-z0-9]*([.-][a-z0-9]+)*") || username.length() < 3) form.errors.put("username", "bad_username");
        return username;
    }
}
