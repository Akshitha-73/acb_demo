package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import in.ac.ap.acms.reports.SavedReports;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.io.ByteArrayInputStream;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** Reports: every number has its cases behind it, only cases the user can open are counted, and a saved report belongs to one person. */
class ReportTest extends RegistrationForms {
    private static final String DG = "demo.dg", DSP = "acb.arun.007", SP = "demo.range.a", IO = "demo.io1", ADMIN = "acb.harika.020", NAME = "Private weekly list";
    private static final List<String> KINDS = List.of("summary", "pending", "overdue", "officers", "stages", "convictions", "municipalities", "list");
    @Autowired
    SavedReports reports;
    @Autowired
    TestClock time;

    @AfterEach
    void nothingIsSaved() {
        time.ahead = Duration.ZERO;
        jdbc.update("update reporting.saved_reports set deleted_at = now(), next_run_at = null where deleted_at is null");
        jdbc.update("update iam.users set is_active = true where login_name = ?", IO);
    }

    private HttpResponse<String> run(String login, Object... spec) throws Exception {
        return signedInAs(login).post("/api/reports/run", mapper.writeValueAsString(map(spec)));
    }

    private String save(String login, String every, Object... spec) throws Exception {
        HttpResponse<String> r = signedInAs(login).post("/api/reports/saved", mapper.writeValueAsString(Map.of("name", NAME, "every", every, "spec", map(spec))));
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        return JsonPath.read(r.body(), "$.id");
    }

    /** Moves the clock to a day and hour in India. */
    private void at(LocalDate day, int hour) {
        time.ahead = Duration.between(java.time.Instant.now(), day.atTime(hour, 5).atZone(ZoneId.of("Asia/Kolkata")));
    }

    @Test
    void everyNumberHasExactlyItsCasesBehindIt() throws Exception {
        for (String login : List.of(DG, SP, DSP, IO)) {
            Browser user = signedInAs(login);
            for (String kind : KINDS) {
                String report = user.post("/api/reports/run", mapper.writeValueAsString(Map.of("kind", kind, "period", "all"))).body();
                List<Map<String, Object>> sections = JsonPath.read(report, "$.sections");
                for (Map<String, Object> section : sections) {
                    List<Map<String, Object>> heads = (List<Map<String, Object>>) section.get("heads"), rows = (List<Map<String, Object>>) section.get("rows");
                    for (int h = 0; h < heads.size(); h++) {
                        if ((Boolean) heads.get(h).get("days") || heads.get(h).get("figure") == null) continue;
                        for (Map<String, Object> row : rows.subList(0, Math.min(3, rows.size()))) {
                            List<Object> cells = (List<Object>) row.get("cells");
                            assertThat(cells).hasSize(heads.size());
                            HttpResponse<String> cases = user.post("/api/figures/cases", mapper.writeValueAsString(map("figure", heads.get(h).get("figure"), "key", "NONE".equals(section.get("group")) ? null : row.get("key"))));
                            assertThat((List<?>) JsonPath.read(cases.body(), "$[*]")).as(login + " " + kind + " " + section.get("group") + " " + row.get("key") + " " + h).hasSize(((Number) cells.get(h)).intValue());
                        }
                    }
                }
                Object cases = JsonPath.read(report, "$.cases");
                if (cases != null) assertThat((List<?>) cases).hasSize(JsonPath.read(report, "$.count"));
            }
        }
    }

    @Test
    void theNumbersAreThoseOfTheDatabase() throws Exception {
        String report = run(DG, "kind", "summary", "period", "all").body();
        Integer all = jdbc.queryForObject("select count(*) from casework.cases", Integer.class), pending = jdbc.queryForObject("select count(*) from casework.cases where lower(status) not in ('closed','disposed','judgement')", Integer.class);
        assertThat((List<Integer>) JsonPath.read(report, "$.sections[0].rows[0].cells")).startsWith(all).element(2).isEqualTo(pending);
        // The types add up to all of them.
        List<Integer> types = JsonPath.read(report, "$.sections[1].rows[*].cells[0]");
        assertThat(types.stream().mapToInt(x -> x).sum()).isEqualTo(all);
    }

