package in.ac.ap.acms.registration;

import java.util.Map;

/** The form cannot be saved yet. Carries what the browser needs to show beside each field. */
public class InvalidForm extends RuntimeException {
    public final int status;
    public final Map<String, Object> body;

    InvalidForm(int status, Map<String, Object> body) {
        super("The form has problems");
        this.status = status;
        this.body = body;
    }

    public static InvalidForm wrong(Map<String, String> errors) {
        return new InvalidForm(422, Map.of("code", "details_need_attention", "message", "Some details need attention", "errors", errors));
    }
}
