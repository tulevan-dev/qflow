package com.qflow.identity.application.port;

import com.qflow.identity.application.result.GeneratedRefreshToken;

public interface RefreshTokenGenerator {

    GeneratedRefreshToken generate();

    String hash(String value);
}
