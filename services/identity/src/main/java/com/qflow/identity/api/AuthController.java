package com.qflow.identity.api;

import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

import com.qflow.identity.api.dto.LoginRequest;
import com.qflow.identity.api.dto.LoginResponse;
import com.qflow.identity.api.dto.RegisterRequest;
import com.qflow.identity.api.dto.RegisterResponse;
import com.qflow.identity.application.result.AuthenticatedSession;
import com.qflow.identity.application.usecase.auth.LoginUseCase;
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
    private final LoginUseCase authenticate;
    private final RefreshTokenUseCase refreshSession;

    public AuthController(
            RegisterUserUseCase registerUser,
            LoginUseCase authenticate,
            RefreshTokenUseCase refreshSession) {
        this.registerUser = registerUser;
        this.authenticate = authenticate;
        this.refreshSession = refreshSession;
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
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        AuthenticatedSession session = authenticate.login(request.email(), request.password());
        return sessionResponse(session);
    }

    @PostMapping(path = "/refresh", produces = APPLICATION_JSON_VALUE)
    public ResponseEntity<LoginResponse> refresh(
            @CookieValue(name = "refresh_token", required = false) @Nullable Cookie cookie) {
        // Spring URL-decodes String cookie values and returns 500 for malformed ones.
        String refreshToken = cookie == null ? null : cookie.getValue();
        AuthenticatedSession session = refreshSession.refresh(refreshToken);
        return sessionResponse(session);
    }

    private static ResponseEntity<LoginResponse> sessionResponse(AuthenticatedSession session) {
        ResponseCookie cookie =
                RefreshTokenCookie.issue(session.refreshToken(), session.refreshTokenTtl());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(LoginResponse.from(session.accessToken()));
    }
}
