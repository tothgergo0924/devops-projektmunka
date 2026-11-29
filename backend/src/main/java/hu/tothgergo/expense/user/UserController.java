package hu.tothgergo.expense.user;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.security.Principal;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class UserController {

    record Registration(
            @NotBlank @Size(min = 3, max = 50) @Pattern(regexp = "[A-Za-z0-9._-]+") String username,
            @NotBlank @Size(min = 8, max = 100) String password) {}

    private final Users users;

    UserController(Users users) {
        this.users = users;
    }

    /** Public. 201 on success, 409 if the username is taken, 400 if invalid. */
    @PostMapping("/api/auth/register")
    @ResponseStatus(HttpStatus.CREATED)
    void register(@Valid @RequestBody Registration registration) {
        users.register(registration.username(), registration.password());
    }

    /** The Angular login page calls this to check the credentials. */
    @GetMapping("/api/me")
    Map<String, String> me(Principal principal) {
        return Map.of("username", principal.getName());
    }
}
