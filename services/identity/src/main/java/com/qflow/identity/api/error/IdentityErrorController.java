package com.qflow.identity.api.error;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Renders servlet-dispatched errors using QFlow's Problem Details contract. */
@RestController
public class IdentityErrorController implements ErrorController {

    @RequestMapping("${spring.web.error.path:${error.path:/error}}")
    public ResponseEntity<ProblemDetail> error(HttpServletRequest request) {
        Object errorStatus = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        HttpStatusCode status =
                errorStatus instanceof Integer code
                        ? HttpStatusCode.valueOf(code)
                        : HttpStatus.NOT_FOUND;
        Object errorPath = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
        String path =
                errorPath instanceof String originalPath ? originalPath : request.getRequestURI();
        return new ResponseEntity<>(
                IdentityProblemDetails.create(status, path, request),
                IdentityProblemDetails.headers(HttpHeaders.EMPTY, request),
                status);
    }
}
