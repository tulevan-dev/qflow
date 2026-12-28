package com.qflow.identity.api.error;

import com.qflow.identity.api.auth.RefreshTokenCookie;
import com.qflow.identity.domain.exception.AccountUnavailableException;
import com.qflow.identity.domain.exception.EmailAlreadyRegisteredException;
import com.qflow.identity.domain.exception.InvalidCredentialsException;
import com.qflow.identity.domain.exception.InvalidRefreshTokenException;
import com.qflow.identity.domain.exception.LastActiveAdminException;
import com.qflow.identity.domain.exception.OrganizerProfileNotFoundException;
import com.qflow.identity.domain.exception.OrganizerProfileStateException;
import com.qflow.identity.domain.exception.OrganizerRoleChangeException;
import com.qflow.identity.domain.exception.OrganizerSelfApprovalException;
import com.qflow.identity.domain.exception.UserNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Translates Bean Validation, malformed JSON, domain, and unexpected exceptions into RFC 9457
 * {@link ProblemDetail} responses without leaking sensitive values or internals.
 */
@RestControllerAdvice
public class IdentityExceptionHandler extends ResponseEntityExceptionHandler {

    private static final String EMAIL_UNIQUE_INDEX = "ux_users_email_lower";
    private static final String TOKEN_EXPIRED_ERROR = "token_expired";

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<Object> handleAuthentication(
            AuthenticationException ex, WebRequest request) {
        HttpHeaders headers = new HttpHeaders();
        if (isExpiredOnly(ex)) {
            headers.set(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\"");
            return createProblem(
                    HttpStatus.UNAUTHORIZED,
                    "token-expired",
                    "Access token has expired.",
                    headers,
                    ex,
                    request);
        }
        String challenge =
                ex instanceof OAuth2AuthenticationException
                        ? "Bearer error=\"invalid_token\""
                        : "Bearer";
        headers.set(HttpHeaders.WWW_AUTHENTICATE, challenge);
        return createProblem(
                HttpStatus.UNAUTHORIZED,
                "invalid-token",
                "Access token is missing or invalid.",
                headers,
                ex,
                request);
    }

