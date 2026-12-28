package com.qflow.identity.application.usecase.organizer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.qflow.identity.domain.exception.AccountUnavailableException;
import com.qflow.identity.domain.exception.OrganizerProfileStateException;
import com.qflow.identity.domain.organizer.OrganizerProfile;
import com.qflow.identity.domain.organizer.OrganizerProfileRepository;
import com.qflow.identity.domain.organizer.OrganizerStatus;
import com.qflow.identity.domain.user.Email;
import com.qflow.identity.domain.user.Role;
import com.qflow.identity.domain.user.User;
import com.qflow.identity.domain.user.UserRepository;
import com.qflow.identity.domain.user.UserStatus;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class SubmitOrganizerProfileTxTest {

    private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");
    private static final UUID USER_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID ADMIN_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");

    private final UserRepository users = mock(UserRepository.class);
    private final OrganizerProfileRepository profiles = mock(OrganizerProfileRepository.class);
    private final SubmitOrganizerProfileTx tx = new SubmitOrganizerProfileTx(users, profiles);

    @Test
    void locksUserBeforeReadingProfile() {
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user(UserStatus.ACTIVE)));
        when(profiles.findByUserId(USER_ID)).thenReturn(Optional.empty());

        OrganizerProfile saved = tx.submit(USER_ID, "QFlow Events");

        var order = inOrder(users, profiles);
        order.verify(users).findByIdForUpdate(USER_ID);
        order.verify(profiles).findByUserId(USER_ID);
        order.verify(profiles).save(saved);
    }

    @Test
    void createsPendingProfileWhenMissing() {
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user(UserStatus.ACTIVE)));
        when(profiles.findByUserId(USER_ID)).thenReturn(Optional.empty());

        OrganizerProfile result = tx.submit(USER_ID, "  QFlow Events  ");

        ArgumentCaptor<OrganizerProfile> captor = ArgumentCaptor.forClass(OrganizerProfile.class);
        verify(profiles).save(captor.capture());
        OrganizerProfile saved = captor.getValue();
        assertThat(result).isSameAs(saved);
        assertThat(saved.getUserId()).isEqualTo(USER_ID);
        assertThat(saved.getOrgName()).isEqualTo("QFlow Events");
        assertThat(saved.getStatus()).isEqualTo(OrganizerStatus.PENDING);
        assertThat(saved.getVerifiedBy()).isNull();
        assertThat(saved.getVerifiedAt()).isNull();
        assertThat(saved.getRejectionReason()).isNull();
    }

    @Test
    void resubmitsRejectedProfile() {
        OrganizerProfile rejected =
                OrganizerProfile.submit(USER_ID, "Old Name").reject("Missing documents");
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user(UserStatus.ACTIVE)));
        when(profiles.findByUserId(USER_ID)).thenReturn(Optional.of(rejected));

        OrganizerProfile result = tx.submit(USER_ID, "New Name");

        ArgumentCaptor<OrganizerProfile> captor = ArgumentCaptor.forClass(OrganizerProfile.class);
        verify(profiles).save(captor.capture());
        OrganizerProfile saved = captor.getValue();
        assertThat(result).isSameAs(saved);
        assertThat(saved.getOrgName()).isEqualTo("New Name");
        assertThat(saved.getStatus()).isEqualTo(OrganizerStatus.PENDING);
        assertThat(saved.getRejectionReason()).isNull();
    }

    @Test
    void openProfileIsRejected() {
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user(UserStatus.ACTIVE)));

        OrganizerProfile pending = OrganizerProfile.submit(USER_ID, "QFlow Events");
        when(profiles.findByUserId(USER_ID)).thenReturn(Optional.of(pending));
        assertThatThrownBy(() -> tx.submit(USER_ID, "Another Name"))
                .isInstanceOf(OrganizerProfileStateException.class);

        OrganizerProfile verified = pending.approve(ADMIN_ID, NOW);
        when(profiles.findByUserId(USER_ID)).thenReturn(Optional.of(verified));
        assertThatThrownBy(() -> tx.submit(USER_ID, "Another Name"))
                .isInstanceOf(OrganizerProfileStateException.class);

        verify(profiles, never()).save(any());
    }

    @Test
    void missingOrDeletedAccountIsUnavailable() {
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> tx.submit(USER_ID, "QFlow Events"))
                .isInstanceOf(AccountUnavailableException.class);

        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user(UserStatus.DELETED)));
        assertThatThrownBy(() -> tx.submit(USER_ID, "QFlow Events"))
                .isInstanceOf(AccountUnavailableException.class);

        verifyNoInteractions(profiles);
    }

    private static User user(UserStatus status) {
        return new User(
                USER_ID,
                Email.of("member@example.com"),
                "$2a$12$hash",
                status,
                Set.of(Role.ATTENDEE),
                0,
                null,
                NOW,
                NOW,
                status == UserStatus.DELETED ? NOW : null);
    }
}
