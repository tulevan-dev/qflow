package com.qflow.identity.application;

import java.util.List;

public interface JwksProvider {

    List<PublicRsaKey> publicKeys();
}
