package in.ac.ap.acms.registration;

import in.ac.ap.acms.access.CurrentUser;
import in.ac.ap.acms.access.Needs;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/complaints")
public class ComplaintController {
    private final ComplaintService service;
    private final CurrentUser currentUser;

    public ComplaintController(ComplaintService service, CurrentUser currentUser) {
        this.service = service;
        this.currentUser = currentUser;
    }

    @GetMapping("/{id}")
    @Needs("complaint:read")
    public Map<String, Object> open(@PathVariable UUID id) {
        return service.open(currentUser.requireId(), id);
    }

    @PutMapping("/{id}")
    @Needs("complaint:update")
    public Map<String, Object> correct(@PathVariable UUID id, @RequestBody Map<String, Object> data) {
        return service.correct(currentUser.requireId(), id, data);
    }
}
