package com.qflow.identity.api.auth;

import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

import com.qflow.identity.application.result.AuthenticatedSession;
import com.qflow.identity.application.usecase.auth.LoginUseCase;
import com.qflow.identity.application.usecase.auth.LogoutUseCase;
import com.qflow.identity.application.usecase.auth.RefreshTokenUseCase;
import com.qflow.identity.application.usecase.auth.RegisterUserUseCase;
import com.qflow.identity.domain.user.User;
import jakarta.servlet.http.Cookie;
import jakarta.validation.Valid;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final RegisterUserUseCase registerUser;
    private final LoginUseCase login;
    private final RefreshTokenUseCase refreshToken;
    private final LogoutUseCase logout;

    public AuthController(
            RegisterUserUseCase registerUser,
            LoginUseCase login,
            RefreshTokenUseCase refreshToken,
            LogoutUseCase logout) {
        this.registerUser = registerUser;
        this.login = login;
        this.refreshToken = refreshToken;
        this.logout = logout;
    }

    @PostMapping(
            path = "/register",
            consumes = APPLICATION_JSON_VALUE,
            produces = APPLICATION_JSON_VALUE)
    public ResponseEntity<RegisterResponse> register(@Valid @RequestBody RegisterRequest request) {
        User user = registerUser.register(request.email(), request.password());
        return ResponseEntity.status(HttpStatus.CREATED).body(RegisterResponse.from(user));
    }

    @PostMapping(
            path = "/login",
            consumes = APPLICATION_JSON_VALUE,
            produces = APPLICATION_JSON_VALUE)
    public ResponseEntity<SessionResponse> login(@Valid @RequestBody LoginRequest request) {
        AuthenticatedSession session = login.login(request.email(), request.password());
        return sessionResponse(session);
    }

    @PostMapping(path = "/refresh", produces = APPLICATION_JSON_VALUE)
    public ResponseEntity<SessionResponse> refresh(
            @CookieValue(name = "refresh_token", required = false) @Nullable Cookie cookie) {
        AuthenticatedSession session = refreshToken.refresh(cookieValue(cookie));
        return sessionResponse(session);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @CookieValue(name = "refresh_token", required = false) @Nullable Cookie cookie) {
        logout.logout(cookieValue(cookie));
        return ResponseEntity.noContent()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, RefreshTokenCookie.clear().toString())
                .build();
    }

    private static @Nullable String cookieValue(@Nullable Cookie cookie) {
        // Spring URL-decodes String cookie values and returns 500 for malformed ones.
        return cookie == null ? null : cookie.getValue();
    }

    private static ResponseEntity<SessionResponse> sessionResponse(AuthenticatedSession session) {
        ResponseCookie cookie =
                RefreshTokenCookie.issue(session.refreshToken(), session.refreshTokenTtl());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(SessionResponse.from(session.accessToken()));
    }
}
