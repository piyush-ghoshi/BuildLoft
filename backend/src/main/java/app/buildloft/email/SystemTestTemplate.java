package app.buildloft.email;

import java.util.Map;
import java.util.Set;

/** The only template Task 3 ships. Used to exercise the whole pipeline; verification and reset templates come with Task 4. */
public final class SystemTestTemplate implements EmailTemplate {

    public static final String ID = "system.test";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Set<String> requiredParams() {
        return Set.of("name");
    }

    @Override
    public RenderedEmail render(Map<String, String> params) {
        String name = params.get("name");
        String note = params.getOrDefault("note", "");
        String text = "Hello " + name + ",\n\nThis is a test message from BuildLoft. " + note + "\n";
        String html = "<p>Hello " + HtmlEscaper.escape(name) + ",</p><p>This is a test message from BuildLoft. "
                + HtmlEscaper.escape(note) + "</p>";
        return new RenderedEmail("BuildLoft system test", text, html);
    }
}