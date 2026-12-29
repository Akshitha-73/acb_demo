package in.ac.ap.acms.access;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.Map;

/** JSON answers from the security filters, in the same form as ApiErrors. */
@Component
public class Replies {
    private final ObjectMapper json;

    public Replies(ObjectMapper json) {
        this.json = json;
    }

    public void send(HttpServletResponse response, int status, String message) throws IOException {
        send(response, status, Map.of("status", status, "message", message));
    }

    public void send(HttpServletResponse response, int status, Map<String, Object> body) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(json.writeValueAsString(body));
    }
}
