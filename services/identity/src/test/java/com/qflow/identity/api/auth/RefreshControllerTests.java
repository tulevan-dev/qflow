package com.qflow.identity.api.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.times;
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
import com.qflow.identity.domain.exception.InvalidRefreshTokenException;
import com.qflow.identity.infrastructure.observability.IdentityCorrelationFilter;
import com.qflow.identity.infrastructure.observability.RequestCorrelation;
import com.qflow.identity.support.SecuredWebSlice;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(AuthController.class)
@SecuredWebSlice
@Import({
    IdentityExceptionHandler.class,
    IdentityErrorController.class,
    IdentityCorrelationFilter.class
})
class RefreshControllerTests {

    private static final String PATH = "/api/v1/auth/refresh";
    private static final String ORIGIN = "http://localhost:3000";
    private static final String CSRF_HEADER = "X-QFlow-CSRF";
    private static final String CORRELATION_ID = "5b21cb92-349e-4db8-8db1-7f6dbbe389ae";
    private static final String OLD_REFRESH_TOKEN = "old-refresh-token-value";
    private static final String NEW_REFRESH_TOKEN = "new-refresh-token-value";
    private static final String ACCESS_TOKEN = "rotated.access.jwt";
    private static final Instant NOW = Instant.parse("2026-12-17T12:00:00Z");

    @Autowired private MockMvc mockMvc;
    @MockitoBean private RegisterUserUseCase registerUser;
    @MockitoBean private LoginUseCase login;
    @MockitoBean private RefreshTokenUseCase refreshToken;
    @MockitoBean private LogoutUseCase logout;

    @Test
    void returnsSessionAndRotatedCookie() throws Exception {
        stubSuccess(OLD_REFRESH_TOKEN, Duration.ofDays(7));

        var response =
                mockMvc.perform(
                                refreshRequest()
                                        .cookie(new Cookie("refresh_token", OLD_REFRESH_TOKEN)))
                        .andExpect(status().isOk())
                        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                        .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                        .andExpect(jsonPath("$", aMapWithSize(3)))
                        .andExpect(jsonPath("$.accessToken").value(ACCESS_TOKEN))
                        .andExpect(jsonPath("$.tokenType").value("Bearer"))
                        .andExpect(jsonPath("$.expiresIn").value(600))
                        .andExpect(content().string(not(containsString(NEW_REFRESH_TOKEN))))
                        .andExpect(content().string(not(containsString(OLD_REFRESH_TOKEN))))
                        .andReturn()
                        .getResponse();

        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE))
                .singleElement()
                .asString()
                .startsWith("refresh_token=" + NEW_REFRESH_TOKEN + ";")
                .contains(
                        "Path=/api/v1/auth",
                        "Max-Age=604800",
                        "Secure",
                        "HttpOnly",
                        "SameSite=Strict")
                .doesNotContain("Domain=");

        verify(refreshToken).refresh(OLD_REFRESH_TOKEN);
        verifyNoInteractions(registerUser, login);
    }

    @Test
    void usesRemainingLifetimeForMaxAge() throws Exception {
        stubSuccess(OLD_REFRESH_TOKEN, Duration.ofSeconds(90));

        var response =
                mockMvc.perform(
                                refreshRequest()
                                        .cookie(new Cookie("refresh_token", OLD_REFRESH_TOKEN)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse();

        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE))
                .singleElement()
                .asString()
                .contains("Max-Age=90");
    }

    @Test
    void missingCookieReachesUseCaseAsNull() throws Exception {
        when(refreshToken.refresh(null)).thenThrow(new InvalidRefreshTokenException());

        mockMvc.perform(refreshRequest()).andExpect(status().isUnauthorized());

        verify(refreshToken).refresh(null);
    }

    @Test
    void invalidRefreshTokenReturns401AndClearsCookie() throws Exception {
        when(refreshToken.refresh(OLD_REFRESH_TOKEN)).thenThrow(new InvalidRefreshTokenException());

        var response =
                mockMvc.perform(
                                refreshRequest()
                                        .cookie(new Cookie("refresh_token", OLD_REFRESH_TOKEN)))
                        .andExpect(status().isUnauthorized())
                        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                        .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                        .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE))
                        .andExpect(
                                jsonPath("$.type")
                                        .value(
                                                "https://qflow.local/problems/refresh-token-invalid"))
                        .andExpect(jsonPath("$.title").value("Unauthorized"))
                        .andExpect(jsonPath("$.status").value(401))
                        .andExpect(
                                jsonPath("$.detail").value("Refresh token is invalid or expired."))
                        .andExpect(jsonPath("$.instance").value(PATH))
                        .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID))
                        .andExpect(content().string(not(containsString(OLD_REFRESH_TOKEN))))
                        .andReturn()
                        .getResponse();

        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE))
                .singleElement()
                .asString()
                .startsWith("refresh_token=;")
                .contains("Path=/api/v1/auth", "Max-Age=0", "Secure", "HttpOnly", "SameSite=Strict")
                .doesNotContain("Domain=");
    }

    @ParameterizedTest
    @ValueSource(strings = {"%zz", "%", "abc%4", "%41bc"})
    void percentSequencesReachUseCaseUndecoded(String cookieValue) throws Exception {
        when(refreshToken.refresh(cookieValue)).thenThrow(new InvalidRefreshTokenException());

        var response =
                mockMvc.perform(refreshRequest().cookie(new Cookie("refresh_token", cookieValue)))
                        .andExpect(status().isUnauthorized())
                        .andExpect(
                                jsonPath("$.type")
                                        .value(
                                                "https://qflow.local/problems/refresh-token-invalid"))
                        .andReturn()
                        .getResponse();

        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE))
                .singleElement()
                .asString()
                .startsWith("refresh_token=;")
                .contains("Max-Age=0");
        verify(refreshToken).refresh(cookieValue);
    }

    @Test
    void acceptsAnyContentTypeAndIgnoresBody() throws Exception {
        stubSuccess(OLD_REFRESH_TOKEN, Duration.ofDays(7));

        mockMvc.perform(
                        refreshRequest()
                                .cookie(new Cookie("refresh_token", OLD_REFRESH_TOKEN))
                                .contentType(MediaType.TEXT_PLAIN)
                                .content("ignored body"))
                .andExpect(status().isOk());

        mockMvc.perform(refreshRequest().cookie(new Cookie("refresh_token", OLD_REFRESH_TOKEN)))
                .andExpect(status().isOk());

        verify(refreshToken, times(2)).refresh(OLD_REFRESH_TOKEN);
    }

    private void stubSuccess(String cookieValue, Duration ttl) {
        var accessToken =
                new IssuedAccessToken(
                        ACCESS_TOKEN, "key-id", UUID.randomUUID(), NOW, NOW.plusSeconds(600), 600);
        when(refreshToken.refresh(cookieValue))
                .thenReturn(new AuthenticatedSession(accessToken, NEW_REFRESH_TOKEN, ttl));
    }

    private MockHttpServletRequestBuilder refreshRequest() {
        return post(PATH)
                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                .header(HttpHeaders.ORIGIN, ORIGIN)
                .header(CSRF_HEADER, "1");
    }
}
