package app.buildloft.identity;

import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.support.PostgresTestConfig;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.web.servlet.mvc.method.RequestMappingInfoHandlerMapping;

/**
 * No administrator or moderator capability exists, and nothing can sign in yet (FR-ID-160, D-13). Spring Boot's
 * generated in-memory user is excluded, so there is no account that bypasses the identity module.
 */
@SpringBootTest
@Import(PostgresTestConfig.class)
class NoPrivilegedCapabilityTest {

    @Autowired ApplicationContext context;
    @Autowired Environment environment;
    @Autowired JdbcClient jdbc;

    @Test
    void thereIsNoBuiltInUserAndNoWayToAuthenticate() {
        assertThat(context.getBeanNamesForType(UserDetailsService.class)).isEmpty();
        assertThat(context.getBeanNamesForType(AuthenticationProvider.class)).isEmpty();
        assertThat(context.getBeanNamesForType(AuthenticationManager.class)).isEmpty();
        assertThat(environment.containsProperty("spring.security.user.name")).isFalse();
        assertThat(environment.containsProperty("spring.security.user.password")).isFalse();
    }

    @Test
    void noEndpointOffersAnAdministrativeCapability() {
        List<String> paths = context.getBeansOfType(RequestMappingInfoHandlerMapping.class).values().stream()
                .flatMap(m -> m.getHandlerMethods().keySet().stream())
                .flatMap(info -> info.getPatternValues().stream())
                .map(p -> p.toLowerCase(Locale.ROOT))
                .toList();

        assertThat(paths).isNotEmpty().noneMatch(p -> p.contains("admin") || p.contains("moderat") || p.contains("role"));
    }

    @Test
    void noTableHoldsARoleOrPrivilege() {
        List<String> columns = jdbc.sql("""
                SELECT table_name || '.' || column_name FROM information_schema.columns
                WHERE table_schema = 'public'
                  AND (column_name ~* '(role|authorit|privilege|admin|moderator|permission|capabilit)')
                """).query(String.class).list();

        assertThat(columns).isEmpty();
    }
}
