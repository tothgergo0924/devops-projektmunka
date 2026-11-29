package hu.tothgergo.expense.user;

import java.security.Principal;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Users {

    private final AppUserRepository repository;
    private final PasswordEncoder passwordEncoder;

    Users(AppUserRepository repository, PasswordEncoder passwordEncoder) {
        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
    }

    /** @throws DuplicateKeyException if the username is taken (409) */
    @Transactional
    public void register(String username, String password) {
        if (repository.existsByUsername(username)) {
            throw new DuplicateKeyException("username taken");
        }
        repository.save(new AppUser(username, passwordEncoder.encode(password)));
    }

    /** The database id of the logged-in user. */
    public long idOf(Principal principal) {
        return repository.findByUsername(principal.getName()).orElseThrow().getId();
    }
}
