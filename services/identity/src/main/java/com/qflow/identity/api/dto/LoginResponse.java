package com.qflow.identity.api.dto;

import com.qflow.identity.application.result.IssuedAccessToken;

public record LoginResponse(String accessToken, String tokenType, long expiresIn) {

    public static LoginResponse from(IssuedAccessToken token) {
        return new LoginResponse(token.token(), "Bearer", token.expiresInSeconds());
    }

    @Override
    public String toString() {
        return "LoginResponse[accessToken=***, tokenType="
                + tokenType
                + ", expiresIn="
                + expiresIn
                + "]";
    }
}
