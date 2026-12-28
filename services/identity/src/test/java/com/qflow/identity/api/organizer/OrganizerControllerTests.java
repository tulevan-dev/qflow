package com.qflow.identity.api.organizer;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.aMapWithSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.qflow.identity.api.error.IdentityErrorController;
import com.qflow.identity.api.error.IdentityExceptionHandler;
import com.qflow.identity.application.usecase.organizer.GetMyOrganizerProfileUseCase;
import com.qflow.identity.application.usecase.organizer.SubmitOrganizerProfileUseCase;
import com.qflow.identity.domain.exception.AccountUnavailableException;
import com.qflow.identity.domain.exception.OrganizerProfileNotFoundException;
import com.qflow.identity.domain.exception.OrganizerProfileStateException;
import com.qflow.identity.domain.organizer.OrganizerProfile;
import com.qflow.identity.infrastructure.observability.IdentityCorrelationFilter;
import com.qflow.identity.infrastructure.observability.RequestCorrelation;
import com.qflow.identity.support.SecuredWebSlice;
import java.time.Instant;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(OrganizerController.class)
@SecuredWebSlice
@Import({
    IdentityExceptionHandler.class,
    IdentityErrorController.class,
    IdentityCorrelationFilter.class
})
class OrganizerControllerTests {

    private static final UUID USER_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final String CORRELATION_ID = "5b21cb92-349e-4db8-8db1-7f6dbbe389ae";
    private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");
    private static final String SUBMIT_PATH = "/api/v1/organizers/profile";
    private static final String ME_PATH = "/api/v1/organizers/profile/me";
    private static final String VALIDATION_PROBLEM =
            "https://qflow.local/problems/validation-error";

    @Autowired private MockMvc mockMvc;
    @Autowired private OrganizerController controller;
    @MockitoBean private SubmitOrganizerProfileUseCase submitOrganizerProfile;
    @MockitoBean private GetMyOrganizerProfileUseCase getMyOrganizerProfile;

