package in.ac.ap.acms;

import com.jayway.jsonpath.JsonPath;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpResponse;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** Builds and submits registration forms, for the tests that need registered cases. */
abstract class RegistrationForms extends ApiTest {
    @Autowired
    ObjectMapper mapper;

    // ---------- Building forms ----------

    static Map<String, Object> map(Object... values) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < values.length; i += 2) result.put((String) values[i], values[i + 1]);
        return result;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> part(Map<String, Object> form, String name) {
        return (Map<String, Object>) form.get(name);
    }

    Map<String, Object> form(String type, String officer) {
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

    HttpResponse<String> draft(Browser browser, Map<String, Object> form, String origin) throws Exception {
        return browser.post("/api/registration/drafts", mapper.writeValueAsString(map("data", form, "originCaseId", origin)));
    }

    HttpResponse<String> submit(Browser browser, String draftId, int version, boolean acknowledged) throws Exception {
        return browser.post("/api/registration/drafts/" + draftId + "/submit", "{\"version\":" + version + ",\"acknowledged\":" + acknowledged + "}");
    }

    String draftId(HttpResponse<String> created) {
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        return JsonPath.read(created.body(), "$.id");
    }

    HttpResponse<String> register(Browser browser, Map<String, Object> form) throws Exception {
        return submit(browser, draftId(draft(browser, form, null)), 1, false);
    }

    Map<String, String> errors(Browser browser, Map<String, Object> form) throws Exception {
        HttpResponse<String> response = register(browser, form);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(422);
        return JsonPath.read(response.body(), "$.errors");
    }

    /** Assigns an officer, with a due date in 30 days. more adds or replaces fields. */
    HttpResponse<String> assign(String login, String caseId, String officer, Map<String, Object> more) throws Exception {
        List<String> from = jdbc.queryForList("select assignment_id::text from casework.case_assignments where case_id=?::uuid and status='active' and effective_to is null", String.class, caseId);
        Map<String, Object> body = map("from", from.isEmpty() ? "" : from.getFirst(), "officerId", userId(officer).toString(),
                "dueOn", java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).plusDays(30).toString(), "instructions", "Fictional instructions");
        body.putAll(more);
        return signedInAs(login).post("/api/cases/" + caseId + "/assignment", mapper.writeValueAsString(body));
    }

    /** Confirms demo.io1 for a case of Demo Range A. */
    String readyToMove(String caseId) throws Exception {
        assertThat(assign("demo.range.a", caseId, "demo.io1", Map.of()).statusCode()).isEqualTo(200);
        return caseId;
    }

    /** As if the closure had been approved with "Register a case". ClosureTest does it through the real steps. */
    void closedWithNewCase(String caseId) {
        String document = jdbc.queryForObject("insert into docs.documents(case_id,document_type,title) values (?::uuid,'final_report','Fictional report') returning document_id::text", String.class, caseId);
        jdbc.update("insert into workflow.closure_requests(case_id,outcome,summary,report_document_id,requested_by,status,decided_by,decided_at) values (?::uuid,'register_case','Fictional',?::uuid,?,'approved',?,now())", caseId, document, userId("demo.io1"), userId("demo.range.a"));
        jdbc.update("update casework.cases set status='closed', closed_at=now() where case_id=?::uuid", caseId);
    }

    int count(String sql, Object... args) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Integer.class, args));
    }
}
