package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Old cases from a file: upload, columns, mistakes, import, undo, and who may do and see what. */
class ImportTest extends RegistrationForms {
    private static final String DG = "demo.dg", SP = "demo.range.a", IO = "demo.io1", OTHER = "demo.io3", ADMIN = "acb.harika.020";
    private static final String HEADINGS = "Crime No,Type of case,Range,District,Date of registration,Brief facts,Stage,Closed on,Accused name,Designation,Municipality,Result,Investigating officer\n";
    private static int made;

    /** Each test starts without a file that waits. */
    @AfterEach
    void nothingWaits() {
        jdbc.update("update integration.case_imports set status = 'discarded', lines = '[]' where status = 'open'");
    }

    private String unit() {
        return jdbc.queryForObject("select o.unit_name from iam.users u join org.units o on o.unit_id = u.home_unit_id where u.login_name = ?", String.class, IO);
    }

    private static String old() {
        return "OLD/T/" + ++made;
    }

    private String row(String old, String rest) {
        return old + ",Trap," + unit() + ",Guntur,12/03/2019,\"Fictional facts, with a comma\"," + rest + "\n";
    }

    private HttpResponse<String> upload(String login, String name, byte[] file) throws Exception {
        return signedInAs(login).upload("/api/migration", Map.of(), name, HttpRequest.BodyPublishers.ofByteArray(file));
    }

    private String uploaded(String csv) throws Exception {
        HttpResponse<String> answer = upload(ADMIN, "old.csv", csv.getBytes(StandardCharsets.UTF_8));
        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
        return answer.body();
    }

    private HttpResponse<String> run(String upload) throws Exception {
        return signedInAs(ADMIN).post("/api/migration/" + JsonPath.read(upload, "$.id") + "/import", "{\"ready\":" + JsonPath.read(upload, "$.ready") + "}");
    }

    private Map<String, Object> imported(String old) {
        return jdbc.queryForMap("select c.*, s.code stage from casework.cases c join ref.lifecycle_stages s on s.stage_id = c.current_stage_id where legacy_key = ?", old);
    }

    private List<String> codes(String upload) {
        return JsonPath.read(upload, "$.mistakes[*].code");
    }

    @Test
    void theSampleFileIsReadAndItsMistakesAreFound() throws Exception {
        HttpResponse<byte[]> sample = signedInAs(ADMIN).bytes("/api/migration/sample");
        assertThat(sample.statusCode()).isEqualTo(200);
        HttpResponse<String> upload = upload(ADMIN, "sample.xlsx", sample.body());
        assertThat(upload.statusCode()).as(upload.body()).isEqualTo(200);
        assertThat((List<?>) JsonPath.read(upload.body(), "$.missing")).isEmpty();
        assertThat(codes(upload.body())).containsExactly("twice_in_file", "not_on_list", "bad_date", "before_registration");
        assertThat((Integer) JsonPath.read(upload.body(), "$.ready")).isEqualTo(6);
        assertThat(jdbc.queryForObject("select count(*) from casework.cases where legacy_key = 'OLD/2019/001'", Integer.class)).as("a check writes nothing").isZero();
    }

