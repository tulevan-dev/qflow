package com.qflow.identity.api.admin;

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
import com.qflow.identity.application.result.OrganizerProfilePage;
import com.qflow.identity.application.usecase.admin.ApproveOrganizerProfileUseCase;
import com.qflow.identity.application.usecase.admin.ListOrganizerProfilesUseCase;
import com.qflow.identity.application.usecase.admin.RejectOrganizerProfileUseCase;
import com.qflow.identity.domain.exception.OrganizerProfileNotFoundException;
import com.qflow.identity.domain.exception.OrganizerProfileStateException;
import com.qflow.identity.domain.exception.OrganizerSelfApprovalException;
import com.qflow.identity.domain.exception.UserNotFoundException;
import com.qflow.identity.domain.organizer.OrganizerProfile;
import com.qflow.identity.domain.organizer.OrganizerStatus;
import com.qflow.identity.infrastructure.observability.IdentityCorrelationFilter;
import com.qflow.identity.infrastructure.observability.RequestCorrelation;
import com.qflow.identity.support.SecuredWebSlice;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

@WebMvcTest(AdminOrganizerController.class)
@SecuredWebSlice
@Import({
    IdentityExceptionHandler.class,
    IdentityErrorController.class,
    IdentityCorrelationFilter.class
})
class AdminOrganizerControllerTests {

    private static final UUID ACTOR_ID = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID TARGET_ID = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final String CORRELATION_ID = "5b21cb92-349e-4db8-8db1-7f6dbbe389ae";
    private static final Instant VERIFIED_AT = Instant.parse("2026-12-24T12:00:00.123456Z");
    private static final String LIST_PATH = "/api/v1/admin/organizers";
    private static final String APPROVE_PATH = "/api/v1/admin/organizers/" + TARGET_ID + "/approve";
    private static final String REJECT_PATH = "/api/v1/admin/organizers/" + TARGET_ID + "/reject";
    private static final String VALIDATION_PROBLEM =
            "https://qflow.local/problems/validation-error";

    @Autowired private MockMvc mockMvc;
    @Autowired private AdminOrganizerController controller;
    @MockitoBean private ListOrganizerProfilesUseCase listOrganizerProfiles;
    @MockitoBean private ApproveOrganizerProfileUseCase approveOrganizerProfile;
    @MockitoBean private RejectOrganizerProfileUseCase rejectOrganizerProfile;

    @Test
    void listUsesDefaults() throws Exception {
        OrganizerProfile pending = OrganizerProfile.submit(TARGET_ID, "QFlow Events");
        when(listOrganizerProfiles.list(OrganizerStatus.PENDING, 0, 20))
                .thenReturn(new OrganizerProfilePage(List.of(pending), 0, 20, false));

        mockMvc.perform(
                        get(LIST_PATH)
                                .with(adminJwt())
                                .header(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$", aMapWithSize(4)))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].userId").value(TARGET_ID.toString()))
                .andExpect(jsonPath("$.items[0].status").value("PENDING"))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.hasNext").value(false));

        verify(listOrganizerProfiles).list(OrganizerStatus.PENDING, 0, 20);
    }