    @Test
    void aPeriodCountsOnlyItsDays() throws Exception {
        for (String period : List.of("this_week", "last_week", "this_month", "last_month", "this_quarter", "last_quarter", "this_year", "w2026-09-16", "m2026-09", "q2026-3")) {
            String report = run(DG, "kind", "list", "period", period, "columns", List.of("registered")).body();
            LocalDate from = LocalDate.parse(JsonPath.read(report, "$.from")), to = LocalDate.parse(JsonPath.read(report, "$.to"));
            assertThat((Integer) JsonPath.read(report, "$.count")).as(period).isEqualTo(jdbc.queryForObject("select count(*) from casework.cases where (coalesce(registered_at, opened_at) at time zone 'Asia/Kolkata')::date between ? and ?", Integer.class, from, to));
            if (period.endsWith("week") || period.startsWith("w")) assertThat(from.getDayOfWeek()).isEqualTo(java.time.DayOfWeek.MONDAY);
            if (period.equals("q2026-3")) assertThat(List.of(from, to)).containsExactly(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 9, 30));
            if (period.equals("w2026-09-16")) assertThat(List.of(from, to)).containsExactly(LocalDate.of(2026, 9, 14), LocalDate.of(2026, 9, 20));
        }
    }

    @Test
    void wrongChoicesAreRefused() throws Exception {
        for (Map<String, Object> wrong : List.<Map<String, Object>>of(Map.of(), Map.of("kind", "secrets"), Map.of("kind", "list", "columns", List.of("complainant")), Map.of("kind", "list", "columns", List.of("witness")), Map.of("kind", "list", "cases", "quiet"),
                Map.of("kind", "summary", "period", "w2026-02-31"), Map.of("kind", "summary", "period", "x' or 1=1"), Map.of("kind", "summary", "unitId", "nothing"), Map.of("kind", "summary", "district", "a'b"))) {
            HttpResponse<String> r = signedInAs(DG).post("/api/reports/run", mapper.writeValueAsString(wrong));
            assertThat(r.statusCode()).as(wrong.toString()).isEqualTo(400);
        }
    }

    @Test
    void administratorsAndStrangersSeeNoReport() throws Exception {
        assertThat(run(ADMIN, "kind", "summary").statusCode()).isEqualTo(403);
        assertThat(signedInAs(ADMIN).get("/api/reports").statusCode()).isEqualTo(403);
        assertThat(signedInAs(ADMIN).post("/api/reports/file/pdf", "{\"spec\":{\"kind\":\"summary\"}}").statusCode()).isEqualTo(403);
    }

    @Test
    void theExcelAndThePdfHaveTheSameCases() throws Exception {
        String body = mapper.writeValueAsString(Map.of("name", "=HYPERLINK(1)", "spec", Map.of("kind", "pending", "columns", List.of("stage", "due", "days_late")))), report = run(IO, "kind", "pending").body();
        List<String> numbers = JsonPath.read(report, "$.cases[*].id");
        assertThat(numbers).isNotEmpty();
        HttpResponse<byte[]> excel = signedInAs(IO).postForBytes("/api/reports/file/xlsx", body), pdf = signedInAs(IO).postForBytes("/api/reports/file/pdf", body);
        assertThat(excel.headers().firstValue("Content-Disposition").orElseThrow()).contains("acms-report-pending-").contains(".xlsx");
        try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(excel.body()))) {
            List<String> listed = new ArrayList<>();
            book.getSheet("Cases").forEach(row -> listed.add(row.getCell(0).getStringCellValue()));
            assertThat(listed.subList(1, listed.size())).containsExactlyElementsOf(numbers);
            assertThat(book.getSheet("Cases").getRow(0).getLastCellNum()).isEqualTo((short) 4);
            // A name that looks like a formula stays text.
            assertThat(book.getSheet("Report").getRow(0).getCell(0).getCellType()).isEqualTo(org.apache.poi.ss.usermodel.CellType.STRING);
        }
        try (var file = Loader.loadPDF(pdf.body())) {
            assertThat(new PDFTextStripper().getText(file)).contains(numbers.getFirst()).contains("For official use");
        }
        assertThat(jdbc.queryForObject("select count(*) from audit.events where action = 'download_report' and actor_user_id = (select user_id from iam.users where login_name = ?)", Integer.class, IO)).isGreaterThanOrEqualTo(2);
        assertThat(signedInAs(IO).post("/api/reports/file/exe", body).statusCode()).isEqualTo(404);
    }

    @Test
    void aSavedReportIsPrivate() throws Exception {
        String id = save(IO, "manual", "kind", "list", "cases", "pending");
        assertThat(signedInAs(IO).get("/api/reports").body()).contains(NAME);
        for (String other : List.of(DG, SP, DSP)) {
            assertThat(signedInAs(other).get("/api/reports").body()).doesNotContain(NAME);
            assertThat(signedInAs(other).send("PUT", "/api/reports/saved/" + id, "{\"name\":\"Mine\",\"spec\":{\"kind\":\"summary\"}}").statusCode()).isEqualTo(404);
            assertThat(signedInAs(other).send("DELETE", "/api/reports/saved/" + id, "").statusCode()).isEqualTo(404);
        }
        assertThat(signedInAs(IO).send("PUT", "/api/reports/saved/" + id, "{\"name\":\"\",\"every\":\"hourly\",\"spec\":{\"kind\":\"summary\"}}").statusCode()).isEqualTo(422);
        assertThat(signedInAs(IO).send("PUT", "/api/reports/saved/" + id, "{\"name\":\"Changed\",\"every\":\"weekly\",\"spec\":{\"kind\":\"summary\"}}").statusCode()).isEqualTo(200);
        assertThat(signedInAs(IO).get("/api/reports").body()).contains("Changed").contains("weekly");
        assertThat(signedInAs(IO).send("DELETE", "/api/reports/saved/" + id, "").statusCode()).isEqualTo(204);
        assertThat(signedInAs(IO).get("/api/reports").body()).doesNotContain("Changed");
    }

    @Test
    void aPersonCanSaveUpToTwenty() throws Exception {
        for (int i = 0; i < 20; i++) save(DSP, "manual", "kind", "summary");
        assertThat(signedInAs(DSP).post("/api/reports/saved", "{\"name\":\"More\",\"spec\":{\"kind\":\"summary\"}}").body()).contains("report_most");
    }

    @Test
    void aScheduleMakesTheFinishedPeriodReadyOnceAndRingsTheBell() throws Exception {
        LocalDate monday = LocalDate.now(ZoneId.of("Asia/Kolkata")).with(java.time.temporal.TemporalAdjusters.next(java.time.DayOfWeek.MONDAY));
        save(IO, "weekly", "kind", "summary");
        reports.runDue();
        assertThat((List<?>) JsonPath.read(signedInAs(IO).get("/api/reports").body(), "$.ready")).isEmpty();
        // Three weeks later: one report for the last week, and not three.
        at(monday.plusWeeks(2), 9);
        reports.runDue();
        reports.runDue();
        String list = signedInAs(IO).get("/api/reports").body(), news = signedInAs(IO).get("/api/notifications").body();
        assertThat((List<String>) JsonPath.read(list, "$.ready[*].period")).containsExactly("w" + monday.plusWeeks(1));
        String run = JsonPath.read(list, "$.ready[0].id");
        assertThat((List<String>) JsonPath.read(news, "$.items[?(@.code=='REPORT_READY')].reportId")).containsExactly(run);
        assertThat((String) JsonPath.read(signedInAs(IO).get("/api/reports/ready/" + run).body(), "$.spec.period")).isEqualTo("w" + monday.plusWeeks(1));
        // Nobody else can open it or hears about it.
        assertThat(signedInAs(DG).get("/api/reports/ready/" + run).statusCode()).isEqualTo(404);
        assertThat(signedInAs(DG).get("/api/notifications").body()).doesNotContain(run);
    }

    @Test
    void aDisabledUserGetsNoReport() throws Exception {
        save(IO, "monthly", "kind", "summary");
        jdbc.update("update iam.users set is_active = false where login_name = ?", IO);
        at(LocalDate.now(ZoneId.of("Asia/Kolkata")).withDayOfMonth(1).plusMonths(1), 9);
        int before = jdbc.queryForObject("select count(*) from reporting.saved_report_runs", Integer.class);
        reports.runDue();
        assertThat(jdbc.queryForObject("select count(*) from reporting.saved_report_runs", Integer.class)).isEqualTo(before);
    }
}
