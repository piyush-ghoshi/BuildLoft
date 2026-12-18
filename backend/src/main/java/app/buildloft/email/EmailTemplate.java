package app.buildloft.email;

import java.util.Map;
import java.util.Set;

/**
 * One email template: a registered id, the parameters it requires, and rendering to subject, text and HTML.
 * Implementations MUST pass every parameter through {@link HtmlEscaper#escape} when building HTML, and must
 * never put a parameter into the subject unescaped for headers (the service already rejects CR, LF and NUL).
 */
public interface EmailTemplate {

    String id();

    Set<String> requiredParams();

    RenderedEmail render(Map<String, String> params);

    record RenderedEmail(String subject, String text, String html) {}
}