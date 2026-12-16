package com.qflow.identity.application;

public record GeneratedRefreshToken(String value, String hash) {

    @Override
    public String toString() {
        return "GeneratedRefreshToken[REDACTED]";
    }
}
