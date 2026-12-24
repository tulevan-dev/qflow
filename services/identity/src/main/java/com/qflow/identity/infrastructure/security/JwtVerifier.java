package com.qflow.identity.infrastructure.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.qflow.identity.config.JwtProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtAudienceValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;

/** Verifies RS256 access tokens locally against the active and published verification keys. */
@Component
public class JwtVerifier implements JwtDecoder {

    private static final Duration CLOCK_SKEW = Duration.ofSeconds(30);
    private static final String TOKEN_EXPIRED_ERROR = "token_expired";

    private final NimbusJwtDecoder delegate;

    public JwtVerifier(RsaKeyRing keyRing, JwtProperties properties, Clock clock) {
        List<JWK> jwks =
                keyRing.publicKeys().stream()
                        .map(key ->
                                (JWK)
                                        new RSAKey.Builder(key.publicKey())
                                                .keyID(key.kid())
                                                .keyUse(KeyUse.SIGNATURE)
                                                .algorithm(JWSAlgorithm.RS256)
                                                .build())
                        .toList();

        NimbusJwtDecoder decoder =
                NimbusJwtDecoder.withJwkSource(new ImmutableJWKSet<>(new JWKSet(jwks)))
                        .jwsAlgorithm(SignatureAlgorithm.RS256)
                        .build();
        decoder.setJwtValidator(
                new DelegatingOAuth2TokenValidator<>(
                        List.of(
                                new JwtIssuerValidator(properties.issuer()),
                                new JwtAudienceValidator(properties.audience()),
                                subjectUuidValidator(),
                                expirationValidator(clock))));
        this.delegate = decoder;
    }

    @Override
    public Jwt decode(String token) throws JwtException {
        return delegate.decode(token);
    }

    private static OAuth2TokenValidator<Jwt> subjectUuidValidator() {
        return jwt -> {
            String subject = jwt.getSubject();
            if (isCanonicalUuid(subject)) {
                return OAuth2TokenValidatorResult.success();
            }
            return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error(
                            OAuth2ErrorCodes.INVALID_TOKEN,
                            "The sub claim must be a canonical UUID",
                            null));
        };
    }

    private static OAuth2TokenValidator<Jwt> expirationValidator(Clock clock) {
        return jwt -> {
            Instant expiresAt = jwt.getExpiresAt();
            if (expiresAt == null) {
                return OAuth2TokenValidatorResult.failure(
                        new OAuth2Error(
                                OAuth2ErrorCodes.INVALID_TOKEN, "The exp claim is required", null));
            }
            Instant now = clock.instant();
            if (!now.minus(CLOCK_SKEW).isBefore(expiresAt)) {
                return OAuth2TokenValidatorResult.failure(
                        new OAuth2Error(TOKEN_EXPIRED_ERROR, "The access token has expired", null));
            }
            Instant notBefore = jwt.getNotBefore();
            if (notBefore != null && now.plus(CLOCK_SKEW).isBefore(notBefore)) {
                return OAuth2TokenValidatorResult.failure(
                        new OAuth2Error(
                                OAuth2ErrorCodes.INVALID_TOKEN,
                                "The access token is not yet valid",
                                null));
            }
            return OAuth2TokenValidatorResult.success();
        };
    }

    private static boolean isCanonicalUuid(String value) {
        if (value == null || value.length() != 36) {
            return false;
        }
        try {
            return UUID.fromString(value).toString().equalsIgnoreCase(value);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }
}
