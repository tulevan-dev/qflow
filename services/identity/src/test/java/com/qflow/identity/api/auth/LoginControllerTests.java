package com.qflow.identity.api.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.qflow.identity.api.error.IdentityErrorController;
import com.qflow.identity.api.error.IdentityExceptionHandler;
import com.qflow.identity.application.result.AuthenticatedSession;
import com.qflow.identity.application.result.IssuedAccessToken;
import com.qflow.identity.application.usecase.auth.LoginUseCase;
import com.qflow.identity.application.usecase.auth.LogoutUseCase;
import com.qflow.identity.application.usecase.auth.RefreshTokenUseCase;
import com.qflow.identity.application.usecase.auth.RegisterUserUseCase;
import com.qflow.identity.domain.exception.InvalidCredentialsException;
import com.qflow.identity.infrastructure.observability.IdentityCorrelationFilter;
import com.qflow.identity.infrastructure.observability.RequestCorrelation;
import com.qflow.identity.support.SecuredWebSlice;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(AuthController.class)
@SecuredWebSlice
@Import({
    IdentityExceptionHandler.class,
    IdentityErrorController.class,
    IdentityCorrelationFilter.class
})
class LoginControllerTests {

    private static final String PATH = "/api/v1/auth/login";
    private static final String CORRELATION_ID = "5b21cb92-349e-4db8-8db1-7f6dbbe389ae";
    private static final String EMAIL = "member@example.com";
    private static final String PASSWORD = "controller-test password";
    private static final String ACCESS_TOKEN = "access.jwt.token";
    private static final String REFRESH_TOKEN = "refresh-token-value";
    private static final Instant NOW = Instant.parse("2026-12-16T12:00:00Z");
    private static final String VALIDATION_PROBLEM =
            "https://qflow.local/problems/validation-error";

    @Autowired private MockMvc mockMvc;
    @MockitoBean private RegisterUserUseCase registerUser;
    @MockitoBean private LoginUseCase login;
    @MockitoBean private RefreshTokenUseCase refreshToken;
    @MockitoBean private LogoutUseCase logout;

    @Test
    void returnsSessionBodyCookieAndNoStore() throws Exception {
        stubSuccess(PASSWORD, Duration.ofDays(7));

        login(credentials(EMAIL, PASSWORD))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().exists(HttpHeaders.SET_COOKIE))
                .andExpect(jsonPath("$", aMapWithSize(3)))
                .andExpect(jsonPath("$.accessToken").value(ACCESS_TOKEN))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(600))
                .andExpect(content().string(not(containsString(REFRESH_TOKEN))));

        verify(login).login(EMAIL, PASSWORD);
        verifyNoInteractions(registerUser);
    }

    @Test
    void setsHostOnlyRefreshCookieWithRequiredAttributes() throws Exception {
        stubSuccess(PASSWORD, Duration.ofDays(7));

        var response =
                login(credentials(EMAIL, PASSWORD))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse();

        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE))
                .singleElement()
                .asString()
                .startsWith("refresh_token=" + REFRESH_TOKEN + ";")
                .contains(
                        "Path=/api/v1/auth",
                        "Max-Age=604800",
                        "Secure",
                        "HttpOnly",
                        "SameSite=Strict")
                .doesNotContain("Domain=");
    }

    @Test
    void usesSessionTtlForCookieAndIgnoresIncomingRefreshCookie() throws Exception {
        stubSuccess(PASSWORD, Duration.ofSeconds(90));

        mockMvc.perform(
                        post(PATH)
                                .contentType(MediaType.APPLICATION_JSON)
                                .cookie(new Cookie("refresh_token", "old-refresh-token"))
                                .content(credentials(EMAIL, PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=90")))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString(REFRESH_TOKEN)))
                .andExpect(
                        header().string(
                                        HttpHeaders.SET_COOKIE,
                                        not(containsString("old-refresh-token"))));

        verify(login).login(EMAIL, PASSWORD);
    }

    @Test
    void invalidCredentialsReturnGeneric401() throws Exception {
        when(login.login(EMAIL, PASSWORD)).thenThrow(new InvalidCredentialsException());

        login(credentials(EMAIL, PASSWORD))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE))
                .andExpect(
                        jsonPath("$.type")
                                .value("https://qflow.local/problems/invalid-credentials"))
                .andExpect(jsonPath("$.title").value("Unauthorized"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.detail").value("Email or password is incorrect."))
                .andExpect(jsonPath("$.instance").value(PATH))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID))
                .andExpect(content().string(not(containsString(EMAIL))))
                .andExpect(content().string(not(containsString(PASSWORD))));
    }

    @ParameterizedTest
    @MethodSource("invalidCredentials")
    void invalidInputReturns400WithoutCallingUseCase(String body) throws Exception {
        login(body)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(jsonPath("$.type").value(VALIDATION_PROBLEM))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID))
                .andExpect(content().string(not(containsString(PASSWORD))))
                .andExpect(content().string(not(containsString("12345678901234"))))
                .andExpect(content().string(not(containsString("not-an-email"))));

        verifyNoInteractions(login);
    }

    @Test
    void passesPasswordUnchanged() throws Exception {
        String password = "  valid login password  ";
        stubSuccess(password, Duration.ofDays(7));

        login(credentials(EMAIL, password)).andExpect(status().isOk());

        verify(login).login(EMAIL, password);
    }

    @Test
    void unsupportedMediaTypeReturns415() throws Exception {
        mockMvc.perform(post(PATH).contentType(MediaType.TEXT_PLAIN).content("plain text"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().exists(RequestCorrelation.HEADER))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(
                        jsonPath("$.type")
                                .value("https://qflow.local/problems/unsupported-media-type"));

        verifyNoInteractions(login);
    }

    @Test
    void requestAndResponseToStringRedactCredentialsAndAccessToken() {
        assertThat(new LoginRequest(EMAIL, PASSWORD).toString()).doesNotContain(EMAIL, PASSWORD);
        assertThat(new SessionResponse(ACCESS_TOKEN, "Bearer", 600).toString())
                .doesNotContain(ACCESS_TOKEN);
    }

    private void stubSuccess(String password, Duration ttl) {
        var accessToken =
                new IssuedAccessToken(
                        ACCESS_TOKEN, "key-id", UUID.randomUUID(), NOW, NOW.plusSeconds(600), 600);
        when(login.login(EMAIL, password))
                .thenReturn(new AuthenticatedSession(accessToken, REFRESH_TOKEN, ttl));
    }

    private ResultActions login(String body) throws Exception {
        return mockMvc.perform(
                post(PATH)
                        .header(RequestCorrelation.HEADER, CORRELATION_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body));
    }

    private static Stream<String> invalidCredentials() {
        return Stream.of(
                """
                {"password":"controller-test password"}
                """,
                credentials("not-an-email", PASSWORD),
                """
                {"email":"member@example.com"}
                """,
                credentials(EMAIL, "12345678901234"),
                credentials(EMAIL, "a".repeat(73)),
                credentials(EMAIL, "\u20ac".repeat(25)),
                credentials("jos\u00e9@example.com", PASSWORD),
                "{",
                """
                {"email":"member@example.com","password":123456789012345}
                """,
                """
                {"email":123,"password":"controller-test password"}
                """);
    }

    private static String credentials(String email, String password) {
        return """
        {"email":"%s","password":"%s"}
        """
                .formatted(email, password);
    }
}
