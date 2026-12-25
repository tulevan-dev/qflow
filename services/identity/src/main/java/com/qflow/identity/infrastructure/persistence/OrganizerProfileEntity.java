package com.qflow.identity.infrastructure.persistence;

import com.qflow.identity.domain.organizer.OrganizerProfile;
import com.qflow.identity.domain.organizer.OrganizerStatus;
import com.qflow.identity.domain.organizer.OrganizerTextPolicy;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.DynamicUpdate;

@Entity
@Table(name = "organizer_profiles")
@DynamicUpdate
public class OrganizerProfileEntity {

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Column(
            name = "org_name",
            nullable = false,
            length = OrganizerTextPolicy.ORG_NAME_MAX_CODE_POINTS)
    private String orgName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private OrganizerStatus status;

    @Column(name = "verified_by")
    private UUID verifiedBy;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "rejection_reason", length = OrganizerTextPolicy.REASON_MAX_CODE_POINTS)
    private String rejectionReason;

    protected OrganizerProfileEntity() {}

    static OrganizerProfileEntity from(OrganizerProfile profile) {
        OrganizerProfileEntity entity = new OrganizerProfileEntity();
        entity.userId = profile.getUserId();
        entity.apply(profile);
        return entity;
    }

    void apply(OrganizerProfile profile) {
        orgName = profile.getOrgName();
        status = profile.getStatus();
        verifiedBy = profile.getVerifiedBy();
        verifiedAt = profile.getVerifiedAt();
        rejectionReason = profile.getRejectionReason();
    }

    OrganizerProfile toDomain() {
        return new OrganizerProfile(
                userId, orgName, status, verifiedBy, verifiedAt, rejectionReason);
    }
}
