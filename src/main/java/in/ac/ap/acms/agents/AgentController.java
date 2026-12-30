package in.ac.ap.acms.agents;

import in.ac.ap.acms.access.CurrentUser;
import in.ac.ap.acms.access.Needs;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** AI agents. Officers run them and see their own results. Administrators set them up, and have no route that leads to a result. */
@RestController
@RequestMapping("/api/agents")
public class AgentController {
    private final AgentService agents;
    private final AgentRunner runner;
    private final CurrentUser currentUser;

    AgentController(AgentService agents, AgentRunner runner, CurrentUser currentUser) {
        this.agents = agents;
        this.runner = runner;
        this.currentUser = currentUser;
    }

    @GetMapping
    @Needs("agent:read")
    public List<Map<String, Object>> list() {
        return agents.list(currentUser.requireId());
    }

    @PostMapping("/{id}/run")
    @Needs("agent:read")
    public Map<String, Object> run(@PathVariable UUID id) {
        UUID userId = currentUser.requireId();
        return runner.run(userId, runner.run(userId, id, false));
    }

    /** on: true or false, for the scheduled runs of this person. */
    @PutMapping("/{id}/on")
    @Needs("agent:read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setOn(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        agents.setOn(currentUser.requireId(), id, Boolean.TRUE.equals(body.get("on")));
    }

    @GetMapping("/runs")
    @Needs("agent:read")
    public List<Map<String, Object>> history() {
        return runner.history(currentUser.requireId());
    }

    @GetMapping("/runs/{id}")
    @Needs("agent:read")
    public Map<String, Object> open(@PathVariable UUID id) {
        return runner.run(currentUser.requireId(), id);
    }

    /** Separate from the run, so that the list does not wait for the AI. */
    @PostMapping("/runs/{id}/note")
    @Needs("agent:read")
    public Map<String, Object> note(@PathVariable UUID id) {
        UUID userId = currentUser.requireId();
        runner.writeNote(userId, id);
        return runner.run(userId, id);
    }

    // ---------- Administrator ----------

    @GetMapping("/setup")
    @Needs("configuration:read")
    public Map<String, Object> setup() {
        return Map.of("agents", agents.setup(), "options", agents.options());
    }

    /** Turns a description into the form. Nothing is saved. */
    @PostMapping("/describe")
    @Needs("configuration:create")
    public JobReader.Reading describe(@RequestBody Map<String, Object> body) {
        return agents.read(currentUser.requireId(), body.get("description"));
    }

    @PostMapping
    @Needs("configuration:create")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> create(@RequestBody Map<String, Object> body) {
        return Map.of("id", agents.save(currentUser.requireId(), null, body).toString());
    }

    @PutMapping("/{id}")
    @Needs("configuration:update")
    public Map<String, Object> change(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        return Map.of("id", agents.save(currentUser.requireId(), id, body).toString());
    }

    @PutMapping("/{id}/active")
    @Needs("configuration:update")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setActive(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        agents.setActive(currentUser.requireId(), id, Boolean.TRUE.equals(body.get("active")));
    }
}