    @Test
    void aCaseComesInWithItsStageDatesPeopleAndResult() throws Exception {
        String done = old(), open = old();
        String officer = jdbc.queryForObject("select display_name from iam.users where login_name = ?", String.class, IO);
        String upload = uploaded(HEADINGS + row(done, "Judgement,20.08.2022,Fictional Uma,Clerk,Guntur,Convicted,") + row(open, "Investigation,,,,,," + officer));
        assertThat(codes(upload)).isEmpty();
        assertThat(run(upload).statusCode()).isEqualTo(200);

        Map<String, Object> first = imported(done), second = imported(open);
        assertThat(first.get("status")).isEqualTo("disposed");
        assertThat(first.get("stage")).isEqualTo("JUDGEMENT");
        assertThat(second.get("status")).isEqualTo("investigation");
        assertThat(first.get("case_no").toString()).matches("ACB/\\d{4}/\\d{5}");
        String page = signedInAs(SP).get("/api/cases/" + first.get("case_id")).body();
        assertThat(page).contains(done, "Fictional facts, with a comma", "Fictional Uma");
        assertThat((String) JsonPath.read(page, "$.court.result.result")).isEqualTo("convicted");
        assertThat(jdbc.queryForMap("select s.due_at, a.is_suggestion from workflow.case_stages s join casework.case_assignments a using (case_id) where s.case_id = ? and s.status = 'in_progress'", second.get("case_id"))).containsEntry("due_at", null).containsEntry("is_suggestion", true);
        assertThat(signedInAs(IO).get("/api/cases?q=" + open.replace("/", "%2F")).body()).contains(second.get("case_no").toString());
        assertThat(jdbc.queryForObject("select lines::text from integration.case_imports where import_id = ?::uuid", String.class, (String) JsonPath.read(upload, "$.id"))).as("the rows are not kept").isEqualTo("[]");

        assertThat(signedInAs(IO).get("/api/cases/" + first.get("case_id")).statusCode()).as("no case without being its officer").isIn(403, 404);
        assertThat(signedInAs(OTHER).get("/api/cases/" + first.get("case_id")).statusCode()).as("another range").isIn(403, 404);
        assertThat(signedInAs(ADMIN).get("/api/cases/" + first.get("case_id")).statusCode()).as("the administrator").isIn(403, 404);
        assertThat(run(upload).body()).contains("import_finished");
        assertThat(codes(uploaded(HEADINGS + row(done, ",,,,,,")))).containsExactly("already_imported");
    }

    @Test
    void everyMistakeIsNamed() throws Exception {
        LocalDate tomorrow = LocalDate.now(clock.withZone(java.time.ZoneId.of("Asia/Kolkata"))).plusDays(1);
        String u = unit(), start = ",Trap," + u + ",Guntur,12/03/2019,Facts,";
        String upload = uploaded(HEADINGS
                + start + ",,,,,,\n"
                + old() + ",Discreet Enquiry," + u + ",Guntur,12/03/2019,Facts,,,,,,,\n"
                + old() + ",Trap,Nowhere,Guntur," + tomorrow + ",Facts,,,,,,,\n"
                + old() + start + "Judgement,,,,,,\n"
                + old() + start + "Investigation,,,,,Convicted,\n"
                + old() + start + "Complaint,,,,,,\n"
                + old() + start + ",,,,,,Nobody Here\n"
                + old() + ",Trap," + u + ",Guntur,1919-01-01,Facts,,,,,,,\n");
        assertThat(codes(upload)).containsExactly("required", "discreet_not_here", "not_on_list", "in_future", "judgement_needs_date", "result_needs_judgement", "stage_not_for_type", "officer_not_in_unit", "too_early");
        assertThat((Integer) JsonPath.read(upload, "$.ready")).isZero();
        assertThat(run(upload).body()).contains("import_nothing");
    }

