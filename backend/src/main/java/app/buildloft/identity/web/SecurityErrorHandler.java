package app.buildloft.identity.web;

import app.buildloft.common.error.ApiError;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.util.matcher.RequestMatcher;
import tools.jackson.databind.json.JsonMapper;

/**
 * Security refusals in the standard {@link ApiError} contract, never a redirect or an HTML page (FR-ID-038).
 *
 * <ul>
 *   <li>Missing or wrong CSRF token: 403 {@code CSRF_INVALID}.
 *   <li>An endpoint declared for signed-in accounts, called without a session: 401 {@code SESSION_REQUIRED}.
 *   <li>A declared endpoint the caller may not use: 403 {@code FORBIDDEN}.
 *   <li>Anything not declared: 404 {@code NOT_FOUND}, the same answer as an unknown route, so the refusal does not
 *       reveal that a mapping exists.
 * </ul>
 */
final class SecurityErrorHandler implements AuthenticationEntryPoint, AccessDeniedHandler {

    private final RequestMatcher authenticatedEndpoints;
    private final RequestMatcher declaredEndpoints;
    private final JsonMapper json;

    SecurityErrorHandler(RequestMatcher authenticatedEndpoints, RequestMatcher declaredEndpoints, JsonMapper json) {
        this.authenticatedEndpoints = authenticatedEndpoints;
        this.declaredEndpoints = declaredEndpoints;
        this.json = json;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException e)
            throws IOException {
        if (authenticatedEndpoints.matches(request)) {
            write(request, response, HttpStatus.UNAUTHORIZED, "SESSION_REQUIRED", "Sign in to continue.");
        } else {
            notFound(request, response);
        }
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException e)
            throws IOException {
        if (e instanceof CsrfException) {
            write(request, response, HttpStatus.FORBIDDEN, "CSRF_INVALID",
                    "The request could not be verified. Reload the page and try again.");
        } else if (declaredEndpoints.matches(request)) {
            write(request, response, HttpStatus.FORBIDDEN, "FORBIDDEN", "You do not have access to this.");
        } else {
            notFound(request, response);
        }
    }

    private void notFound(HttpServletRequest request, HttpServletResponse response) throws IOException {
        write(request, response, HttpStatus.NOT_FOUND, "NOT_FOUND", "Resource not found.");
    }

    private void write(HttpServletRequest request, HttpServletResponse response, HttpStatus status, String code,
            String message) throws IOException {
        if (response.isCommitted()) {
            return;
        }
        ApiError body = new ApiError(Instant.now(), status.value(), code, message, request.getRequestURI(), List.of());
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getOutputStream().write(json.writeValueAsBytes(body));
    }
}
