package com.qflow.identity.api.jwks;

import static org.hamcrest.Matchers.is;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.jwk.RSAKey;
import com.qflow.identity.api.error.IdentityErrorController;
import com.qflow.identity.api.error.IdentityExceptionHandler;
import com.qflow.identity.application.port.JwksProvider;
import com.qflow.identity.application.result.PublicRsaKey;
import com.qflow.identity.infrastructure.observability.IdentityCorrelationFilter;
import com.qflow.identity.infrastructure.observability.RequestCorrelation;
import com.qflow.identity.support.SecuredWebSlice;
import com.qflow.identity.support.TestRsaKeys;
import java.security.interfaces.RSAPublicKey;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(JwksController.class)
@SecuredWebSlice
@Import({
    IdentityExceptionHandler.class,
    IdentityErrorController.class,
    IdentityCorrelationFilter.class
})
class JwksControllerTests {

    @Autowired private MockMvc mockMvc;
    @MockitoBean private JwksProvider jwksProvider;

    @Test
    void returnsPublicKeysMatchingOpenApiRsaPublicJwkShape() throws Exception {
        var active =
                new PublicRsaKey("key-2", (RSAPublicKey) TestRsaKeys.generate2048().getPublic());
        var retired =
                new PublicRsaKey("key-1", (RSAPublicKey) TestRsaKeys.generate2048().getPublic());
        when(jwksProvider.publicKeys()).thenReturn(List.of(active, retired));

        mockMvc.perform(get("/.well-known/jwks.json").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(header().exists(RequestCorrelation.HEADER))
                .andExpect(
                        jsonPath(
                                "$",
                                is(
                                        Map.of(
                                                "keys",
                                                List.of(
                                                        expectedKey(active),
                                                        expectedKey(retired))))));
    }

    private static Map<String, String> expectedKey(PublicRsaKey key) {
        RSAKey rsa = new RSAKey.Builder(key.publicKey()).build();
        return Map.of(
                "kty",
                "RSA",
                "use",
                "sig",
                "alg",
                "RS256",
                "kid",
                key.kid(),
                "n",
                rsa.getModulus().toString(),
                "e",
                rsa.getPublicExponent().toString());
    }
}
