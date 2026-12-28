package com.qflow.gateway.security;

import com.nimbusds.jose.jwk.RSAKey;
import java.util.Map;
import reactor.core.publisher.Mono;

@FunctionalInterface
public interface JwksSource {
    /** Emits the usable signing keys by kid, or fails. Never completes empty. */
    Mono<Map<String, RSAKey>> fetch();
}
