package com.qflow.identity.infrastructure.security;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

final class PemKeyLoader {

    private static final int MIN_RSA_BITS = 2048;

    private PemKeyLoader() {}

    static RSAPrivateCrtKey loadPrivateKey(String kid, String source) {
        String pem = readSource(kid, source);
        if (pem.startsWith("-----BEGIN RSA PRIVATE KEY-----")) {
            throw new IllegalStateException(
                    "RSA key for kid="
                            + kid
                            + " is PKCS#1; convert it to PKCS#8 with: openssl pkcs8 -topk8 -nocrypt -in <in> -out <out>");
        }

        try {
            var spec = new PKCS8EncodedKeySpec(decodePem(pem, "PRIVATE KEY"));
            if (KeyFactory.getInstance("RSA").generatePrivate(spec)
                    instanceof RSAPrivateCrtKey key) {
                return requireMinimumSize(kid, key);
            }
        } catch (GeneralSecurityException | IllegalArgumentException ignored) {
            // Parser exceptions can include details from the configured source.
        }
        throw new IllegalStateException(
                "Expected a PKCS#8 RSA private key with CRT parameters for kid=" + kid);
    }

    static RSAPublicKey derivePublicKey(String kid, RSAPrivateCrtKey privateKey) {
        try {
            var spec =
                    new RSAPublicKeySpec(privateKey.getModulus(), privateKey.getPublicExponent());
            return (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(spec);
        } catch (GeneralSecurityException ignored) {
            throw new IllegalStateException("Failed to derive RSA public key for kid=" + kid);
        }
    }

    static RSAPublicKey loadPublicKey(String kid, String source) {
        String pem = readSource(kid, source);
        try {
            var spec = new X509EncodedKeySpec(decodePem(pem, "PUBLIC KEY"));
            if (KeyFactory.getInstance("RSA").generatePublic(spec) instanceof RSAPublicKey key) {
                return requireMinimumSize(kid, key);
            }
        } catch (GeneralSecurityException | IllegalArgumentException ignored) {
            // Parser exceptions can include details from the configured source.
        }
        throw new IllegalStateException("Expected an X.509 SPKI RSA public key for kid=" + kid);
    }

    private static String readSource(String kid, String source) {
        String location = source.strip();
        if (location.startsWith("-----BEGIN")) {
            return location;
        }

        try {
            Path path =
                    location.startsWith("file:")
                            ? Path.of(URI.create(location))
                            : Path.of(location);
            return stripByteOrderMark(Files.readString(path, StandardCharsets.UTF_8)).strip();
        } catch (IOException | IllegalArgumentException | SecurityException ignored) {
            // Path and URI exceptions can echo the input, including malformed inline PEM.
            throw new IllegalStateException("Failed to load RSA key for kid=" + kid);
        }
    }

    // Windows PowerShell 5.1 writes UTF-8 files with a BOM, which String.strip() keeps.
    private static String stripByteOrderMark(String content) {
        return content.startsWith("﻿") ? content.substring(1) : content;
    }

    private static byte[] decodePem(String pem, String label) {
        String header = "-----BEGIN " + label + "-----";
        String footer = "-----END " + label + "-----";
        if (!pem.startsWith(header) || !pem.endsWith(footer)) {
            throw new IllegalArgumentException("Invalid PEM boundaries");
        }

        String body = pem.substring(header.length(), pem.length() - footer.length());
        return Base64.getDecoder().decode(body.replaceAll("\\s+", ""));
    }

    private static <T extends RSAKey> T requireMinimumSize(String kid, T key) {
        if (key.getModulus().bitLength() < MIN_RSA_BITS) {
            throw new IllegalStateException(
                    "RSA key for kid=" + kid + " must be at least " + MIN_RSA_BITS + " bits");
        }
        return key;
    }
}
