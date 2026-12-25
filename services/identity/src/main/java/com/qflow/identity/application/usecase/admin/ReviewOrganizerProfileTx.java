package com.qflow.identity.application.usecase.admin;

import com.qflow.identity.domain.exception.OrganizerProfileNotFoundException;
import com.qflow.identity.domain.exception.UserNotFoundException;
import com.qflow.identity.domain.organizer.OrganizerProfile;
import com.qflow.identity.domain.organizer.OrganizerProfileRepository;
import com.qflow.identity.domain.user.User;
import com.qflow.identity.domain.user.UserRepository;
import com.qflow.identity.domain.user.UserStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ReviewOrganizerProfileTx {

    private final UserRepository users;
    private final OrganizerProfileRepository profiles;
    private final Clock clock;

    ReviewOrganizerProfileTx(
            UserRepository users, OrganizerProfileRepository profiles, Clock clock) {
        this.users = users;
        this.profiles = profiles;
        this.clock = clock;
    }

    @Transactional
    OrganizerProfile approve(UUID actorId, UUID userId) {
        Objects.requireNonNull(actorId, "actorId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");

        users.lockAdminInvariant();
        User user = lockAvailableUser(userId);
        OrganizerProfile profile =
                profiles.findByUserId(userId).orElseThrow(OrganizerProfileNotFoundException::new);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        OrganizerProfile verified = profile.approve(actorId, now);
        User updatedUser = user.grantOrganizer(now);
        profiles.save(verified);
        users.updateAccess(updatedUser);
        return verified;
    }

    @Transactional
    OrganizerProfile reject(UUID userId, String reason) {
        Objects.requireNonNull(userId, "userId must not be null");

        lockAvailableUser(userId);
        OrganizerProfile profile =
                profiles.findByUserId(userId).orElseThrow(OrganizerProfileNotFoundException::new);
        OrganizerProfile rejected = profile.reject(reason);
        profiles.save(rejected);
        return rejected;
    }

    private User lockAvailableUser(UUID userId) {
        return users.findByIdForUpdate(userId)
                .filter(user -> user.getStatus() != UserStatus.DELETED)
                .orElseThrow(UserNotFoundException::new);
    }
}
