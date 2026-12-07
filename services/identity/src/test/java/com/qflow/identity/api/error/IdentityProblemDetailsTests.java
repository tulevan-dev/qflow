package com.qflow.identity.api.error;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.qflow.identity.api.validation.ValidEmail;
import com.qflow.identity.api.validation.ValidPassword;
import com.qflow.identity.infrastructure.observability.IdentityCorrelationFilter;
import com.qflow.identity.infrastructure.observability.RequestCorrelation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageNotWritableException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@WebMvcTest(controllers = IdentityProblemDetailsTests.TestController.class)
@Import({
    IdentityProblemDetailsTests.TestController.class,
    IdentityExceptionHandler.class,
    IdentityErrorController.class,
    IdentityCorrelationFilter.class
})
class IdentityProblemDetailsTests {

    private static final String HEADER = RequestCorrelation.HEADER;
    private static final String CORRELATION_ID = "5b21cb92-349e-4db8-8db1-7f6dbbe389ae";

    @Autowired private MockMvc mockMvc;

    @Test
    void returnsJakartaValidationMessagesInProblemDetailsWithoutLeakingInputs() throws Exception {
        String body =
                """
                {"email":"bad-email","password":"too-short"}
                """;

        var result =
                mockMvc.perform(
                                post("/test/credentials")
                                        .header(HEADER, CORRELATION_ID)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body))
                        .andExpect(status().isBadRequest())
                        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                        .andExpect(header().string(HEADER, CORRELATION_ID))
                        .andExpect(
                                jsonPath("$.type")
                                        .value("https://qflow.local/problems/validation-error"))
                        .andExpect(jsonPath("$.title").value("Validation failed"))
                        .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID))
                        .andExpect(jsonPath("$.errors.length()").value(2))
                        .andReturn();

        String responseBody = result.getResponse().getContentAsString();
        assertThat(responseBody)
                .contains("well-formed email address")
                .contains("15 code points")
                .doesNotContain("bad-email")
                .doesNotContain("too-short");
    }

    @Test
    void returnsBadRequestProblemDetailsForMalformedJson() throws Exception {
        mockMvc.perform(
                        post("/test/credentials")
                                .header(HEADER, "invalid-uuid")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{not-json"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(
                        jsonPath("$.type").value("https://qflow.local/problems/validation-error"))
                .andExpect(jsonPath("$.detail").value("Request body is missing or malformed JSON."))
                .andExpect(result -> {
                    String headerId = result.getResponse().getHeader(HEADER);
                    assertThat(UUID.fromString(headerId).toString()).isEqualTo(headerId);
                    jsonPath("$.correlationId").value(headerId).match(result);
                });
    }

    @Test
    void mapsUniqueEmailConstraintViolationToConflictProblemDetails() throws Exception {
        mockMvc.perform(get("/test/email-conflict").header(HEADER, CORRELATION_ID))
                .andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(HEADER, CORRELATION_ID))
                .andExpect(
                        jsonPath("$.type")
                                .value("https://qflow.local/problems/email-already-registered"))
                .andExpect(jsonPath("$.title").value("Conflict"))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));
    }

    @Test
    void masksUnexpectedServerErrorsSafely() throws Exception {
        var result =
                mockMvc.perform(get("/test/unexpected").header(HEADER, CORRELATION_ID))
                        .andExpect(status().isInternalServerError())
                        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                        .andExpect(header().string(HEADER, CORRELATION_ID))
                        .andExpect(
                                jsonPath("$.detail")
                                        .value("The server could not complete the request."))
                        .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID))
                        .andReturn();

        assertThat(result.getResponse().getContentAsString())
                .doesNotContain("SELECT", "users", "IllegalStateException");
    }

    @Test
    void keepsProblemContractWhenSpringSuppliesServerErrorBody() throws Exception {
        mockMvc.perform(get("/test/not-writable").header(HEADER, CORRELATION_ID))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(HEADER, CORRELATION_ID))
                .andExpect(
                        jsonPath("$.type")
                                .value("https://qflow.local/problems/internal-server-error"))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID));
    }

    @RestController
    static class TestController {

        @PostMapping("/test/credentials")
        void credentials(@Valid @RequestBody CredentialsPayload payload) {}

        @GetMapping("/test/email-conflict")
        void emailConflict() {
            throw new DataIntegrityViolationException(
                    "duplicate key value violates unique constraint \"ux_users_email_lower\"");
        }

        @GetMapping("/test/not-writable")
        void notWritable() {
            throw new HttpMessageNotWritableException("Could not write response");
        }

        @GetMapping("/test/unexpected")
        void unexpected() {
            throw new IllegalStateException("SELECT * FROM users");
        }
    }

    record CredentialsPayload(
            @NotBlank @ValidEmail String email, @NotNull @ValidPassword String password) {}
}
