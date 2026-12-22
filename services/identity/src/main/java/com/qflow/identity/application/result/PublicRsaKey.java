package com.qflow.identity.application.result;

import java.security.interfaces.RSAPublicKey;

public record PublicRsaKey(String kid, RSAPublicKey publicKey) {}