    @Test
    void columnsAreMatchedByAPerson() throws Exception {
        String upload = uploaded("Ref;Kind;Range;District;Started;Gist\n" + old() + ";Trap;" + unit() + ";Guntur;12-03-2019;Facts\n"), id = JsonPath.read(upload, "$.id");
        assertThat((List<String>) JsonPath.read(upload, "$.missing")).containsExactly("old_number", "case_type", "registered_on");
        Browser admin = signedInAs(ADMIN);
        assertThat(admin.post("/api/migration/" + id + "/import", "{\"ready\":1}").body()).contains("import_columns_missing");
        assertThat(admin.send("PUT", "/api/migration/" + id + "/columns", "{\"old_number\":0,\"case_type\":0}").body()).contains("import_columns_wrong");
        assertThat(admin.send("PUT", "/api/migration/" + id + "/columns", "{\"old_number\":9}").body()).contains("import_columns_wrong");
        assertThat(admin.send("PUT", "/api/migration/" + id + "/columns", "{\"password\":1}").body()).contains("import_columns_wrong");
        String matched = admin.send("PUT", "/api/migration/" + id + "/columns", "{\"old_number\":0,\"case_type\":1,\"unit\":2,\"district\":3,\"registered_on\":4,\"summary\":5}").body();
        assertThat((Integer) JsonPath.read(matched, "$.ready")).isEqualTo(1);
        assertThat(admin.post("/api/migration/" + id + "/import", "{\"ready\":2}").body()).contains("import_changed");
        assertThat(admin.send("DELETE", "/api/migration/" + id, null).statusCode()).isEqualTo(204);
        assertThat(admin.get("/api/migration/" + id).body()).contains("import_finished");
    }

    @Test
    void anImportIsUndoneExceptForCasesSomebodyWorkedOn() throws Exception {
        String left = old(), worked = old(), rest = "Investigation,,,,,," + jdbc.queryForObject("select display_name from iam.users where login_name = ?", String.class, IO);
        String upload = uploaded(HEADINGS + row(left, rest) + row(worked, rest)), id = JsonPath.read(upload, "$.id");
        int before = JsonPath.read(signedInAs(DG).get("/api/cases").body(), "$.length()");
        run(upload);
        Object leftId = imported(left).get("case_id"), workedId = imported(worked).get("case_id");
        assertThat(signedInAs(IO).get("/api/cases/" + leftId).statusCode()).as("opening it is not work on it").isEqualTo(200);
        assertThat(signedInAs(IO).send("PUT", "/api/cases/" + workedId + "/municipality", "{\"municipality\":\"GUNTUR\"}").statusCode()).isEqualTo(204);

        assertThat(signedInAs(ADMIN).post("/api/migration/" + id + "/undo", "{}").statusCode()).as("a reason is needed").isEqualTo(422);
        String undone = signedInAs(ADMIN).post("/api/migration/" + id + "/undo", "{\"reason\":\"Wrong file\"}").body();
        assertThat((Integer) JsonPath.read(undone, "$.setAside")).isEqualTo(1);
        assertThat((Integer) JsonPath.read(undone, "$.kept")).isEqualTo(1);
        assertThat(signedInAs(IO).get("/api/cases/" + leftId).statusCode()).isIn(403, 404);
        assertThat(signedInAs(DG).get("/api/cases/" + leftId).statusCode()).isIn(403, 404);
        assertThat(signedInAs(IO).get("/api/cases/" + workedId).statusCode()).isEqualTo(200);
        assertThat(imported(left).get("import_undone_at")).as("nothing is deleted").isNotNull();
        assertThat((Integer) JsonPath.read(signedInAs(DG).get("/api/cases").body(), "$.length()")).isLessThanOrEqualTo(before + 1);
        assertThat(signedInAs(ADMIN).post("/api/migration/" + id + "/undo", "{\"reason\":\"Again\"}").body()).contains("import_not_undoable");

        String again = uploaded(HEADINGS + row(left, rest) + row(worked, rest));
        assertThat((Integer) JsonPath.read(again, "$.ready")).as("the one that was taken back can come again").isEqualTo(1);
        assertThat(codes(again)).containsExactly("already_imported");
        assertThat(run(again).statusCode()).isEqualTo(200);
        assertThat(signedInAs(ADMIN).post("/api/migration/" + JsonPath.read(again, "$.id") + "/undo", "{\"reason\":\"Second time\"}").statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForObject("select count(*) from casework.cases where legacy_key = ? and import_undone_at is not null", Integer.class, left)).as("undone twice").isEqualTo(2);
    }

