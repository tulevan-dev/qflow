package com.qflow.identity.application.port;

import com.qflow.identity.application.result.IssuedAccessToken;
import com.qflow.identity.domain.user.Role;
import java.util.Set;
import java.util.UUID;

public interface AccessTokenIssuer {

    IssuedAccessToken issue(UUID userId, Set<Role> roles);
}
