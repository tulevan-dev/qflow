package com.qflow.identity.application;

import java.security.interfaces.RSAPublicKey;

public record PublicRsaKey(String kid, RSAPublicKey publicKey) {}
