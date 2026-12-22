package com.qflow.identity.api.jwks;

import com.nimbusds.jose.util.Base64URL;
import com.qflow.identity.application.result.PublicRsaKey;

public record RsaPublicJwk(String kty, String use, String alg, String kid, String n, String e) {

    public static RsaPublicJwk from(PublicRsaKey key) {
        return new RsaPublicJwk(
                "RSA",
                "sig",
                "RS256",
                key.kid(),
                Base64URL.encode(key.publicKey().getModulus()).toString(),
                Base64URL.encode(key.publicKey().getPublicExponent()).toString());
    }
}
