package com.qflow.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.qflow.identity.application.result.GeneratedRefreshToken;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class SecureRefreshTokenGeneratorTest {

    private final SecureRefreshTokenGenerator generator = new SecureRefreshTokenGenerator();

    @Test
    void generatesDistinct256BitUrlSafeTokens() {
        var tokens = Stream.generate(generator::generate).limit(10_000).toList();
        assertThat(tokens)
                .extracting(GeneratedRefreshToken::value)
                .doesNotHaveDuplicates()
                .allSatisfy(value -> {
                    assertThat(value).matches("[A-Za-z0-9_-]{43}");
                    assertThat(Base64.getUrlDecoder().decode(value)).hasSize(32);
                });
    }

    @Test
    void hashIsLowercaseHexSha256OfTokenString() throws NoSuchAlgorithmException {
        var token = generator.generate();
        byte[] digest =
                MessageDigest.getInstance("SHA-256")
                        .digest(token.value().getBytes(StandardCharsets.US_ASCII));
        assertThat(token.hash()).isEqualTo(HexFormat.of().formatHex(digest)).hasSize(64);
        assertThat(token.toString())
                .isEqualTo("GeneratedRefreshToken[REDACTED]")
                .doesNotContain(token.value(), token.hash());
    }

    @Test
    void hashMatchesHashOfGeneratedToken() {
        var token = generator.generate();
        assertThat(generator.hash(token.value())).isEqualTo(token.hash());
    }

    @Test
    void hashesArbitraryInputToLowercaseHex() {
        assertThat(generator.hash("not-a-token")).matches("[0-9a-f]{64}");
    }

    @Test
    void hashesDistinctNonAsciiInputsDifferently() throws NoSuchAlgorithmException {
        String first = generator.hash("token-á");
        String second = generator.hash("token-é");

        byte[] expectedDigest =
                MessageDigest.getInstance("SHA-256")
                        .digest("token-á".getBytes(StandardCharsets.UTF_8));
        assertThat(first).isEqualTo(HexFormat.of().formatHex(expectedDigest)).isNotEqualTo(second);
    }
}
