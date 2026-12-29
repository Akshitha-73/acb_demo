package in.ac.ap.acms.account;

import in.ac.ap.acms.access.CurrentUser;
import in.ac.ap.acms.access.Needs;
import in.ac.ap.acms.login.Passwords;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

/** An administrator adds a user. */
@RestController
@RequestMapping("/api/admin")
public class NewUserController {
    private final NewUsers users;
    private final Passwords passwords;
    private final CurrentUser currentUser;

    public NewUserController(NewUsers users, Passwords passwords, CurrentUser currentUser) {
        this.users = users;
        this.passwords = passwords;
        this.currentUser = currentUser;
    }

    @GetMapping("/new-user-options")
    @Needs("user:create")
    public Map<String, Object> options() {
        return users.options();
    }

    /** The temporary password is in this one answer only. The user must replace it at the first sign-in. */
    @PostMapping("/users")
    @Needs("user:create")
    @Transactional
    public Map<String, Object> create(@RequestBody Map<String, Object> data) {
        UUID id = users.create(currentUser.requireId(), data, "User added, with a temporary password for 24 hours");
        return Map.of("id", id.toString(), "password", passwords.setTemporary(id));
    }
}
