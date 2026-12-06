package com.example.book_store.auth;

import com.example.book_store.web.ApiErrors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@Service
@RequiredArgsConstructor
class AuthService {
    record Session(String accessToken, String refreshToken, User user) {
    }

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final JwtEncoder jwtEncoder;
    private final JwtDecoder accessJwtDecoder;
    private final JwtDecoder refreshJwtDecoder;
    private final StringRedisTemplate redis;
    private final AuthProperties props;
    private final AuthMailer mailer;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;

    private static final String VERIFY_EMAIL = "verify-email:"; // + token -> user id
    private static final String RESEND_COOLDOWN = "verify-email-resend:"; // + user id, blocks mail bombing
    private static final String RESET_PASSWORD = "reset-password:"; // + token -> user id
    private static final String RESET_COOLDOWN = "reset-password-cooldown:"; // + user id
    private static final Duration RESEND_INTERVAL = Duration.ofMinutes(1);

    // lets login spend the same Argon2 time for unknown emails, so timing does not reveal which emails exist
    private String dummyHash;

    User signup(SignupRequest r) {
        String email = r.email().trim().toLowerCase();
        if (users.existsByEmail(email)) throw conflict();
        User user;
        try {
            user = users.saveAndFlush(User.builder().fullName(r.fullName().trim()).email(email)
                    .passwordHash(encoder.encode(r.password())).dateOfBirth(r.dateOfBirth()).sex(r.sex()).build());
        } catch (DataIntegrityViolationException e) { // concurrent signup with same email
            throw conflict();
        }
        sendVerification(user);
        return user;
    }

