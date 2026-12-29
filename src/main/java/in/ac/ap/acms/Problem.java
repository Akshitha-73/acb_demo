package in.ac.ap.acms;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/**
 * An error the user sees. Use this for every new message. The browser translates the code: its wording is 'message.' plus the code in labels.js.
 * The English text here is only for other programs and the log. Values fill gaps such as {no} in the wording.
 */
public class Problem extends ResponseStatusException {
    public final String code;
    public final Map<String, Object> values;

    public Problem(HttpStatus status, String code, String english) {
        this(status, code, english, Map.of());
    }

    public Problem(HttpStatus status, String code, String english, Map<String, Object> values) {
        super(status, english);
        this.code = code;
        this.values = values;
    }
}
