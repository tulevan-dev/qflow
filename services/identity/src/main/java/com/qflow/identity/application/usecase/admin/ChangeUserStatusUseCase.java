package com.qflow.identity.application.usecase.admin;

import com.qflow.identity.domain.user.User;
import com.qflow.identity.domain.user.UserStatus;
import java.util.Objects;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class ChangeUserStatusUseCase {

    private final ManageUserTx manageUserTx;

    public ChangeUserStatusUseCase(ManageUserTx manageUserTx) {
        this.manageUserTx = manageUserTx;
    }

    public User change(UUID actorId, UUID userId, UserStatus status) {
        Objects.requireNonNull(actorId, "actorId must not be null");
        CommittedUserChange change = manageUserTx.changeStatus(userId, status);
        if (change.changed()) {
            log.info(
                    "User status changed actorId={} userId={} from={} to={} revokedSessions={}",
                    actorId,
                    userId,
                    change.before().getStatus(),
                    change.after().getStatus(),
                    change.revokedSessions());
        }
        return change.after();
    }
}