    @Test
    void listPassesFilterAndPaging() throws Exception {
        when(listOrganizerProfiles.list(OrganizerStatus.REJECTED, 3, 100))
                .thenReturn(new OrganizerProfilePage(List.of(), 3, 100, true));

        mockMvc.perform(
                        get(LIST_PATH)
                                .queryParam("status", "REJECTED")
                                .queryParam("page", "3")
                                .queryParam("size", "100")
                                .with(adminJwt())
                                .header(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(3))
                .andExpect(jsonPath("$.size").value(100))
                .andExpect(jsonPath("$.hasNext").value(true));

        verify(listOrganizerProfiles).list(OrganizerStatus.REJECTED, 3, 100);
    }

    @ParameterizedTest
    @MethodSource("invalidQueryParams")
    void invalidQueryReturns400(String param, String value) throws Exception {
        mockMvc.perform(
                        get(LIST_PATH)
                                .queryParam(param, value)
                                .with(adminJwt())
                                .header(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$.type").value(VALIDATION_PROBLEM))
                .andExpect(jsonPath("$.errors[0].field").value(param))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));

        verifyNoInteractions(listOrganizerProfiles);
    }

    private static Stream<Arguments> invalidQueryParams() {
        return Stream.of(
                Arguments.of("status", "pending"),
                Arguments.of("status", "OPEN"),
                Arguments.of("page", "-1"),
                Arguments.of("page", "abc"),
                Arguments.of("size", "0"),
                Arguments.of("size", "101"));
    }

    @Test
    void approveReturnsVerifiedProfile() throws Exception {
        OrganizerProfile verified =
                OrganizerProfile.submit(TARGET_ID, "QFlow Events").approve(ACTOR_ID, VERIFIED_AT);
        when(approveOrganizerProfile.approve(ACTOR_ID, TARGET_ID)).thenReturn(verified);

        mockMvc.perform(
                        post(APPROVE_PATH)
                                .with(adminJwt())
                                .header(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$", aMapWithSize(5)))
                .andExpect(jsonPath("$.userId").value(TARGET_ID.toString()))
                .andExpect(jsonPath("$.orgName").value("QFlow Events"))
                .andExpect(jsonPath("$.status").value("VERIFIED"))
                .andExpect(jsonPath("$.verifiedBy").value(ACTOR_ID.toString()))
                .andExpect(jsonPath("$.verifiedAt").value("2026-12-24T12:00:00.123456Z"))
                .andExpect(jsonPath("$.rejectionReason").doesNotExist());

        verify(approveOrganizerProfile).approve(ACTOR_ID, TARGET_ID);
    }

    @Test
    void rejectPassesReason() throws Exception {
        OrganizerProfile rejected =
                OrganizerProfile.submit(TARGET_ID, "QFlow Events").reject("Missing license");
        when(rejectOrganizerProfile.reject(ACTOR_ID, TARGET_ID, "Missing license"))
                .thenReturn(rejected);

        mockMvc.perform(
                        post(REJECT_PATH)
                                .with(adminJwt())
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reason\":\"Missing license\"}"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$", aMapWithSize(4)))
                .andExpect(jsonPath("$.userId").value(TARGET_ID.toString()))
                .andExpect(jsonPath("$.orgName").value("QFlow Events"))
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.rejectionReason").value("Missing license"))
                .andExpect(jsonPath("$.verifiedBy").doesNotExist())
                .andExpect(jsonPath("$.verifiedAt").doesNotExist());

        verify(rejectOrganizerProfile).reject(ACTOR_ID, TARGET_ID, "Missing license");
    }

    @ParameterizedTest
    @MethodSource("invalidReasonBodies")
    void invalidReasonReturns400(String body) throws Exception {
        mockMvc.perform(
                        post(REJECT_PATH)
                                .with(adminJwt())
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$.type").value(VALIDATION_PROBLEM))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));

        verifyNoInteractions(rejectOrganizerProfile);
    }

    private static Stream<String> invalidReasonBodies() {
        return Stream.of(
                "{}",
                "{\"reason\":\"  \"}",
                "{\"reason\":\"" + "r".repeat(501) + "\"}",
                "{\"reason\":\"a\\u0000\"}",
                "{\"reason\":123}");
    }

    @Test
    void invalidUserIdReturns400() throws Exception {
        mockMvc.perform(
                        post("/api/v1/admin/organizers/not-a-uuid/approve")
                                .with(adminJwt())
                                .header(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$.type").value(VALIDATION_PROBLEM))
                .andExpect(jsonPath("$.errors[0].field").value("userId"))
                .andExpect(jsonPath("$.errors[0].code").value("typeMismatch"))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));

        mockMvc.perform(
                        post("/api/v1/admin/organizers/not-a-uuid/reject")
                                .with(adminJwt())
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reason\":\"Missing license\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$.type").value(VALIDATION_PROBLEM))
                .andExpect(jsonPath("$.errors[0].field").value("userId"))
                .andExpect(jsonPath("$.errors[0].code").value("typeMismatch"))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));

        verifyNoInteractions(approveOrganizerProfile, rejectOrganizerProfile);
    }

    @ParameterizedTest
    @MethodSource("attendeeForbiddenCases")
    void attendeeIsForbiddenBeforeValidation(HttpMethod method, String path, String body)
            throws Exception {
        var request =
                MockMvcRequestBuilders.request(method, path)
                        .with(attendeeJwt())
                        .header(RequestCorrelation.HEADER, CORRELATION_ID);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }

        mockMvc.perform(request)
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE))
                .andExpect(jsonPath("$.type").value("https://qflow.local/problems/forbidden"))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));

        verifyNoInteractions(
                listOrganizerProfiles, approveOrganizerProfile, rejectOrganizerProfile);
    }

    private static Stream<Arguments> attendeeForbiddenCases() {
        return Stream.of(
                Arguments.of(HttpMethod.GET, LIST_PATH + "?status=OPEN&page=-1&size=0", null),
                Arguments.of(HttpMethod.POST, "/api/v1/admin/organizers/not-a-uuid/approve", null),
                Arguments.of(HttpMethod.POST, "/api/v1/admin/organizers/not-a-uuid/reject", "{}"));
    }

    @Test
    @WithMockUser(roles = "ATTENDEE")
    void methodSecurityBlocksDirectCall() {
        Jwt jwt =
                Jwt.withTokenValue("token")
                        .header("alg", "RS256")
                        .subject(ACTOR_ID.toString())
                        .issuedAt(VERIFIED_AT)
                        .expiresAt(VERIFIED_AT.plusSeconds(600))
                        .build();

        assertThatThrownBy(() -> controller.approve(jwt, TARGET_ID))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() ->
                        controller.reject(jwt, TARGET_ID, new RejectOrganizerRequest("Reason")))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.list("PENDING", 0, 20))
                .isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(
                listOrganizerProfiles, approveOrganizerProfile, rejectOrganizerProfile);
    }

    @ParameterizedTest
    @MethodSource("domainErrors")
    void mapsDomainErrors(
            RuntimeException exception, int expectedStatus, String expectedType, String detail)
            throws Exception {
        when(approveOrganizerProfile.approve(any(), any())).thenThrow(exception);

        mockMvc.perform(
                        post(APPROVE_PATH)
                                .with(adminJwt())
                                .header(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(status().is(expectedStatus))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$.type").value("https://qflow.local/problems/" + expectedType))
                .andExpect(jsonPath("$.status").value(expectedStatus))
                .andExpect(jsonPath("$.detail").value(detail))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));
    }

    private static Stream<Arguments> domainErrors() {
        return Stream.of(
                Arguments.of(
                        new OrganizerSelfApprovalException(),
                        403,
                        "forbidden",
                        "Organizer profiles must be approved by another administrator."),
                Arguments.of(
                        new OrganizerProfileStateException("Organizer profile is not pending."),
                        409,
                        "invalid-state-transition",
                        "Organizer profile is not pending."),
                Arguments.of(new UserNotFoundException(), 404, "not-found", "User was not found."),
                Arguments.of(
                        new OrganizerProfileNotFoundException(),
                        404,
                        "not-found",
                        "Organizer profile was not found."));
    }

    private static JwtRequestPostProcessor adminJwt() {
        return jwt().jwt(j -> j.subject(ACTOR_ID.toString()))
                .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }

    private static JwtRequestPostProcessor attendeeJwt() {
        return jwt().jwt(j -> j.subject(ACTOR_ID.toString()))
                .authorities(new SimpleGrantedAuthority("ROLE_ATTENDEE"));
    }
}
