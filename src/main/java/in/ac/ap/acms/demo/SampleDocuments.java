package in.ac.ap.acms.demo;

import in.ac.ap.acms.access.AuditLog;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;

/**
 * The fictional chargesheets and enquiry reports, for trying AI search. Only DemoCommand uses this. The text is in demo/documents.txt.
 * Nothing but the documents is added: no stage, date or status of a case changes. The running app puts them into the search index within a minute.
 */
@Component
class SampleDocuments {
    private static final String KEY = "demo/sample/", TITLE = " (fictional sample)";
    private static final Pattern DAY = Pattern.compile("\\{(-?\\d+)}");

    record Sample(String caseNo, String type, String title, List<String> pages) {
        boolean telugu() {
            return title.codePoints().anyMatch(c -> c >= 0x0C00 && c <= 0x0C7F);
        }

        String key() {
            return KEY + caseNo.replace('/', '-') + "-" + type + ".txt";
        }
    }

    private final JdbcTemplate jdbc;
    private final AuditLog audit;
    private final ObjectMapper json;

    SampleDocuments(JdbcTemplate jdbc, AuditLog audit, ObjectMapper json) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.json = json;
    }

    static List<Sample> all() {
        String text;
        try (InputStream file = Objects.requireNonNull(SampleDocuments.class.getResourceAsStream("/demo/documents.txt"))) {
            text = new String(file.readAllBytes(), StandardCharsets.UTF_8).replace("\r", "");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return Arrays.stream(text.split("(?m)^## ")).skip(1).map(d -> {
            String[] parts = d.split("\n", 2), head = parts[0].split(" \\| ");
            return new Sample(head[0], head[1], head[2].strip(), Arrays.stream(parts[1].split("(?m)^--- page\n")).map(String::strip).toList());
        }).toList();
    }

    /** {5} becomes the date five days after the case was registered, so a document always fits its case. */
    static String withDates(String page, LocalDate registered, boolean telugu) {
        DateTimeFormatter format = DateTimeFormatter.ofPattern("d MMMM yyyy", telugu ? Locale.of("te", "IN") : Locale.ENGLISH);
        return DAY.matcher(page).replaceAll(m -> registered.plusDays(Integer.parseInt(m.group(1))).format(format));
    }

    /** Safe to run again: a document that is there already is left as it is, and one that was removed comes back. */
    @Transactional
    public List<String> add() {
        List<String> done = new ArrayList<>();
        UUID system = system();
        for (Sample s : all()) {
            Map<String, Object> found = jdbc.queryForList("select case_id, (coalesce(registered_at, opened_at) at time zone 'Asia/Kolkata')::date::text as day from casework.cases where case_no = ?", s.caseNo()).stream().findFirst()
                    .orElseThrow(() -> new DemoProblem("The case " + s.caseNo() + " is not here"));
            UUID caseId = (UUID) found.get("case_id");
            List<Map<String, Object>> before = jdbc.queryForList("select d.document_id, d.status from docs.documents d join docs.document_versions v on v.document_version_id = d.current_version_id where v.storage_key = ?", s.key());
            if (!before.isEmpty() && before.getFirst().get("status").equals("active")) continue;
            UUID document;
            if (!before.isEmpty()) {
                document = (UUID) before.getFirst().get("document_id");
                jdbc.update("update docs.documents set status = 'active' where document_id = ?", document);
            } else {
                List<String> pages = s.pages().stream().map(p -> withDates(p, LocalDate.parse((String) found.get("day")), s.telugu())).toList();
                document = UUID.randomUUID();
                UUID version = UUID.randomUUID();
                byte[] content = String.join("\n\n", pages).getBytes(StandardCharsets.UTF_8);
                jdbc.update("insert into docs.documents(document_id, case_id, document_type, title, status) values (?, ?, ?, ?, 'active')", document, caseId, s.type(), s.title() + TITLE);
                jdbc.update("insert into docs.document_versions(document_version_id, document_id, version_no, storage_key, original_filename, mime_type, size_bytes, sha256, ocr_status, metadata) values (?, ?, 1, ?, ?, 'text/plain', ?, ?, 'complete', cast(? as jsonb))",
                        version, document, s.key(), s.key().substring(KEY.length()), content.length, sha256(content), json.writeValueAsString(Map.of("pages", pages.size(), "language", s.telugu() ? "te" : "en", "synthetic", true)));
                for (int i = 0; i < pages.size(); i++) jdbc.update("insert into docs.text_chunks(document_version_id, chunk_no, page_from, page_to, text_content) values (?, ?, ?, ?, ?)", version, i + 1, i + 1, i + 1, pages.get(i));
                jdbc.update("update docs.documents set current_version_id = ? where document_id = ?", version, document);
            }
            audit.record(system, "demo_add_document", "document", document, caseId, null, Map.of("title", s.title() + TITLE), DemoUsers.reason("Fictional sample document for AI search"));
            done.add(s.caseNo() + ": " + s.title());
        }
        return done.isEmpty() ? List.of("All sample documents are here already.") : done;
    }

    /** They are withdrawn, not deleted. The app takes them out of the search index. */
    @Transactional
    public List<String> remove() {
        List<Map<String, Object>> here = jdbc.queryForList("select d.document_id, d.case_id, d.title, c.case_no from docs.documents d join docs.document_versions v on v.document_version_id = d.current_version_id join casework.cases c using (case_id) where v.storage_key like ? and d.status = 'active' order by c.case_no", KEY + "%");
        UUID system = system();
        for (Map<String, Object> d : here) {
            jdbc.update("update docs.documents set status = 'withdrawn' where document_id = ?", d.get("document_id"));
            audit.record(system, "demo_remove_document", "document", (UUID) d.get("document_id"), (UUID) d.get("case_id"), Map.of("title", d.get("title")), null, DemoUsers.reason("Fictional sample document withdrawn"));
        }
        return List.of(here.size() + " sample documents were withdrawn.");
    }

    private UUID system() {
        return jdbc.queryForList("select user_id from iam.users where login_name = ?", UUID.class, DemoUsers.SYSTEM).stream().findFirst().orElseThrow(() -> new DemoProblem("Run create-users first"));
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
