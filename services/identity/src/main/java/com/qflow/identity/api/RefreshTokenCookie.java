package com.qflow.identity.api;

import java.time.Duration;
import org.springframework.http.ResponseCookie;

/** Centralizes refresh cookie attributes for the auth endpoints. */
final class RefreshTokenCookie {

    private RefreshTokenCookie() {}

    static ResponseCookie issue(String token, Duration maxAge) {
        return ResponseCookie.from("refresh_token", token)
                .path("/api/v1/auth")
                .maxAge(maxAge)
                .secure(true)
                .httpOnly(true)
                .sameSite("Strict")
                .build();
    }
}
