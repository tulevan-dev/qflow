package com.qflow.identity.application.usecase.organizer;

import com.qflow.identity.domain.exception.AccountUnavailableException;
import com.qflow.identity.domain.organizer.OrganizerProfile;
import com.qflow.identity.domain.organizer.OrganizerProfileRepository;
import com.qflow.identity.domain.user.UserRepository;
import com.qflow.identity.domain.user.UserStatus;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class SubmitOrganizerProfileTx {

    private final UserRepository users;
    private final OrganizerProfileRepository profiles;

    SubmitOrganizerProfileTx(UserRepository users, OrganizerProfileRepository profiles) {
        this.users = users;
        this.profiles = profiles;
    }

    @Transactional
    OrganizerProfile submit(UUID userId, String orgName) {
        Objects.requireNonNull(userId, "userId must not be null");
        users.findByIdForUpdate(userId)
                .filter(user -> user.getStatus() != UserStatus.DELETED)
                .orElseThrow(AccountUnavailableException::new);

        OrganizerProfile profile =
                profiles.findByUserId(userId)
                        .map(existing -> existing.resubmit(orgName))
                        .orElseGet(() -> OrganizerProfile.submit(userId, orgName));
        profiles.save(profile);
        return profile;
    }
}
