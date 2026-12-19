package app.buildloft.identity.password;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.buildloft.config.BuildloftProperties;
import app.buildloft.identity.IdentityProperties;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * The test-only opt-in for reduced Argon2id parameters (DEC-027): refused outside LOCAL, absent from the application
 * code, and the application's own hasher never below the floor.
 */
class IsolatedWeakHashingTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({BuildloftProperties.class, IdentityProperties.class})
    @Import(PasswordConfiguration.class)
    static class Config {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Config.class)
            .withPropertyValues("buildloft.public-base-url=https://app.example.org",
                    "buildloft.features.ai-analyzer=false", "buildloft.features.email-notifications=true");

    @Test
    void theOptInIsRefusedInProductionAndStaging() {
        for (String environment : new String[] {"production", "staging"}) {
            runner.withUserConfiguration(IsolatedWeakHashing.Override.class)
                    .withPropertyValues("buildloft.environment=" + environment).run(ctx -> {
                        assertThat(ctx).as(environment).hasFailed();
                        assertThat(ctx.getStartupFailure()).as(environment).rootCause()
                                .hasMessageContaining("Reduced Argon2id parameters are refused in "
                                        + environment.toUpperCase());
                    });
        }
        assertThatThrownBy(() -> IsolatedWeakHashing.hasher(BuildloftProperties.Environment.PRODUCTION))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("refused in PRODUCTION");
        assertThatThrownBy(() -> IsolatedWeakHashing.hasher(BuildloftProperties.Environment.STAGING))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("refused in STAGING");
    }

    @Test
    void locallyTheOptInReplacesTheHasherWhileTheConfiguredParametersStayAtTheFloor() {
        runner.withUserConfiguration(IsolatedWeakHashing.Override.class).withPropertyValues("buildloft.environment=local")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx.getBean(IdentityProperties.class).hash().meetsFloor()).isTrue();
                    PasswordHasher hasher = ctx.getBean(PasswordHasher.class);
                    String stored = hasher.hash("tulip kettle 9q violin");
                    assertThat(stored).startsWith("$argon2id$v=19$m=64,t=1,p=1$");
                    assertThat(hasher.matches("tulip kettle 9q violin", stored)).isTrue();
                });
        // without the opt-in the application's hasher uses the approved parameters
        runner.withPropertyValues("buildloft.environment=local").run(ctx -> assertThat(
                ctx.getBean(PasswordHasher.class).hash("tulip kettle 9q violin")).startsWith("$argon2id$v=19$m=19456,t=2,p=1$"));
    }

    @Test
    void theApplicationHasherCannotBeBuiltBelowTheFloorEvenWithoutTheStartupGuard() {
        // Config has no IdentityConfiguration, so only PasswordConfiguration's own check runs here.
        for (String environment : new String[] {"production", "staging", "local"}) {
            runner.withPropertyValues("buildloft.environment=" + environment, "buildloft.identity.hash.memory-kib=64")
                    .run(ctx -> {
                        assertThat(ctx).as(environment).hasFailed();
                        assertThat(ctx.getStartupFailure()).as(environment).rootCause()
                                .hasMessageContaining("below the approved Argon2id floor");
                    });
        }
    }

    @Test
    void applicationCodeHasNoWayToReduceTheParameters() throws IOException {
        Path main = Path.of("src", "main", "java");
        List<Path> sources;
        try (Stream<Path> files = Files.walk(main)) {
            sources = files.filter(p -> p.toString().endsWith(".java")).toList();
        }
        assertThat(sources).isNotEmpty();
        for (Path source : sources) {
            String text = Files.readString(source, StandardCharsets.UTF_8);
            assertThat(text).as(source.toString()).doesNotContain("IsolatedWeakHashing")
                    .doesNotContainIgnoringCase("weak-parameters").doesNotContainIgnoringCase("weakParameters");
            if (text.contains("new PasswordHasher(")) {
                // the one construction in application code is the guarded bean factory
                assertThat(source.getFileName().toString()).as(source.toString()).isEqualTo("PasswordConfiguration.java");
            }
        }
    }
}
