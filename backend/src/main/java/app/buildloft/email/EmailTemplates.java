package app.buildloft.email;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Registry of templates by id. A duplicate id fails startup. */
public final class EmailTemplates {

    private final Map<String, EmailTemplate> byId = new HashMap<>();

    public EmailTemplates(List<EmailTemplate> templates) {
        for (EmailTemplate t : templates) {
            if (byId.putIfAbsent(t.id(), t) != null) {
                throw new IllegalStateException("Two email templates share the id " + t.id());
            }
        }
    }

    public EmailTemplate require(String id) {
        EmailTemplate t = byId.get(id);
        if (t == null) {
            throw new IllegalArgumentException("Unknown email template: " + id);
        }
        return t;
    }
}