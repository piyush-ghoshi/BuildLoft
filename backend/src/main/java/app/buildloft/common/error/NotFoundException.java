package app.buildloft.common.error;

import org.springframework.http.HttpStatus;

/**
 * Use for missing resources and for resources the caller may not know exist (private, restricted,
 * archived). The response must be identical in both cases.
 */
public class NotFoundException extends ApiException {

    public NotFoundException() {
        super(HttpStatus.NOT_FOUND, "NOT_FOUND", "Resource not found.");
    }
}
