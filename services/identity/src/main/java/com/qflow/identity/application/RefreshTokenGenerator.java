package com.qflow.identity.application;

public interface RefreshTokenGenerator {

    GeneratedRefreshToken generate();

    String hash(String value);
}
