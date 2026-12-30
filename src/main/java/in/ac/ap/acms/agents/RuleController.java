package in.ac.ap.acms.agents;

import in.ac.ap.acms.access.CurrentUser;
import in.ac.ap.acms.access.Needs;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Workflow rules. The administrator sets them up and gets no case. The DG sees the cases, and decides. */
@RestController
@RequestMapping("/api/rules")
public class RuleController {
    private final RuleService rules;
    private final RuleEngine engine;
    private final CurrentUser currentUser;

    RuleController(RuleService rules, RuleEngine engine, CurrentUser currentUser) {
        this.rules = rules;
        this.engine = engine;
        this.currentUser = currentUser;
    }

    @GetMapping("/setup")
    @Needs("configuration:read")
    public Map<String, Object> setup() {
        return rules.setup();
    }

    /** Turns a description into the form. Nothing is saved. */
    @PostMapping("/describe")
    @Needs("configuration:create")
    public RuleReader.Reading describe(@RequestBody Map<String, Object> body) {
        return rules.read(currentUser.requireId(), body.get("description"));
    }

    @PostMapping
    @Needs("configuration:create")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> create(@RequestBody Map<String, Object> body) {
        return Map.of("id", rules.save(currentUser.requireId(), null, body).toString());
    }

    @PutMapping("/{id}")
    @Needs("configuration:update")
    public Map<String, Object> change(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        return Map.of("id", rules.save(currentUser.requireId(), id, body).toString());
    }

    @PutMapping("/{id}/on")
    @Needs("configuration:update")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setOn(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        rules.setOn(currentUser.requireId(), id, Boolean.TRUE.equals(body.get("on")), false);
    }

    // ---------- DG ----------

    @GetMapping
    @Needs(Needs.DIRECTOR)
    public List<Map<String, Object>> list() {
        return rules.forDirector();
    }

    @GetMapping("/{id}/preview")
    @Needs(Needs.DIRECTOR)
    public Map<String, Object> preview(@PathVariable UUID id) {
        return engine.preview(currentUser.requireId(), id);
    }

    @GetMapping("/{id}/runs")
    @Needs(Needs.DIRECTOR)
    public List<Map<String, Object>> runs(@PathVariable UUID id) {
        return engine.history(currentUser.requireId(), id);
    }

    /** approve, version, and reason, which is required for sending it back. */
    @PostMapping("/{id}/decision")
    @Needs(Needs.DIRECTOR)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void decide(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        rules.decide(currentUser.requireId(), id, body);
    }

    @PutMapping("/{id}/director-on")
    @Needs(Needs.DIRECTOR)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void directorOn(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        rules.setOn(currentUser.requireId(), id, Boolean.TRUE.equals(body.get("on")), true);
    }
}
