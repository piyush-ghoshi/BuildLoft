package app.buildloft.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(BuildloftProperties.class)
class ConfigurationPropertiesConfig {}
