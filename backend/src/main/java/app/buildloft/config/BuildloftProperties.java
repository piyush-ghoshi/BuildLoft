package app.buildloft.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Validated application settings. Binding fails at startup if a value is missing or invalid, so a
 * misconfigured deployment never starts. Values come from application*.yml and environment
 * variables (see .env.example), never from code.
 */
@Validated
@ConfigurationProperties(prefix = "buildloft")
public record BuildloftProperties(
        @NotNull Environment environment,
        @NotBlank @Pattern(regexp = "https?://[^\\s/$.?#].\\S*", message = "must be an http(s) URL")
                String publicBaseUrl,
        @NotNull @Valid Features features) {

    public enum Environment {
        LOCAL,
        STAGING,
        PRODUCTION
    }

    /** Config-backed feature flags. Defaults are the safe state: optional features off. */
    public record Features(boolean aiAnalyzer, boolean emailNotifications) {}
}
