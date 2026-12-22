package com.qflow.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.qflow.identity.application.result.PublicRsaKey;
import com.qflow.identity.config.JwtProperties;
import com.qflow.identity.config.JwtProperties.SigningKey;
import com.qflow.identity.config.JwtProperties.VerificationKey;
import com.qflow.identity.support.TestRsaKeys;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RsaKeyRingTests {

    private static final KeyPair ACTIVE_KEY = TestRsaKeys.generate2048();
    private static final KeyPair PREVIOUS_KEY = TestRsaKeys.generate2048();
    private static final String SIGNING_PEM = TestRsaKeys.toPrivatePem(ACTIVE_KEY.getPrivate());

    @TempDir Path tempDir;

    @Test
    void loadsSigningKeyFromFilePathAndDerivesMatchingPublicKey() throws IOException {
        Path file = Files.writeString(tempDir.resolve("signing key.pem"), SIGNING_PEM);

        RsaKeyRing ring = keyRing(file.toString());

        assertThat(ring.activeKeyId()).isEqualTo("key-2");
        assertThat(ring.activePublicKey()).isEqualTo(ACTIVE_KEY.getPublic());
        assertThat(ring.activePrivateKey()).isEqualTo(ACTIVE_KEY.getPrivate());
    }

    @Test
    void loadsSigningKeyFromFileUriAndInlinePem() throws IOException {
        Path file = Files.writeString(tempDir.resolve("signing key.pem"), SIGNING_PEM);

        assertThat(keyRing(file.toUri().toString()).activePublicKey())
                .isEqualTo(ACTIVE_KEY.getPublic());
        assertThat(keyRing(SIGNING_PEM).activePublicKey()).isEqualTo(ACTIVE_KEY.getPublic());
    }

    @Test
    void loadsKeysFromFilesWithUtf8ByteOrderMark() throws IOException {
        Path signing = Files.writeString(tempDir.resolve("signing-bom.pem"), "﻿" + SIGNING_PEM);
        Path previous =
                Files.writeString(
                        tempDir.resolve("previous-bom.pem"),
                        "﻿" + TestRsaKeys.toPublicPem(PREVIOUS_KEY.getPublic()));

        RsaKeyRing ring =
                keyRing(signing.toString(), new VerificationKey("key-1", previous.toString()));

        assertThat(ring.activePublicKey()).isEqualTo(ACTIVE_KEY.getPublic());
        assertThat(ring.publicKeys())
                .extracting(PublicRsaKey::publicKey)
                .containsExactly(
                        (RSAPublicKey) ACTIVE_KEY.getPublic(),
                        (RSAPublicKey) PREVIOUS_KEY.getPublic());
    }

    @Test
    void publishesActiveKeyAndAdditionalVerificationKeysWithoutDuplicates() throws IOException {
        Path file =
                Files.writeString(
                        tempDir.resolve("previous.pem"),
                        TestRsaKeys.toPublicPem(PREVIOUS_KEY.getPublic()));
        RsaKeyRing ring =
                keyRing(
                        SIGNING_PEM,
                        new VerificationKey("key-1", file.toUri().toString()),
                        verificationKey("key-2", ACTIVE_KEY),
                        verificationKey("key-1", PREVIOUS_KEY));

        assertThat(ring.publicKeys())
                .extracting(PublicRsaKey::kid)
                .containsExactly("key-2", "key-1");
        assertThat(ring.publicKeys())
                .extracting(PublicRsaKey::publicKey)
                .containsExactly(
                        (RSAPublicKey) ACTIVE_KEY.getPublic(),
                        (RSAPublicKey) PREVIOUS_KEY.getPublic());
    }

    @Test
    void rejectsConflictingDuplicateKid() {
        assertThatThrownBy(() -> keyRing(SIGNING_PEM, verificationKey("key-2", PREVIOUS_KEY)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("key-2");
    }

    @Test
    void rejectsWeakSigningAndVerificationKeys() {
        KeyPair weak = TestRsaKeys.generate(1024);

        assertThatThrownBy(() -> keyRing(TestRsaKeys.toPrivatePem(weak.getPrivate())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContainingAll("key-2", "2048");
        assertThatThrownBy(() -> keyRing(SIGNING_PEM, verificationKey("key-1", weak)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContainingAll("key-1", "2048");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "BEGIN-CANARY-SECRET",
                "file:CANARY-SECRET[",
                "-----BEGIN PRIVATE KEY-----\nCANARY-SECRET\n-----END PRIVATE KEY-----",
                "-----BEGIN PUBLIC KEY-----\nCANARY-SECRET\n-----END PUBLIC KEY-----"
            })
    void rejectsInvalidSigningSourcesWithoutLeakingTheirContents(String source) {
        assertThatThrownBy(() -> keyRing(source))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("key-2")
                .hasNoCause()
                .hasMessageNotContaining("CANARY-SECRET");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "BEGIN-CANARY-SECRET",
                "file:CANARY-SECRET[",
                "-----BEGIN PUBLIC KEY-----\nCANARY-SECRET\n-----END PUBLIC KEY-----",
                "-----BEGIN PRIVATE KEY-----\nCANARY-SECRET\n-----END PRIVATE KEY-----"
            })
    void rejectsInvalidVerificationSourcesWithoutLeakingTheirContents(String source) {
        assertThatThrownBy(() -> keyRing(SIGNING_PEM, new VerificationKey("key-1", source)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("key-1")
                .hasNoCause()
                .hasMessageNotContaining("CANARY-SECRET");
    }

    @Test
    void rejectsPkcs1PrivateKeyWithConversionHint() {
        String source = "-----BEGIN RSA PRIVATE KEY-----\nY2FuYXJ5\n-----END RSA PRIVATE KEY-----";

        assertThatThrownBy(() -> keyRing(source))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContainingAll("key-2", "PKCS#8", "openssl pkcs8 -topk8 -nocrypt")
                .hasNoCause()
                .hasMessageNotContaining("Y2FuYXJ5");
    }

    private static RsaKeyRing keyRing(String signingSource, VerificationKey... verificationKeys) {
        return new RsaKeyRing(
                new JwtProperties(
                        "https://identity.qflow.local",
                        "qflow-api",
                        Duration.ofMinutes(10),
                        new SigningKey("key-2", signingSource),
                        List.of(verificationKeys)));
    }

    private static VerificationKey verificationKey(String kid, KeyPair pair) {
        return new VerificationKey(kid, TestRsaKeys.toPublicPem(pair.getPublic()));
    }
}
