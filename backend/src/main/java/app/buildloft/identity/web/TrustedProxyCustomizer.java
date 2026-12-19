package app.buildloft.identity.web;

import java.util.List;
import org.springframework.boot.tomcat.ConfigurableTomcatWebServerFactory;
import org.springframework.boot.tomcat.RemoteIp;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.core.Ordered;

/**
 * Client address handling (FR-ID-076, FR-ID-077). Tomcat's {@code RemoteIpValve} honors {@code X-Forwarded-For} and
 * {@code X-Forwarded-Proto} only when the socket peer is one of the configured proxies, and takes the right-most
 * address that is not a configured proxy, so a client cannot choose its own address by sending the header. Without
 * configured proxies there is no valve and the socket address is the client address. The application then reads the
 * client address only from {@code request.getRemoteAddr()}; {@link ForwardedClientAddressFilter} refuses a forwarded
 * value that is not an IP literal before anything uses it.
 *
 * <p>The proxies are given to Tomcat as an exact regular expression ({@link TrustedProxies#toExactPattern}), not as
 * CIDR blocks: Tomcat's CIDR check resolves each forwarded value with {@code InetAddress.getByName}, which performs a
 * DNS lookup for a host name; the regular expression only compares text.
 *
 * <p>Runs after Spring Boot's own Tomcat customizer and replaces its remote IP settings, so the {@code
 * server.tomcat.remoteip.*} defaults (which trust every private range) never apply. The startup guard refuses those
 * properties and any forward-headers strategy other than none.
 */
public final class TrustedProxyCustomizer implements WebServerFactoryCustomizer<ConfigurableTomcatWebServerFactory>, Ordered {

    private final String internalProxies;

    public TrustedProxyCustomizer(List<String> trustedProxies) {
        this.internalProxies = TrustedProxies.toExactPattern(trustedProxies);
    }

    @Override
    public void customize(ConfigurableTomcatWebServerFactory factory) {
        if (internalProxies.isEmpty()) {
            factory.setRemoteIp(null);
            return;
        }
        RemoteIp.Header headers = new RemoteIp.Header(null, null, "X-Forwarded-For", "X-Forwarded-Proto", "https");
        factory.setRemoteIp(new RemoteIp(headers, new RemoteIp.Proxies(internalProxies, null), RemoteIp.Usage.ALWAYS));
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }

    String internalProxies() {
        return internalProxies;
    }
}
