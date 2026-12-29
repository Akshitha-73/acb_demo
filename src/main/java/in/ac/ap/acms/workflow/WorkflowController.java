package in.ac.ap.acms.workflow;

import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.access.CurrentUser;
import in.ac.ap.acms.access.Needs;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/cases/{caseId}")
public class WorkflowController {
    private final AssignmentService assignment;
    private final CurrentUser currentUser;
    private final CaseAccess access;

    public WorkflowController(AssignmentService assignment, CurrentUser currentUser, CaseAccess access) {
        this.assignment = assignment;
        this.currentUser = currentUser;
        this.access = access;
    }

    /** Confirms or changes the investigating officer. */
    @PostMapping("/assignment")
    @Needs("workflow:update")
    public Map<String, Object> assign(@PathVariable UUID caseId, @RequestBody Map<String, Object> body) {
        UUID user = currentUser.requireId();
        assignment.assign(user, caseId, body);
        // Changing the officer of a Discreet Enquiry can end this user's own access to it.
        return Map.of("canOpen", access.canReadCase(user, caseId));
    }
}
