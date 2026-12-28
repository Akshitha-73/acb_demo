package in.ac.ap.acms;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.Objects;

/** Sends our own error messages to the browser. Spring hides them by default. */
@RestControllerAdvice
public class ApiErrors {
    @ExceptionHandler
    public ResponseEntity<Map<String, Object>> handle(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode())
                .body(Map.of("status", e.getStatusCode().value(), "message", Objects.requireNonNullElse(e.getReason(), "Request failed")));
    }
}
