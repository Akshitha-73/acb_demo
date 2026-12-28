package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;

/** Case registration through the real API. Range A has demo.range.a (SP) and demo.io1, demo.io2 (Inspectors). Range B has demo.io3. */
class RegistrationTest extends ApiTest {
    private static final String TYPES = "TRAP,DA,CRIMINAL_MISCONDUCT,SURPRISE_CHECK,DISCREET_ENQUIRY,REGULAR_ENQUIRY";
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));
    @Autowired
    ObjectMapper mapper;

    // ---------- Building forms ----------

    private static Map<String, Object> map(Object... values) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < values.length; i += 2) result.put((String) values[i], values[i + 1]);
        return result;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> part(Map<String, Object> form, String name) {
        return (Map<String, Object>) form.get(name);
    }

    private Map<String, Object> form(String type, String officer) {
        String department = jdbc.queryForObject("select department_id::text from org.departments order by department_code limit 1", String.class);
        String officerId = userId(officer).toString();
        Map<String, Object> details = switch (type) {
            case "TRAP" -> map("complainant", "Fictional Complainant", "amountDemanded", "5000", "purpose", "Licence renewal", "trapAt", "2026-12-01T11:00", "amountRecovered", 5000);
            case "DA" -> map("periodStart", "2015-04-01", "periodEnd", "2025-03-31", "openingAssets", 1000000, "closingAssets", 9000000, "income", 4000000, "expenditure", 2000000);
            case "CRIMINAL_MISCONDUCT" -> map("nature", "False entries", "periodStart", "2024-01-01", "periodEnd", "2024-12-31", "estimatedLoss", "250000.50");
            case "SURPRISE_CHECK" -> map("office", "Sample Sub-Registrar Office", "checkedAt", "2026-12-10T10:30", "team", "Officer A, Officer B");
            case "DISCREET_ENQUIRY" -> map("subject", "Fictional Subject " + UUID.randomUUID(), "allegation", "Secretword tender favouritism", "confidentiality", "OPT_05");
            default -> map("orderReference", "GO-1/2026", "orderDate", "2026-12-01", "allegations", "Delay in claims", "enquiryOfficerId", officerId, "dueDate", "2027-02-01");
        };
        boolean noComplaint = Set.of("SURPRISE_CHECK", "DISCREET_ENQUIRY").contains(type);
        return map("type", type, "source", "OPT_01", "sourceDetails", "Fictional source", "district", "GUNTUR", "incidentDate", "2026-11-30", "incidentPlace", "Sample office",
                "summary", "Fictional " + type, "priority", "normal", "officerId", officerId, "legalSections", new ArrayList<>(List.of("PCA_7")),
                "accused", new ArrayList<>(noComplaint ? List.of() : List.of(map("name", "Fictional Person " + UUID.randomUUID(), "designation", "Clerk", "departmentId", department))),
                "complaint", noComplaint ? map("mode", "none") : map("mode", "create", "receivedOn", "2026-11-30", "allegation", "Fictional complaint", "reference", "REF-" + UUID.randomUUID()),
                "details", details);
    }

    private HttpResponse<String> draft(Browser browser, Map<String, Object> form, String origin) throws Exception {
        return browser.post("/api/registration/drafts", mapper.writeValueAsString(map("data", form, "originCaseId", origin)));
    }

    private HttpResponse<String> submit(Browser browser, String draftId, int version, boolean acknowledged) throws Exception {
        return browser.post("/api/registration/drafts/" + draftId + "/submit", "{\"version\":" + version + ",\"acknowledged\":" + acknowledged + "}");
    }

    private String draftId(HttpResponse<String> created) {
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        return JsonPath.read(created.body(), "$.id");
    }

    private HttpResponse<String> register(Browser browser, Map<String, Object> form) throws Exception {
        return submit(browser, draftId(draft(browser, form, null)), 1, false);
    }

    private Map<String, String> errors(Browser browser, Map<String, Object> form) throws Exception {
        HttpResponse<String> response = register(browser, form);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(422);
        return JsonPath.read(response.body(), "$.errors");
    }

    private int count(String sql, Object... args) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Integer.class, args));
    }

    private int highest() {
        return count("select max(substring(case_no from '[0-9]+$')::int) from casework.cases where case_no like ?", "ACB/" + TODAY.getYear() + "/%");
    }

    // ---------- One of each type ----------

    @ParameterizedTest
    @ValueSource(strings = {"TRAP", "DA", "CRIMINAL_MISCONDUCT", "SURPRISE_CHECK", "DISCREET_ENQUIRY", "REGULAR_ENQUIRY"})
    void registersEachTypeWithTheNextNumber(String type) throws Exception {
        Browser officer = signedInAs("demo.io1");
        int before = highest();
        HttpResponse<String> done = register(officer, form(type, "demo.io1"));
        String caseId = json(done, "$.caseId");
        assertThat((String) json(done, "$.caseNo")).isEqualTo("ACB/%d/%05d".formatted(TODAY.getYear(), before + 1));

        HttpResponse<String> opened = officer.get("/api/cases/" + caseId);
        assertThat((String) json(opened, "$.registration.type")).isEqualTo(type);
        assertThat((String) json(opened, "$.registration.districtName")).isEqualTo("Guntur");
        assertThat((String) json(opened, "$.unit")).isEqualTo("Demo Range A");
        assertThat((String) json(opened, "$.stage")).isEqualTo("Case Registration");
        assertThat((Map<?, ?>) json(opened, "$.registration.details")).isNotEmpty();
        boolean noComplaint = Set.of("SURPRISE_CHECK", "DISCREET_ENQUIRY").contains(type);
        assertThat((List<?>) json(opened, "$.complaints")).hasSize(noComplaint ? 0 : 1);

        Map<String, Object> entry = jdbc.queryForMap("select actor_user_id, before_data, after_data::text as after from audit.events where case_id=?::uuid and action='submit'", caseId);
        assertThat(entry.get("actor_user_id")).isEqualTo(userId("demo.io1"));
        assertThat(entry.get("before_data")).isNull();
        assertThat((String) entry.get("after")).contains("Fictional " + type);
    }

    // ---------- Validation ----------

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "TRAP|details.complainant,details.amountDemanded,details.purpose,incidentDate,incidentPlace,legalSections,accused,complaint",
            "DA|details.periodStart,details.periodEnd,details.openingAssets,details.closingAssets,details.income,details.expenditure,legalSections,accused,complaint",
            "CRIMINAL_MISCONDUCT|details.nature,details.periodStart,details.periodEnd,incidentDate,incidentPlace,legalSections,accused,complaint",
            "SURPRISE_CHECK|details.office,details.checkedAt,details.team",
            "DISCREET_ENQUIRY|details.subject,details.allegation,details.confidentiality,sourceDetails",
            "REGULAR_ENQUIRY|details.orderReference,details.orderDate,details.allegations,details.enquiryOfficerId,accused,complaint"})
    void anEmptyFormListsEveryRequiredField(String type, String expected) throws Exception {
        List<String> all = new ArrayList<>(List.of("source", "district", "summary", "officerId"));
        all.addAll(List.of(expected.split(",")));
        assertThat(errors(signedInAs("demo.io1"), map("type", type)).keySet()).containsExactlyInAnyOrderElementsOf(all);
    }

    @Test
    void wrongValuesGetAMessageForTheirField() throws Exception {
        Browser officer = signedInAs("demo.io1");
        int before = highest();
        Map<String, Object> trap = form("TRAP", "demo.io1");
        trap.put("incidentDate", TODAY.plusDays(1).toString());
        trap.put("source", "NOT_A_SOURCE");
        trap.put("legalSections", List.of("MADE_UP"));
        part(trap, "details").put("amountDemanded", -5);
        part(trap, "details").put("amountRecovered", "ten");
        assertThat(errors(officer, trap)).containsEntry("incidentDate", "future_date").containsEntry("source", "unknown_choice").containsEntry("legalSections", "unknown_choice")
                .containsEntry("details.amountDemanded", "negative").containsEntry("details.amountRecovered", "not_a_number");

        Map<String, Object> assets = form("DA", "demo.io1");
        part(assets, "details").putAll(map("periodEnd", "2015-04-01", "income", "1.234", "closingAssets", "99999999999999"));
        assertThat(errors(officer, assets)).containsEntry("details.periodEnd", "end_before_start").containsEntry("details.income", "too_many_decimals")
                .containsEntry("details.closingAssets", "too_large");

        Map<String, Object> enquiry = form("REGULAR_ENQUIRY", "demo.io1");
        part(enquiry, "details").putAll(map("dueDate", "2026-11-01"));
        assertThat(errors(officer, enquiry)).containsEntry("details.dueDate", "due_before_order");

        Map<String, Object> planned = form("TRAP", "demo.io1");
        part(planned, "details").put("trapAt", TODAY.plusDays(5) + "T10:00");
        assertThat(errors(officer, planned)).containsEntry("details.trapAt", "trap_not_yet_done");
        assertThat(highest()).as("a refused form uses no number").isEqualTo(before);
    }

    @Test
    void recoveringMoreThanDemandedIsAWarningNotAnError() throws Exception {
        Browser officer = signedInAs("demo.io1");
        Map<String, Object> trap = form("TRAP", "demo.io1");
        part(trap, "details").put("amountRecovered", 6000);
        String id = draftId(draft(officer, trap, null));
        HttpResponse<String> warned = submit(officer, id, 1, false);
        assertThat(warned.statusCode()).isEqualTo(409);
        assertThat((List<String>) JsonPath.read(warned.body(), "$.warnings")).containsExactly("recovered_above_demanded");
        assertThat(submit(officer, id, 1, true).statusCode()).isEqualTo(200);
    }

    // ---------- Disproportionate assets ----------

    @ParameterizedTest
    @CsvSource({"1000000,9000000,4000000,2000000,6000000,150", "0,100,300,0,-200,-66.67", "100,500,0,50,450,", "0,1,3,0,-2,-66.67", "5,5,7,7,0,0"})
    void calculatesExcessAssetsOnTheServer(String opening, String closing, String income, String spent, java.math.BigDecimal excess, java.math.BigDecimal percentage) throws Exception {
        Browser officer = signedInAs("demo.io1");
        Map<String, Object> form = form("DA", "demo.io1");
        part(form, "details").putAll(map("openingAssets", opening, "closingAssets", closing, "income", income, "expenditure", spent, "excess", 1, "percentage", 1));
        HttpResponse<String> check = officer.post("/api/registration/check", mapper.writeValueAsString(map("data", form)));
        String caseId = json(submit(officer, draftId(draft(officer, form, null)), 1, true), "$.caseId");
        Map<String, Object> saved = jdbc.queryForMap("select excess, excess_percentage from casework.da_details where case_id=?::uuid", caseId);
        assertThat(new java.math.BigDecimal(JsonPath.read(check.body(), "$.calculation.excess").toString())).isEqualByComparingTo(excess);
        assertThat((java.math.BigDecimal) saved.get("excess")).isEqualByComparingTo(excess);
        Object shown = JsonPath.read(check.body(), "$.calculation.percentage");
        if (percentage == null) {
            assertThat(shown).isNull();
            assertThat(saved.get("excess_percentage")).isNull();
            assertThat((List<String>) JsonPath.read(check.body(), "$.warnings")).contains("zero_income");
        } else {
            assertThat(new java.math.BigDecimal(shown.toString())).isEqualByComparingTo(percentage);
            assertThat((java.math.BigDecimal) saved.get("excess_percentage")).isEqualByComparingTo(percentage);
        }
    }

    // ---------- Case numbers ----------

    @Test
    void peopleSubmittingTogetherGetDifferentNumbersInARow() throws Exception {
        int people = 12, before = highest();
        List<Callable<HttpResponse<String>>> clicks = new ArrayList<>();
        CyclicBarrier together = new CyclicBarrier(people);
        for (int i = 0; i < people; i++) {
            Browser browser = signedInAs(List.of("demo.io1", "demo.io2", "demo.range.a").get(i % 3));
            String id = draftId(draft(browser, form(TYPES.split(",")[i % 6], "demo.io1"), null));
            clicks.add(() -> {
                together.await();
                return submit(browser, id, 1, false);
            });
        }
        List<String> given = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(people)) {
            for (Future<HttpResponse<String>> done : pool.invokeAll(clicks)) given.add(json(done.get(), "$.caseNo"));
        }
        List<String> expected = new ArrayList<>();
        for (int i = 1; i <= people; i++) expected.add("ACB/%d/%05d".formatted(TODAY.getYear(), before + i));
        assertThat(given).containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    void clickingSubmitTwiceRegistersOneCase() throws Exception {
        Browser officer = signedInAs("demo.io1");
        String id = draftId(draft(officer, form("SURPRISE_CHECK", "demo.io1"), null));
        int before = count("select count(*) from casework.cases");
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Callable<HttpResponse<String>> click = () -> submit(officer, id, 1, false);
            List<Future<HttpResponse<String>>> done = pool.invokeAll(List.of(click, click));
            assertThat((String) json(done.get(0).get(), "$.caseNo")).isEqualTo(json(done.get(1).get(), "$.caseNo"));
        }
        assertThat(count("select count(*) from casework.cases")).isEqualTo(before + 1);
    }

    // ---------- Drafts ----------

    @Test
    void aDraftIsPrivateHasNoNumberAndIsNotACase() throws Exception {
        Browser officer = signedInAs("demo.io1");
        int cases = count("select count(*) from casework.cases"), number = highest();
        Map<String, Object> unfinished = map("type", "TRAP", "summary", "Half-finished form");
        String id = draftId(draft(officer, unfinished, null));
        assertThat((String) json(officer.get("/api/registration/drafts/" + id), "$.data.summary")).isEqualTo("Half-finished form");
        assertThat((List<String>) json(officer.get("/api/registration/drafts"), "$[*].id")).contains(id);
        for (String other : List.of("demo.io2", "demo.range.a", "demo.dg")) {
            Browser someone = signedInAs(other);
            assertThat(someone.get("/api/registration/drafts/" + id).statusCode()).isEqualTo(other.equals("demo.dg") ? 403 : 404);
            assertThat(submit(someone, id, 1, true).statusCode()).isIn(403, 404);
        }
        assertThat(count("select count(*) from casework.cases")).isEqualTo(cases);
        assertThat(highest()).isEqualTo(number);

        String save = mapper.writeValueAsString(map("version", 1, "data", map("type", "TRAP", "summary", "Changed")));
        assertThat((Integer) json(officer.send("PUT", "/api/registration/drafts/" + id, save), "$.version")).isEqualTo(2);
        assertThat(officer.send("PUT", "/api/registration/drafts/" + id, save).statusCode()).as("an old copy cannot overwrite it").isEqualTo(409);
        assertThat(jdbc.queryForObject("select before_data->>'summary' || ' > ' || (after_data->>'summary') from audit.events where resource_id=?::uuid and action='update'", String.class, id))
                .isEqualTo("Half-finished form > Changed");
        assertThat(officer.send("DELETE", "/api/registration/drafts/" + id, null).statusCode()).isEqualTo(204);
        assertThat(officer.get("/api/registration/drafts/" + id).statusCode()).isEqualTo(404);
    }

    // ---------- Complaints and links ----------

    @Test
    void linksAnExistingComplaintAndWarnsThatItIsAlreadyUsed() throws Exception {
        Browser officer = signedInAs("acb.mohan.008");
        HttpResponse<String> found = officer.get("/api/registration/complaints?q=ACB/COMP/2026/00008");
        String complaint = json(found, "$[0].id");
        assertThat((Boolean) json(found, "$[0].linked")).isTrue();
        Map<String, Object> form = form("DA", "acb.mohan.008");
        form.put("complaint", map("mode", "link", "id", complaint));
        String id = draftId(draft(officer, form, null));
        assertThat(submit(officer, id, 1, false).statusCode()).isEqualTo(409);
        String caseId = json(submit(officer, id, 1, true), "$.caseId");
        assertThat((String) json(officer.get("/api/cases/" + caseId), "$.complaints[0].complaintNo")).isEqualTo("ACB/COMP/2026/00008");
        assertThat(count("select count(*) from casework.case_receipts where case_id=?::uuid", caseId)).isEqualTo(1);
    }

    @Test
    void aComplaintFromAnotherUnitCannotBeFoundOrLinked() throws Exception {
        Browser officer = signedInAs("demo.io3");
        assertThat((List<?>) json(officer.get("/api/registration/complaints?q=ACB/COMP/2026/00008"), "$")).isEmpty();
        Map<String, Object> form = form("DA", "demo.io3");
        form.put("complaint", map("mode", "link", "id", jdbc.queryForObject("select complaint_id::text from casework.complaints where complaint_no='ACB/COMP/2026/00008'", String.class)));
        assertThat(errors(officer, form)).containsEntry("complaint.id", "complaint_not_found");
    }

    @Test
    void duplicateWarningsDoNotRevealCasesTheUserCannotOpen() throws Exception {
        Browser rangeA = signedInAs("demo.io1"), rangeB = signedInAs("demo.io3");
        Map<String, Object> first = form("TRAP", "demo.io1");
        String caseNo = json(register(rangeA, first), "$.caseNo");
        Map<String, Object> same = form("TRAP", "demo.io3");
        same.put("accused", first.get("accused"));
        HttpResponse<String> warned = register(rangeB, same);
        assertThat(warned.statusCode()).isEqualTo(409);
        assertThat(warned.body()).contains("\"inOtherUnits\":true").doesNotContain(caseNo);
        same.put("officerId", userId("demo.io1").toString());
        assertThat(register(rangeA, same).body()).contains(caseNo);

        // The same person in a Discreet Enquiry: nothing at all is said to someone who may not see it.
        Map<String, Object> discreet = form("DISCREET_ENQUIRY", "demo.io1");
        assertThat(register(rangeA, discreet).statusCode()).isEqualTo(200);
        Map<String, Object> other = form("DISCREET_ENQUIRY", "demo.io3");
        part(other, "details").put("subject", part(discreet, "details").get("subject"));
        assertThat(register(rangeB, other).statusCode()).isEqualTo(200);
    }

    @Test
    void aSurpriseCheckCanLeadToANewLinkedCase() throws Exception {
        Browser officer = signedInAs("demo.io1");
        HttpResponse<String> check = register(officer, form("SURPRISE_CHECK", "demo.io1"));
        String from = json(check, "$.caseId");
        Map<String, Object> next = form("CRIMINAL_MISCONDUCT", "demo.io1");
        next.put("complaint", map("mode", "none"));
        String to = json(submit(officer, draftId(draft(officer, next, from)), 1, false), "$.caseId");
        assertThat((List<String>) json(officer.get("/api/cases/" + from), "$.linkedCases[*].caseId")).containsExactly(to);
        assertThat((List<String>) json(officer.get("/api/cases/" + to), "$.linkedCases[*].caseId")).containsExactly(from);
        assertThat(draft(officer, next, to).statusCode()).as("only enquiries and checks can lead to a case").isEqualTo(400);
        assertThat(draft(signedInAs("demo.io3"), next, from).statusCode()).as("another unit's record").isEqualTo(404);
    }

    // ---------- Who may do what ----------

    @Test
    void everyRouteExceptHealthAndSignInNeedsASession() throws Exception {
        Browser visitor = new Browser();
        String id = caseId("DEMO-014");
        for (String path : List.of("meta", "dashboard", "cases", "cases/" + id, "workflow", "reports", "agents", "admin/users", "audit", "training", "documents",
                "registration/options", "registration/drafts", "registration/complaints", "legal-sections", "ai/search/filters", "admin/search-index"))
            assertThat(visitor.get("/api/" + path).statusCode()).as(path).isEqualTo(401);
        for (String path : List.of("registration/drafts", "registration/check", "ai/analytics", "ai/draft", "reports/run", "cases/" + id + "/stage", "migration/validate", "agents", "legal-sections"))
            assertThat(visitor.post("/api/" + path, "{}").statusCode()).as(path).isEqualTo(401);
        assertThat(visitor.send("PATCH", "/api/cases/" + id, "{}").statusCode()).isEqualTo(401);
        assertThat(visitor.send("PUT", "/api/cases/" + id + "/registration", "{}").statusCode()).isEqualTo(401);
        assertThat(visitor.get("/api/health").statusCode()).isEqualTo(200);
    }

    @ParameterizedTest
    @ValueSource(strings = {"demo.dg", "acb.kiran.002", "acb.ravi.003", "acb.suresh.004", "acb.rajesh.009", "acb.harika.020"})
    void otherRanksCannotRegister(String login) throws Exception {
        Browser browser = signedInAs(login);
        assertThat((Boolean) json(browser.get("/api/auth/me"), "$.canRegister")).isFalse();
        assertThat(draft(browser, form("TRAP", "demo.io1"), null).statusCode()).isEqualTo(403);
        assertThat(browser.get("/api/registration/complaints").statusCode()).isEqualTo(403);
    }

    @Test
    void casesAreRegisteredOnlyInTheUsersOwnUnitWithAnOfficerOfThatUnit() throws Exception {
        Browser senior = signedInAs("demo.range.a");
        Map<String, Object> form = form("SURPRISE_CHECK", "demo.io3");
        form.put("unit", "Demo Range B");
        assertThat(errors(senior, form)).containsEntry("officerId", "officer_not_allowed");
        form.put("officerId", userId("demo.io1").toString());
        assertThat(jdbc.queryForObject("select n.unit_name from casework.cases c join org.units n on n.unit_id=c.primary_unit_id where case_id=?::uuid", String.class,
                (String) json(register(senior, form), "$.caseId"))).isEqualTo("Demo Range A");
    }

    @Test
    void casesFollowTheSameRulesAsDocuments() throws Exception {
        for (String route : List.of("documents", "cases", "dashboard", "cases/" + caseId("DEMO-012")))
            assertThat(signedInAs("acb.harika.020").get("/api/" + route).statusCode()).as(route).isEqualTo(403);
        for (String login : List.of("demo.io1", "demo.io3", "demo.range.a", "acb.arun.007", "acb.rajesh.009")) {
            Browser browser = signedInAs(login);
            Set<String> withDocuments = new HashSet<>(JsonPath.<List<String>>read(browser.get("/api/documents").body(), "$[*].caseUuid"));
            List<String> listed = json(browser.get("/api/cases"), "$[*].caseId");
            assertThat(listed).as(login).containsAll(withDocuments);
            assertThat((Integer) json(browser.get("/api/dashboard"), "$.total")).as(login).isEqualTo(listed.size());
            assertThat(browser.get("/api/cases/" + caseId("DEMO-012")).statusCode()).as(login).isEqualTo(login.equals("demo.io3") ? 200 : 404);
        }
    }

    @Test
    void onlyTheAssignedOfficerAndDspToSpCanChangeACase() throws Exception {
        String id = caseId("DEMO-011"); // Range A, demo.io2
        for (String login : List.of("demo.dg", "acb.kiran.002")) {
            assertThat(signedInAs(login).send("PATCH", "/api/cases/" + id, "{\"priority\":\"High\"}").statusCode()).as(login).isEqualTo(403);
            assertThat(signedInAs(login).post("/api/cases/" + id + "/stage", "{\"stage\":\"Investigation\"}").statusCode()).as(login).isEqualTo(403);
        }
        for (String login : List.of("demo.io1", "demo.io3", "acb.arun.007", "acb.harika.020"))
            assertThat(signedInAs(login).send("PATCH", "/api/cases/" + id, "{\"priority\":\"High\"}").statusCode()).as(login).isEqualTo(blockedStatus(login));
        for (String login : List.of("demo.io2", "demo.range.a"))
            assertThat(signedInAs(login).send("PATCH", "/api/cases/" + id, "{\"priority\":\"High\"}").statusCode()).as(login).isEqualTo(200);
    }

    // ---------- Editing ----------

    @Test
    void editingRecordsOldAndNewValuesAndRefusesAnOldCopy() throws Exception {
        Browser officer = signedInAs("demo.io1");
        Map<String, Object> form = form("TRAP", "demo.io1");
        String id = json(register(officer, form), "$.caseId");
        String version = json(officer.get("/api/cases/" + id), "$.registration.version");
        part(form, "details").put("chemicalTestResult", "Positive");
        String edit = mapper.writeValueAsString(map("data", form, "version", version));
        HttpResponse<String> saved = officer.send("PUT", "/api/cases/" + id + "/registration", edit);
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
        assertThat((String) json(officer.get("/api/cases/" + id), "$.registration.details.chemicalTestResult")).isEqualTo("Positive");
        assertThat(officer.send("PUT", "/api/cases/" + id + "/registration", edit).statusCode()).isEqualTo(409);
        Map<String, Object> entry = jdbc.queryForMap("select before_data::text as before, after_data::text as after, actor_user_id from audit.events where case_id=?::uuid and action='update'", id);
        assertThat(entry.get("before")).isEqualTo("{\"details.chemicalTestResult\": null}");
        assertThat(entry.get("after")).isEqualTo("{\"details.chemicalTestResult\": \"Positive\"}");
        assertThat(entry.get("actor_user_id")).isEqualTo(userId("demo.io1"));
    }

    @Test
    void anOlderCaseOpensWithNothingRecordedAndCanBeFilledIn() throws Exception {
        Browser officer = signedInAs("demo.io2");
        String id = caseId("DEMO-004");
        HttpResponse<String> old = officer.get("/api/cases/" + id);
        assertThat((Boolean) json(old, "$.registration.recorded")).isFalse();
        HttpResponse<String> saved = officer.send("PUT", "/api/cases/" + id + "/registration",
                mapper.writeValueAsString(map("data", form("DA", "demo.io2"), "version", json(old, "$.registration.version"))));
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
        assertThat(count("select count(*) from casework.case_parties where case_id=?::uuid and role_in_case='complainant'", id)).as("earlier party is kept").isEqualTo(1);
    }

    @Test
    void every112OriginalCaseStillOpens() throws Exception {
        Browser director = signedInAs("demo.dg");
        List<String> ids = jdbc.queryForList("select case_id::text from casework.cases where (case_no ~ '^ACB/2026/00(0[0-9]{2}|100)$' and case_no <> 'ACB/2026/00000') or case_no like 'DEMO-%'", String.class);
        assertThat(ids).hasSize(112);
        for (String id : ids) assertThat(director.get("/api/cases/" + id).statusCode()).isEqualTo(200);
    }

    // ---------- Discreet Enquiries ----------

    @Test
    void aDiscreetEnquiryAppearsNowhereForAnyoneElse() throws Exception {
        List<String> blocked = List.of("demo.io2", "demo.io3", "acb.ravi.003", "acb.suresh.004", "acb.arun.007", "acb.rajesh.009", "acb.harika.020");
        Map<String, List<String>> countsBefore = new HashMap<>();
        List<String> withCases = blocked.stream().filter(login -> !login.equals("acb.harika.020")).toList();
        for (String login : withCases) countsBefore.put(login, counts(signedInAs(login)));

        Browser creator = signedInAs("demo.io1");
        Map<String, Object> form = form("DISCREET_ENQUIRY", "demo.io1");
        form.put("complaint", map("mode", "create", "receivedOn", "2026-12-01", "allegation", "Secretword complaint", "reference", "SECRET-REF"));
        HttpResponse<String> done = register(creator, form);
        String id = json(done, "$.caseId"), caseNo = json(done, "$.caseNo");
        String documentId = addDocument(id);
        indexDocuments();

        for (String login : blocked) {
            Browser browser = signedInAs(login);
            if (withCases.contains(login)) assertThat(counts(browser)).as(login).isEqualTo(countsBefore.get(login));
            for (String path : List.of("cases", "cases?category=Discreet%20Enquiry", "cases?q=" + caseNo, "workflow", "dashboard", "reports", "documents", "ai/search/filters", "audit", "admin/users",
                    "registration/complaints?q=Secretword", "registration/drafts"))
                assertThat(browser.get("/api/" + path).body()).as(login + " " + path).doesNotContain(caseNo).doesNotContain(id).doesNotContain("Secretword");
            assertThat(browser.get("/api/cases/" + id).statusCode()).as(login).isEqualTo(blockedStatus(login));
            assertThat(browser.get("/api/documents/" + documentId).statusCode()).as(login).isEqualTo(blockedStatus(login));
            assertThat(browser.send("PATCH", "/api/cases/" + id, "{\"priority\":\"High\"}").statusCode()).as(login).isEqualTo(blockedStatus(login));
            assertThat(browser.post("/api/cases/" + id + "/stage", "{\"stage\":\"Investigation\"}").statusCode()).as(login).isEqualTo(blockedStatus(login));
            assertThat(browser.post("/api/ai/draft", "{\"caseId\":\"" + caseNo + "\"}").statusCode()).as(login).isEqualTo(blockedStatus(login));
            if (withCases.contains(login)) assertThat((List<?>) json(browser.post("/api/ai/search", "{\"question\":\"Secretword " + caseNo + "\"}"), "$.results")).as(login).isEmpty();
        }
        for (String login : List.of("demo.io1", "demo.range.a", "demo.dg", "acb.kiran.002")) {
            Browser browser = signedInAs(login);
            assertThat(browser.get("/api/cases/" + id).statusCode()).as(login).isEqualTo(200);
            assertThat((List<?>) json(browser.post("/api/ai/search", "{\"question\":\"Secretword\"}"), "$.results")).as(login).isNotEmpty();
        }
        assertThat(signedInAs("demo.dg").get("/api/audit").body()).contains(caseNo);
    }

    /** Everything on the dashboard that counts cases. */
    private List<String> counts(Browser browser) throws Exception {
        String body = browser.get("/api/dashboard").body();
        return List.of("total", "active", "disposed", "escalations", "categoryCounts", "unitCounts", "stageCounts", "trend").stream().map(k -> JsonPath.read(body, "$." + k).toString()).toList();
    }

    private String addDocument(String caseId) {
        UUID document = UUID.randomUUID(), version = UUID.randomUUID();
        jdbc.update("insert into docs.documents(document_id,case_id,document_type,title) values (?,?::uuid,'office_note','Secretword note')", document, caseId);
        jdbc.update("insert into docs.document_versions(document_version_id,document_id,version_no,storage_key,original_filename,mime_type,size_bytes,sha256) values (?,?,1,'x','x.txt','text/plain',1,'x')", version, document);
        jdbc.update("update docs.documents set current_version_id=? where document_id=?", version, document);
        jdbc.update("insert into docs.text_chunks(document_version_id,chunk_no,page_from,page_to,text_content) values (?,1,1,1,'Secretword was seen near the tender office.')", version);
        return document.toString();
    }

    @Test
    void registeringADiscreetEnquiryForSomeoneElseEndsTheCreatorsAccess() throws Exception {
        Browser creator = signedInAs("demo.io2");
        HttpResponse<String> done = register(creator, form("DISCREET_ENQUIRY", "demo.io1"));
        assertThat((Boolean) json(done, "$.canOpen")).isFalse();
        assertThat(creator.get("/api/cases/" + json(done, "$.caseId")).statusCode()).isEqualTo(404);
        assertThat(count("select count(*) from casework.registration_drafts where submitted_case_id=?::uuid and data='{}'", (String) json(done, "$.caseId"))).isEqualTo(1);
    }

    @Test
    void aSupervisorLosesAccessWhenTheSupervisionEnds() throws Exception {
        String id = json(register(signedInAs("demo.io1"), form("DISCREET_ENQUIRY", "demo.io1")), "$.caseId");
        Browser senior = signedInAs("demo.range.a");
        assertThat(senior.get("/api/cases/" + id).statusCode()).isEqualTo(200);
        jdbc.update("update iam.user_supervisors set valid_to=now() where user_id=?", userId("demo.io1"));
        try {
            assertThat(senior.get("/api/cases/" + id).statusCode()).isEqualTo(404);
        } finally {
            jdbc.update("update iam.user_supervisors set valid_to=null where user_id=?", userId("demo.io1"));
        }
    }

    // ---------- Legal sections ----------

    @Test
    void onlyAdministratorsChangeTheLegalSections() throws Exception {
        assertThat(signedInAs("demo.dg").post("/api/legal-sections", "{\"label\":\"X\"}").statusCode()).isEqualTo(403);
        Browser admin = signedInAs("acb.harika.020");
        String body = admin.post("/api/legal-sections", "{\"label\":\"Sample section\"}").body();
        String id = JsonPath.<List<String>>read(body, "$[?(@.label=='Sample section')].id").getFirst();
        Browser officer = signedInAs("demo.io1");
        assertThat(officer.get("/api/registration/options").body()).contains("Sample section");
        admin.send("PATCH", "/api/legal-sections/" + id, "{\"active\":false}");
        assertThat(officer.get("/api/registration/options").body()).doesNotContain("Sample section");
    }
}
