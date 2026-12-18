package app.buildloft.identity.web;

import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.common.security.EndpointRule;
import app.buildloft.common.security.EndpointRules;
import app.buildloft.support.PostgresTestConfig;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.RequestMappingInfoHandlerMapping;

/**
 * Deny by default needs every endpoint to carry a declared access rule (FR-ID-035). This walks every handler mapping
 * of the real application, controllers and actuator alike, and fails for any method and path that no rule declares.
 */
@SpringBootTest
@Import(PostgresTestConfig.class)
class EndpointRulesTest {

    private static final List<RequestMethod> ALL_METHODS = List.of(RequestMethod.GET, RequestMethod.HEAD,
            RequestMethod.POST, RequestMethod.PUT, RequestMethod.PATCH, RequestMethod.DELETE);

    @Autowired ApplicationContext context;
    @Autowired List<EndpointRules> modules;

    @Test
    void everyMappedEndpointHasADeclaredAccessRule() {
        List<RequestMappingInfo> mappings = context.getBeansOfType(RequestMappingInfoHandlerMapping.class).values().stream()
                .flatMap(m -> m.getHandlerMethods().keySet().stream())
                .toList();
        List<EndpointRule> rules = modules.stream().flatMap(m -> m.rules().stream()).toList();

        assertThat(mappings).as("the walk must see the application's endpoints").isNotEmpty();
        assertThat(undeclared(mappings, rules)).isEmpty();
    }

    @Test
    void theCheckReportsAnEndpointWithoutARule() {
        List<EndpointRule> rules = List.of(EndpointRule.publicEndpoint(HttpMethod.GET, "/api/v1/things"));
        List<RequestMappingInfo> mappings = List.of(
                RequestMappingInfo.paths("/api/v1/things").methods(RequestMethod.GET).build(),
                RequestMappingInfo.paths("/api/v1/things").methods(RequestMethod.POST).build(),
                RequestMappingInfo.paths("/api/v1/things/{id}").methods(RequestMethod.GET).build(),
                RequestMappingInfo.paths("/api/v1/any-method").build());

        assertThat(undeclared(mappings, rules)).containsExactlyInAnyOrder(
                "POST /api/v1/things", "GET /api/v1/things/{id}", "GET /api/v1/any-method", "HEAD /api/v1/any-method",
                "POST /api/v1/any-method", "PUT /api/v1/any-method", "PATCH /api/v1/any-method",
                "DELETE /api/v1/any-method");
    }

    /** Every (method, pattern) pair of the mappings that no rule matches. A mapping without methods means all. */
    static List<String> undeclared(Collection<RequestMappingInfo> mappings, List<EndpointRule> rules) {
        List<String> missing = new ArrayList<>();
        for (RequestMappingInfo info : mappings) {
            Set<RequestMethod> declared = info.getMethodsCondition().getMethods();
            Collection<RequestMethod> methods = declared.isEmpty() ? ALL_METHODS : declared;
            for (String pattern : info.getPatternValues()) {
                for (RequestMethod method : methods) {
                    MockHttpServletRequest request = new MockHttpServletRequest(method.name(), samplePath(pattern));
                    if (rules.stream().noneMatch(r -> r.matcher().matches(request))) {
                        missing.add(method.name() + " " + pattern);
                    }
                }
            }
        }
        return missing;
    }

    /** A concrete path the pattern matches: variables and wildcards become a sample segment. */
    private static String samplePath(String pattern) {
        return pattern.replaceAll("\\{[^}]*}", "sample").replace("**", "sample").replace("*", "sample");
    }
}
