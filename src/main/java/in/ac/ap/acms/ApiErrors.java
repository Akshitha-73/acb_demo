package in.ac.ap.acms;

import in.ac.ap.acms.registration.InvalidForm;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Sends our own error messages to the browser. Spring hides them by default. */
@RestControllerAdvice
public class ApiErrors {
    @ExceptionHandler
    public ResponseEntity<Map<String, Object>> handle(InvalidForm e) {
        return ResponseEntity.status(e.status).body(e.body);
    }

    @ExceptionHandler
    public ResponseEntity<Map<String, Object>> handle(ResponseStatusException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", e.getStatusCode().value());
        if (e instanceof Problem problem) {
            body.put("code", problem.code);
            body.put("values", problem.values);
        }
        body.put("message", Objects.requireNonNullElse(e.getReason(), "Request failed"));
        return ResponseEntity.status(e.getStatusCode()).body(body);
    }
}
