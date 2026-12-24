package com.qflow.identity.api.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.qflow.identity.api.error.IdentityErrorController;
import com.qflow.identity.api.error.IdentityExceptionHandler;
import com.qflow.identity.application.usecase.auth.LoginUseCase;
import com.qflow.identity.application.usecase.auth.LogoutUseCase;
import com.qflow.identity.application.usecase.auth.RefreshTokenUseCase;
import com.qflow.identity.application.usecase.auth.RegisterUserUseCase;
import com.qflow.identity.infrastructure.observability.IdentityCorrelationFilter;
import com.qflow.identity.infrastructure.observability.RequestCorrelation;
import com.qflow.identity.support.SecuredWebSlice;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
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
class LogoutControllerTests {

    private static final String PATH = "/api/v1/auth/logout";
    private static final String ORIGIN = "http://localhost:3000";
    private static final String CSRF_HEADER = "X-QFlow-CSRF";
    private static final String CORRELATION_ID = "5b21cb92-349e-4db8-8db1-7f6dbbe389ae";
    private static final String OLD_REFRESH_TOKEN = "old-refresh-token-value";

    @Autowired private MockMvc mockMvc;
    @MockitoBean private RegisterUserUseCase registerUser;
    @MockitoBean private LoginUseCase login;
    @MockitoBean private RefreshTokenUseCase refreshToken;
    @MockitoBean private LogoutUseCase logout;

    @Test
    void returns204AndClearsCookie() throws Exception {
        var response =
                mockMvc.perform(
                                logoutRequest()
                                        .cookie(new Cookie("refresh_token", OLD_REFRESH_TOKEN)))
                        .andExpect(status().isNoContent())
                        .andExpect(content().bytes(new byte[0]))
                        .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                        .andReturn()
                        .getResponse();

        assertClearedCookie(response);
        verify(logout).logout(OLD_REFRESH_TOKEN);
        verifyNoInteractions(registerUser, login, refreshToken);
    }

    @Test
    void missingCookieAlsoReturns204AndClearsCookie() throws Exception {
        var response =
                mockMvc.perform(logoutRequest())
                        .andExpect(status().isNoContent())
                        .andExpect(content().bytes(new byte[0]))
                        .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                        .andReturn()
                        .getResponse();

        assertClearedCookie(response);
        verify(logout).logout(null);
        verifyNoInteractions(registerUser, login, refreshToken);
    }

    @ParameterizedTest
    @ValueSource(strings = {"%zz", "%", "abc%4", "%41bc"})
    void percentSequencesReachUseCaseUndecoded(String cookieValue) throws Exception {
        var response =
                mockMvc.perform(logoutRequest().cookie(new Cookie("refresh_token", cookieValue)))
                        .andExpect(status().isNoContent())
                        .andExpect(content().bytes(new byte[0]))
                        .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                        .andReturn()
                        .getResponse();

        assertClearedCookie(response);
        verify(logout).logout(cookieValue);
    }

    @Test
    void ignoresAcceptHeaderAndBody() throws Exception {
        var response =
                mockMvc.perform(
                                logoutRequest()
                                        .cookie(new Cookie("refresh_token", OLD_REFRESH_TOKEN))
                                        .accept(MediaType.TEXT_HTML)
                                        .contentType(MediaType.TEXT_PLAIN)
                                        .content("ignored body"))
                        .andExpect(status().isNoContent())
                        .andExpect(content().bytes(new byte[0]))
                        .andReturn()
                        .getResponse();

        assertClearedCookie(response);
        verify(logout).logout(OLD_REFRESH_TOKEN);
    }

    @Test
    void getIsNotAllowed() throws Exception {
        mockMvc.perform(
                        get(PATH)
                                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                                .cookie(new Cookie("refresh_token", OLD_REFRESH_TOKEN)))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID));

        verifyNoInteractions(logout);
    }

    @Test
    void failureReturns500AndKeepsCookie() throws Exception {
        doThrow(new IllegalStateException("db down")).when(logout).logout(OLD_REFRESH_TOKEN);

        mockMvc.perform(logoutRequest().cookie(new Cookie("refresh_token", OLD_REFRESH_TOKEN)))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(RequestCorrelation.HEADER, CORRELATION_ID))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.instance").value(PATH))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID))
                .andExpect(content().string(not(containsString("db down"))));
    }

    private static void assertClearedCookie(MockHttpServletResponse response) {
        assertThat(response.getHeaders(HttpHeaders.SET_COOKIE))
                .singleElement()
                .asString()
                .startsWith("refresh_token=;")
                .contains("Path=/api/v1/auth", "Max-Age=0", "Secure", "HttpOnly", "SameSite=Strict")
                .doesNotContain("Domain=");
    }

    private MockHttpServletRequestBuilder logoutRequest() {
        return post(PATH)
                .header(RequestCorrelation.HEADER, CORRELATION_ID)
                .header(HttpHeaders.ORIGIN, ORIGIN)
                .header(CSRF_HEADER, "1");
    }
}
