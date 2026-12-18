package app.buildloft.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class BuildloftPropertiesTest {

    @Configuration
    @EnableConfigurationProperties(BuildloftProperties.class)
    static class Config {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Config.class);

    @Test
    void bindsValidConfigurationAndDefaultsOptionalFeaturesOff() {
        runner.withPropertyValues(
                        "buildloft.environment=STAGING",
                        "buildloft.public-base-url=https://staging.example.test",
                        "buildloft.features.ai-analyzer=false",
                        "buildloft.features.email-notifications=true")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    BuildloftProperties p = ctx.getBean(BuildloftProperties.class);
                    assertThat(p.environment()).isEqualTo(BuildloftProperties.Environment.STAGING);
                    assertThat(p.features().aiAnalyzer()).isFalse();
                });
    }

    @Test
    void failsStartupWhenEnvironmentIsMissing() {
        runner.withPropertyValues(
                        "buildloft.public-base-url=https://staging.example.test",
                        "buildloft.features.ai-analyzer=false")
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void failsStartupWhenBaseUrlIsMissing() {
        runner.withPropertyValues("buildloft.environment=PRODUCTION", "buildloft.features.ai-analyzer=false")
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void failsStartupWhenBaseUrlIsNotHttp() {
        runner.withPropertyValues(
                        "buildloft.environment=PRODUCTION",
                        "buildloft.public-base-url=javascript:alert(1)",
                        "buildloft.features.ai-analyzer=false")
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void failsStartupWhenEnvironmentValueIsUnknown() {
        runner.withPropertyValues(
                        "buildloft.environment=PROD",
                        "buildloft.public-base-url=https://example.test",
                        "buildloft.features.ai-analyzer=false")
                .run(ctx -> assertThat(ctx).hasFailed());
    }
}
