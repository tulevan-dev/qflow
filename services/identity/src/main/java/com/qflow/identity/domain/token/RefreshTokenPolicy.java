package com.qflow.identity.domain.token;

import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** Enforces the wire format of opaque refresh token values. */
public final class RefreshTokenPolicy {

    private static final Pattern TOKEN_PATTERN = Pattern.compile("[A-Za-z0-9_-]{43}");

    private RefreshTokenPolicy() {}

    public static boolean isWellFormed(@Nullable String value) {
        return value != null && TOKEN_PATTERN.matcher(value).matches();
    }
}
