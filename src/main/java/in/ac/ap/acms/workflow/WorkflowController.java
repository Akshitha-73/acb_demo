package in.ac.ap.acms.workflow;

import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.access.CurrentUser;
import in.ac.ap.acms.access.Needs;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class WorkflowController {
    private final AssignmentService assignment;
    private final TaskService tasks;
    private final CurrentUser currentUser;
    private final CaseAccess access;

    public WorkflowController(AssignmentService assignment, TaskService tasks, CurrentUser currentUser, CaseAccess access) {
        this.assignment = assignment;
        this.tasks = tasks;
        this.currentUser = currentUser;
        this.access = access;
    }

    /** Confirms or changes the investigating officer. */
    @PostMapping("/cases/{caseId}/assignment")
    @Needs("workflow:update")
    public Map<String, Object> assign(@PathVariable UUID caseId, @RequestBody Map<String, Object> body) {
        UUID user = currentUser.requireId();
        assignment.assign(user, caseId, body);
        // Changing the officer of a Discreet Enquiry can end this user's own access to it.
        return Map.of("canOpen", access.canReadCase(user, caseId));
    }

    // ---------- Tasks and progress notes ----------

    @PostMapping("/cases/{caseId}/tasks")
    @Needs("task:create")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void addTask(@PathVariable UUID caseId, @RequestBody Map<String, Object> body) {
        tasks.create(currentUser.requireId(), caseId, body);
    }

    @PatchMapping("/tasks/{id}")
    @Needs("task:update")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changeTask(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        tasks.change(currentUser.requireId(), id, body);
    }

    @PostMapping("/cases/{caseId}/notes")
    @Needs("case:update")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void addNote(@PathVariable UUID caseId, @RequestBody Map<String, Object> body) {
        tasks.addNote(currentUser.requireId(), caseId, body);
    }
}
