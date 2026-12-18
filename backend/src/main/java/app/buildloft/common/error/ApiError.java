package app.buildloft.common.error;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;

/**
 * Standard error body returned by every API endpoint.
 *
 * <p>{@code code} is a stable machine-readable value. {@code message} is safe to show to users and
 * never contains stack traces, SQL or internal class names.
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record ApiError(
        Instant timestamp,
        int status,
        String code,
        String message,
        String path,
        List<FieldViolation> fieldErrors) {

    public record FieldViolation(String field, String message) {}
}