    @ExceptionHandler(AccountUnavailableException.class)
    public ResponseEntity<Object> handleAccountUnavailable(
            AccountUnavailableException ex, WebRequest request) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\"");
        return createProblem(
                HttpStatus.UNAUTHORIZED,
                "invalid-token",
                "Access token is missing or invalid.",
                headers,
                ex,
                request);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Object> handleAccessDenied(AccessDeniedException ex, WebRequest request) {
        return createProblem(
                HttpStatus.FORBIDDEN,
                "forbidden",
                "You do not have permission to perform this operation.",
                HttpHeaders.EMPTY,
                ex,
                request);
    }

    @ExceptionHandler(OrganizerSelfApprovalException.class)
    public ResponseEntity<Object> handleOrganizerSelfApproval(
            OrganizerSelfApprovalException ex, WebRequest request) {
        return createProblem(
                HttpStatus.FORBIDDEN, "forbidden", ex.getMessage(), HttpHeaders.EMPTY, ex, request);
    }

    @ExceptionHandler({UserNotFoundException.class, OrganizerProfileNotFoundException.class})
    public ResponseEntity<Object> handleNotFound(RuntimeException ex, WebRequest request) {
        return createProblem(
                HttpStatus.NOT_FOUND, "not-found", ex.getMessage(), HttpHeaders.EMPTY, ex, request);
    }

    @ExceptionHandler({
        LastActiveAdminException.class,
        OrganizerRoleChangeException.class,
        OrganizerProfileStateException.class
    })
    public ResponseEntity<Object> handleStateTransitionConflict(
            RuntimeException ex, WebRequest request) {
        return createProblem(
                HttpStatus.CONFLICT,
                "invalid-state-transition",
                ex.getMessage(),
                HttpHeaders.EMPTY,
                ex,
                request);
    }

    @ExceptionHandler(EmailAlreadyRegisteredException.class)
    public ResponseEntity<Object> handleEmailAlreadyRegistered(
            EmailAlreadyRegisteredException ex, WebRequest request) {
        return createProblem(
                HttpStatus.CONFLICT,
                "email-already-registered",
                "An account with this email already exists.",
                HttpHeaders.EMPTY,
                ex,
                request);
    }

    @ExceptionHandler(InvalidCredentialsException.class)
    public ResponseEntity<Object> handleInvalidCredentials(
            InvalidCredentialsException ex, WebRequest request) {
        return createProblem(
                HttpStatus.UNAUTHORIZED,
                "invalid-credentials",
                "Email or password is incorrect.",
                HttpHeaders.EMPTY,
                ex,
                request);
    }

    @ExceptionHandler(InvalidRefreshTokenException.class)
    public ResponseEntity<Object> handleInvalidRefreshToken(
            InvalidRefreshTokenException ex, WebRequest request) {
        HttpHeaders headers = new HttpHeaders();
        headers.setCacheControl(CacheControl.noStore());
        headers.add(HttpHeaders.SET_COOKIE, RefreshTokenCookie.clear().toString());
        return createProblem(
                HttpStatus.UNAUTHORIZED,
                "refresh-token-invalid",
                "Refresh token is invalid or expired.",
                headers,
                ex,
                request);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public @Nullable ResponseEntity<Object> handleDataIntegrityViolation(
            DataIntegrityViolationException ex, WebRequest request) {
        if (referencesConstraint(ex, EMAIL_UNIQUE_INDEX)) {
            return createProblem(
                    HttpStatus.CONFLICT,
                    "email-already-registered",
                    "An account with this email already exists.",
                    HttpHeaders.EMPTY,
                    ex,
                    request);
        }
        return handleExceptionInternal(
                ex, null, HttpHeaders.EMPTY, HttpStatus.INTERNAL_SERVER_ERROR, request);
    }

    @ExceptionHandler(Exception.class)
    public @Nullable ResponseEntity<Object> handleUnexpectedException(
            Exception ex, WebRequest request) {
        if (ex instanceof ErrorResponse error) {
            return handleExceptionInternal(
                    ex, null, error.getHeaders(), error.getStatusCode(), request);
        }
        ResponseStatus annotation =
                AnnotatedElementUtils.findMergedAnnotation(ex.getClass(), ResponseStatus.class);
        HttpStatus status =
                annotation != null ? annotation.code() : HttpStatus.INTERNAL_SERVER_ERROR;
        return handleExceptionInternal(ex, null, HttpHeaders.EMPTY, status, request);
    }

    @Override
    protected @Nullable ResponseEntity<Object> handleExceptionInternal(
            Exception ex,
            @Nullable Object body,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        HttpServletRequest servletRequest = ((ServletWebRequest) request).getRequest();
        // Spring may supply its own body, which lacks the correlation ID and can echo input.
        ProblemDetail problem =
                IdentityProblemDetails.create(
                        status, servletRequest.getRequestURI(), servletRequest);
        if (status.value() == 400) {
            populateBadRequestDetails(ex, problem);
        }
        if (status.is5xxServerError()) {
            logger.error(
                    "Identity request failed, correlationId="
                            + problem.getProperties().get("correlationId"),
                    ex);
        }
        return super.handleExceptionInternal(
                ex,
                problem,
                IdentityProblemDetails.headers(headers, servletRequest),
                status,
                request);
    }

    private ResponseEntity<Object> createProblem(
            HttpStatus status,
            String slug,
            String detail,
            HttpHeaders extraHeaders,
            Exception ex,
            WebRequest request) {
        HttpServletRequest servletRequest = ((ServletWebRequest) request).getRequest();
        ProblemDetail problem =
                IdentityProblemDetails.create(
                        status, servletRequest.getRequestURI(), servletRequest);
        problem.setType(IdentityProblemDetails.problemUri(slug));
        problem.setTitle(status.getReasonPhrase());
        problem.setDetail(detail);
        return super.handleExceptionInternal(
                ex,
                problem,
                IdentityProblemDetails.headers(extraHeaders, servletRequest),
                status,
                request);
    }

    private void populateBadRequestDetails(Exception ex, ProblemDetail problem) {
        if (ex instanceof HttpMessageNotReadableException) {
            problem.setType(IdentityProblemDetails.problemUri("validation-error"));
            problem.setTitle("Validation failed");
            problem.setDetail("Request body is missing or malformed JSON.");
            return;
        }
        if (ex instanceof MethodArgumentTypeMismatchException mismatch) {
            String field = mismatch.getName() != null ? mismatch.getName() : "parameter";
            problem.setType(IdentityProblemDetails.problemUri("validation-error"));
            problem.setTitle("Validation failed");
            problem.setDetail("Request contains invalid fields.");
            problem.setProperty(
                    "errors",
                    List.of(new ValidationError(field, "typeMismatch", "Invalid value.")));
            return;
        }
        List<ValidationError> errors = extractValidationErrors(ex);
        if (errors == null) {
            return;
        }
        problem.setType(IdentityProblemDetails.problemUri("validation-error"));
        problem.setTitle("Validation failed");
        problem.setDetail("Request contains invalid fields.");
        if (!errors.isEmpty()) {
            problem.setProperty("errors", errors);
        }
    }

    private @Nullable List<ValidationError> extractValidationErrors(Exception ex) {
        List<ValidationError> errors = new ArrayList<>();
        if (ex instanceof MethodArgumentNotValidException validation) {
            validation.getFieldErrors().forEach(error -> errors.add(toValidationError(error)));
            return errors;
        }
        if (ex instanceof HandlerMethodValidationException validation) {
            for (var result : validation.getParameterValidationResults()) {
                if (result instanceof ParameterErrors fields) {
                    fields.getFieldErrors().forEach(error -> errors.add(toValidationError(error)));
                } else {
                    var parameter = result.getMethodParameter();
                    String field = parameter.getParameterName();
                    String name = field != null ? field : "arg" + parameter.getParameterIndex();
                    for (var error : result.getResolvableErrors()) {
                        String[] codes = error.getCodes();
                        String code =
                                codes != null && codes.length > 0
                                        ? codes[codes.length - 1]
                                        : "Invalid";
                        String message = safeMessage(error.getDefaultMessage());
                        errors.add(new ValidationError(name, code, message));
                    }
                }
            }
            return errors;
        }
        return null;
    }

    private ValidationError toValidationError(FieldError error) {
        String code = error.getCode() != null ? error.getCode() : "Invalid";
        return new ValidationError(error.getField(), code, safeMessage(error.getDefaultMessage()));
    }

    private static String safeMessage(@Nullable String message) {
        return (message == null || message.isBlank()) ? "Invalid value." : message;
    }

    private static boolean isExpiredOnly(AuthenticationException ex) {
        Throwable current = ex.getCause();
        while (current != null) {
            if (current instanceof JwtValidationException validation) {
                var errors = validation.getErrors();
                return !errors.isEmpty()
                        && errors.stream()
                                .allMatch(
                                        error -> TOKEN_EXPIRED_ERROR.equals(error.getErrorCode()));
            }
            current = current.getCause();
        }
        return false;
    }

    private static boolean referencesConstraint(Throwable ex, String constraintName) {
        Throwable current = ex;
        while (current != null) {
            String message = current.getMessage();
            if (message != null && message.contains(constraintName)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private record ValidationError(String field, String code, String message) {}
}
