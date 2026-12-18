package com.qflow.identity.domain;

public enum RefreshTokenState {
    ACTIVE,
    EXPIRED,
    REVOKED,
    ROTATED
}