    @Test
    void attendeeSubmitsProfile() throws Exception {
        OrganizerProfile profile = OrganizerProfile.submit(USER_ID, "QFlow Events");
        when(submitOrganizerProfile.submit(USER_ID, "QFlow Events")).thenReturn(profile);

        mockMvc.perform(
                        post(SUBMIT_PATH)
                                .with(jwtWithRole("ROLE_ATTENDEE"))
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"orgName\":\"QFlow Events\"}"))
                .andExpect(status().isCreated())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$", aMapWithSize(3)))
                .andExpect(jsonPath("$.userId").value(USER_ID.toString()))
                .andExpect(jsonPath("$.orgName").value("QFlow Events"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.verifiedBy").doesNotExist())
                .andExpect(jsonPath("$.verifiedAt").doesNotExist())
                .andExpect(jsonPath("$.rejectionReason").doesNotExist());

        verify(submitOrganizerProfile).submit(USER_ID, "QFlow Events");
    }

    @Test
    void submitIgnoresClientSuppliedIdentityAndStatus() throws Exception {
        OrganizerProfile profile = OrganizerProfile.submit(USER_ID, "QFlow Events");
        when(submitOrganizerProfile.submit(USER_ID, "QFlow Events")).thenReturn(profile);

        mockMvc.perform(
                        post(SUBMIT_PATH)
                                .with(jwtWithRole("ROLE_ATTENDEE"))
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "userId": "99999999-9999-4999-8999-999999999999",
                                          "orgName": "QFlow Events",
                                          "status": "VERIFIED"
                                        }
                                        """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userId").value(USER_ID.toString()))
                .andExpect(jsonPath("$.status").value("PENDING"));

        verify(submitOrganizerProfile).submit(USER_ID, "QFlow Events");
    }

    @ParameterizedTest
    @MethodSource("invalidOrgNameBodies")
    void invalidOrgNameReturns400(String body) throws Exception {
        mockMvc.perform(
                        post(SUBMIT_PATH)
                                .with(jwtWithRole("ROLE_ATTENDEE"))
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$.type").value(VALIDATION_PROBLEM))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("orgName"))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));

        verifyNoInteractions(submitOrganizerProfile);
    }

    private static Stream<String> invalidOrgNameBodies() {
        return Stream.of(
                "{}",
                "{\"orgName\":null}",
                "{\"orgName\":\"\"}",
                "{\"orgName\":\"   \"}",
                "{\"orgName\":\"\\u00A0\"}",
                "{\"orgName\":\"" + "a".repeat(121) + "\"}",
                "{\"orgName\":\"a\\u0000b\"}",
                "{\"orgName\":\"\\u3164\"}",
                "{\"orgName\":\"A\\nB\"}",
                "{\"orgName\":\"A\\u202EB\"}");
    }

    @Test
    void nonStringOrgNameReturns400() throws Exception {
        mockMvc.perform(
                        post(SUBMIT_PATH)
                                .with(jwtWithRole("ROLE_ATTENDEE"))
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"orgName\":123}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$.type").value(VALIDATION_PROBLEM))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));

        verifyNoInteractions(submitOrganizerProfile);
    }

    @Test
    void acceptsMaxLengthEmojiName() throws Exception {
        String maxEmoji = "😀".repeat(120);
        OrganizerProfile profile = OrganizerProfile.submit(USER_ID, maxEmoji);
        when(submitOrganizerProfile.submit(USER_ID, maxEmoji)).thenReturn(profile);

        mockMvc.perform(
                        post(SUBMIT_PATH)
                                .with(jwtWithRole("ROLE_ATTENDEE"))
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"orgName\":\"" + maxEmoji + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.orgName").value(maxEmoji));

        verify(submitOrganizerProfile).submit(USER_ID, maxEmoji);
    }

    @Test
    void missingBodyOrWrongMediaType() throws Exception {
        mockMvc.perform(
                        post(SUBMIT_PATH)
                                .with(jwtWithRole("ROLE_ATTENDEE"))
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$.type").value(VALIDATION_PROBLEM));

        mockMvc.perform(
                        post(SUBMIT_PATH)
                                .with(jwtWithRole("ROLE_ATTENDEE"))
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.TEXT_PLAIN)
                                .content("QFlow Events"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(
                        jsonPath("$.type")
                                .value("https://qflow.local/problems/unsupported-media-type"));

        verifyNoInteractions(submitOrganizerProfile);
    }

    @Test
    void submitRequiresAttendeeBeforeValidation() throws Exception {
        mockMvc.perform(
                        post(SUBMIT_PATH)
                                .with(jwtWithRole("ROLE_ADMIN"))
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE))
                .andExpect(jsonPath("$.type").value("https://qflow.local/problems/forbidden"))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));

        verifyNoInteractions(submitOrganizerProfile);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void methodSecurityBlocksDirectSubmit() {
        Jwt jwt =
                Jwt.withTokenValue("token")
                        .header("alg", "RS256")
                        .subject(USER_ID.toString())
                        .issuedAt(NOW)
                        .expiresAt(NOW.plusSeconds(600))
                        .build();

        assertThatThrownBy(
                        () -> controller.submit(jwt, new OrganizerProfileRequest("QFlow Events")))
                .isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(submitOrganizerProfile);
    }

    @Test
    void missingTokenReturns401() throws Exception {
        mockMvc.perform(
                        post(SUBMIT_PATH)
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"orgName\":\"QFlow Events\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(jsonPath("$.type").value("https://qflow.local/problems/invalid-token"))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));

        mockMvc.perform(get(ME_PATH).header(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(jsonPath("$.type").value("https://qflow.local/problems/invalid-token"))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));

        verifyNoInteractions(submitOrganizerProfile, getMyOrganizerProfile);
    }

    @Test
    void anyRoleReadsOwnProfile() throws Exception {
        OrganizerProfile profile = OrganizerProfile.submit(USER_ID, "QFlow Events");
        when(getMyOrganizerProfile.get(USER_ID)).thenReturn(profile);

        mockMvc.perform(
                        get(ME_PATH)
                                .with(jwtWithRole("ROLE_MODERATOR"))
                                .header(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$", aMapWithSize(3)))
                .andExpect(jsonPath("$.userId").value(USER_ID.toString()))
                .andExpect(jsonPath("$.orgName").value("QFlow Events"))
                .andExpect(jsonPath("$.status").value("PENDING"));

        verify(getMyOrganizerProfile).get(USER_ID);
    }

    @Test
    void rejectedProfileShowsReason() throws Exception {
        OrganizerProfile rejected =
                OrganizerProfile.submit(USER_ID, "QFlow Events").reject("Missing documents");
        when(getMyOrganizerProfile.get(USER_ID)).thenReturn(rejected);

        mockMvc.perform(
                        get(ME_PATH)
                                .with(jwtWithRole("ROLE_ATTENDEE"))
                                .header(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", aMapWithSize(4)))
                .andExpect(jsonPath("$.userId").value(USER_ID.toString()))
                .andExpect(jsonPath("$.orgName").value("QFlow Events"))
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.rejectionReason").value("Missing documents"))
                .andExpect(jsonPath("$.verifiedBy").doesNotExist())
                .andExpect(jsonPath("$.verifiedAt").doesNotExist());
    }

    @Test
    void mapsDomainErrors() throws Exception {
        when(submitOrganizerProfile.submit(any(), any()))
                .thenThrow(
                        new OrganizerProfileStateException(
                                "An organizer profile is already pending or verified."));

        mockMvc.perform(
                        post(SUBMIT_PATH)
                                .with(jwtWithRole("ROLE_ATTENDEE"))
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"orgName\":\"QFlow Events\"}"))
                .andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(
                        jsonPath("$.type")
                                .value("https://qflow.local/problems/invalid-state-transition"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(
                        jsonPath("$.detail")
                                .value("An organizer profile is already pending or verified."))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));

        when(getMyOrganizerProfile.get(USER_ID))
                .thenThrow(
                        new OrganizerProfileNotFoundException(), new AccountUnavailableException());

        mockMvc.perform(
                        get(ME_PATH)
                                .with(jwtWithRole("ROLE_ATTENDEE"))
                                .header(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$.type").value("https://qflow.local/problems/not-found"))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.detail").value("Organizer profile was not found."))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));

        mockMvc.perform(
                        get(ME_PATH)
                                .with(jwtWithRole("ROLE_ATTENDEE"))
                                .header(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(
                        header().string(
                                        HttpHeaders.WWW_AUTHENTICATE,
                                        "Bearer error=\"invalid_token\""))
                .andExpect(jsonPath("$.type").value("https://qflow.local/problems/invalid-token"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));
    }

    private static JwtRequestPostProcessor jwtWithRole(String role) {
        return jwt().jwt(j -> j.subject(USER_ID.toString()))
                .authorities(new SimpleGrantedAuthority(role));
    }
}
