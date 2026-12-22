package com.qflow.identity.application.port;

import com.qflow.identity.application.result.PublicRsaKey;
import java.util.List;

public interface JwksProvider {

    List<PublicRsaKey> publicKeys();
}