    @Test
    void onlyAnAdministratorAndOnlyTheirOwnFile() throws Exception {
        String id = JsonPath.read(uploaded(HEADINGS + row(old(), ",,,,,,")), "$.id");
        for (String login : List.of(DG, IO, "acb.arun.007")) {
            Browser browser = signedInAs(login);
            assertThat(browser.get("/api/migration").statusCode()).as(login).isEqualTo(403);
            assertThat(browser.get("/api/migration/" + id).statusCode()).as(login).isEqualTo(403);
            assertThat(browser.post("/api/migration/" + id + "/import", "{\"ready\":1}").statusCode()).as(login).isEqualTo(403);
            assertThat(browser.post("/api/migration/" + id + "/undo", "{\"reason\":\"x\"}").statusCode()).as(login).isEqualTo(403);
        }
        jdbc.update("update integration.case_imports set created_by = (select user_id from iam.users where login_name = ?) where import_id = ?::uuid", DG, id);
        assertThat(signedInAs(ADMIN).get("/api/migration/" + id).statusCode()).as("the file of somebody else").isEqualTo(404);
        assertThat(signedInAs(ADMIN).get("/api/migration").body()).doesNotContain(id);
    }

    @Test
    void otherFilesAreRefused() throws Exception {
        assertThat(upload(ADMIN, "old.pdf", "%PDF-1.7".getBytes()).body()).contains("import_wrong_type");
        assertThat(upload(ADMIN, "old.xlsx", "not a workbook".getBytes()).body()).contains("import_wrong_type");
        assertThat(upload(ADMIN, "old.xlsx", new byte[]{'P', 'K', 3, 4, 0, 0, 0}).body()).contains("import_unreadable");
        assertThat(upload(ADMIN, "old.csv", HEADINGS.getBytes()).body()).contains("import_empty");
        assertThat(upload(ADMIN, "old.csv", new byte[]{'a', (byte) 0xE9, '\n', 'b'}).body()).contains("import_not_utf8");
        assertThat(upload(ADMIN, "old.csv", ("a\n" + "b\n".repeat(1001)).getBytes()).body()).contains("import_too_many");
        assertThat(upload(ADMIN, "old.csv", ("a,".repeat(41) + "a\nb\n").getBytes()).body()).contains("import_columns");
        assertThat(upload(ADMIN, "old.csv", new byte[5 * 1024 * 1024 + 1]).body()).contains("import_too_large");
    }

    @Test
    void excelDatesNumbersAndFormulasAreRead() throws Exception {
        String old = old();
        try (XSSFWorkbook book = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = book.createSheet();
            String[] heads = {"Case No", "Type", "Unit", "జిల్లా", "Registered on", "Summary"};
            for (int i = 0; i < heads.length; i++) (sheet.getRow(0) == null ? sheet.createRow(0) : sheet.getRow(0)).createCell(i).setCellValue(heads[i]);
            var row = sheet.createRow(3);
            row.createCell(0).setCellValue(2019004);
            row.createCell(1).setCellValue("TRAP");
            Cell formula = row.createCell(2);
            formula.setCellFormula("\"" + unit() + "\"");
            book.getCreationHelper().createFormulaEvaluator().evaluateFormulaCell(formula);
            row.createCell(3).setCellValue("guntur");
            CellStyle date = book.createCellStyle();
            date.setDataFormat(book.createDataFormat().getFormat("dd/mm/yyyy"));
            Cell day = row.createCell(4);
            day.setCellValue(LocalDate.of(2019, 3, 12));
            day.setCellStyle(date);
            row.createCell(5).setCellValue("Fictional " + old);
            book.write(out);
            String upload = upload(ADMIN, "old.xlsx", out.toByteArray()).body();
            assertThat((Integer) JsonPath.read(upload, "$.ready")).as(upload).isEqualTo(1);
            assertThat((List<String>) JsonPath.read(upload, "$.examples[0]")).contains("2019004", "2019-03-12");
        }
    }
}
