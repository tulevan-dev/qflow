package com.qflow.identity.infrastructure.security;

import com.qflow.identity.application.port.JwksProvider;
import com.qflow.identity.application.result.PublicRsaKey;
import com.qflow.identity.config.JwtProperties;
import com.qflow.identity.config.JwtProperties.VerificationKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.LinkedHashMap;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public final class RsaKeyRing implements JwksProvider {

    private final PublicRsaKey activeKey;
    private final RSAPrivateKey activePrivateKey;
    private final List<PublicRsaKey> publicKeys;

    public RsaKeyRing(JwtProperties properties) {
        String activeKid = properties.signing().kid();
        RSAPrivateCrtKey signingKey =
                PemKeyLoader.loadPrivateKey(activeKid, properties.signing().privateKey());
        activePrivateKey = signingKey;
        activeKey =
                new PublicRsaKey(activeKid, PemKeyLoader.derivePublicKey(activeKid, signingKey));

        var byKid = new LinkedHashMap<String, PublicRsaKey>();
        byKid.put(activeKid, activeKey);
        for (VerificationKey verificationKey : properties.verificationKeys()) {
            String kid = verificationKey.kid();
            RSAPublicKey key = PemKeyLoader.loadPublicKey(kid, verificationKey.publicKey());
            PublicRsaKey existing = byKid.putIfAbsent(kid, new PublicRsaKey(kid, key));
            if (existing != null && !sameKey(existing.publicKey(), key)) {
                throw new IllegalStateException("Conflicting RSA keys for kid=" + kid);
            }
        }
        publicKeys = List.copyOf(byKid.values());
    }

    @Override
    public List<PublicRsaKey> publicKeys() {
        return publicKeys;
    }

    String activeKeyId() {
        return activeKey.kid();
    }

    RSAPrivateKey activePrivateKey() {
        return activePrivateKey;
    }

    RSAPublicKey activePublicKey() {
        return activeKey.publicKey();
    }

    private static boolean sameKey(RSAPublicKey first, RSAPublicKey second) {
        return first.getModulus().equals(second.getModulus())
                && first.getPublicExponent().equals(second.getPublicExponent());
    }
}
