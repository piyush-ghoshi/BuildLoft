package app.buildloft.common.error;

import app.buildloft.common.error.ApiError.FieldViolation;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Maps every exception to the standard {@link ApiError} body. Internal details are only logged. */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Object> handleApi(ApiException ex, HttpServletRequest request) {
        return build(ex.getStatus(), ex.getCode(), ex.getMessage(), request.getRequestURI(), List.of());
    }

    @ExceptionHandler(RetryLaterException.class)
    ResponseEntity<Object> handleRetryLater(RetryLaterException ex, HttpServletRequest request) {
        ResponseEntity<Object> response = build(ex.getStatus(), ex.getCode(), ex.getMessage(), request.getRequestURI(),
                List.of());
        return ResponseEntity.status(ex.getStatus())
                .header(HttpHeaders.RETRY_AFTER, Long.toString(ex.retryAfterSeconds()))
                .body(response.getBody());
    }

    @ExceptionHandler(ConstraintViolationException.class)
    ResponseEntity<Object> handleConstraintViolation(
            ConstraintViolationException ex, HttpServletRequest request) {
        List<FieldViolation> violations = ex.getConstraintViolations().stream()
                .map(v -> new FieldViolation(v.getPropertyPath().toString(), v.getMessage()))
                .toList();
        return build(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Request validation failed.",
                request.getRequestURI(), violations);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> handleUnexpected(Exception ex, HttpServletRequest request) {
        log.error("Unhandled exception on {}", request.getRequestURI(), ex);
        return build(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
                "Something went wrong. Please try again later.", request.getRequestURI(), List.of());
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status,
            WebRequest request) {
        List<FieldViolation> violations = ex.getBindingResult().getFieldErrors().stream()
                .map(e -> new FieldViolation(e.getField(), e.getDefaultMessage()))
                .toList();
        return build(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Request validation failed.",
                path(request), violations);
    }

    /** Fallback for all framework exceptions (malformed JSON, 404 route, 405, unsupported media). */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, Object body, HttpHeaders headers, HttpStatusCode statusCode,
            WebRequest request) {
        HttpStatus status = HttpStatus.valueOf(statusCode.value());
        String code;
        String message;
        switch (status) {
            case NOT_FOUND -> {
                code = "NOT_FOUND";
                message = "Resource not found.";
            }
            case METHOD_NOT_ALLOWED -> {
                code = "METHOD_NOT_ALLOWED";
                message = "Method not allowed.";
            }
            case UNSUPPORTED_MEDIA_TYPE -> {
                code = "UNSUPPORTED_MEDIA_TYPE";
                message = "Unsupported media type.";
            }
            case BAD_REQUEST -> {
                code = "BAD_REQUEST";
                message = "Malformed request.";
            }
            default -> {
                code = status.is5xxServerError() ? "INTERNAL_ERROR" : "REQUEST_REJECTED";
                message = status.is5xxServerError()
                        ? "Something went wrong. Please try again later."
                        : "Request could not be processed.";
            }
        }
        if (status.is5xxServerError()) {
            log.error("Framework exception on {}", path(request), ex);
        }
        ResponseEntity<Object> response = build(status, code, message, path(request), List.of());
        return ResponseEntity.status(status).headers(headers).body(response.getBody());
    }

    private static ResponseEntity<Object> build(
            HttpStatus status, String code, String message, String path, List<FieldViolation> fields) {
        ApiError body = new ApiError(Instant.now(), status.value(), code, message, path, fields);
        return ResponseEntity.status(status).body(body);
    }

    private static String path(WebRequest request) {
        return request instanceof ServletWebRequest swr ? swr.getRequest().getRequestURI() : "";
    }
}
