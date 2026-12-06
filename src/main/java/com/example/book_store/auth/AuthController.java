package com.example.book_store.auth;

import io.swagger.v3.oas.annotations.Parameter;
import jakarta.validation.Valid;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
class AuthController {
    private static final String REFRESH_COOKIE = "refresh_token";
    private static final String REFRESH_PATH = "/api/auth"; // refresh token is only ever sent to auth endpoints

    private final AuthService auth;
    private final AuthProperties props;

    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    UserResponse signup(@Valid @RequestBody SignupRequest r) {
        return UserResponse.of(auth.signup(r));
    }

    /** Token from the link in the verification email (the frontend's /verify-email page posts it here). */
    @PostMapping("/verify-email")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void verifyEmail(@Valid @RequestBody VerifyEmailRequest r) {
        auth.verifyEmail(r.token());
    }

    /** Sends a new verification email (at most once a minute per account); always 204, even for unknown emails. */
    @PostMapping("/resend-verification")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void resendVerification(@Valid @RequestBody ResendVerificationRequest r) {
        auth.resendVerification(r.email());
    }

    /** Emails a password reset link (at most once a minute per account); always 204, even for unknown emails. */
    @PostMapping("/forgot-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void forgotPassword(@Valid @RequestBody ForgotPasswordRequest r) {
        auth.forgotPassword(r.email());
    }

    /** Token from the link in the reset email (the frontend's /reset-password page posts it with the new password). */
    @PostMapping("/reset-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void resetPassword(@Valid @RequestBody ResetPasswordRequest r) {
        auth.resetPassword(r.token(), r.password());
    }

    @PostMapping("/login")
    UserResponse login(@Valid @RequestBody LoginRequest r, HttpServletResponse res) {
        return setCookies(res, auth.login(r));
    }

    @PostMapping("/refresh")
    // cookies are hidden from the API docs: browsers send them automatically and scripts (Swagger UI) cannot set them
    UserResponse refresh(@Parameter(hidden = true) @CookieValue(name = REFRESH_COOKIE, required = false) String token,
                         HttpServletResponse res) {
        return setCookies(res, auth.refresh(token));
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(@Parameter(hidden = true) @CookieValue(name = SecurityConfig.ACCESS_COOKIE, required = false) String access,
                @Parameter(hidden = true) @CookieValue(name = REFRESH_COOKIE, required = false) String refresh,
                HttpServletResponse res) {
        auth.logout(access, refresh);
        clearCookies(res);
    }

    /** Revokes every refresh token of the caller (all devices). */
    @PostMapping("/logout-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logoutAll(@AuthenticationPrincipal Jwt jwt, HttpServletResponse res) {
        auth.logoutAll(Long.valueOf(jwt.getSubject()));
        clearCookies(res);
    }

    @GetMapping("/me")
    UserResponse me(@AuthenticationPrincipal Jwt jwt) {
        return UserResponse.of(auth.user(Long.valueOf(jwt.getSubject())));
    }

    @PutMapping("/me")
    UserResponse updateProfile(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody UpdateProfileRequest r) {
        return UserResponse.of(auth.updateProfile(Long.valueOf(jwt.getSubject()), r));
    }

    /** Signs out every device, this one included (cookies are cleared): sign in again with the new password. */
    @PutMapping("/me/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changePassword(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ChangePasswordRequest r,
                        HttpServletResponse res) {
        auth.changePassword(Long.valueOf(jwt.getSubject()), r);
        clearCookies(res);
    }

    /** Soft-deletes the account, locks its shop and signs out every device. */
    @DeleteMapping("/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteAccount(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody DeleteAccountRequest r,
                       HttpServletResponse res) {
        auth.deleteAccount(Long.valueOf(jwt.getSubject()), r);
        clearCookies(res);
    }

    private UserResponse setCookies(HttpServletResponse res, AuthService.Session s) {
        add(res, SecurityConfig.ACCESS_COOKIE, s.accessToken(), "/", props.accessTokenTtl());
        add(res, REFRESH_COOKIE, s.refreshToken(), REFRESH_PATH, props.refreshTokenTtl());
        return UserResponse.of(s.user());
    }

    private void clearCookies(HttpServletResponse res) {
        add(res, SecurityConfig.ACCESS_COOKIE, "", "/", Duration.ZERO);
        add(res, REFRESH_COOKIE, "", REFRESH_PATH, Duration.ZERO);
    }

    private void add(HttpServletResponse res, String name, String value, String path, Duration maxAge) {
        res.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(name, value).httpOnly(true).secure(props.cookieSecure())
                .sameSite("Strict").path(path).maxAge(maxAge).build().toString());
    }
}
