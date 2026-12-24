package com.qflow.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import com.qflow.identity.config.JwtProperties;
import com.qflow.identity.config.JwtProperties.SigningKey;
import com.qflow.identity.config.JwtProperties.VerificationKey;
import com.qflow.identity.domain.user.Role;
import com.qflow.identity.support.TestRsaKeys;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidationException;

class JwtVerifierTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final Duration TTL = Duration.ofMinutes(10);
    private static final String ISSUER = "https://identity.qflow.local";
    private static final String AUDIENCE = "qflow-api";
    private static final String ACTIVE_KID = "key-2";
    private static final String RETIRED_KID = "key-1";
    private static final KeyPair ACTIVE_KEY = TestRsaKeys.generate2048();
    private static final KeyPair RETIRED_KEY = TestRsaKeys.generate2048();
    private static final KeyPair OTHER_KEY = TestRsaKeys.generate2048();
    private static final UUID USER_ID = UUID.fromString("3e7a4e6b-682f-4d7c-99b8-45109fb0c82b");

    private static final JwtProperties PROPERTIES =
            new JwtProperties(
                    ISSUER,
                    AUDIENCE,
                    TTL,
                    new SigningKey(ACTIVE_KID, TestRsaKeys.toPrivatePem(ACTIVE_KEY.getPrivate())),
                    List.of(
                            new VerificationKey(
                                    RETIRED_KID,
                                    TestRsaKeys.toPublicPem(RETIRED_KEY.getPublic()))));

    private static final RsaKeyRing KEY_RING = new RsaKeyRing(PROPERTIES);

    private final JwtIssuer issuer = new JwtIssuer(KEY_RING, PROPERTIES, FIXED_CLOCK);
    private final JwtVerifier verifier = new JwtVerifier(KEY_RING, PROPERTIES, FIXED_CLOCK);

    @Test
    void acceptsTokenIssuedByIdentity() {
        var issued = issuer.issue(USER_ID, Set.of(Role.ADMIN, Role.ATTENDEE));

        Jwt jwt = verifier.decode(issued.token());

        assertThat(jwt.getSubject()).isEqualTo(USER_ID.toString());
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("ADMIN", "ATTENDEE");
    }

    @Test
    void acceptsTokenSignedByPublishedRetiredKey() throws JOSEException {
        String token =
                signRsa(
                        RETIRED_KEY,
                        RETIRED_KID,
                        validClaimsBuilder().claim("roles", List.of("ATTENDEE")).build());

        Jwt jwt = verifier.decode(token);

        assertThat(jwt.getSubject()).isEqualTo(USER_ID.toString());
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("ATTENDEE");
    }

    @Test
    void allowsThirtySecondsOfClockSkew() {
        var issued = issuer.issue(USER_ID, Set.of(Role.ATTENDEE));
        Instant exp = issued.expiresAt();

        JwtVerifier at29s =
                new JwtVerifier(
                        KEY_RING, PROPERTIES, Clock.fixed(exp.plusSeconds(29), ZoneOffset.UTC));
        Jwt jwt = at29s.decode(issued.token());
        assertThat(jwt.getSubject()).isEqualTo(USER_ID.toString());

        JwtVerifier at30s =
                new JwtVerifier(
                        KEY_RING, PROPERTIES, Clock.fixed(exp.plusSeconds(30), ZoneOffset.UTC));
        assertThatThrownBy(() -> at30s.decode(issued.token()))
                .isInstanceOf(JwtValidationException.class)
                .satisfies(ex -> {
                    var validation = (JwtValidationException) ex;
                    assertThat(validation.getErrors())
                            .extracting(OAuth2Error::getErrorCode)
                            .containsExactly("token_expired");
                });
    }

    @Test
    void expiredTokenWithWrongAudienceIsNotReportedAsExpiredOnly() throws JOSEException {
        String token =
                signRsa(
                        ACTIVE_KEY,
                        ACTIVE_KID,
                        validClaimsBuilder()
                                .audience("wrong-audience")
                                .issueTime(Date.from(NOW.minusSeconds(660)))
                                .expirationTime(Date.from(NOW.minusSeconds(60)))
                                .build());

        assertThatThrownBy(() -> verifier.decode(token))
                .isInstanceOf(JwtValidationException.class)
                .satisfies(ex -> {
                    var validation = (JwtValidationException) ex;
                    assertThat(validation.getErrors())
                            .extracting(OAuth2Error::getErrorCode)
                            .contains("token_expired")
                            .anyMatch(code -> !"token_expired".equals(code));
                });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidTokens")
    void rejectsInvalidTokens(String description, String token) {
        assertThatThrownBy(() -> verifier.decode(token))
                .isInstanceOf(BadJwtException.class)
                .satisfies(ex -> {
                    if (ex instanceof JwtValidationException validation) {
                        assertThat(validation.getErrors())
                                .extracting(OAuth2Error::getErrorCode)
                                .anyMatch(code -> !"token_expired".equals(code));
                    }
                });
    }

    private static Stream<Arguments> invalidTokens() throws JOSEException {
        var validIssued =
                new JwtIssuer(KEY_RING, PROPERTIES, FIXED_CLOCK)
                        .issue(USER_ID, Set.of(Role.ATTENDEE));
        String[] parts = validIssued.token().split("\\.");
        String decodedPayload =
                new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        String tamperedPayload =
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(
                                decodedPayload
                                        .replace("ATTENDEE", "ADMIN")
                                        .getBytes(StandardCharsets.UTF_8));
        String tamperedRolesToken = parts[0] + "." + tamperedPayload + "." + parts[2];

        SignedJWT hs256Token =
                new SignedJWT(
                        new JWSHeader.Builder(JWSAlgorithm.HS256).keyID(ACTIVE_KID).build(),
                        validClaimsBuilder().build());
        hs256Token.sign(new MACSigner(ACTIVE_KEY.getPublic().getEncoded()));

        return Stream.of(
                Arguments.of(
                        "different key with same kid",
                        signRsa(OTHER_KEY, ACTIVE_KID, validClaimsBuilder().build())),
                Arguments.of(
                        "unknown kid",
                        signRsa(ACTIVE_KEY, "unknown-kid", validClaimsBuilder().build())),
                Arguments.of("alg=none", new PlainJWT(validClaimsBuilder().build()).serialize()),
                Arguments.of("HS256 signed with RSA public key bytes", hs256Token.serialize()),
                Arguments.of("tampered roles with original signature", tamperedRolesToken),
                Arguments.of(
                        "wrong issuer",
                        signRsa(
                                ACTIVE_KEY,
                                ACTIVE_KID,
                                validClaimsBuilder().issuer("https://evil.example.com").build())),
                Arguments.of(
                        "wrong audience",
                        signRsa(
                                ACTIVE_KEY,
                                ACTIVE_KID,
                                validClaimsBuilder().audience("other-service").build())),
                Arguments.of(
                        "missing exp",
                        signRsa(
                                ACTIVE_KEY,
                                ACTIVE_KID,
                                validClaimsBuilder().expirationTime(null).build())),
                Arguments.of(
                        "missing sub",
                        signRsa(
                                ACTIVE_KEY,
                                ACTIVE_KID,
                                validClaimsBuilder().subject(null).build())),
                Arguments.of(
                        "non-UUID sub",
                        signRsa(
                                ACTIVE_KEY,
                                ACTIVE_KID,
                                validClaimsBuilder().subject("not-a-uuid").build())),
                Arguments.of("garbage string", "not-a-jwt"));
    }

    private static JWTClaimsSet.Builder validClaimsBuilder() {
        return new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .audience(AUDIENCE)
                .subject(USER_ID.toString())
                .jwtID(UUID.randomUUID().toString())
                .issueTime(Date.from(NOW))
                .expirationTime(Date.from(NOW.plus(TTL)))
                .claim("roles", List.of("ATTENDEE"));
    }

    private static String signRsa(KeyPair keyPair, String kid, JWTClaimsSet claims)
            throws JOSEException {
        SignedJWT jwt =
                new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(kid).build(), claims);
        jwt.sign(new RSASSASigner(keyPair.getPrivate()));
        return jwt.serialize();
    }
}
