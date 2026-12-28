package com.qflow.identity.application.usecase.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.qflow.identity.domain.exception.OrganizerProfileNotFoundException;
import com.qflow.identity.domain.exception.OrganizerProfileStateException;
import com.qflow.identity.domain.exception.OrganizerSelfApprovalException;
import com.qflow.identity.domain.exception.UserNotFoundException;
import com.qflow.identity.domain.organizer.OrganizerProfile;
import com.qflow.identity.domain.organizer.OrganizerProfileRepository;
import com.qflow.identity.domain.organizer.OrganizerStatus;
import com.qflow.identity.domain.user.Email;
import com.qflow.identity.domain.user.Role;
import com.qflow.identity.domain.user.User;
import com.qflow.identity.domain.user.UserRepository;
import com.qflow.identity.domain.user.UserStatus;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ReviewOrganizerProfileTxTest {

    private static final Instant NANOS_NOW = Instant.parse("2026-12-24T12:00:00.123456789Z");
    private static final Instant MICROS_NOW = Instant.parse("2026-12-24T12:00:00.123456Z");
    private static final UUID ACTOR_ID = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID USER_ID = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");

    private final UserRepository users = mock(UserRepository.class);
    private final OrganizerProfileRepository profiles = mock(OrganizerProfileRepository.class);
    private final Clock clock = mock(Clock.class);
    private final ReviewOrganizerProfileTx tx =
            new ReviewOrganizerProfileTx(users, profiles, clock);

    ReviewOrganizerProfileTxTest() {
        when(clock.instant()).thenReturn(NANOS_NOW);
    }

    @Test
    void approveLocksInvariantThenUserThenReadsProfile() {
        User user = user(UserStatus.ACTIVE);
        OrganizerProfile pending = OrganizerProfile.submit(USER_ID, "QFlow Events");
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user));
        when(profiles.findByUserId(USER_ID)).thenReturn(Optional.of(pending));

        OrganizerProfile verified = tx.approve(ACTOR_ID, USER_ID);

        var order = inOrder(users, profiles, clock);
        order.verify(users).lockAdminInvariant();
        order.verify(users).findByIdForUpdate(USER_ID);
        order.verify(profiles).findByUserId(USER_ID);
        order.verify(clock).instant();
        order.verify(profiles).save(verified);
        order.verify(users).updateAccess(any(User.class));
    }

    @Test
    void approveVerifiesAndGrantsOrganizer() {
        User user = user(UserStatus.ACTIVE);
        OrganizerProfile pending = OrganizerProfile.submit(USER_ID, "QFlow Events");
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user));
        when(profiles.findByUserId(USER_ID)).thenReturn(Optional.of(pending));

        OrganizerProfile verified = tx.approve(ACTOR_ID, USER_ID);

        assertThat(verified.getStatus()).isEqualTo(OrganizerStatus.VERIFIED);
        assertThat(verified.getVerifiedBy()).isEqualTo(ACTOR_ID);
        assertThat(verified.getVerifiedAt()).isEqualTo(MICROS_NOW);
        assertThat(verified.getRejectionReason()).isNull();

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(users).updateAccess(userCaptor.capture());
        User updatedUser = userCaptor.getValue();
        assertThat(updatedUser.getRoles()).containsExactlyInAnyOrder(Role.ATTENDEE, Role.ORGANIZER);
        assertThat(updatedUser.getUpdatedAt()).isEqualTo(MICROS_NOW);
    }

    @Test
    void selfApprovalChangesNothing() {
        User user = user(UserStatus.ACTIVE);
        OrganizerProfile pending = OrganizerProfile.submit(USER_ID, "QFlow Events");
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user));
        when(profiles.findByUserId(USER_ID)).thenReturn(Optional.of(pending));

        assertThatThrownBy(() -> tx.approve(USER_ID, USER_ID))
                .isInstanceOf(OrganizerSelfApprovalException.class);

        verify(profiles, never()).save(any());
        verify(users, never()).updateAccess(any());
    }

    @Test
    void nonPendingApprovalChangesNothing() {
        User user = user(UserStatus.ACTIVE);
        OrganizerProfile verified =
                OrganizerProfile.submit(USER_ID, "QFlow Events").approve(ACTOR_ID, MICROS_NOW);
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user));
        when(profiles.findByUserId(USER_ID)).thenReturn(Optional.of(verified));

        assertThatThrownBy(() -> tx.approve(ACTOR_ID, USER_ID))
                .isInstanceOf(OrganizerProfileStateException.class);

        verify(profiles, never()).save(any());
        verify(users, never()).updateAccess(any());
    }

    @Test
    void rejectSavesReasonWithoutTouchingUser() {
        User user = user(UserStatus.ACTIVE);
        OrganizerProfile pending = OrganizerProfile.submit(USER_ID, "QFlow Events");
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user));
        when(profiles.findByUserId(USER_ID)).thenReturn(Optional.of(pending));

        OrganizerProfile rejected = tx.reject(USER_ID, "  Missing ID  ");

        assertThat(rejected.getStatus()).isEqualTo(OrganizerStatus.REJECTED);
        assertThat(rejected.getRejectionReason()).isEqualTo("Missing ID");
        verify(profiles).save(rejected);
        verify(users, never()).updateAccess(any());
        verify(users, never()).lockAdminInvariant();
    }

    @Test
    void missingOrDeletedUserIsNotFound() {
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> tx.approve(ACTOR_ID, USER_ID))
                .isInstanceOf(UserNotFoundException.class);
        assertThatThrownBy(() -> tx.reject(USER_ID, "Reason"))
                .isInstanceOf(UserNotFoundException.class);

        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user(UserStatus.DELETED)));
        assertThatThrownBy(() -> tx.approve(ACTOR_ID, USER_ID))
                .isInstanceOf(UserNotFoundException.class);
        assertThatThrownBy(() -> tx.reject(USER_ID, "Reason"))
                .isInstanceOf(UserNotFoundException.class);

        verifyNoInteractions(profiles);
        verify(users, never()).updateAccess(any());
    }

    @Test
    void missingProfileIsNotFound() {
        when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user(UserStatus.ACTIVE)));
        when(profiles.findByUserId(USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> tx.approve(ACTOR_ID, USER_ID))
                .isInstanceOf(OrganizerProfileNotFoundException.class);
        assertThatThrownBy(() -> tx.reject(USER_ID, "Reason"))
                .isInstanceOf(OrganizerProfileNotFoundException.class);

        verify(profiles, never()).save(any());
        verify(users, never()).updateAccess(any());
    }

    private static User user(UserStatus status) {
        Instant created = MICROS_NOW.minusSeconds(120);
        return new User(
                USER_ID,
                Email.of("member@example.com"),
                "$2a$12$hash",
                status,
                Set.of(Role.ATTENDEE),
                0,
                null,
                created,
                created,
                status == UserStatus.DELETED ? created : null);
    }
}
