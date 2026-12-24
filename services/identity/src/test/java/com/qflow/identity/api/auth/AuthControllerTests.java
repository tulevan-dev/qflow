package com.qflow.identity.api.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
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
import com.qflow.identity.domain.exception.EmailAlreadyRegisteredException;
import com.qflow.identity.domain.user.Email;
import com.qflow.identity.domain.user.User;
import com.qflow.identity.infrastructure.observability.IdentityCorrelationFilter;
import com.qflow.identity.infrastructure.observability.RequestCorrelation;
import com.qflow.identity.support.SecuredWebSlice;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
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
class AuthControllerTests {

    private static final String PATH = "/api/v1/auth/register";
    private static final String HEADER = RequestCorrelation.HEADER;
    private static final String VALIDATION_PROBLEM =
            "https://qflow.local/problems/validation-error";
    private static final String EMAIL = "registration-http@example.com";
    private static final String PASSWORD = "controller-test password";
    private static final String HASH = "$2a$12$secret-test-hash";
    private static final UUID ID = UUID.fromString("5e738e2f-9179-4be4-93b1-3c5bae850301");
    private static final Instant NOW = Instant.parse("2026-12-04T08:00:00Z");

    @Autowired private MockMvc mockMvc;
    @MockitoBean private RegisterUserUseCase registerUser;
    @MockitoBean private LoginUseCase login;
    @MockitoBean private RefreshTokenUseCase refreshToken;
    @MockitoBean private LogoutUseCase logout;

    @Test
    void returns201WithIdEmailRolesAndNoHash() throws Exception {
        stubSuccess(EMAIL);

        register(credentials(EMAIL, PASSWORD))
                .andExpect(status().isCreated())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(header().exists(HEADER))
                .andExpect(jsonPath("$.id").value(ID.toString()))
                .andExpect(jsonPath("$.email").value(EMAIL))
                .andExpect(jsonPath("$.roles", contains("ATTENDEE")))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(content().string(not(containsString(HASH))));
    }

    @Test
    void passesOnlyEmailAndPasswordToUseCase() throws Exception {
        stubSuccess(EMAIL);

        register(
                        """
                        {"email":"%s","password":"%s","roles":["ADMIN"]}
                        """
                                .formatted(EMAIL, PASSWORD))
                .andExpect(status().isCreated());

        verify(registerUser).register(EMAIL, PASSWORD);
    }

    @Test
    void conflictProblemDoesNotEchoEmail() throws Exception {
        when(registerUser.register(EMAIL, PASSWORD))
                .thenThrow(new EmailAlreadyRegisteredException());

        register(credentials(EMAIL, PASSWORD))
                .andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().exists(HEADER))
                .andExpect(
                        jsonPath("$.type")
                                .value("https://qflow.local/problems/email-already-registered"))
                .andExpect(content().string(not(containsString(EMAIL))));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                """
                {"email":"not-an-email","password":"controller-test password"}
                """,
                """
                {"email":"registration-http@example.com","password":"12345678901234"}
                """,
                """
                {"password":"controller-test password"}
                """,
                """
                {"email":"registration-http@example.com"}
                """,
                """
                {"email":null,"password":"controller-test password"}
                """,
                """
                {"email":"josé@example.com","password":"controller-test password"}
                """
            })
    void rejectsInvalidInputWith400ValidationProblem(String body) throws Exception {
        expectFieldValidationError(body);
        verifyNoInteractions(registerUser);
    }

    @Test
    void rejectsPasswordOver72Utf8Bytes() throws Exception {
        expectFieldValidationError(credentials(EMAIL, "\u20ac".repeat(25)));
        verifyNoInteractions(registerUser);
    }

    @Test
    void acceptsEmailAt254AndRejects255Chars() throws Exception {
        String prefix = "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + ".";
        String longestValid = prefix + "d".repeat(57) + ".com";
        String tooLong = prefix + "d".repeat(58) + ".com";
        assertThat(longestValid).hasSize(254);
        assertThat(tooLong).hasSize(255);
        stubSuccess(longestValid);

        register(credentials(longestValid, PASSWORD)).andExpect(status().isCreated());
        expectFieldValidationError(credentials(tooLong, PASSWORD));

        verify(registerUser).register(longestValid, PASSWORD);
        verifyNoMoreInteractions(registerUser);
    }

    @Test
    void validationProblemDoesNotEchoPassword() throws Exception {
        String rejectedPassword = "private-short";
        expectFieldValidationError(credentials(EMAIL, rejectedPassword))
                .andExpect(content().string(not(containsString(rejectedPassword))));
    }

    @Test
    void rejectsNumericPasswordWith400ValidationProblem() throws Exception {
        when(registerUser.register(EMAIL, "123456789012345"))
                .thenReturn(User.register(ID, Email.of(EMAIL), HASH, NOW));

        register(
                        """
                        {"email":"%s","password":123456789012345}
                        """
                                .formatted(EMAIL))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().exists(HEADER))
                .andExpect(jsonPath("$.type").value(VALIDATION_PROBLEM))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());
        verifyNoInteractions(registerUser);
    }

    @Test
    void malformedJsonReturns400() throws Exception {
        register("{")
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().exists(HEADER))
                .andExpect(jsonPath("$.type").value(VALIDATION_PROBLEM));
        verifyNoInteractions(registerUser);
    }

    @Test
    void nonJsonContentTypeReturns415() throws Exception {
        mockMvc.perform(post(PATH).contentType(MediaType.TEXT_PLAIN).content("plain text"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().exists(HEADER))
                .andExpect(
                        jsonPath("$.type")
                                .value("https://qflow.local/problems/unsupported-media-type"));
        verifyNoInteractions(registerUser);
    }

    private void stubSuccess(String email) {
        when(registerUser.register(email, PASSWORD))
                .thenReturn(User.register(ID, Email.of(email), HASH, NOW));
    }

    private ResultActions expectFieldValidationError(String body) throws Exception {
        return register(body)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().exists(HEADER))
                .andExpect(jsonPath("$.type").value(VALIDATION_PROBLEM))
                .andExpect(jsonPath("$.errors[0].field").isNotEmpty());
    }

    private ResultActions register(String body) throws Exception {
        return mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String credentials(String email, String password) {
        return """
        {"email":"%s","password":"%s"}
        """
                .formatted(email, password);
    }
}
