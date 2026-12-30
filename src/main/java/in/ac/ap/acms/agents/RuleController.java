package in.ac.ap.acms.agents;

import in.ac.ap.acms.access.CurrentUser;
import in.ac.ap.acms.access.Needs;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Workflow rules. The administrator sets up those for everyone and gets no case. The DG sees the cases, and decides. Officers have their own ones, which nobody else can reach. */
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

    /** How many rules of their own a person may have. */
    @PutMapping("/limit")
    @Needs("configuration:update")
    public Map<String, Object> changeLimit(@RequestBody Map<String, Object> body) {
        return Map.of("limit", rules.changeOwnLimit(currentUser.requireId(), body.get("limit")));
    }

    // ---------- An officer's own rules ----------

    @GetMapping("/mine")
    @Needs(Needs.OWN_AGENT)
    public Map<String, Object> mine() {
        return rules.mine(currentUser.requireId());
    }

    @PostMapping("/mine/describe")
    @Needs(Needs.OWN_AGENT)
    public RuleReader.Reading describeMine(@RequestBody Map<String, Object> body) {
        return rules.readOwn(currentUser.requireId(), body.get("description"));
    }

    @PostMapping("/mine")
    @Needs(Needs.OWN_AGENT)
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createMine(@RequestBody Map<String, Object> body) {
        return Map.of("id", rules.saveOwn(currentUser.requireId(), null, body).toString());
    }

    @PutMapping("/mine/{id}")
    @Needs(Needs.OWN_AGENT)
    public Map<String, Object> changeMine(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        return Map.of("id", rules.saveOwn(currentUser.requireId(), id, body).toString());
    }

    @PutMapping("/mine/{id}/on")
    @Needs(Needs.OWN_AGENT)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setMineOn(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        rules.setOwnOn(currentUser.requireId(), id, Boolean.TRUE.equals(body.get("on")));
    }

    @DeleteMapping("/mine/{id}")
    @Needs(Needs.OWN_AGENT)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteMine(@PathVariable UUID id) {
        rules.deleteOwn(currentUser.requireId(), id);
    }

    @GetMapping("/mine/{id}/runs")
    @Needs(Needs.OWN_AGENT)
    public List<Map<String, Object>> myRuns(@PathVariable UUID id) {
        return engine.ownHistory(currentUser.requireId(), id);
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
