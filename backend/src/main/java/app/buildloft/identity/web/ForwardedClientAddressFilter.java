package app.buildloft.identity.web;

import app.buildloft.common.error.ApiError;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.InetAddress;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.catalina.Globals;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Refuses a request whose client address came from a trusted proxy but is not usable as a client identity (DEC-027,
 * FR-ID-076). Tomcat's remote IP valve copies the right-most forwarded value into {@code getRemoteAddr()} without
 * checking that it is an address, so a misbehaving or misconfigured proxy could hand the application "unknown", a
 * host name, a value with a port, or garbage. Such a request is answered {@code 400 BAD_REQUEST} in the standard
 * error contract and goes no further:
 *
 * <ul>
 *   <li>the forwarded value is not exactly an IPv4 or IPv6 literal (checked by syntax, no DNS lookup); or
 *   <li>an {@code X-Forwarded-For} header was sent but held no address (empty, blank or only commas), so Tomcat left
 *       the proxy's own address in place.
 * </ul>
 *
 * <p>Why refuse instead of falling back to the proxy address: every such request would then share the proxy's address
 * and therefore one network throttle key, so one broken hop would merge every client into one bucket (and let one
 * client exhaust it for all). A proxy that sends bad values is a configuration error that should be seen at once.
 *
 * <p>Only requests the valve treated as forwarded (the socket peer is a configured proxy) are checked. A direct client
 * keeps its socket address and its forwarded headers are ignored, as before. A request from the proxy without any
 * {@code X-Forwarded-For} header keeps the proxy address (unchanged behavior; Caddy always sends the header). The
 * refused value is never logged or echoed.
 */
public final class ForwardedClientAddressFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(ForwardedClientAddressFilter.class);
    private static final String FORWARDED_FOR = "X-Forwarded-For";

    private final Set<InetAddress> proxies;
    private final JsonMapper json;

    public ForwardedClientAddressFilter(List<String> trustedProxies, JsonMapper json) {
        this.proxies = trustedProxies.stream().map(TrustedProxies::parse).collect(Collectors.toUnmodifiableSet());
        this.json = json;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!proxies.isEmpty() && Boolean.TRUE.equals(request.getAttribute(Globals.REQUEST_FORWARDED_ATTRIBUTE))) {
            InetAddress client = TrustedProxies.literal(request.getRemoteAddr());
            if (client == null) {
                refuse(request, response, "the forwarded client address is not an IP literal");
                return;
            }
            if (proxies.contains(client) && request.getHeader(FORWARDED_FOR) != null) {
                refuse(request, response, "the X-Forwarded-For header holds no client address");
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private void refuse(HttpServletRequest request, HttpServletResponse response, String reason) throws IOException {
        // A configuration problem of the proxy, not of the client. The value itself is not logged.
        log.warn("Refused a request from a trusted proxy: {}; check the reverse proxy configuration", reason);
        if (response.isCommitted()) {
            return;
        }
        ApiError body = new ApiError(Instant.now(), HttpStatus.BAD_REQUEST.value(), "BAD_REQUEST", "Malformed request.",
                request.getRequestURI(), List.of());
        response.setStatus(HttpStatus.BAD_REQUEST.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        byte[] bytes = json.writeValueAsBytes(body);
        response.setContentLength(bytes.length);
        response.getOutputStream().write(bytes);
    }
}
