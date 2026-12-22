package com.qflow.identity.api;

import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

import com.qflow.identity.api.dto.JwksResponse;
import com.qflow.identity.application.port.JwksProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class JwksController {

    private final JwksProvider jwksProvider;

    public JwksController(JwksProvider jwksProvider) {
        this.jwksProvider = jwksProvider;
    }

    @GetMapping(path = "/.well-known/jwks.json", produces = APPLICATION_JSON_VALUE)
    public JwksResponse getJwks() {
        return JwksResponse.from(jwksProvider.publicKeys());
    }
}
