package com.example.book_store.auth;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Creates the admin from {@code ADMIN_EMAIL}/{@code ADMIN_PASSWORD} if no user has that email yet.
 * An existing user is never touched, so a restart can't undo a password or role change.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class AdminSeeder implements ApplicationRunner {
    private final AdminProperties props;
    private final UserRepository users;
    private final PasswordEncoder encoder;

    @Override
    public void run(ApplicationArguments args) {
        String email = props.email().trim().toLowerCase();
        if (email.isEmpty()) return;
        String password = props.password();
        if (password.length() < 8 || password.length() > 128) // same rule as signup
            throw new IllegalStateException("ADMIN_PASSWORD must be 8-128 characters when ADMIN_EMAIL is set");
        if (users.existsByEmail(email)) {
            log.info("Admin seed skipped: user {} already exists", email);
            return;
        }
        try {
            // columns are NOT NULL but meaningless for a service account; edit them later if needed
            users.saveAndFlush(User.builder().fullName("Admin").email(email).passwordHash(encoder.encode(password))
                    .dateOfBirth(LocalDate.of(1970, 1, 1)).sex(Sex.OTHER).role(Role.ADMIN)
                    .emailVerifiedAt(Instant.now()).build());
            log.info("Admin seed created user {}", email);
        } catch (DataIntegrityViolationException e) { // another instance seeded it at the same time
            log.info("Admin seed skipped: user {} already exists", email);
        }
    }
}
