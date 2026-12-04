package com.qflow.identity.api.error;

import com.qflow.identity.infrastructure.observability.RequestCorrelation;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.util.UriUtils;

/** Builds RFC 9457 {@link ProblemDetail} payloads and headers for Identity. */
final class IdentityProblemDetails {

    private static final String PROBLEM_BASE_URI = "https://qflow.local/problems/";

    private IdentityProblemDetails() {}

    static ProblemDetail create(HttpStatusCode status, String path, HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatus(status);
        HttpStatus knownStatus = HttpStatus.resolve(status.value());
        String type =
                knownStatus != null
                        ? knownStatus.name().toLowerCase(Locale.ROOT).replace('_', '-')
                        : "http-" + status.value();
        problem.setType(problemUri(type));
        if (knownStatus == null) {
            problem.setTitle("HTTP " + status.value());
        }
        problem.setDetail(defaultDetail(status));
        problem.setInstance(safeInstanceUri(path));
        problem.setProperty("correlationId", RequestCorrelation.getOrCreateId(request));
        return problem;
    }

    static URI problemUri(String slug) {
        return URI.create(PROBLEM_BASE_URI + slug);
    }

    static HttpHeaders headers(HttpHeaders original, HttpServletRequest request) {
        HttpHeaders headers = new HttpHeaders();
        headers.putAll(original);
        headers.setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        headers.set(RequestCorrelation.HEADER, RequestCorrelation.getOrCreateId(request));
        return headers;
    }

    private static String defaultDetail(HttpStatusCode status) {
        return switch (status.value()) {
            case 400 -> "The request is invalid.";
            case 404 -> "The requested resource was not found.";
            case 405 -> "The HTTP method is not supported for this resource.";
            case 409 -> "The request conflicts with the current resource state.";
            case 415 -> "The request media type is not supported.";
            default ->
                    status.is5xxServerError()
                            ? "The server could not complete the request."
                            : "The request could not be completed.";
        };
    }

    private static URI safeInstanceUri(String path) {
        String sanitized = path.startsWith("//") ? "/%2F" + path.substring(2) : path;
        try {
            return URI.create(sanitized);
        } catch (IllegalArgumentException ex) {
            return URI.create(UriUtils.encodePath(sanitized, StandardCharsets.UTF_8));
        }
    }
}
