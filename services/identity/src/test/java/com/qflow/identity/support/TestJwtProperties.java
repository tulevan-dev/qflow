package com.qflow.identity.support;

import org.springframework.test.context.DynamicPropertyRegistry;

public final class TestJwtProperties {

    private static final String SIGNING_PRIVATE_KEY =
            TestRsaKeys.toPrivatePem(TestRsaKeys.generate2048().getPrivate());

    private TestJwtProperties() {}

    public static void register(DynamicPropertyRegistry registry) {
        registry.add("qflow.jwt.signing.kid", () -> "test-key");
        registry.add("qflow.jwt.signing.private-key", () -> SIGNING_PRIVATE_KEY);
    }
}
