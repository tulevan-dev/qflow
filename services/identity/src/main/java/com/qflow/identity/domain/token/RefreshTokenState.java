package com.qflow.identity.domain.token;

public enum RefreshTokenState {
    ACTIVE,
    EXPIRED,
    REVOKED,
    ROTATED
}
