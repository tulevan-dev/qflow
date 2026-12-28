package com.qflow.identity.application.usecase.organizer;

import com.qflow.identity.domain.exception.AccountUnavailableException;
import com.qflow.identity.domain.exception.OrganizerProfileNotFoundException;
import com.qflow.identity.domain.organizer.OrganizerProfile;
import com.qflow.identity.domain.organizer.OrganizerProfileRepository;
import com.qflow.identity.domain.user.UserRepository;
import com.qflow.identity.domain.user.UserStatus;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class GetMyOrganizerProfileUseCase {

    private final UserRepository users;
    private final OrganizerProfileRepository profiles;

    public GetMyOrganizerProfileUseCase(UserRepository users, OrganizerProfileRepository profiles) {
        this.users = users;
        this.profiles = profiles;
    }

    public OrganizerProfile get(UUID userId) {
        Objects.requireNonNull(userId, "userId must not be null");
        users.findById(userId)
                .filter(user -> user.getStatus() != UserStatus.DELETED)
                .orElseThrow(AccountUnavailableException::new);
        return profiles.findByUserId(userId).orElseThrow(OrganizerProfileNotFoundException::new);
    }
}
