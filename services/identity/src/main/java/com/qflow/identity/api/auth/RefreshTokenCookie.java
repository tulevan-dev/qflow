package com.qflow.identity.api.auth;

import java.time.Duration;
import org.springframework.http.ResponseCookie;

/** Centralizes refresh cookie attributes for the auth endpoints. */
public final class RefreshTokenCookie {

    private RefreshTokenCookie() {}

    public static ResponseCookie issue(String token, Duration maxAge) {
        return cookie(token, maxAge);
    }

    public static ResponseCookie clear() {
        return cookie("", Duration.ZERO);
    }

    private static ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from("refresh_token", value)
                .path("/api/v1/auth")
                .maxAge(maxAge)
                .secure(true)
                .httpOnly(true)
                .sameSite("Strict")
                .build();
    }
}
