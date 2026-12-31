package in.ac.ap.acms.workflow;

import in.ac.ap.acms.access.CaseAccess;
import in.ac.ap.acms.access.CurrentUser;
import in.ac.ap.acms.access.Needs;
import in.ac.ap.acms.Problem;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class WorkflowController {
    private final AssignmentService assignment;
    private final TaskService tasks;
    private final WorkflowService workflow;
    private final DeadlineService deadlines;
    private final ClosureService closure;
    private final CourtService court;
    private final NotificationService notifications;
    private final boolean checkButton;
    private final CurrentUser currentUser;
    private final CaseAccess access;

    public WorkflowController(AssignmentService assignment, TaskService tasks, WorkflowService workflow, DeadlineService deadlines, ClosureService closure, CourtService court, NotificationService notifications, CurrentUser currentUser, CaseAccess access,
                              @Value("${acms.overdue-check.button}") boolean checkButton) {
        this.assignment = assignment;
        this.tasks = tasks;
        this.workflow = workflow;
        this.deadlines = deadlines;
        this.closure = closure;
        this.court = court;
        this.notifications = notifications;
        this.checkButton = checkButton;
        this.currentUser = currentUser;
        this.access = access;
    }

    /** Confirms or changes the investigating officer. */
    @PostMapping("/cases/{caseId}/assignment")
    @Needs("workflow:update")
    @Transactional
    public Map<String, Object> assign(@PathVariable UUID caseId, @RequestBody Map<String, Object> body) {
        UUID user = currentUser.requireId();
        assignment.assign(user, caseId, body);
        deadlines.settle(caseId);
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

    @PostMapping("/cases/{caseId}/evidence/finished")
    @Needs("evidence:update")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void finishEvidence(@PathVariable UUID caseId, @RequestBody Map<String, Object> body) {
        workflow.finishEvidence(currentUser.requireId(), caseId, body);
    }

    // ---------- Due dates and escalation ----------

    @PostMapping("/cases/{caseId}/deadline")
    @Needs("workflow:update")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void extend(@PathVariable UUID caseId, @RequestBody Map<String, Object> body) {
        deadlines.extend(currentUser.requireId(), caseId, body);
    }

    @PostMapping("/cases/{caseId}/escalations")
    @Needs("workflow:update")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void escalate(@PathVariable UUID caseId, @RequestBody Map<String, Object> body) {
        deadlines.escalateByHand(currentUser.requireId(), caseId, body);
    }

    @PostMapping("/escalations/{id}/answer")
    @Needs("workflow:update")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void answer(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        deadlines.answer(currentUser.requireId(), id, body);
    }

    /** For showing reminders without waiting an hour. Off unless OVERDUE_CHECK_BUTTON=true. It says nothing about what it found. */
    @PostMapping("/workflow/overdue-check")
    @Needs("workflow:approve")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void check() {
        if (!checkButton) throw new Problem(HttpStatus.NOT_FOUND, "check_off", "This is switched off");
        deadlines.checkAll();
    }

    @GetMapping("/time-limits")
    @Needs("configuration:read")
    public List<Map<String, Object>> limits() {
        return deadlines.limits();
    }

    @PutMapping("/time-limits/{step}")
    @Needs("configuration:update")
    public List<Map<String, Object>> changeLimit(@PathVariable String step, @RequestBody Map<String, Object> body) {
        return deadlines.changeLimit(currentUser.requireId(), step, body);
    }

    // ---------- Closure ----------

    @PostMapping("/cases/{caseId}/closure")
    @Needs("approval:create")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void requestClosure(@PathVariable UUID caseId, @RequestParam Map<String, String> fields, @RequestParam(required = false) MultipartFile file) throws IOException {
        closure.request(currentUser.requireId(), caseId, fields, file);
    }

    @PostMapping("/cases/{caseId}/closure/decision")
    @Needs("approval:approve")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void decide(@PathVariable UUID caseId, @RequestBody Map<String, Object> body) {
        closure.decide(currentUser.requireId(), caseId, body);
    }

    @PostMapping("/cases/{caseId}/reopening")
    @Needs("approval:approve")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reopen(@PathVariable UUID caseId, @RequestBody Map<String, Object> body) {
        closure.reopen(currentUser.requireId(), caseId, body);
    }

    // ---------- The court result and the municipality ----------

    @PutMapping("/cases/{caseId}/court-result")
    @Needs("case:update")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void courtResult(@PathVariable UUID caseId, @RequestBody Map<String, Object> body) {
        court.setResult(currentUser.requireId(), caseId, body);
    }

    @PutMapping("/cases/{caseId}/municipality")
    @Needs("case:update")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void municipality(@PathVariable UUID caseId, @RequestBody Map<String, Object> body) {
        court.setMunicipality(currentUser.requireId(), caseId, body);
    }

    // ---------- The bell ----------

    @GetMapping("/notifications")
    @Needs("notification:read")
    public Map<String, Object> notifications() {
        return notifications.list(currentUser.requireId());
    }

    @PostMapping("/notifications/read")
    @Needs("notification:update")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void readAll() {
        notifications.markRead(currentUser.requireId(), null);
    }

    @PostMapping("/notifications/{id}/read")
    @Needs("notification:update")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void read(@PathVariable UUID id) {
        notifications.markRead(currentUser.requireId(), id);
    }
}
