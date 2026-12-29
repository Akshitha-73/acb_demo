package in.ac.ap.acms.account;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.access.CurrentUser;
import in.ac.ap.acms.access.Needs;
import in.ac.ap.acms.registration.FieldReader;
import in.ac.ap.acms.registration.InvalidForm;
import in.ac.ap.acms.workflow.NotificationService;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.sql.Types;
import java.time.Clock;
import java.util.*;

/** The menu at the top right: your own profile and settings. Always about the signed-in user, so no route takes a user ID. */
@RestController
@RequestMapping("/api/profile")
public class ProfileController {
    private final NamedParameterJdbcTemplate jdbc;
    private final CurrentUser currentUser;
    private final AuditLog audit;
    private final Clock clock;

    public ProfileController(NamedParameterJdbcTemplate jdbc, CurrentUser currentUser, AuditLog audit, Clock clock) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.audit = audit;
        this.clock = clock;
    }

    @GetMapping
    @Needs(Needs.SIGN_IN)
    public Map<String, Object> profile() {
        return jdbc.queryForMap("""
                select u.display_name name, u.login_name username, u.email, u.phone, to_char(u.last_login_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') "lastSignIn",
                       (select string_agg(r.name, ', ' order by r.name) from iam.user_roles ur join iam.roles r using (role_id) where ur.user_id = u.user_id and ur.valid_from <= now() and (ur.valid_to is null or ur.valid_to > now())) rank,
                       (select n.unit_name from org.units n where n.unit_id = u.home_unit_id) unit,
                       (select s.display_name from iam.user_supervisors x join iam.users s on s.user_id = x.supervisor_id and s.is_active
                        where x.user_id = u.user_id and x.valid_from <= now() and (x.valid_to is null or x.valid_to > now()) order by x.valid_from desc limit 1) supervisor,
                       exists (select 1 from iam.user_photos p where p.user_id = u.user_id and p.content is not null) "hasPhoto"
                from iam.users u where u.user_id = :id
                """, me());
    }

    /** Name, username, rank, unit and supervisor are not read from the request, so sending them changes nothing. */
    @PutMapping("/contact")
    @Needs(Needs.SIGN_IN)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void changeContact(@RequestBody Map<String, Object> data) {
        FieldReader form = new FieldReader(clock);
        ContactDetails contact = ContactDetails.read(form, data);
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        Map<String, Object> old = jdbc.queryForMap("select email, phone from iam.users where user_id = :id for update", me());
        List<String> changed = new ArrayList<>();
        if (!Objects.equals(old.get("email"), contact.email())) changed.add("email");
        if (!Objects.equals(old.get("phone"), contact.phone())) changed.add("phone");
        if (changed.isEmpty()) return;
        jdbc.update("update iam.users set email = :email, phone = :phone where user_id = :id", new MapSqlParameterSource(me()).addValue("email", contact.email(), Types.VARCHAR).addValue("phone", contact.phone(), Types.VARCHAR));
        // Only which ones: the audit log can never be cleaned of a private number.
        audit.record(currentUser.requireId(), "update_contact", "user", currentUser.requireId(), null, null, Map.of("changed", String.join(", ", changed)), "Own contact details changed");
    }

    // ---------- Photo ----------

    @GetMapping("/photo")
    @Needs(Needs.SIGN_IN)
    public ResponseEntity<byte[]> photo() {
        return jdbc.queryForList("select content from iam.user_photos where user_id = :id and content is not null", me(), byte[].class).stream().findFirst()
                .map(photo -> ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.noStore()).body(photo))
                .orElseThrow(() -> new Problem(HttpStatus.NOT_FOUND, "no_photo", "There is no photo"));
    }

    @PostMapping("/photo")
    @Needs(Needs.SIGN_IN)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void changePhoto(@RequestParam(required = false) MultipartFile file) throws IOException {
        savePhoto(Photo.read(file), "Own photo changed");
    }

    @DeleteMapping("/photo")
    @Needs(Needs.SIGN_IN)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void removePhoto() {
        savePhoto(null, "Own photo removed");
    }

    private void savePhoto(byte[] photo, String reason) {
        jdbc.update("insert into iam.user_photos(user_id, content) values (:id, :content) on conflict (user_id) do update set content = excluded.content, changed_at = now()", new MapSqlParameterSource(me()).addValue("content", photo, Types.BINARY));
        audit.record(currentUser.requireId(), "update_photo", "user", currentUser.requireId(), null, null, null, reason);
    }

    // ---------- Settings ----------

    /** data: textSize, theme, and muted (the kinds of notification that are switched off). AuthController sends them with every page. */
    @PutMapping("/settings")
    @Needs(Needs.SIGN_IN)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void changeSettings(@RequestBody Map<String, Object> data) {
        String size = Objects.toString(data.get("textSize"), ""), theme = Objects.toString(data.get("theme"), "");
        List<?> muted = data.get("muted") instanceof List<?> list ? list : List.of();
        if (!Set.of("normal", "large", "larger").contains(size) || !Set.of("light", "dark").contains(theme) || !NotificationService.CHOICES.keySet().containsAll(muted))
            throw new Problem(HttpStatus.BAD_REQUEST, "unknown_setting", "Unknown setting");
        String[] kinds = muted.stream().map(Object::toString).distinct().sorted().toArray(String[]::new);
        jdbc.update("""
                insert into iam.user_settings(user_id, text_size, theme, muted) values (:id, :size, :theme, cast(:muted as text[]))
                on conflict (user_id) do update set text_size = excluded.text_size, theme = excluded.theme, muted = excluded.muted
                """, new MapSqlParameterSource(me()).addValue("size", size).addValue("theme", theme).addValue("muted", kinds, Types.ARRAY));
        audit.record(currentUser.requireId(), "update_settings", "user", currentUser.requireId(), null, null, Map.of("textSize", size, "theme", theme, "switchedOff", String.join(", ", kinds)), "Own settings changed");
    }

    private Map<String, Object> me() {
        return Map.of("id", currentUser.requireId());
    }
}
