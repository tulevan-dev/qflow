package com.qflow.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import com.qflow.identity.application.port.AccessTokenIssuer;
import com.qflow.identity.application.result.IssuedAccessToken;
import com.qflow.identity.config.JwtProperties;
import com.qflow.identity.config.JwtProperties.SigningKey;
import com.qflow.identity.config.JwtProperties.VerificationKey;
import com.qflow.identity.domain.user.Role;
import com.qflow.identity.support.TestRsaKeys;
import java.security.KeyPair;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

@ExtendWith(OutputCaptureExtension.class)
class JwtIssuerTests {

    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-12-10T10:00:00.789Z"), ZoneOffset.UTC);
    private static final Instant ISSUED_AT = Instant.parse("2026-12-10T10:00:00Z");
    private static final Instant EXPIRES_AT = Instant.parse("2026-12-10T10:10:00Z");
    private static final Duration TTL = Duration.ofMinutes(10);
    private static final String ISSUER = "https://identity.qflow.local";
    private static final String AUDIENCE = "qflow-api";
    private static final KeyPair ACTIVE_KEY = TestRsaKeys.generate2048();
    private static final KeyPair RETIRED_KEY = TestRsaKeys.generate2048();
    private static final Set<Role> ROLES = Set.of(Role.ORGANIZER, Role.ATTENDEE);

    private final UUID userId = UUID.randomUUID();
    private final JwtProperties properties =
            new JwtProperties(
                    ISSUER,
                    AUDIENCE,
                    TTL,
                    new SigningKey("key-a", TestRsaKeys.toPrivatePem(ACTIVE_KEY.getPrivate())),
                    List.of(
                            new VerificationKey(
                                    "key-b", TestRsaKeys.toPublicPem(RETIRED_KEY.getPublic()))));
    private final AccessTokenIssuer issuer =
            new JwtIssuer(new RsaKeyRing(properties), properties, CLOCK);

    @Test
    void issuesRs256TokenWithRequiredClaimsAndExactTtl(CapturedOutput output) {
        IssuedAccessToken issued = issuer.issue(userId, ROLES);
        Jwt jwt = decoderFor((RSAPublicKey) ACTIVE_KEY.getPublic()).decode(issued.token());

        assertThat(issued.keyId()).isEqualTo("key-a");
        assertThat(issued.expiresInSeconds()).isEqualTo(600);
        assertThat(issued.issuedAt()).isEqualTo(ISSUED_AT);
        assertThat(issued.expiresAt()).isEqualTo(EXPIRES_AT);
        assertThat(jwt.getHeaders())
                .containsEntry("alg", "RS256")
                .containsEntry("kid", issued.keyId())
                .containsEntry("typ", "JWT");
        assertThat(jwt.getSubject()).isEqualTo(userId.toString());
        assertThat(jwt.getClaimAsString("iss")).isEqualTo(ISSUER);
        assertThat(jwt.getAudience()).containsExactly(AUDIENCE);
        assertThat(jwt.getId()).isEqualTo(issued.tokenId().toString());
        assertThat(jwt.getIssuedAt()).isEqualTo(ISSUED_AT);
        assertThat(jwt.getExpiresAt()).isEqualTo(EXPIRES_AT);
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("ATTENDEE", "ORGANIZER");
        assertThat(output.getAll()).doesNotContain(issued.token());
        assertThat(issued.toString()).doesNotContain(issued.token());
    }

    @Test
    void generatesUniqueJtiPerToken() {
        IssuedAccessToken first = issuer.issue(userId, ROLES);
        IssuedAccessToken second = issuer.issue(userId, ROLES);

        assertThat(second.tokenId()).isNotEqualTo(first.tokenId());
        assertThat(second.token()).isNotEqualTo(first.token());
    }

    @Test
    void tokenSignedWithKeyACannotBeVerifiedWithKeyB() {
        IssuedAccessToken issued = issuer.issue(userId, ROLES);
        assertThat(decoderFor((RSAPublicKey) ACTIVE_KEY.getPublic()).decode(issued.token()).getId())
                .isEqualTo(issued.tokenId().toString());

        assertThatThrownBy(() ->
                        decoderFor((RSAPublicKey) RETIRED_KEY.getPublic()).decode(issued.token()))
                .isInstanceOf(BadJwtException.class)
                .hasMessageContaining("signature")
                .hasMessageNotContaining("expired");
    }

    @Test
    void rejectsUnsignedAndHs256TokensWithRs256Decoder() throws JOSEException {
        JWTClaimsSet claims =
                new JWTClaimsSet.Builder()
                        .subject(userId.toString())
                        .issueTime(Date.from(ISSUED_AT))
                        .expirationTime(Date.from(EXPIRES_AT))
                        .build();
        // Algorithm confusion: the attacker knows the RSA public key and uses its bytes as the
        // HMAC secret, hoping a misconfigured verifier accepts HS256 with that key.
        SignedJWT symmetricJwt =
                new SignedJWT(
                        new JWSHeader.Builder(JWSAlgorithm.HS256).keyID("key-a").build(), claims);
        symmetricJwt.sign(new MACSigner(ACTIVE_KEY.getPublic().getEncoded()));
        NimbusJwtDecoder decoder = decoderFor((RSAPublicKey) ACTIVE_KEY.getPublic());

        assertThatThrownBy(() -> decoder.decode(new PlainJWT(claims).serialize()))
                .isInstanceOf(JwtException.class)
                .hasMessageContaining("alg")
                .hasMessageNotContaining("expired");
        assertThatThrownBy(() -> decoder.decode(symmetricJwt.serialize()))
                .isInstanceOf(JwtException.class)
                .hasMessageContaining("algorithm")
                .hasMessageNotContaining("expired");
    }

    @Test
    void rejectsNullUserIdOrMissingRoles() {
        assertThatThrownBy(() -> issuer.issue(null, ROLES))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> issuer.issue(userId, Set.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> issuer.issue(userId, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static NimbusJwtDecoder decoderFor(RSAPublicKey key) {
        NimbusJwtDecoder decoder =
                NimbusJwtDecoder.withPublicKey(key)
                        .signatureAlgorithm(SignatureAlgorithm.RS256)
                        .build();
        JwtTimestampValidator timestamps = new JwtTimestampValidator(Duration.ZERO);
        timestamps.setClock(CLOCK);
        decoder.setJwtValidator(timestamps);
        return decoder;
    }
}
