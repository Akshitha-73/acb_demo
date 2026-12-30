package in.ac.ap.acms.access;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Tells whether a case has changed since a summary or an answer was made. The caller checks who may open the case. */
@Component
public class CaseVersion {
    /** version changes when anything in the case changes. */
    public record State(String version, String madeAt) {
    }

    /** Everything that a summary or an answer can be made from. */
    private static final List<String> TABLES = List.of("casework.cases", "casework.case_registrations", "casework.case_parties", "casework.case_legal_sections", "casework.case_assignments", "casework.trap_details", "casework.da_details",
            "casework.misconduct_details", "casework.surprise_check_details", "casework.discreet_enquiry_details", "casework.regular_enquiry_details", "workflow.case_stages", "workflow.tasks", "workflow.events",
            "workflow.escalations", "workflow.closure_requests", "workflow.deadline_extensions", "docs.evidence_items", "docs.documents");
    private static final String VERSION = "select md5(concat_ws('|', " + String.join(", ", TABLES.stream().map(t -> "(select string_agg(md5(to_jsonb(x)::text), ',' order by md5(to_jsonb(x)::text)) from " + t + " x where x.case_id = :id)").toList())
            + ")) version, to_char(now() at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI') made_at";

    private final NamedParameterJdbcTemplate jdbc;

    public CaseVersion(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public State of(UUID caseId) {
        return jdbc.queryForObject(VERSION, Map.of("id", caseId), (r, i) -> new State(r.getString(1), r.getString(2)));
    }
}
