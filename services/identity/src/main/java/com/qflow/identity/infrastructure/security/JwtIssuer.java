package com.qflow.identity.infrastructure.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.qflow.identity.application.port.AccessTokenIssuer;
import com.qflow.identity.application.result.IssuedAccessToken;
import com.qflow.identity.config.JwtProperties;
import com.qflow.identity.domain.user.Role;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;

@Component
public class JwtIssuer implements AccessTokenIssuer {

    private final JwtProperties properties;
    private final Clock clock;
    private final JwtEncoder encoder;
    private final JwsHeader header;

    public JwtIssuer(RsaKeyRing keyRing, JwtProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
        String keyId = keyRing.activeKeyId();
        RSAKey signingKey =
                new RSAKey.Builder(keyRing.activePublicKey())
                        .privateKey(keyRing.activePrivateKey())
                        .keyID(keyId)
                        .keyUse(KeyUse.SIGNATURE)
                        .algorithm(JWSAlgorithm.RS256)
                        .build();
        encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(signingKey)));
        header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(keyId).type("JWT").build();
    }

    @Override
    public IssuedAccessToken issue(UUID userId, Set<Role> roles) {
        Objects.requireNonNull(userId, "userId is required");
        if (roles == null || roles.isEmpty()) {
            throw new IllegalArgumentException("At least one role is required");
        }

        Instant issuedAt = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Duration ttl = properties.accessTokenTtl();
        Instant expiresAt = issuedAt.plus(ttl);
        UUID tokenId = UUID.randomUUID();
        List<String> roleNames = roles.stream().map(Role::name).sorted().toList();
        JwtClaimsSet claims =
                JwtClaimsSet.builder()
                        .issuer(properties.issuer())
                        .audience(List.of(properties.audience()))
                        .subject(userId.toString())
                        .id(tokenId.toString())
                        .issuedAt(issuedAt)
                        .expiresAt(expiresAt)
                        .claim("roles", roleNames)
                        .build();

        String token = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new IssuedAccessToken(
                token, header.getKeyId(), tokenId, issuedAt, expiresAt, ttl.getSeconds());
    }
}
