package com.qflow.identity.support;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.Base64;

public final class TestRsaKeys {

    private TestRsaKeys() {}

    public static KeyPair generate2048() {
        return generate(2048);
    }

    public static KeyPair generate(int bits) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(bits);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("RSA key generation is unavailable", e);
        }
    }

    public static String toPrivatePem(PrivateKey key) {
        return toPem("PRIVATE KEY", key.getEncoded());
    }

    public static String toPublicPem(PublicKey key) {
        return toPem("PUBLIC KEY", key.getEncoded());
    }

    private static String toPem(String label, byte[] encodedKey) {
        String body =
                Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                        .encodeToString(encodedKey);
        return "-----BEGIN " + label + "-----\n" + body + "\n-----END " + label + "-----\n";
    }
}
