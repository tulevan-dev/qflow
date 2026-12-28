package com.qflow.identity.domain.organizer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.qflow.identity.domain.exception.OrganizerProfileStateException;
import com.qflow.identity.domain.exception.OrganizerSelfApprovalException;
import java.time.Instant;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class OrganizerProfileTest {

    private static final UUID USER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID ADMIN = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final Instant NOW = Instant.parse("2026-12-24T12:00:00.123456Z");

    @Test
    void submitCreatesPendingWithStrippedName() {
        OrganizerProfile profile = OrganizerProfile.submit(USER, "  QFlow Events ");

        assertThat(profile.getUserId()).isEqualTo(USER);
        assertThat(profile.getOrgName()).isEqualTo("QFlow Events");
        assertThat(profile.getStatus()).isEqualTo(OrganizerStatus.PENDING);
        assertThat(profile.getVerifiedBy()).isNull();
        assertThat(profile.getVerifiedAt()).isNull();
        assertThat(profile.getRejectionReason()).isNull();
        assertThat(profile.toString()).doesNotContain("QFlow Events");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "\u00A0QFlow Events\u00A0",
                " \u00A0 \u202FQFlow Events\u2007\t",
                "\r\nQFlow Events\n",
                "\u2028QFlow Events\u3000"
            })
    void stripsUnicodeSpacesAroundText(String text) {
        OrganizerProfile submitted = OrganizerProfile.submit(USER, text);
        OrganizerProfile rejected = submitted.reject(text);

        assertThat(submitted.getOrgName()).isEqualTo("QFlow Events");
        assertThat(rejected.getRejectionReason()).isEqualTo("QFlow Events");
        assertThat(rejected.resubmit(text).getOrgName()).isEqualTo("QFlow Events");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "A\nB",
                "A\tB",
                "A\u0085B",
                "A\u2028B",
                "A\u2029B",
                "A\u202AB",
                "A\u202EB",
                "A\u2066B",
                "A\u2069B",
                "\u202EQFlow"
            })
    void orgNameRejectsControlsLineBreaksAndDirectionOverrides(String orgName) {
        OrganizerProfile rejected = OrganizerProfile.submit(USER, "QFlow").reject("Reason");

        assertThatThrownBy(() -> OrganizerProfile.submit(USER, orgName))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("orgName is invalid");
        assertThatThrownBy(() -> rejected.resubmit(orgName))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("orgName is invalid");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\uD83D\uDC69\u200D\uD83D\uDCBB Dev", "\u05D0\u200FB", "Cafe\u0301"})
    void orgNameKeepsLegitimateFormatAndCombiningCharacters(String orgName) {
        assertThat(OrganizerProfile.submit(USER, orgName).getOrgName()).isEqualTo(orgName);
    }

    @Test
    void rejectionReasonMayContainLineBreaks() {
        OrganizerProfile rejected =
                OrganizerProfile.submit(USER, "QFlow").reject("Missing:\n- License");

        assertThat(rejected.getRejectionReason()).isEqualTo("Missing:\n- License");
    }

    @Test
    void resubmitMovesRejectedToPending() {
        OrganizerProfile rejected =
                OrganizerProfile.submit(USER, "Old Name").reject("Missing documents");

        OrganizerProfile resubmitted = rejected.resubmit("  New Name  ");

        assertThat(resubmitted.getUserId()).isEqualTo(USER);
        assertThat(resubmitted.getOrgName()).isEqualTo("New Name");
        assertThat(resubmitted.getStatus()).isEqualTo(OrganizerStatus.PENDING);
        assertThat(resubmitted.getVerifiedBy()).isNull();
        assertThat(resubmitted.getVerifiedAt()).isNull();
        assertThat(resubmitted.getRejectionReason()).isNull();
    }

    @ParameterizedTest
    @MethodSource("nonRejectedProfiles")
    void resubmitRequiresRejected(OrganizerProfile profile) {
        assertThatThrownBy(() -> profile.resubmit("New Name"))
                .isInstanceOf(OrganizerProfileStateException.class)
                .hasMessage("An organizer profile is already pending or verified.");
    }

    @Test
    void approveRecordsVerifier() {
        OrganizerProfile pending = OrganizerProfile.submit(USER, "QFlow Events");

        OrganizerProfile verified = pending.approve(ADMIN, NOW);

        assertThat(verified.getUserId()).isEqualTo(USER);
        assertThat(verified.getOrgName()).isEqualTo("QFlow Events");
        assertThat(verified.getStatus()).isEqualTo(OrganizerStatus.VERIFIED);
        assertThat(verified.getVerifiedBy()).isEqualTo(ADMIN);
        assertThat(verified.getVerifiedAt()).isEqualTo(NOW);
        assertThat(verified.getRejectionReason()).isNull();
    }

    @Test
    void rejectRecordsStrippedReason() {
        OrganizerProfile pending = OrganizerProfile.submit(USER, "QFlow Events");

        OrganizerProfile rejected = pending.reject(" Missing documents ");

        assertThat(rejected.getUserId()).isEqualTo(USER);
        assertThat(rejected.getOrgName()).isEqualTo("QFlow Events");
        assertThat(rejected.getStatus()).isEqualTo(OrganizerStatus.REJECTED);
        assertThat(rejected.getVerifiedBy()).isNull();
        assertThat(rejected.getVerifiedAt()).isNull();
        assertThat(rejected.getRejectionReason()).isEqualTo("Missing documents");
        assertThat(rejected.toString()).doesNotContain("Missing documents");
    }

    @ParameterizedTest
    @MethodSource("nonPendingProfiles")
    void reviewRequiresPending(OrganizerProfile profile) {
        assertThatThrownBy(() -> profile.approve(ADMIN, NOW))
                .isInstanceOf(OrganizerProfileStateException.class)
                .hasMessage("Organizer profile is not pending.");
        assertThatThrownBy(() -> profile.reject("Still missing"))
                .isInstanceOf(OrganizerProfileStateException.class)
                .hasMessage("Organizer profile is not pending.");
    }

    @ParameterizedTest
    @MethodSource("allStatusProfiles")
    void ownerCannotApproveOwnProfile(OrganizerProfile profile) {
        assertThatThrownBy(() -> profile.approve(USER, NOW))
                .isInstanceOf(OrganizerSelfApprovalException.class)
                .hasMessage("Organizer profiles must be approved by another administrator.");
    }

    @Test
    void ownerMayRejectOwnProfile() {
        OrganizerProfile pending = OrganizerProfile.submit(USER, "Admin Org");

        OrganizerProfile rejected = pending.reject("Withdrawing submission");

        assertThat(rejected.getStatus()).isEqualTo(OrganizerStatus.REJECTED);
        assertThat(rejected.getRejectionReason()).isEqualTo("Withdrawing submission");
    }

    @ParameterizedTest
    @MethodSource("inconsistentConstructorArguments")
    void constructorRejectsInconsistentState(
            String orgName,
            OrganizerStatus status,
            UUID verifiedBy,
            Instant verifiedAt,
            String rejectionReason) {
        assertThatThrownBy(() ->
                        new OrganizerProfile(
                                USER, orgName, status, verifiedBy, verifiedAt, rejectionReason))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static Stream<OrganizerProfile> nonRejectedProfiles() {
        OrganizerProfile pending = OrganizerProfile.submit(USER, "QFlow Events");
        return Stream.of(pending, pending.approve(ADMIN, NOW));
    }

    private static Stream<OrganizerProfile> nonPendingProfiles() {
        OrganizerProfile pending = OrganizerProfile.submit(USER, "QFlow Events");
        return Stream.of(pending.approve(ADMIN, NOW), pending.reject("Incomplete"));
    }

    private static Stream<OrganizerProfile> allStatusProfiles() {
        OrganizerProfile pending = OrganizerProfile.submit(USER, "QFlow Events");
        return Stream.of(pending, pending.approve(ADMIN, NOW), pending.reject("Incomplete"));
    }

    private static Stream<Arguments> inconsistentConstructorArguments() {
        return Stream.of(
                Arguments.of("QFlow Events", OrganizerStatus.VERIFIED, null, NOW, null),
                Arguments.of("QFlow Events", OrganizerStatus.VERIFIED, ADMIN, null, null),
                Arguments.of("QFlow Events", OrganizerStatus.VERIFIED, USER, NOW, null),
                Arguments.of("QFlow Events", OrganizerStatus.VERIFIED, ADMIN, NOW, "Reason"),
                Arguments.of("QFlow Events", OrganizerStatus.REJECTED, null, null, null),
                Arguments.of("QFlow Events", OrganizerStatus.REJECTED, null, null, "   "),
                Arguments.of("QFlow Events", OrganizerStatus.REJECTED, ADMIN, null, "Reason"),
                Arguments.of("QFlow Events", OrganizerStatus.REJECTED, null, NOW, "Reason"),
                Arguments.of("QFlow Events", OrganizerStatus.PENDING, ADMIN, null, null),
                Arguments.of("QFlow Events", OrganizerStatus.PENDING, null, NOW, null),
                Arguments.of("QFlow Events", OrganizerStatus.PENDING, null, null, "Reason"),
                Arguments.of("   ", OrganizerStatus.PENDING, null, null, null),
                Arguments.of("\u00A0", OrganizerStatus.PENDING, null, null, null),
                Arguments.of("a".repeat(121), OrganizerStatus.PENDING, null, null, null),
                Arguments.of("a\u0000b", OrganizerStatus.PENDING, null, null, null));
    }
}
