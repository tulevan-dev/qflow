package com.qflow.identity.api.jwks;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.qflow.identity.application.port.AccessTokenIssuer;
import com.qflow.identity.domain.user.Role;
import com.qflow.identity.infrastructure.observability.RequestCorrelation;
import com.qflow.identity.support.TestRsaKeys;
import java.security.KeyPair;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class JwksIntegrationTests {

    private static final String PATH = "/.well-known/jwks.json";
    private static final String ISSUER = "https://identity.qflow.test";
    private static final String AUDIENCE = "qflow-test-api";
    private static final String ACTIVE_KID = "key-2";
    private static final String RETIRED_KID = "key-1";
    private static final KeyPair ACTIVE_KEY = TestRsaKeys.generate2048();
    private static final KeyPair RETIRED_KEY = TestRsaKeys.generate2048();

    @Container @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16");

    @LocalServerPort private int port;
    @Autowired private AccessTokenIssuer accessTokenIssuer;

    @DynamicPropertySource
    static void jwtProperties(DynamicPropertyRegistry registry) {
        registry.add("qflow.jwt.issuer", () -> ISSUER);
        registry.add("qflow.jwt.audience", () -> AUDIENCE);
        registry.add("qflow.jwt.signing.kid", () -> ACTIVE_KID);
        registry.add(
                "qflow.jwt.signing.private-key",
                () -> TestRsaKeys.toPrivatePem(ACTIVE_KEY.getPrivate()));
        registry.add("qflow.jwt.verification-keys[0].kid", () -> RETIRED_KID);
        registry.add(
                "qflow.jwt.verification-keys[0].public-key",
                () -> TestRsaKeys.toPublicPem(RETIRED_KEY.getPublic()));
    }

    @Test
    void jwksEndpointExposesOnlyPublicParametersAndExpectedKids() {
        String body =
                RestTestClient.bindToServer()
                        .build()
                        .get()
                        .uri(jwksUrl())
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectHeader()
                        .contentType(MediaType.APPLICATION_JSON)
                        .expectHeader()
                        .exists(RequestCorrelation.HEADER)
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody();

        List<Map<String, Object>> keys = JsonPath.read(body, "$.keys");
        assertThat(keys).extracting(key -> key.get("kid")).containsExactly(ACTIVE_KID, RETIRED_KID);
        assertThat(keys)
                .allSatisfy(key -> {
                    assertThat(key).containsOnlyKeys("kty", "use", "alg", "kid", "n", "e");
                    assertThat(key)
                            .containsEntry("kty", "RSA")
                            .containsEntry("use", "sig")
                            .containsEntry("alg", "RS256");
                });
    }

    @Test
    void issuedAccessTokenVerifiesAgainstLiveJwksEndpointAndSupportsRetiredKey()
            throws JOSEException {
        var decoder =
                NimbusJwtDecoder.withJwkSetUri(jwksUrl())
                        .jwsAlgorithm(SignatureAlgorithm.RS256)
                        .build();
        UUID userId = UUID.randomUUID();
        var issued = accessTokenIssuer.issue(userId, Set.of(Role.ATTENDEE));

        Jwt active = decoder.decode(issued.token());
        assertThat(active.getHeaders()).containsEntry("kid", ACTIVE_KID);
        assertClaims(active, userId, issued.tokenId());

        UUID retiredTokenId = UUID.randomUUID();
        var retired =
                new SignedJWT(
                        new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(RETIRED_KID).build(),
                        new JWTClaimsSet.Builder()
                                .subject(userId.toString())
                                .claim("roles", List.of(Role.ATTENDEE.name()))
                                .issuer(ISSUER)
                                .audience(AUDIENCE)
                                .jwtID(retiredTokenId.toString())
                                .issueTime(Date.from(issued.issuedAt()))
                                .expirationTime(Date.from(issued.expiresAt()))
                                .build());
        retired.sign(new RSASSASigner(RETIRED_KEY.getPrivate()));

        Jwt verifiedRetired = decoder.decode(retired.serialize());
        assertThat(verifiedRetired.getHeaders()).containsEntry("kid", RETIRED_KID);
        assertClaims(verifiedRetired, userId, retiredTokenId);
    }

    private String jwksUrl() {
        return "http://localhost:" + port + PATH;
    }

    private static void assertClaims(Jwt jwt, UUID userId, UUID tokenId) {
        assertThat(jwt.getSubject()).isEqualTo(userId.toString());
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly(Role.ATTENDEE.name());
        assertThat(jwt.getIssuer()).hasToString(ISSUER);
        assertThat(jwt.getAudience()).containsExactly(AUDIENCE);
        assertThat(jwt.getId()).isEqualTo(tokenId.toString());
    }
}
