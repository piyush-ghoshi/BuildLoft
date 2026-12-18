package app.buildloft.identity.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.tomcat.RemoteIp;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;

class TrustedProxyCustomizerTest {

    @Test
    void withoutTrustedProxiesNoRemoteIpValveIsConfigured() {
        TomcatServletWebServerFactory factory = new TomcatServletWebServerFactory();
        // Whatever Spring Boot's own customizer configured before is replaced.
        factory.setRemoteIp(RemoteIp.DEFAULTS);

        new TrustedProxyCustomizer(List.of()).customize(factory);

        assertThat(factory.getRemoteIp()).isNull();
    }

    @Test
    void trustedProxiesBecomeExactCidrBlocksAndNoOtherProxyIsTrusted() {
        TomcatServletWebServerFactory factory = new TomcatServletWebServerFactory();

        new TrustedProxyCustomizer(List.of("172.30.0.2", " ::1 ", "fd00:30::2", "172.30.0.2")).customize(factory);

        RemoteIp remoteIp = factory.getRemoteIp();
        assertThat(remoteIp).isNotNull();
        assertThat(remoteIp.usage()).isEqualTo(RemoteIp.Usage.ALWAYS);
        assertThat(remoteIp.proxies().internal()).isEqualTo("172.30.0.2/32,0:0:0:0:0:0:0:1/128,fd00:30:0:0:0:0:0:2/128");
        assertThat(remoteIp.proxies().trusted()).isNull();
        assertThat(remoteIp.header().remoteIp()).isEqualTo("X-Forwarded-For");
        assertThat(remoteIp.header().protocol()).isEqualTo("X-Forwarded-Proto");
        // Host and port are not taken from forwarded headers: every URL comes from configuration (DEC-017).
        assertThat(remoteIp.header().host()).isNull();
        assertThat(remoteIp.header().port()).isNull();
    }

    @Test
    void runsAfterSpringBootsOwnTomcatCustomizer() {
        assertThat(new TrustedProxyCustomizer(List.of()).getOrder()).isEqualTo(Integer.MAX_VALUE);
    }
}
