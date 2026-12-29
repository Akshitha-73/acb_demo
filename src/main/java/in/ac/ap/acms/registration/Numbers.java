package in.ac.ap.acms.registration;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gives the next case, complaint, receipt, document and evidence numbers. All but evidence numbers restart at 00001 each year.
 * The counter row stays locked until the caller's transaction ends, so a second person waits and gets the following number,
 * and a registration that fails gives its number back.
 */
@Component
public class Numbers {
    public enum Series {
        CASE("ACB/", "casework.cases", "case_no"), COMPLAINT("ACB/COMP/", "casework.complaints", "complaint_no"), RECEIPT("ACB/INW/", "casework.receipts", "receipt_no"),
        DOCUMENT("ACB/DOC/", "docs.drafts", "document_no"),
        /** One series for all years, because the first items were numbered that way. The year is 0. */
        EVIDENCE("ACB-EV-", "docs.evidence_items", "evidence_no");
        final String prefix, table, column;

        Series(String prefix, String table, String column) {
            this.prefix = prefix;
            this.table = table;
            this.column = column;
        }
    }

    private final JdbcTemplate jdbc;

    public Numbers(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public String next(Series series, int year) {
        String start = series == Series.EVIDENCE ? series.prefix : series.prefix + year + "/";
        Integer number = jdbc.queryForObject("""
                insert into casework.number_counters as counter (series, year, last_number)
                values (?, ?, 1 + coalesce((select max(substring(%2$s from '[0-9]+$')::int) from %1$s where %2$s ~ ?), 0))
                on conflict (series, year) do update set last_number = greatest(counter.last_number + 1, excluded.last_number)
                returning last_number
                """.formatted(series.table, series.column), Integer.class, series.name(), year, "^" + start + "[0-9]{1,9}$");
        return start + "%05d".formatted(number);
    }
}
