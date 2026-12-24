package com.qflow.identity.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

class SecurityConfigTest {

    private final JwtAuthenticationConverter converter =
            SecurityConfig.jwtAuthenticationConverter();

    @Test
    void mapsRolesClaimToPrefixedAuthorities() {
        Jwt jwt =
                Jwt.withTokenValue("token")
                        .header("alg", "RS256")
                        .subject(UUID.randomUUID().toString())
                        .issuedAt(Instant.parse("2026-12-23T10:00:00Z"))
                        .expiresAt(Instant.parse("2026-12-23T10:10:00Z"))
                        .claim("roles", List.of("ADMIN", "ATTENDEE"))
                        .build();

        AbstractAuthenticationToken authentication = converter.convert(jwt);

        assertThat(authentication).isNotNull();
        assertThat(authentication.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .filteredOn(authority -> authority.startsWith("ROLE_"))
                .containsExactlyInAnyOrder("ROLE_ADMIN", "ROLE_ATTENDEE");
    }

    @Test
    void missingRolesClaimGrantsNoRole() {
        Jwt jwt =
                Jwt.withTokenValue("token")
                        .header("alg", "RS256")
                        .subject(UUID.randomUUID().toString())
                        .issuedAt(Instant.parse("2026-12-23T10:00:00Z"))
                        .expiresAt(Instant.parse("2026-12-23T10:10:00Z"))
                        .build();

        AbstractAuthenticationToken authentication = converter.convert(jwt);

        assertThat(authentication).isNotNull();
        assertThat(authentication.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .filteredOn(authority -> authority.startsWith("ROLE_"))
                .isEmpty();
    }
}
