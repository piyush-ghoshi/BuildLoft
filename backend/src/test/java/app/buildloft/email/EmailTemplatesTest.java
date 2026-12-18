package app.buildloft.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** SEC-EMAIL-006: every value placed into HTML is escaped. */
class EmailTemplatesTest {

    @Test
    void escapesAllHtmlSignificantCharacters() {
        assertThat(HtmlEscaper.escape("<script>alert(\"x\" & 'y')</script>"))
                .isEqualTo("&lt;script&gt;alert(&quot;x&quot; &amp; &#39;y&#39;)&lt;/script&gt;");
        assertThat(HtmlEscaper.escape(null)).isEmpty();
        assertThat(HtmlEscaper.escape("plain text 123")).isEqualTo("plain text 123");
    }

    @Test
    void theSystemTemplateEscapesUserSuppliedValuesInHtmlButNotInText() {
        EmailTemplate.RenderedEmail r = new SystemTestTemplate().render(Map.of("name", "<b>Eve</b>", "note", "x\" onmouseover=\"y"));
        assertThat(r.html()).doesNotContain("<b>Eve</b>").contains("&lt;b&gt;Eve&lt;/b&gt;").doesNotContain("\" onmouseover=\"");
        assertThat(r.text()).contains("<b>Eve</b>");
        assertThat(r.subject()).isEqualTo("BuildLoft system test");
    }

    @Test
    void theRegistryFindsTemplatesAndRejectsUnknownOnes() {
        EmailTemplates templates = new EmailTemplates(List.of(new SystemTestTemplate()));
        assertThat(templates.require("system.test")).isNotNull();
        assertThatThrownBy(() -> templates.require("nope")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void twoTemplatesWithTheSameIdFailStartup() {
        assertThatThrownBy(() -> new EmailTemplates(List.of(new SystemTestTemplate(), new SystemTestTemplate())))
                .isInstanceOf(IllegalStateException.class);
    }
}