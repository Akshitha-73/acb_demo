package in.ac.ap.acms.drafting;

import in.ac.ap.acms.Problem;
import in.ac.ap.acms.access.AuditLog;
import in.ac.ap.acms.drafting.WordTemplate.Checked;
import in.ac.ap.acms.registration.FieldReader;
import in.ac.ap.acms.registration.InvalidForm;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Types;
import java.time.Clock;
import java.util.*;

/**
 * Word templates. A person's own templates are private: nobody else sees them, not even the DG or an administrator.
 * Everybody can use the default ones, and only an administrator changes them. A change is a new version, and the older ones stay.
 */
@Service
public class TemplateService {
    private static final int MOST = 50;
    private final NamedParameterJdbcTemplate jdbc;
    private final AuditLog audit;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionTemplate transaction;

    TemplateService(NamedParameterJdbcTemplate jdbc, AuditLog audit, ObjectMapper json, Clock clock, TransactionTemplate transaction) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.json = json;
        this.clock = clock;
        this.transaction = transaction;
    }

    /** owner: whose templates are meant, or null for the default ones. actor: who does it. */
    public record Shelf(UUID actor, UUID owner) {
        static Shelf own(UUID user) {
            return new Shelf(user, user);
        }

        static Shelf defaults(UUID administrator) {
            return new Shelf(administrator, null);
        }
    }

    record Version(UUID id, UUID template, int no, DraftType type, String name, byte[] file, String fileName, Map<Integer, String> places) {
        /** With the fields that a person has confirmed. */
        byte[] ready() {
            return WordTemplate.place(file, places);
        }
    }

    static String sha256(byte[] file) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Problem notFound() {
        return new Problem(HttpStatus.NOT_FOUND, "template_not_found", "This template was not found");
    }

    // ---------- Reading ----------

    /** What a person can choose for one kind of document. type: null for every kind. */
    public Map<String, Object> list(UUID userId, String type) {
        return Map.of("defaults", rows(null, type), "mine", rows(userId, type));
    }

    List<Map<String, Object>> rows(UUID owner, String type) {
        return jdbc.queryForList("""
                select t.template_id::text id, t.name, t.draft_type type, v.version_no version, v.file_name "fileName", to_char(v.created_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') "time"
                from docs.templates t join lateral (select * from docs.template_versions x where x.template_id = t.template_id order by version_no desc limit 1) v on true
                where t.deleted_at is null and t.owner_id is not distinct from cast(:owner as uuid) and (cast(:type as text) is null or t.draft_type = :type) order by t.draft_type, lower(t.name)
                """, new MapSqlParameterSource().addValue("owner", owner, Types.OTHER).addValue("type", type, Types.VARCHAR));
    }

    /** The full list of fields for one kind of document. */
    public List<Map<String, String>> fields(String type) {
        DraftType t = type(type);
        return TemplateFields.of(t).stream().map(f -> Map.of("code", f.code(), "label", f.label(), "text", TemplateFields.section(t, f.code()).map(DraftText.Section::heading).orElse(""))).toList();
    }

    private static DraftType type(Object code) {
        return DraftType.of(code).orElseThrow(() -> new Problem(HttpStatus.BAD_REQUEST, "document_type_not_offered", "This document does not suit the type or stage of the case"));
    }

    /** The newest version, or the one with this number. shelf.owner decides whose templates are looked at. */
    Version version(Shelf shelf, UUID templateId, Integer no) {
        return jdbc.query("""
                select v.*, t.draft_type, t.name from docs.templates t join docs.template_versions v using (template_id)
                where t.template_id = :id and t.deleted_at is null and t.owner_id is not distinct from cast(:owner as uuid) and (cast(:no as int) is null or v.version_no = :no) order by v.version_no desc limit 1
                """, new MapSqlParameterSource("id", templateId).addValue("owner", shelf.owner(), Types.OTHER).addValue("no", no, Types.INTEGER), (r, i) -> new Version(r.getObject("version_id", UUID.class), templateId, r.getInt("version_no"), type(r.getString("draft_type")),
                r.getString("name"), r.getBytes("file"), r.getString("file_name"), places(r.getString("places")))).stream().findFirst().orElseThrow(TemplateService::notFound);
    }

    /** A default template, or one of this person's own. */
    Version usable(UUID userId, UUID templateId) {
        try {
            return version(Shelf.own(userId), templateId, null);
        } catch (Problem e) {
            return version(Shelf.defaults(userId), templateId, null);
        }
    }

    private Map<Integer, String> places(String saved) {
        Map<Integer, String> places = new TreeMap<>();
        for (Object item : json.readValue(saved, List.class)) if (item instanceof Map<?, ?> m) places.put(((Number) m.get("at")).intValue(), (String) m.get("field"));
        return places;
    }

    /** One template: its fields, its versions and, for a file without fields, where case details could go. */
    Map<String, Object> open(Shelf shelf, UUID templateId) {
        Version v = version(shelf, templateId, null);
        Set<String> fields = WordTemplate.check(v.ready(), v.type()).fields();
        List<Map<String, Object>> suggestions = WordTemplate.check(v.file(), v.type()).fields().isEmpty() ? WordTemplate.suggestions(v.file(), v.type()).stream().map(s -> Map.<String, Object>of("at", s.at(), "field", v.places().getOrDefault(s.at(), s.field()), "before", s.before(), "chosen", v.places().containsKey(s.at()))).toList() : List.of();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", templateId.toString());
        result.put("name", v.name());
        result.put("type", v.type().code);
        result.put("version", v.no());
        result.put("fields", fields);
        result.put("suggestions", suggestions);
        result.put("versions", jdbc.queryForList("select v.version_no \"no\", v.file_name \"fileName\", coalesce(u.display_name, 'ACMS') author, to_char(v.created_at at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') \"time\" from docs.template_versions v left join iam.users u on u.user_id = v.created_by where v.template_id = :id order by 1 desc", Map.of("id", templateId)));
        return result;
    }

    DraftReview.FileToSend file(Shelf shelf, UUID templateId, Integer no) {
        Version v;
        try {
            v = version(shelf, templateId, no);
        } catch (Problem e) {
            // An officer may also look at a default template.
            v = version(Shelf.defaults(shelf.actor()), templateId, no);
        }
        audit.record(shelf.actor(), "download_template", "document_template", templateId, null, null, Map.of("version", v.no()), "Template downloaded");
        return new DraftReview.FileToSend(v.fileName(), WordFile.MIME, v.file());
    }

    // ---------- Changing ----------

    /** Refuses unsafe files, and fields that cannot be filled: all of them together, so the writer corrects the file once. */
    private static void requireGood(byte[] file, DraftType type) {
        WordTemplate.requireSafe(file);
        Checked checked = WordTemplate.check(file, type);
        if (!checked.problems().isEmpty()) throw InvalidForm.wrong(new LinkedHashMap<>(checked.problems()));
    }

    /** Only letters, numbers, spaces and a few signs, and always .docx. */
    static String fileName(String sent) {
        String name = Objects.toString(sent, "").replaceAll(".*[/\\\\]", "").replaceAll("[^\\p{L}\\p{M}\\p{Nd} ._()-]", "_").replaceAll("(?i)\\.docx$", "").strip();
        return (name.isEmpty() ? "template" : name.length() > 100 ? name.substring(0, 100) : name) + ".docx";
    }

    @Transactional
    public Map<String, Object> add(Shelf shelf, String typeCode, String wantedName, String fileName, byte[] file) {
        FieldReader form = new FieldReader(clock);
        String name = form.text("name", wantedName, true, 100);
        if (!form.errors.isEmpty()) throw InvalidForm.wrong(form.errors);
        DraftType type = type(typeCode);
        requireGood(file, type);
        jdbc.queryForList("select user_id from iam.users where user_id = :user for update", Map.of("user", shelf.actor()));
        if (rows(shelf.owner(), null).size() >= MOST) throw new Problem(HttpStatus.CONFLICT, "template_most", "There are already 50 templates. Delete one first.");
        UUID id = jdbc.queryForObject("insert into docs.templates(owner_id, draft_type, name) values (cast(:owner as uuid), :type, :name) returning template_id", new MapSqlParameterSource().addValue("owner", shelf.owner(), Types.OTHER).addValue("type", type.code).addValue("name", name), UUID.class);
        addVersion(shelf.actor(), id, 1, fileName(fileName), file);
        audit.record(shelf.actor(), "create", "document_template", id, null, null, Map.of("name", name, "type", type.code, "default", shelf.owner() == null, "sha256", sha256(file)), "Template uploaded");
        return open(shelf, id);
    }

    @Transactional
    public Map<String, Object> addVersion(Shelf shelf, UUID templateId, String fileName, byte[] file) {
        Version old = version(shelf, templateId, null);
        requireGood(file, old.type());
        jdbc.queryForList("select template_id from docs.templates where template_id = :id for update", Map.of("id", templateId));
        int no = 1 + version(shelf, templateId, null).no();
        addVersion(shelf.actor(), templateId, no, fileName(fileName), file);
        audit.record(shelf.actor(), "update", "document_template", templateId, null, Map.of("version", no - 1), Map.of("version", no, "sha256", sha256(file)), "New version of a template");
        return open(shelf, templateId);
    }

    private void addVersion(UUID actor, UUID templateId, int no, String fileName, byte[] file) {
        jdbc.update("insert into docs.template_versions(template_id, version_no, file, file_name, sha256, created_by) values (:id, :no, :file, :name, :sha, :user)",
                new MapSqlParameterSource("id", templateId).addValue("no", no).addValue("file", file).addValue("name", fileName).addValue("sha", sha256(file)).addValue("user", actor, Types.OTHER));
    }

    /** places: [{at, field}], each one confirmed by a person. Only the suggested places can be chosen, with any field that this kind of document may have. */
    @Transactional
    public Map<String, Object> confirm(Shelf shelf, UUID templateId, Object places) {
        Version v = version(shelf, templateId, null);
        Set<Integer> offered = new HashSet<>();
        if (WordTemplate.check(v.file(), v.type()).fields().isEmpty()) WordTemplate.suggestions(v.file(), v.type()).forEach(s -> offered.add(s.at()));
        Problem wrong = new Problem(HttpStatus.BAD_REQUEST, "template_place", "This place is not in the file. Open the template again.");
        if (!(places instanceof List<?> list) || list.size() > 200) throw wrong;
        Map<Integer, String> chosen = new TreeMap<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> m) || !(m.get("at") instanceof Number at) || !(m.get("field") instanceof String field) || !offered.contains(at.intValue()) || TemplateFields.problem(v.type(), field) != null) throw wrong;
            chosen.put(at.intValue(), field);
        }
        Map<String, String> problems = WordTemplate.check(WordTemplate.place(v.file(), chosen), v.type()).problems();
        if (!problems.isEmpty()) throw InvalidForm.wrong(new LinkedHashMap<>(problems));
        jdbc.update("update docs.template_versions set places = cast(:places as jsonb) where version_id = :id", Map.of("id", v.id(), "places", json.writeValueAsString(chosen.entrySet().stream().map(e -> Map.of("at", e.getKey(), "field", e.getValue())).toList())));
        audit.record(shelf.actor(), "update", "document_template", templateId, null, Map.of("places", v.places().toString()), Map.of("places", chosen.toString()), "Places for case details confirmed");
        return open(shelf, templateId);
    }

    @Transactional
    public void delete(Shelf shelf, UUID templateId) {
        version(shelf, templateId, null);
        jdbc.update("update docs.templates set deleted_at = now() where template_id = :id", Map.of("id", templateId));
        audit.record(shelf.actor(), "delete", "document_template", templateId, null, null, null, "Template deleted. Documents that were made from it stay.");
    }

    // ---------- The first default templates ----------

    /** One for each kind of document, the first time the app starts with this feature. An administrator can replace them. */
    @EventListener(ApplicationReadyEvent.class)
    public void addDefaults() throws IOException {
        String text = new ClassPathResource("templates/defaults.txt").getContentAsString(StandardCharsets.UTF_8).replace("\r\n", "\n");
        transaction.executeWithoutResult(x -> {
            jdbc.queryForList("select pg_advisory_xact_lock(7261904)", Map.of());
            if (!jdbc.queryForList("select 1 from docs.templates where owner_id is null limit 1", Map.of()).isEmpty()) return;
            for (String part : text.split("(?m)^## ")) {
                if (!part.contains("|")) continue;
                String[] top = part.lines().findFirst().orElseThrow().split("\\|");
                DraftType type = type(top[0].strip());
                byte[] file = DefaultTemplate.write(part.substring(part.indexOf('\n') + 1).strip().lines().toList());
                requireGood(file, type);
                UUID id = jdbc.queryForObject("insert into docs.templates(draft_type, name) values (:type, :name) returning template_id", Map.of("type", type.code, "name", top[1].strip()), UUID.class);
                addVersion(null, id, 1, fileName(top[1].strip()), file);
            }
        });
    }
}
