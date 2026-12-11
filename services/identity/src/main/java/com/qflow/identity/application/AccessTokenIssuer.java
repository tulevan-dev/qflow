package com.qflow.identity.application;

import com.qflow.identity.domain.Role;
import java.util.Set;
import java.util.UUID;

public interface AccessTokenIssuer {

    IssuedAccessToken issue(UUID userId, Set<Role> roles);
}
