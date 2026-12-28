package in.ac.ap.acms.registration;

import java.util.Map;

/** The form cannot be saved yet. Carries what the browser needs to show beside each field. */
class InvalidForm extends RuntimeException {
    final int status;
    final Map<String, Object> body;

    InvalidForm(int status, Map<String, Object> body) {
        super("The form has problems");
        this.status = status;
        this.body = body;
    }
}
