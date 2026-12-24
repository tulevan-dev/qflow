package com.qflow.identity.api.admin;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.qflow.identity.api.error.IdentityErrorController;
import com.qflow.identity.api.error.IdentityExceptionHandler;
import com.qflow.identity.application.usecase.admin.ChangeUserStatusUseCase;
import com.qflow.identity.application.usecase.admin.ReplaceUserRolesUseCase;
import com.qflow.identity.domain.exception.LastActiveAdminException;
import com.qflow.identity.domain.exception.OrganizerRoleChangeException;
import com.qflow.identity.domain.exception.UserNotFoundException;
import com.qflow.identity.domain.user.Email;
import com.qflow.identity.domain.user.Role;
import com.qflow.identity.domain.user.User;
import com.qflow.identity.domain.user.UserStatus;
import com.qflow.identity.infrastructure.observability.IdentityCorrelationFilter;
import com.qflow.identity.infrastructure.observability.RequestCorrelation;
import com.qflow.identity.support.SecuredWebSlice;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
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

@WebMvcTest(AdminUserController.class)
@SecuredWebSlice
@Import({
    IdentityExceptionHandler.class,
    IdentityErrorController.class,
    IdentityCorrelationFilter.class
})
class AdminUserControllerTests {

    private static final UUID ACTOR_ID = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID TARGET_ID = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final String CORRELATION_ID = "5b21cb92-349e-4db8-8db1-7f6dbbe389ae";
    private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");
    private static final String ROLES_PATH = "/api/v1/admin/users/" + TARGET_ID + "/roles";
    private static final String STATUS_PATH = "/api/v1/admin/users/" + TARGET_ID + "/status";
    private static final String VALIDATION_PROBLEM =
            "https://qflow.local/problems/validation-error";

    @Autowired private MockMvc mockMvc;
    @Autowired private AdminUserController controller;
    @MockitoBean private ReplaceUserRolesUseCase replaceUserRoles;
    @MockitoBean private ChangeUserStatusUseCase changeUserStatus;

