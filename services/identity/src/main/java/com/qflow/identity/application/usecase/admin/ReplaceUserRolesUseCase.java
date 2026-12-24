package com.qflow.identity.application.usecase.admin;

import com.qflow.identity.domain.user.Role;
import com.qflow.identity.domain.user.User;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class ReplaceUserRolesUseCase {

    private final ManageUserTx manageUserTx;

    public ReplaceUserRolesUseCase(ManageUserTx manageUserTx) {
        this.manageUserTx = manageUserTx;
    }

    public User replace(UUID actorId, UUID userId, Set<Role> roles) {
        Objects.requireNonNull(actorId, "actorId must not be null");
        CommittedUserChange change = manageUserTx.replaceRoles(userId, roles);
        if (change.changed()) {
            log.info(
                    "User roles changed actorId={} userId={} from={} to={}",
                    actorId,
                    userId,
                    sortedRoleNames(change.before()),
                    sortedRoleNames(change.after()));
        }
        return change.after();
    }

    private static List<String> sortedRoleNames(User user) {
        return user.getRoles().stream().map(Role::name).sorted().toList();
    }
}
