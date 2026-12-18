package app.buildloft.identity;

import app.buildloft.config.BuildloftProperties;
import app.buildloft.identity.web.TrustedProxyCustomizer;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(IdentityProperties.class)
class IdentityConfiguration {

    /** Fails startup on an unsafe identity configuration, naming every problem. */
    @Bean
    IdentitySettingsValidator identitySettingsValidator(BuildloftProperties app, IdentityProperties identity, Environment env) {
        IdentityProductionGuard.check(app, identity, env);
        return new IdentitySettingsValidator();
    }

    /**
     * Installs Tomcat's remote IP valve for the configured proxies only. Takes the validator so the checks run before
     * the web server is built (customizers are applied before ordinary singletons are created).
     */
    @Bean
    TrustedProxyCustomizer trustedProxyCustomizer(IdentitySettingsValidator validated, IdentityProperties identity) {
        return new TrustedProxyCustomizer(identity.network().trustedProxies());
    }

    /** Marker so the startup check above is a bean (and therefore runs) without exposing anything. */
    static final class IdentitySettingsValidator {}
}