    @Test
    void adminReplacesRoles() throws Exception {
        User updated = user(UserStatus.ACTIVE, Set.of(Role.MODERATOR, Role.ATTENDEE));
        when(replaceUserRoles.replace(ACTOR_ID, TARGET_ID, Set.of(Role.MODERATOR, Role.ATTENDEE)))
                .thenReturn(updated);

        mockMvc.perform(
                        put(ROLES_PATH)
                                .with(adminJwt())
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"roles":["MODERATOR","ATTENDEE"]}
                                        """))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$", aMapWithSize(4)))
                .andExpect(jsonPath("$.id").value(TARGET_ID.toString()))
                .andExpect(jsonPath("$.email").value("target@example.com"))
                .andExpect(jsonPath("$.roles", contains("ATTENDEE", "MODERATOR")))
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        verify(replaceUserRoles)
                .replace(ACTOR_ID, TARGET_ID, Set.of(Role.MODERATOR, Role.ATTENDEE));
    }

    @Test
    void adminChangesStatus() throws Exception {
        User updated = user(UserStatus.LOCKED, Set.of(Role.ATTENDEE));
        when(changeUserStatus.change(ACTOR_ID, TARGET_ID, UserStatus.LOCKED)).thenReturn(updated);

        mockMvc.perform(
                        patch(STATUS_PATH)
                                .with(adminJwt())
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"status":"LOCKED"}
                                        """))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$", aMapWithSize(4)))
                .andExpect(jsonPath("$.id").value(TARGET_ID.toString()))
                .andExpect(jsonPath("$.email").value("target@example.com"))
                .andExpect(jsonPath("$.roles", contains("ATTENDEE")))
                .andExpect(jsonPath("$.status").value("LOCKED"));

        verify(changeUserStatus).change(ACTOR_ID, TARGET_ID, UserStatus.LOCKED);
    }

    @ParameterizedTest
    @MethodSource("attendeeForbiddenCases")
    void attendeeIsForbiddenBeforeValidation(HttpMethod method, String path, String body)
            throws Exception {
        mockMvc.perform(
                        MockMvcRequestBuilders.request(method, path)
                                .with(attendeeJwt())
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE))
                .andExpect(jsonPath("$.type").value("https://qflow.local/problems/forbidden"))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));

        verifyNoInteractions(replaceUserRoles, changeUserStatus);
    }

    private static Stream<Arguments> attendeeForbiddenCases() {
        return Stream.of(
                Arguments.of(
                        HttpMethod.PUT,
                        ROLES_PATH,
                        """
                        {"roles":["ADMIN"]}
                        """),
                Arguments.of(
                        HttpMethod.PUT,
                        ROLES_PATH,
                        """
                        {"roles":["SYSTEM"]}
                        """),
                Arguments.of(
                        HttpMethod.PUT,
                        "/api/v1/admin/users/not-a-uuid/roles",
                        """
                        {"roles":[]}
                        """),
                Arguments.of(
                        HttpMethod.PATCH,
                        STATUS_PATH,
                        """
                        {"status":"LOCKED"}
                        """),
                Arguments.of(
                        HttpMethod.PATCH,
                        STATUS_PATH,
                        """
                        {"status":"DELETED"}
                        """),
                Arguments.of(
                        HttpMethod.PATCH,
                        "/api/v1/admin/users/not-a-uuid/status",
                        """
                        {"status":0}
                        """));
    }

    @Test
    @WithMockUser(roles = "ATTENDEE")
    void methodSecurityBlocksDirectCall() {
        Jwt jwt =
                Jwt.withTokenValue("token")
                        .header("alg", "RS256")
                        .subject(ACTOR_ID.toString())
                        .issuedAt(NOW)
                        .expiresAt(NOW.plusSeconds(600))
                        .build();

        assertThatThrownBy(() ->
                        controller.replaceRoles(
                                jwt, TARGET_ID, new UpdateRolesRequest(List.of("ADMIN"))))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() ->
                        controller.changeStatus(jwt, TARGET_ID, new UpdateStatusRequest("LOCKED")))
                .isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(replaceUserRoles, changeUserStatus);
    }

    @Test
    void missingTokenReturns401() throws Exception {
        mockMvc.perform(
                        put(ROLES_PATH)
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"roles":["ATTENDEE"]}
                                        """))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(jsonPath("$.type").value("https://qflow.local/problems/invalid-token"))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));

        mockMvc.perform(
                        patch(STATUS_PATH)
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"status":"LOCKED"}
                                        """))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(jsonPath("$.type").value("https://qflow.local/problems/invalid-token"))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));

        verifyNoInteractions(replaceUserRoles, changeUserStatus);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"roles\":null}",
                "{\"roles\":[]}",
                "{\"roles\":[\"SYSTEM\"]}",
                "{\"roles\":[\"GUEST\"]}",
                "{\"roles\":[\"admin\"]}",
                "{\"roles\":[4]}",
                "{\"roles\":[null]}",
                "{\"roles\":[\"ADMIN\",\"ADMIN\"]}"
            })
    void invalidRolesReturn400(String body) throws Exception {
        mockMvc.perform(
                        put(ROLES_PATH)
                                .with(adminJwt())
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$.type").value(VALIDATION_PROBLEM))
                .andExpect(jsonPath("$.errors[0].field").isNotEmpty())
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));

        verifyNoInteractions(replaceUserRoles);
    }

    @ParameterizedTest
    @EnumSource(Role.class)
    void acceptsEveryRole(Role role) throws Exception {
        User updated = user(UserStatus.ACTIVE, Set.of(role));
        when(replaceUserRoles.replace(ACTOR_ID, TARGET_ID, Set.of(role))).thenReturn(updated);

        mockMvc.perform(
                        put(ROLES_PATH)
                                .with(adminJwt())
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"roles\":[\"" + role.name() + "\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles", contains(role.name())));

        verify(replaceUserRoles).replace(ACTOR_ID, TARGET_ID, Set.of(role));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"status\":null}",
                "{\"status\":\"DELETED\"}",
                "{\"status\":\"active\"}",
                "{\"status\":0}"
            })
    void invalidStatusReturns400(String body) throws Exception {
        mockMvc.perform(
                        patch(STATUS_PATH)
                                .with(adminJwt())
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$.type").value(VALIDATION_PROBLEM))
                .andExpect(jsonPath("$.errors[0].field").isNotEmpty())
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));

        verifyNoInteractions(changeUserStatus);
    }

    @Test
    void invalidUserIdReturns400() throws Exception {
        mockMvc.perform(
                        put("/api/v1/admin/users/not-a-uuid/roles")
                                .with(adminJwt())
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"roles":["ATTENDEE"]}
                                        """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$.type").value(VALIDATION_PROBLEM))
                .andExpect(jsonPath("$.title").value("Validation failed"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("userId"))
                .andExpect(jsonPath("$.errors[0].code").value("typeMismatch"))
                .andExpect(jsonPath("$.errors[0].message").value("Invalid value."))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));

        verifyNoInteractions(replaceUserRoles, changeUserStatus);
    }

    @ParameterizedTest
    @MethodSource("businessErrors")
    void mapsBusinessErrors(
            RuntimeException exception, int expectedStatus, String expectedType, String detail)
            throws Exception {
        when(replaceUserRoles.replace(any(), any(), any())).thenThrow(exception);

        mockMvc.perform(
                        put(ROLES_PATH)
                                .with(adminJwt())
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"roles":["ATTENDEE"]}
                                        """))
                .andExpect(status().is(expectedStatus))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$.type").value("https://qflow.local/problems/" + expectedType))
                .andExpect(jsonPath("$.status").value(expectedStatus))
                .andExpect(jsonPath("$.detail").value(detail))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));
    }

    private static Stream<Arguments> businessErrors() {
        return Stream.of(
                Arguments.of(new UserNotFoundException(), 404, "not-found", "User was not found."),
                Arguments.of(
                        new LastActiveAdminException(),
                        409,
                        "invalid-state-transition",
                        "At least one active ADMIN is required."),
                Arguments.of(
                        new OrganizerRoleChangeException(),
                        409,
                        "invalid-state-transition",
                        "ORGANIZER can only be changed through organizer approval."));
    }

    @Test
    void nonJsonBodyReturns415() throws Exception {
        mockMvc.perform(
                        put(ROLES_PATH)
                                .with(adminJwt())
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.TEXT_PLAIN)
                                .content("plain text"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(
                        jsonPath("$.type")
                                .value("https://qflow.local/problems/unsupported-media-type"));

        mockMvc.perform(
                        patch(STATUS_PATH)
                                .with(adminJwt())
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .contentType(MediaType.TEXT_PLAIN)
                                .content("plain text"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(
                        jsonPath("$.type")
                                .value("https://qflow.local/problems/unsupported-media-type"));

        verifyNoInteractions(replaceUserRoles, changeUserStatus);
    }

    private static JwtRequestPostProcessor adminJwt() {
        return jwt().jwt(j -> j.subject(ACTOR_ID.toString()))
                .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }

    private static JwtRequestPostProcessor attendeeJwt() {
        return jwt().jwt(j -> j.subject(ACTOR_ID.toString()))
                .authorities(new SimpleGrantedAuthority("ROLE_ATTENDEE"));
    }

    private static User user(UserStatus status, Set<Role> roles) {
        return new User(
                TARGET_ID,
                Email.of("target@example.com"),
                "$2a$12$secret-hash",
                status,
                roles,
                0,
                null,
                NOW,
                NOW,
                null);
    }
}
