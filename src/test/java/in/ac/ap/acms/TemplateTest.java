package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import org.apache.poi.openxml4j.opc.PackageRelationshipTypes;
import org.apache.poi.wp.usermodel.HeaderFooterType;
import org.apache.poi.xwpf.usermodel.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.*;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.function.Consumer;
import java.util.zip.*;

import static org.assertj.core.api.Assertions.assertThat;

/** Word templates: the file checks, the fields, the layout that is kept, who can see a template, and what a document must not give away. Every name is fictional. */
class TemplateTest extends RegistrationForms {
    private static final String IO = "demo.io1", OTHER = "demo.io2", SP = "demo.range.a", DG = "demo.dg", ADMIN = "acb.harika.020";

    @AfterEach
    void onlyTheDefaultsStay() {
        jdbc.update("update docs.templates set deleted_at = now() where owner_id is not null or name like 'Test %'");
    }

    // ---------- Helpers ----------

    private HttpResponse<String> send(String login, String method, String path, Object... body) throws Exception {
        return signedInAs(login).send(method, "/api" + path, body.length == 0 ? null : mapper.writeValueAsString(map(body)));
    }

    private static byte[] word(Consumer<XWPFDocument> fill) throws IOException {
        try (XWPFDocument file = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            fill.accept(file);
            file.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] lines(String... lines) throws IOException {
        return word(file -> List.of(lines).forEach(l -> file.createParagraph().createRun().setText(l)));
    }

    private static XWPFDocument read(byte[] file) throws IOException {
        return new XWPFDocument(new ByteArrayInputStream(file));
    }

    private static String text(XWPFDocument file) {
        StringBuilder all = new StringBuilder();
        file.getBodyElements().forEach(e -> all.append(e instanceof XWPFParagraph p ? p.getText() : e instanceof XWPFTable t ? t.getText() : "").append('\n'));
        return all.toString();
    }

    /** The same Word file with one more or one changed part. */
    private static byte[] with(byte[] file, String name, java.util.function.UnaryOperator<String> change) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        boolean there = false;
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(file)); ZipOutputStream zip = new ZipOutputStream(out)) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                byte[] part = in.readAllBytes();
                if (e.getName().equals(name)) {
                    there = true;
                    part = change.apply(new String(part, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8);
                }
                zip.putNextEntry(new ZipEntry(e.getName()));
                zip.write(part);
            }
            if (!there) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write(change.apply("").getBytes(StandardCharsets.UTF_8));
            }
        }
        return out.toByteArray();
    }

    private HttpResponse<String> upload(String login, String path, Map<String, String> fields, byte[] file) throws Exception {
        return signedInAs(login).upload("/api" + path, fields, "Letter head.docx", HttpRequest.BodyPublishers.ofByteArray(file));
    }

    private HttpResponse<String> add(String login, String type, byte[] file) throws Exception {
        return upload(login, "/templates", Map.of("type", type, "name", "Test template"), file);
    }

    private String added(String login, String type, byte[] file) throws Exception {
        HttpResponse<String> r = add(login, type, file);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        return JsonPath.read(r.body(), "$.id");
    }

    private String draft(String login, String caseId, String type, String template) throws Exception {
        HttpResponse<String> r = send(login, "POST", "/cases/" + caseId + "/drafts", "type", type, "title", "Fictional paper", "request", "Keep it short", "documents", List.of(), "evidence", List.of(), "template", template);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        return JsonPath.read(r.body(), "$.id");
    }

    private String page(String draft) throws Exception {
        return send(IO, "GET", "/drafts/" + draft).body();
    }

    private HttpResponse<String> save(String draft, List<Map<String, Object>> content) throws Exception {
        return send(IO, "PUT", "/drafts/" + draft, "revision", JsonPath.read(page(draft), "$.revision"), "content", content);
    }

    private XWPFDocument download(String draft) throws Exception {
        return read(signedInAs(IO).bytes("/api/drafts/" + draft + "/file?format=docx").body());
    }

    private String newCase() throws Exception {
        return json(register(signedInAs(IO), form("TRAP", IO)), "$.caseId");
    }

    private String investigating() throws Exception {
        String id = readyToMove(newCase());
        String stage;
        while (!(stage = jdbc.queryForObject("select s.code from casework.cases c join ref.lifecycle_stages s on s.stage_id=c.current_stage_id where c.case_id=?::uuid", String.class, id)).equals("INVESTIGATION"))
            assertThat(send(IO, "POST", "/cases/" + id + "/stage", "move", "forward", "from", stage, "date", LocalDate.now(ZoneId.of("Asia/Kolkata")).toString(), "note", "Fictional note").statusCode()).isEqualTo(200);
        return id;
    }

    private List<String> codes(String draft) throws Exception {
        return JsonPath.read(send(IO, "GET", "/drafts/" + draft + "/check").body(), "$[*].code");
    }

    // ---------- The file ----------

    @Test
    void onlyAPlainWordFileIsTaken() throws Exception {
        byte[] good = lines("Case {{case_number}}");
        String link = "<Relationship Id=\"rIdX\" Type=\"%s\" Target=\"%s\" TargetMode=\"External\"/></Relationships>";
        Map<String, byte[]> refused = new LinkedHashMap<>();
        refused.put("template_not_word", "This is only text".getBytes(StandardCharsets.UTF_8));
        refused.put("template_macros", with(good, "word/vbaProject.bin", x -> "macro"));
        refused.put("template_embedded", with(good, "word/embeddings/oleObject1.xlsx", x -> "sheet"));
        refused.put("template_outside_links", with(good, "word/_rels/document.xml.rels", x -> x.contains("</Relationships>") ? x.replace("</Relationships>", link.formatted(PackageRelationshipTypes.IMAGE_PART, "http://example.com/a.png")) : "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" + link.formatted(PackageRelationshipTypes.IMAGE_PART, "http://example.com/a.png")));
        for (var file : refused.entrySet()) {
            HttpResponse<String> r = add(IO, "other_document", file.getValue());
            assertThat(r.statusCode()).as(file.getKey()).isEqualTo(400);
            assertThat((String) JsonPath.read(r.body(), "$.code")).isEqualTo(file.getKey());
        }
        // A Word field that reads another file, one that runs a program, a file with macros inside a plain name, and an XML trick.
        for (String instruction : List.of("INCLUDETEXT \"C:/secret.docx\"", "DDEAUTO cmd \"/c calc\"", "INCLUDEPICTURE \"http://example.com/x\""))
            assertThat(add(IO, "other_document", word(f -> f.createParagraph().getCTP().addNewFldSimple().setInstr(instruction))).body()).as(instruction).contains("template_outside_links");
        assertThat(add(IO, "other_document", with(good, "[Content_Types].xml", x -> x.replace("wordprocessingml.document.main+xml", "x").replace("application/vnd.openxmlformats-officedocument.x", "application/vnd.ms-word.document.macroEnabled.main+xml"))).body()).contains("template_macros");
        assertThat(add(IO, "other_document", with(good, "word/document.xml", x -> x.replaceFirst("<w:document", "<!DOCTYPE a [<!ENTITY b SYSTEM \"file:///etc/passwd\">]><w:document"))).statusCode()).isEqualTo(400);
        assertThat(add(IO, "other_document", new byte[5 * 1024 * 1024 + 1]).statusCode()).isEqualTo(413);
        assertThat(jdbc.queryForObject("select count(*) from docs.templates where owner_id is not null and deleted_at is null", Integer.class)).isZero();
    }

    @Test
    void unknownFieldsAreAllReportedAndNothingIsStored() throws Exception {
        HttpResponse<String> r = add(IO, "press_note", word(f -> {
            f.createParagraph().createRun().setText("{{case_numbr}} and {{complainant_names}}");
            f.createParagraph().createRun().setText("Facts: {{ai_facts}}");
            f.createParagraph().createRun().setText("{{ Case Number }}");
        }));
        assertThat(r.statusCode()).isEqualTo(422);
        assertThat((Map<String, String>) JsonPath.read(r.body(), "$.errors")).containsOnly(Map.entry("case_numbr", "field_unknown"), Map.entry("complainant_names", "field_not_here"), Map.entry("ai_facts", "field_alone"));
        assertThat(jdbc.queryForObject("select count(*) from docs.templates where owner_id is not null and deleted_at is null", Integer.class)).isZero();
        assertThat((List<String>) JsonPath.read(send(IO, "GET", "/templates/fields?type=witness_notice").body(), "$[*].code")).contains("case_number").doesNotContain("accused_names", "ai_summary", "case_type");
    }

    // ---------- The layout ----------

    @Test
    void theLayoutStaysAndOnlyTheFieldsAreFilled() throws Exception {
        byte[] file = word(f -> {
            f.createHeader(HeaderFooterType.DEFAULT).createParagraph().createRun().setText("Fictional letterhead · {{unit}}");
            f.createFooter(HeaderFooterType.DEFAULT).createParagraph().createRun().setText("Ref {{document_number}}");
            XWPFParagraph p = f.createParagraph();
            p.setAlignment(ParagraphAlignment.RIGHT);
            // Word often cuts a field into several pieces.
            for (String part : List.of("Case ", "{{case", "_num", "ber}} of the unit")) {
                XWPFRun run = p.createRun();
                run.setText(part);
                run.setFontFamily("Garamond");
                run.setFontSize(13);
                run.setItalic(part.equals("{{case"));
            }
            XWPFTable t = f.createTable(1, 2);
            t.getRow(0).getCell(0).setText("Accused");
            t.getRow(0).getCell(1).setText("{{accused_names}}");
            f.createParagraph().createRun().setText("{{ai_summary}}");
            f.createParagraph().createRun().setText("{{signatory}}");
        });
        String template = added(IO, "other_document", file), caseId = newCase(), draft = draft(IO, caseId, "other_document", template), page = page(draft);
        String caseNo = jdbc.queryForObject("select case_no from casework.cases where case_id=?::uuid", String.class, caseId), accused = jdbc.queryForObject("select person_name from casework.case_parties where case_id=?::uuid and role_in_case='accused' limit 1", String.class, caseId);
        assertThat((List<String>) JsonPath.read(page, "$.sections[*].key")).containsExactly("summary");
        try (XWPFDocument made = download(draft)) {
            assertThat(text(made)).contains("Case " + caseNo + " of the unit").contains(accused).contains("[To be completed: a summary of the case]").contains("Signatory: not confirmed yet").doesNotContain("{{");
            XWPFParagraph first = made.getParagraphs().getFirst();
            assertThat(first.getAlignment()).isEqualTo(ParagraphAlignment.RIGHT);
            assertThat(first.getRuns()).allMatch(r -> r.getFontFamily().equals("Garamond") && r.getFontSizeAsDouble() == 13);
            assertThat(first.getRuns().get(1).isItalic()).isTrue();
            assertThat(made.getHeaderList().getFirst().getText()).contains("Fictional letterhead").contains("DRAFT - NOT APPROVED");
            assertThat(made.getFooterList().getFirst().getText()).contains("(number given at approval)");
        }
        // The stored file is the uploaded one.
        assertThat(signedInAs(IO).bytes("/api/templates/" + template + "/file").body()).isEqualTo(file);
        // The page changes one word. The other words keep their look.
        List<Map<String, Object>> content = JsonPath.read(page, "$.content");
        ((List<Map<String, Object>>) content.getFirst().get("runs")).getFirst().put("t", "Case " + caseNo + " of this unit");
        assertThat(save(draft, content).statusCode()).isEqualTo(200);
        try (XWPFDocument made = download(draft)) {
            assertThat(made.getParagraphs().getFirst().getText()).isEqualTo("Case " + caseNo + " of this unit");
            assertThat(made.getParagraphs().getFirst().getRuns()).allMatch(r -> r.getFontFamily().equals("Garamond"));
        }
        // It cannot add or take away a paragraph.
        assertThat(save(draft, content.subList(1, content.size())).body()).contains("document_layout");
    }

    @Test
    void everyPageOfATemplateDraftSaysThatItIsNotApproved() throws Exception {
        byte[] file = word(f -> {
            f.createParagraph().createRun().setText("First page of {{case_number}}");
            f.getDocument().getBody().addNewSectPr().addNewTitlePg();
            f.setEvenAndOddHeadings(true);
        });
        try (XWPFDocument made = download(draft(IO, newCase(), "other_document", added(IO, "other_document", file)))) {
            assertThat(made.getHeaderList()).hasSize(3).allMatch(h -> h.getText().contains("DRAFT - NOT APPROVED"));
            for (XWPFHeader h : made.getHeaderList()) assertThat(h._getHdrFtr().xmlText()).contains("rotation:315");
        }
    }

    @Test
    void typedTextStaysWhereItWasTyped() throws Exception {
        byte[] file = word(f -> {
            f.createParagraph().createRun().setText("Put up for orders.");
            XWPFRun lines = f.createParagraph().createRun();
            lines.setText("First");
            lines.addBreak();
            lines.addBreak();
            lines.setText("Last");
        });
        String draft = draft(IO, newCase(), "other_document", added(IO, "other_document", file));
        List<Map<String, Object>> content = new ArrayList<>(JsonPath.<List<Map<String, Object>>>read(page(draft), "$.content"));
        content.get(0).put("runs", List.of(Map.of("t", "Now put up for the orders today.")));
        content.get(1).put("runs", List.of(Map.of("t", "The First\nMiddle\nThe Last")));
        assertThat(save(draft, content).statusCode()).isEqualTo(200);
        try (XWPFDocument made = download(draft)) {
            assertThat(made.getParagraphs().get(0).getText()).isEqualTo("Now put up for the orders today.");
            assertThat(made.getParagraphs().get(1).getText()).isEqualTo("The First\nMiddle\nThe Last");
        }
        content.get(0).put("runs", List.of(Map.of("t", "Now Put up for orders.")));
        content.get(1).put("runs", List.of(Map.of("t", "First\nMiddle\nLast")));
        assertThat(save(draft, content).statusCode()).isEqualTo(200);
        try (XWPFDocument made = download(draft)) {
            assertThat(made.getParagraphs().get(0).getText()).isEqualTo("Now Put up for orders.");
            assertThat(made.getParagraphs().get(1).getText()).isEqualTo("First\nMiddle\nLast");
        }
    }

    @Test
    void aFileFromAnotherProgramWithoutASettingsPartWorksToo() throws Exception {
        String space = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"";
        Map<String, String> parts = Map.of(
                "[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>",
                "_rels/.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>",
                "word/document.xml", "<w:document " + space + "><w:body><w:p><w:r><w:t>Case {{case_number}}</w:t></w:r></w:p></w:body></w:document>");
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(file)) {
            for (Map.Entry<String, String> part : parts.entrySet()) {
                zip.putNextEntry(new java.util.zip.ZipEntry(part.getKey()));
                zip.write(part.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
        }
        try (XWPFDocument made = download(draft(IO, newCase(), "other_document", added(IO, "other_document", file.toByteArray())))) {
            assertThat(made.getHeaderList()).isNotEmpty().allMatch(h -> h.getText().contains("DRAFT - NOT APPROVED"));
        }
    }

    @Test
    void aFileWithoutFieldsGetsSuggestionsThatAPersonConfirms() throws Exception {
        byte[] file = word(f -> {
            for (String line : List.of("Case No: ............", "Name of the accused:", "Facts of the case", "", "Yours faithfully")) f.createParagraph().createRun().setText(line);
            XWPFTable t = f.createTable(1, 2);
            t.getRow(0).getCell(0).setText("District");
        });
        HttpResponse<String> r = add(IO, "other_document", file);
        assertThat((List<String>) JsonPath.read(r.body(), "$.suggestions[*].field")).containsExactly("case_number", "accused_details", "ai_summary", "district");
        assertThat((List<Boolean>) JsonPath.read(r.body(), "$.suggestions[*].chosen")).containsOnly(false);
        String id = JsonPath.read(r.body(), "$.id");
        List<Map<String, Object>> all = JsonPath.read(r.body(), "$.suggestions");
        // One is left out, and one gets another field.
        List<Map<String, Object>> chosen = List.of(Map.of("at", all.get(0).get("at"), "field", "case_number"), Map.of("at", all.get(1).get("at"), "field", "accused_names"), Map.of("at", all.get(3).get("at"), "field", "district"));
        assertThat(send(IO, "PUT", "/templates/" + id + "/places", "places", chosen).statusCode()).isEqualTo(200);
        for (Map<String, Object> wrong : List.<Map<String, Object>>of(Map.of("at", 4, "field", "case_number"), Map.of("at", all.getFirst().get("at"), "field", "password")))
            assertThat(send(IO, "PUT", "/templates/" + id + "/places", "places", List.of(wrong)).statusCode()).isEqualTo(400);
        String caseId = newCase(), caseNo = jdbc.queryForObject("select case_no from casework.cases where case_id=?::uuid", String.class, caseId);
        try (XWPFDocument made = download(draft(IO, caseId, "other_document", id))) {
            assertThat(made.getParagraphs().getFirst().getText()).isEqualTo("Case No: " + caseNo);
            assertThat(made.getParagraphs().get(1).getText()).startsWith("Name of the accused: ").hasSizeGreaterThan(24);
            assertThat(made.getParagraphs().get(3).getText()).isEmpty();
            assertThat(made.getTables().getFirst().getRow(0).getCell(1).getText()).isNotBlank();
        }
        assertThat(signedInAs(IO).bytes("/api/templates/" + id + "/file").body()).isEqualTo(file);
    }

    @Test
    void aFileThatWasChangedInWordComesBackAsANewVersion() throws Exception {
        String template = added(IO, "other_document", lines("Case {{case_number}}", "{{ai_summary}}", "Last line", "{{signatory}}")), draft = draft(IO, newCase(), "other_document", template);
        int revision = JsonPath.read(page(draft), "$.revision");
        byte[] changed;
        try (XWPFDocument made = download(draft); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            made.getParagraphs().get(2).createRun().setText(", for {{accused_names}}");
            made.createParagraph().createRun().setText("A new last paragraph");
            made.write(out);
            changed = out.toByteArray();
        }
        HttpResponse<String> r = upload(IO, "/drafts/" + draft + "/file", Map.of("revision", "" + revision), changed);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        assertThat((List<String>) JsonPath.read(r.body(), "$[*].code")).contains("unfinished");
        String page = page(draft);
        // The place for the AI and the place of the name are still there.
        assertThat((List<String>) JsonPath.read(page, "$.sections[*].key")).containsExactly("summary");
        assertThat(page).contains("{{signatory}}").contains("A new last paragraph").contains("Last line, for ").doesNotContain("NOT APPROVED").doesNotContain("{{accused_names}}");
        try (XWPFDocument made = download(draft)) {
            assertThat(made.getHeaderList().stream().map(XWPFHeader::getText).reduce("", String::concat).split("DRAFT - NOT APPROVED", -1)).hasSize(2);
            assertThat(text(made).split("Signatory: not confirmed yet", -1)).hasSize(2);
        }
        // An old window cannot overwrite it, and an older version comes back with its own Word file.
        assertThat(upload(IO, "/drafts/" + draft + "/file", Map.of("revision", "" + revision), changed).statusCode()).isEqualTo(409);
        assertThat(send(IO, "POST", "/drafts/" + draft + "/versions/1/restore", "revision", JsonPath.read(page, "$.revision")).statusCode()).isEqualTo(204);
        assertThat(page(draft)).doesNotContain("A new last paragraph");
        assertThat(text(download(draft))).doesNotContain("A new last paragraph");
        // Not for a document without a template, and not with an unknown field.
        assertThat(upload(IO, "/drafts/" + draft + "/file", Map.of("revision", JsonPath.read(page(draft), "$.revision").toString()), lines("{{nothing_known}}")).statusCode()).isEqualTo(422);
    }

    // ---------- Who may ----------

    @Test
    void aTemplateIsPrivate() throws Exception {
        String id = added(IO, "other_document", lines("Private words of an officer")), caseId = newCase();
        for (String other : List.of(OTHER, SP, DG)) {
            assertThat(send(other, "GET", "/templates").body()).doesNotContain(id);
            assertThat(send(other, "GET", "/templates/" + id).statusCode()).as(other).isEqualTo(404);
            assertThat(send(other, "GET", "/templates/" + id + "/file").statusCode()).isEqualTo(404);
            assertThat(send(other, "DELETE", "/templates/" + id).statusCode()).isEqualTo(404);
            assertThat(upload(other, "/templates/" + id + "/versions", Map.of(), lines("Mine now")).statusCode()).isEqualTo(404);
        }
        assertThat(send(SP, "POST", "/cases/" + caseId + "/drafts", "type", "other_document", "title", "Fictional", "request", "x", "template", id).statusCode()).isEqualTo(404);
        for (String path : List.of("/default-templates", "/default-templates/" + id, "/default-templates/" + id + "/file")) assertThat(send(ADMIN, "GET", path).body()).doesNotContain("Private words").doesNotContain("Test template");
        assertThat(send(ADMIN, "GET", "/default-templates/" + id).statusCode()).isEqualTo(404);
        assertThat(send(ADMIN, "GET", "/templates").statusCode()).isEqualTo(403);
    }

    @Test
    void onlyAnAdministratorChangesTheDefaults() throws Exception {
        List<String> defaults = JsonPath.read(send(IO, "GET", "/templates").body(), "$.defaults[*].type");
        assertThat(defaults).containsExactlyInAnyOrder("press_note", "witness_notice", "enquiry_report", "government_letter", "chargesheet_draft", "other_document");
        assertThat(upload(DG, "/default-templates", Map.of("type", "press_note", "name", "Test default"), lines("x")).statusCode()).isEqualTo(403);
        HttpResponse<String> made = upload(ADMIN, "/default-templates", Map.of("type", "other_document", "name", "Test default"), lines("Version one {{case_number}}"));
        String id = JsonPath.read(made.body(), "$.id");
        assertThat(send(IO, "DELETE", "/templates/" + id).statusCode()).isEqualTo(404);
        String draft = draft(IO, newCase(), "other_document", id);
        assertThat(upload(ADMIN, "/default-templates/" + id + "/versions", Map.of(), lines("Version two {{case_number}}")).statusCode()).isEqualTo(200);
        // A document that was started before keeps its layout.
        assertThat(text(download(draft))).contains("Version one");
        assertThat(text(download(draft(IO, newCase(), "other_document", id)))).contains("Version two");
        assertThat((List<Integer>) JsonPath.read(send(ADMIN, "GET", "/default-templates/" + id).body(), "$.versions[*].no")).containsExactly(2, 1);
        assertThat(text(read(signedInAs(ADMIN).bytes("/api/default-templates/" + id + "/file?version=1").body()))).contains("Version one");
    }

    // ---------- What a document must not give away ----------

    @Test
    void aPressNoteHidesNothingInItsHeaderOrInANote() throws Exception {
        String caseId = readyToMove(newCase()), complainant = jdbc.queryForObject("select complainant from casework.trap_details where case_id=?::uuid", String.class, caseId);
        assertThat(complainant).isNotBlank();
        String good = draft(IO, caseId, "press_note", added(IO, "press_note", lines("Press note on {{case_number}}", "{{ai_facts}}")));
        assertThat(codes(good)).contains("unfinished").noneMatch(c -> c.startsWith("privacy"));
        for (byte[] file : List.of(word(f -> {
            f.createParagraph().createRun().setText("Press note");
            f.createHeader(HeaderFooterType.DEFAULT).createParagraph().createRun().setText("With thanks to " + complainant);
        }), word(f -> {
            f.createParagraph().createRun().setText("Press note");
            f.createFootnotes().createFootnote().createParagraph().createRun().setText("Told by " + complainant);
        }), lines("Press note", "Told by " + complainant))) {
            String draft = draft(IO, caseId, "press_note", added(IO, "press_note", file));
            assertThat(codes(draft)).contains("privacy_person");
            String page = page(draft);
            send(IO, "PUT", "/drafts/" + draft + "/signatory", "user", JsonPath.read(page, "$.signatory.options[0].id"));
            assertThat(send(IO, "POST", "/drafts/" + draft + "/send", "revision", JsonPath.read(page(draft), "$.revision"), "compared", true).body()).contains("press_note_reveals");
        }
    }

    @Test
    void theDefaultsPassTheFinalCheckAndTheirBlanksAreOnlyWhatIsMissing() throws Exception {
        String caseId = investigating();
        List<Map<String, Object>> defaults = JsonPath.read(send(IO, "GET", "/templates").body(), "$.defaults");
        for (Map<String, Object> d : defaults) {
            String type = (String) d.get("type");
            if (!((List<String>) JsonPath.read(send(IO, "GET", "/cases/" + caseId).body(), "$.documents.types")).contains(type)) continue;
            String draft = draft(IO, caseId, type, (String) d.get("id"));
            assertThat(codes(draft)).as(type).allMatch(c -> c.equals("unfinished"));
            assertThat(text(download(draft))).as(type).doesNotContain("{{");
        }
    }

    @Test
    void anApprovedTemplateDocumentHasItsNumberAndNameAndNoMark() throws Exception {
        String caseId = newCase(), template = added(IO, "other_document", lines("Note on {{case_number}}", "Nothing is missing here.", "{{signatory}}", "{{document_number}}")), draft = draft(IO, caseId, "other_document", template), page = page(draft);
        assertThat(send(IO, "PUT", "/drafts/" + draft + "/signatory", "user", userId(IO)).statusCode()).isEqualTo(204);
        assertThat(send(IO, "POST", "/drafts/" + draft + "/send", "revision", JsonPath.read(page(draft), "$.revision"), "compared", true).statusCode()).isEqualTo(204);
        String reviewer = jdbc.queryForObject("select u.login_name from docs.drafts d join iam.users u on u.user_id=d.reviewer_id where d.draft_id=?::uuid", String.class, draft);
        HttpResponse<String> decided = send(reviewer, "POST", "/drafts/" + draft + "/decision", "revision", JsonPath.read(page(draft), "$.revision"), "decision", "approve", "comments", "");
        assertThat(decided.statusCode()).as(decided.body()).isEqualTo(204);
        String no = JsonPath.read(page(draft), "$.documentNo"), name = jdbc.queryForObject("select display_name from iam.users where login_name=?", String.class, IO);
        try (XWPFDocument made = download(draft)) {
            assertThat(text(made)).contains(no).contains(name).doesNotContain("{{").doesNotContain("not confirmed");
            assertThat(made.getHeaderList().stream().map(XWPFHeader::getText).reduce("", String::concat)).doesNotContain("NOT APPROVED");
        }
    }

    @Test
    void theAiWritesOnlyIntoItsOwnParagraph() throws Exception {
        String draft = draft(IO, newCase(), "other_document", added(IO, "other_document", lines("{{ai_summary}}", "{{case_number}}")));
        assertThat(send(IO, "POST", "/drafts/" + draft + "/sections/summary/write", "x", 1).statusCode()).isEqualTo(200);
        assertThat(send(IO, "POST", "/drafts/" + draft + "/sections/main/write", "x", 1).statusCode()).isEqualTo(404);
        // Without Ollama the case details are there and the AI part waits.
        assertThat(text(download(draft))).contains("[To be completed: a summary of the case]").contains("ACB/");
    }
}