    /**
     * Silently does nothing for unknown, already verified or rate-limited emails, so callers can't probe accounts.
     * Older links stay valid until they expire; any of them verifies the same account.
     */
    void resendVerification(String email) {
        User user = users.findByEmail(email.trim().toLowerCase()).orElse(null);
        if (user == null || user.getEmailVerifiedAt() != null) return;
        if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(RESEND_COOLDOWN + user.getId(), "1", RESEND_INTERVAL)))
            sendVerification(user);
    }

    private void sendVerification(User user) {
        String token = UUID.randomUUID().toString();
        redis.opsForValue().set(VERIFY_EMAIL + token, user.getId().toString(), props.emailVerificationTtl());
        mailer.sendVerification(user, token); // in the request's Accept-Language
    }

    /** One-time use, like refresh tokens: the key is deleted atomically. */
    void verifyEmail(String token) {
        String userId = redis.opsForValue().getAndDelete(VERIFY_EMAIL + token);
        User user = userId == null ? null : users.findById(Long.valueOf(userId)).orElse(null);
        if (user == null) throw ApiErrors.of(HttpStatus.BAD_REQUEST, "auth.verify-token-invalid",
                "Verification link is invalid or has expired");
        user.markEmailVerified();
        users.saveAndFlush(user);
    }

    /** Like resendVerification: silent for unknown or rate-limited emails, so callers can't probe accounts. */
    void forgotPassword(String email) {
        User user = users.findByEmail(email.trim().toLowerCase()).orElse(null);
        if (user == null || !Boolean.TRUE.equals(
                redis.opsForValue().setIfAbsent(RESET_COOLDOWN + user.getId(), "1", RESEND_INTERVAL))) return;
        String token = UUID.randomUUID().toString();
        redis.opsForValue().set(RESET_PASSWORD + token, user.getId().toString(), props.passwordResetTtl());
        mailer.sendPasswordReset(user, token);
    }

    /** One-time token; signs out every device, since a reset usually means the old password leaked. */
    void resetPassword(String token, String password) {
        String userId = redis.opsForValue().getAndDelete(RESET_PASSWORD + token);
        User user = userId == null ? null : users.findById(Long.valueOf(userId)).orElse(null);
        if (user == null) throw ApiErrors.of(HttpStatus.BAD_REQUEST, "auth.reset-token-invalid",
                "Password reset link is invalid or has expired");
        user.changePasswordHash(encoder.encode(password));
        user.markEmailVerified(); // the link came through the inbox, which proves ownership
        users.saveAndFlush(user);
        logoutAll(user.getId());
    }

    Session login(LoginRequest r) {
        if (dummyHash == null) dummyHash = encoder.encode("dummy");
        User user = users.findByEmail(r.email().trim().toLowerCase()).orElse(null);
        boolean ok = encoder.matches(r.password(), user == null ? dummyHash : user.getPasswordHash());
        if (user == null || !ok) throw unauthorized();
        // after the password check, so only the owner learns the account exists
        if (user.getEmailVerifiedAt() == null) throw ApiErrors.of(HttpStatus.FORBIDDEN, "auth.email-not-verified",
                "Verify your email before signing in");
        return issue(user);
    }

    /** One-time use: the refresh jti is deleted atomically, so a replayed token finds nothing. */
    Session refresh(String refreshToken) {
        if (refreshToken == null) throw unauthorized(); // no cookie: same as an invalid one, so clients just re-login
        Jwt jwt = decode(refreshJwtDecoder, refreshToken);
        String userId = redis.opsForValue().getAndDelete(RevocationValidator.REFRESH + jwt.getId());
        if (userId == null) throw unauthorized();
        return issue(users.findById(Long.valueOf(userId)).orElseThrow(AuthService::unauthorized));
    }

    /** Best effort and never fails: a dead or missing token has nothing left to revoke. */
    void logout(String accessToken, String refreshToken) {
        Jwt access = tryDecode(accessJwtDecoder, accessToken);
        if (access != null) { // decoding already rejected expired tokens, so nothing expired is stored
            redis.opsForValue().set(RevocationValidator.REVOKED_ACCESS + access.getId(), "1",
                    Duration.between(Instant.now(), access.getExpiresAt()));
        }
        Jwt refresh = tryDecode(refreshJwtDecoder, refreshToken);
        if (refresh != null) redis.delete(RevocationValidator.REFRESH + refresh.getId());
    }

    /** Invalidates every token (access and refresh) issued up to now. */
    void logoutAll(Long userId) {
        Duration accessTtl = props.accessTokenTtl(), refreshTtl = props.refreshTokenTtl();
        Duration ttl = accessTtl.compareTo(refreshTtl) > 0 ? accessTtl : refreshTtl; // by then all older tokens expired anyway
        redis.opsForValue().set(RevocationValidator.REVOKED_USER + userId, String.valueOf(Instant.now().getEpochSecond()), ttl);
    }

    User updateProfile(Long userId, UpdateProfileRequest r) {
        User user = user(userId);
        user.updateProfile(r.fullName().trim(), r.dateOfBirth(), r.sex());
        return users.saveAndFlush(user);
    }

    /**
     * Signs out every device, this one included: a session issued now would share the revocation's second and be
     * rejected too (see RevocationValidator), so the caller signs in again with the new password.
     */
    void changePassword(Long userId, ChangePasswordRequest r) {
        User user = user(userId);
        checkPassword(user, r.currentPassword());
        user.changePasswordHash(encoder.encode(r.newPassword()));
        users.saveAndFlush(user);
        logoutAll(userId);
    }

    /** Soft delete: the row stays for the records that reference it, but the account can't be used again. */
    void deleteAccount(Long userId, DeleteAccountRequest r) {
        User user = user(userId);
        checkPassword(user, r.password());
        tx.executeWithoutResult(status -> {
            user.markDeleted();
            users.saveAndFlush(user);
            events.publishEvent(new AccountDeleted(userId)); // listeners join this transaction
        });
        logoutAll(userId); // outside the transaction: no network calls inside one
    }

    /** 400, not 401: the client treats 401 as an expired session and would refresh and retry. */
    private void checkPassword(User user, String password) {
        if (!encoder.matches(password, user.getPasswordHash())) throw ApiErrors.of(HttpStatus.BAD_REQUEST,
                "auth.wrong-password", "Current password is incorrect");
    }

    User user(Long id) {
        return users.findById(id).orElseThrow(AuthService::unauthorized);
    }

    private Session issue(User user) {
        Instant now = Instant.now();
        String refreshJti = UUID.randomUUID().toString();
        String access = sign(user, "access", UUID.randomUUID().toString(), now, props.accessTokenTtl());
        String refresh = sign(user, "refresh", refreshJti, now, props.refreshTokenTtl());
        redis.opsForValue().set(RevocationValidator.REFRESH + refreshJti, user.getId().toString(), props.refreshTokenTtl());
        return new Session(access, refresh, user);
    }

    private String sign(User user, String use, String jti, Instant now, Duration ttl) {
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer(SecurityConfig.ISSUER).subject(user.getId().toString())
                .id(jti).issuedAt(now).expiresAt(now.plus(ttl))
                .claim(SecurityConfig.TOKEN_USE, use)
                // shortcut: role is fixed until the next login/refresh; check the DB per request if roles change often
                .claim(SecurityConfig.ROLE, user.getRole().name()).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }

    private static Jwt decode(JwtDecoder decoder, String token) {
        try {
            return decoder.decode(token);
        } catch (JwtException e) {
            throw unauthorized();
        }
    }

    private static Jwt tryDecode(JwtDecoder decoder, String token) {
        try {
            return token == null ? null : decoder.decode(token);
        } catch (JwtException e) {
            return null;
        }
    }

    private static ErrorResponseException unauthorized() {
        return ApiErrors.of(HttpStatus.UNAUTHORIZED, "auth.invalid-credentials", "Invalid credentials");
    }

    private static ErrorResponseException conflict() {
        return ApiErrors.of(HttpStatus.CONFLICT, "auth.email-taken", "Email already registered");
    }
}