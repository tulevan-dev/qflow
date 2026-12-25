package com.qflow.identity.api.admin;

import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

import com.qflow.identity.api.organizer.OrganizerProfileResponse;
import com.qflow.identity.application.result.OrganizerProfilePage;
import com.qflow.identity.application.usecase.admin.ApproveOrganizerProfileUseCase;
import com.qflow.identity.application.usecase.admin.ListOrganizerProfilesUseCase;
import com.qflow.identity.application.usecase.admin.RejectOrganizerProfileUseCase;
import com.qflow.identity.domain.organizer.OrganizerProfile;
import com.qflow.identity.domain.organizer.OrganizerStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/organizers")
@PreAuthorize("hasRole('ADMIN')")
public class AdminOrganizerController {

    private final ListOrganizerProfilesUseCase listOrganizerProfiles;
    private final ApproveOrganizerProfileUseCase approveOrganizerProfile;
    private final RejectOrganizerProfileUseCase rejectOrganizerProfile;

    public AdminOrganizerController(
            ListOrganizerProfilesUseCase listOrganizerProfiles,
            ApproveOrganizerProfileUseCase approveOrganizerProfile,
            RejectOrganizerProfileUseCase rejectOrganizerProfile) {
        this.listOrganizerProfiles = listOrganizerProfiles;
        this.approveOrganizerProfile = approveOrganizerProfile;
        this.rejectOrganizerProfile = rejectOrganizerProfile;
    }

    @GetMapping(produces = APPLICATION_JSON_VALUE)
    public OrganizerProfilePageResponse list(
            @RequestParam(defaultValue = "PENDING") @Pattern(regexp = "PENDING|VERIFIED|REJECTED")
                    String status,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        OrganizerProfilePage result =
                listOrganizerProfiles.list(OrganizerStatus.valueOf(status), page, size);
        return OrganizerProfilePageResponse.from(result);
    }

    @PostMapping(path = "/{userId}/approve", produces = APPLICATION_JSON_VALUE)
    public OrganizerProfileResponse approve(
            @AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId) {
        OrganizerProfile approved =
                approveOrganizerProfile.approve(UUID.fromString(jwt.getSubject()), userId);
        return OrganizerProfileResponse.from(approved);
    }

    @PostMapping(
            path = "/{userId}/reject",
            consumes = APPLICATION_JSON_VALUE,
            produces = APPLICATION_JSON_VALUE)
    public OrganizerProfileResponse reject(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID userId,
            @Valid @RequestBody RejectOrganizerRequest request) {
        OrganizerProfile rejected =
                rejectOrganizerProfile.reject(
                        UUID.fromString(jwt.getSubject()), userId, request.reason());
        return OrganizerProfileResponse.from(rejected);
    }
}
