package in.ac.ap.acms.search;

import in.ac.ap.acms.access.CurrentUser;
import in.ac.ap.acms.access.Needs;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The chats of the signed-in user. Another person's chat looks like a missing one. Questions are asked in SearchController. */
@RestController
@RequestMapping("/api/ai")
public class ChatController {
    private final Chats chats;
    private final CurrentUser currentUser;

    public ChatController(Chats chats, CurrentUser currentUser) {
        this.chats = chats;
        this.currentUser = currentUser;
    }

    @GetMapping("/chats")
    @Needs("document:read")
    public Map<String, Object> list() {
        return Map.of("chats", chats.list(currentUser.requireId()), "days", chats.days());
    }

    @GetMapping("/chats/{id}")
    @Needs("document:read")
    public Chats.Chat read(@PathVariable UUID id) {
        return chats.read(currentUser.requireId(), id);
    }

    @PutMapping("/chats/{id}")
    @Needs("document:read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void rename(@PathVariable UUID id, @RequestBody Map<String, Object> body) {
        chats.rename(currentUser.requireId(), id, body.get("title") instanceof String title ? title : null);
    }

    @DeleteMapping("/chats/{id}")
    @Needs("document:read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        chats.delete(currentUser.requireId(), id);
    }

    @GetMapping("/chat-days")
    @Needs("configuration:read")
    public Map<String, Integer> days() {
        return Map.of("days", chats.days());
    }

    @PutMapping("/chat-days")
    @Needs("configuration:update")
    public Map<String, Integer> changeDays(@RequestBody Map<String, Object> body) {
        return Map.of("days", chats.changeDays(currentUser.requireId(), body.get("days")));
    }
}
