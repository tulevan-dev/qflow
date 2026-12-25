package com.qflow.identity.domain.organizer;

import com.qflow.identity.domain.exception.OrganizerProfileStateException;
import com.qflow.identity.domain.exception.OrganizerSelfApprovalException;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

/** Pure domain aggregate enforcing the organizer profile verification state machine. */
@Getter
@EqualsAndHashCode(of = "userId")
@ToString(of = {"userId", "status"})
public final class OrganizerProfile {

    private static final String ALREADY_OPEN_MESSAGE =
            "An organizer profile is already pending or verified.";
    private static final String NOT_PENDING_MESSAGE = "Organizer profile is not pending.";

    private final UUID userId;
    private final String orgName;
    private final OrganizerStatus status;
    private final UUID verifiedBy;
    private final Instant verifiedAt;
    private final String rejectionReason;

    public OrganizerProfile(
            UUID userId,
            String orgName,
            OrganizerStatus status,
            UUID verifiedBy,
            Instant verifiedAt,
            String rejectionReason) {
        this.userId = Objects.requireNonNull(userId, "userId must not be null");
        if (!OrganizerTextPolicy.isValid(orgName, OrganizerTextPolicy.ORG_NAME_MAX_CODE_POINTS)) {
            throw new IllegalArgumentException("orgName is invalid");
        }
        this.orgName = orgName;
        this.status = Objects.requireNonNull(status, "status must not be null");
        validateStatusFields(userId, status, verifiedBy, verifiedAt, rejectionReason);
        this.verifiedBy = verifiedBy;
        this.verifiedAt = verifiedAt;
        this.rejectionReason = rejectionReason;
    }

    public static OrganizerProfile submit(UUID userId, String orgName) {
        return new OrganizerProfile(
                userId,
                normalizeText(orgName, OrganizerTextPolicy.ORG_NAME_MAX_CODE_POINTS, "orgName"),
                OrganizerStatus.PENDING,
                null,
                null,
                null);
    }

    public OrganizerProfile resubmit(String orgName) {
        if (status != OrganizerStatus.REJECTED) {
            throw new OrganizerProfileStateException(ALREADY_OPEN_MESSAGE);
        }
        return new OrganizerProfile(
                userId,
                normalizeText(orgName, OrganizerTextPolicy.ORG_NAME_MAX_CODE_POINTS, "orgName"),
                OrganizerStatus.PENDING,
                null,
                null,
                null);
    }

    public OrganizerProfile approve(UUID adminId, Instant now) {
        Objects.requireNonNull(adminId, "adminId must not be null");
        Objects.requireNonNull(now, "now must not be null");
        if (userId.equals(adminId)) {
            throw new OrganizerSelfApprovalException();
        }
        if (status != OrganizerStatus.PENDING) {
            throw new OrganizerProfileStateException(NOT_PENDING_MESSAGE);
        }
        return new OrganizerProfile(userId, orgName, OrganizerStatus.VERIFIED, adminId, now, null);
    }

    public OrganizerProfile reject(String reason) {
        if (status != OrganizerStatus.PENDING) {
            throw new OrganizerProfileStateException(NOT_PENDING_MESSAGE);
        }
        return new OrganizerProfile(
                userId,
                orgName,
                OrganizerStatus.REJECTED,
                null,
                null,
                normalizeText(reason, OrganizerTextPolicy.REASON_MAX_CODE_POINTS, "reason"));
    }

    private static String normalizeText(String value, int maxCodePoints, String fieldName) {
        if (!OrganizerTextPolicy.isValid(value, maxCodePoints)) {
            throw new IllegalArgumentException(fieldName + " is invalid");
        }
        return value.strip();
    }

    private static void validateStatusFields(
            UUID userId,
            OrganizerStatus status,
            UUID verifiedBy,
            Instant verifiedAt,
            String rejectionReason) {
        switch (status) {
            case PENDING -> {
                if (verifiedBy != null || verifiedAt != null || rejectionReason != null) {
                    throw new IllegalArgumentException(
                            "PENDING profile must not have verification or rejection details");
                }
            }
            case VERIFIED -> {
                if (verifiedBy == null || verifiedAt == null) {
                    throw new IllegalArgumentException(
                            "VERIFIED profile requires verifiedBy and verifiedAt");
                }
                if (userId.equals(verifiedBy)) {
                    throw new IllegalArgumentException("VERIFIED profile cannot be self-approved");
                }
                if (rejectionReason != null) {
                    throw new IllegalArgumentException(
                            "VERIFIED profile must not have rejectionReason");
                }
            }
            case REJECTED -> {
                if (verifiedBy != null || verifiedAt != null) {
                    throw new IllegalArgumentException(
                            "REJECTED profile must not have verification details");
                }
                if (!OrganizerTextPolicy.isValid(
                        rejectionReason, OrganizerTextPolicy.REASON_MAX_CODE_POINTS)) {
                    throw new IllegalArgumentException(
                            "REJECTED profile requires a valid rejectionReason");
                }
            }
        }
    }
}
