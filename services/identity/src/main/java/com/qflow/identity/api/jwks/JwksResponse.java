package com.qflow.identity.api.jwks;

import com.qflow.identity.application.result.PublicRsaKey;
import java.util.List;

public record JwksResponse(List<RsaPublicJwk> keys) {

    public static JwksResponse from(List<PublicRsaKey> keys) {
        return new JwksResponse(keys.stream().map(RsaPublicJwk::from).toList());
    }
}
