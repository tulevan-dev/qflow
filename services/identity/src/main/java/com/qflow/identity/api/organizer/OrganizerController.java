package com.qflow.identity.api.organizer;

import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

import com.qflow.identity.application.usecase.organizer.GetMyOrganizerProfileUseCase;
import com.qflow.identity.application.usecase.organizer.SubmitOrganizerProfileUseCase;
import com.qflow.identity.domain.organizer.OrganizerProfile;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/organizers/profile")
public class OrganizerController {

    private final SubmitOrganizerProfileUseCase submitOrganizerProfile;
    private final GetMyOrganizerProfileUseCase getMyOrganizerProfile;

    public OrganizerController(
            SubmitOrganizerProfileUseCase submitOrganizerProfile,
            GetMyOrganizerProfileUseCase getMyOrganizerProfile) {
        this.submitOrganizerProfile = submitOrganizerProfile;
        this.getMyOrganizerProfile = getMyOrganizerProfile;
    }

    @PostMapping(consumes = APPLICATION_JSON_VALUE, produces = APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('ATTENDEE')")
    public ResponseEntity<OrganizerProfileResponse> submit(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody OrganizerProfileRequest request) {
        OrganizerProfile profile =
                submitOrganizerProfile.submit(UUID.fromString(jwt.getSubject()), request.orgName());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(OrganizerProfileResponse.from(profile));
    }

    @GetMapping(path = "/me", produces = APPLICATION_JSON_VALUE)
    public OrganizerProfileResponse me(@AuthenticationPrincipal Jwt jwt) {
        OrganizerProfile profile = getMyOrganizerProfile.get(UUID.fromString(jwt.getSubject()));
        return OrganizerProfileResponse.from(profile);
    }
}
