package com.qflow.identity.api.user;

import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.contains;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.qflow.identity.api.error.IdentityErrorController;
import com.qflow.identity.api.error.IdentityExceptionHandler;
import com.qflow.identity.application.usecase.user.GetCurrentUserUseCase;
import com.qflow.identity.domain.exception.AccountUnavailableException;
import com.qflow.identity.domain.user.Email;
import com.qflow.identity.domain.user.Role;
import com.qflow.identity.domain.user.User;
import com.qflow.identity.domain.user.UserStatus;
import com.qflow.identity.infrastructure.observability.IdentityCorrelationFilter;
import com.qflow.identity.infrastructure.observability.RequestCorrelation;
import com.qflow.identity.support.SecuredWebSlice;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(UserController.class)
@SecuredWebSlice
@Import({
    IdentityExceptionHandler.class,
    IdentityErrorController.class,
    IdentityCorrelationFilter.class
})
class UserControllerTests {

    private static final String PATH = "/api/v1/users/me";
    private static final UUID USER_ID = UUID.fromString("4d8f29e0-90b7-4a9a-8db0-1a953b2c4e12");
    private static final String CORRELATION_ID = "5b21cb92-349e-4db8-8db1-7f6dbbe389ae";
    private static final Instant NOW = Instant.parse("2026-12-23T12:00:00Z");

    @Autowired private MockMvc mockMvc;
    @MockitoBean private GetCurrentUserUseCase getCurrentUser;

    @Test
    void returnsCurrentUser() throws Exception {
        User user =
                new User(
                        USER_ID,
                        Email.of("member@example.com"),
                        "$2a$12$secret-hash",
                        UserStatus.LOCKED,
                        Set.of(Role.MODERATOR, Role.ATTENDEE),
                        0,
                        null,
                        NOW,
                        NOW,
                        null);
        when(getCurrentUser.get(USER_ID)).thenReturn(user);

        mockMvc.perform(
                        get(PATH)
                                .with(jwt().jwt(j -> j.subject(USER_ID.toString())))
                                .header(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$", aMapWithSize(4)))
                .andExpect(jsonPath("$.id").value(USER_ID.toString()))
                .andExpect(jsonPath("$.email").value("member@example.com"))
                .andExpect(jsonPath("$.roles", contains("ATTENDEE", "MODERATOR")))
                .andExpect(jsonPath("$.status").value("LOCKED"));

        verify(getCurrentUser).get(USER_ID);
    }

    @Test
    void unavailableAccountReturns401() throws Exception {
        when(getCurrentUser.get(USER_ID)).thenThrow(new AccountUnavailableException());

        mockMvc.perform(
                        get(PATH)
                                .with(jwt().jwt(j -> j.subject(USER_ID.toString())))
                                .header(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(
                        header().string(
                                        HttpHeaders.WWW_AUTHENTICATE,
                                        "Bearer error=\"invalid_token\""))
                .andExpect(jsonPath("$.type").value("https://qflow.local/problems/invalid-token"))
                .andExpect(jsonPath("$.title").value("Unauthorized"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.detail").value("Access token is missing or invalid."))
                .andExpect(jsonPath("$.instance").value(PATH))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));
    }
}
