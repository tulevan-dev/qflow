package com.qflow.identity.api.auth;

import com.qflow.identity.application.result.IssuedAccessToken;

public record SessionResponse(String accessToken, String tokenType, long expiresIn) {

    public static SessionResponse from(IssuedAccessToken token) {
        return new SessionResponse(token.token(), "Bearer", token.expiresInSeconds());
    }

    @Override
    public String toString() {
        return "SessionResponse[accessToken=***, tokenType="
                + tokenType
                + ", expiresIn="
                + expiresIn
                + "]";
    }
}
