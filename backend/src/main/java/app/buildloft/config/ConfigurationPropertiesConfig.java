package app.buildloft.config;

import app.buildloft.common.security.EndpointRule;
import app.buildloft.common.security.EndpointRules;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

@Configuration
@EnableConfigurationProperties(BuildloftProperties.class)
class ConfigurationPropertiesConfig {

    /** The feature flags are public: the frontend reads them before anyone signs in. */
    @Bean
    EndpointRules featureFlagEndpointRules() {
        return () -> List.of(EndpointRule.publicEndpoint(HttpMethod.GET, "/api/v1/features"));
    }
}
