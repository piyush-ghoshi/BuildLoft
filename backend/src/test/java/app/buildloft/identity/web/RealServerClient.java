package app.buildloft.identity.web;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Plain HTTP against the real embedded Tomcat. MockMvc bypasses Tomcat (its valves, cookies and connector), so the
 * client-address and cookie tests use real sockets. No cookie jar: every cookie is sent explicitly.
 */
final class RealServerClient {

    private final HttpClient client = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    private final String base;

    /** @param host {@code 127.0.0.1} or {@code [::1]} */
    RealServerClient(String host, int port) {
        this.base = "http://" + host + ":" + port;
    }

    HttpResponse<String> send(String method, String path, String body, String... headers) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(10));
        builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (headers.length > 0) {
            builder.headers(headers);
        }
        try {
            return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IllegalStateException("request failed: " + method + " " + path, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    HttpResponse<String> get(String path, String... headers) {
        return send("GET", path, null, headers);
    }

    /** A response read from a raw socket: status code, the header block as text, and the body. */
    record RawResponse(int status, String head, String body) {}

    /**
     * A {@code GET} written byte for byte on a plain socket, for header shapes {@link HttpClient} will not send (an empty
     * or blank value, the same header twice). HTTP/1.0 with {@code Connection: close}, so the body ends at the close.
     *
     * @param address {@code 127.0.0.1} or {@code ::1}
     * @param headerLines complete header lines such as {@code "X-Forwarded-For: 203.0.113.7"}
     */
    static RawResponse raw(String address, int port, String path, String... headerLines) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(InetAddress.getByName(address), port), 5_000);
            socket.setSoTimeout(10_000);
            StringBuilder request = new StringBuilder("GET ").append(path).append(" HTTP/1.0\r\nHost: localhost\r\n")
                    .append("Connection: close\r\n");
            for (String line : headerLines) {
                request.append(line).append("\r\n");
            }
            request.append("\r\n");
            socket.getOutputStream().write(request.toString().getBytes(StandardCharsets.ISO_8859_1));
            socket.getOutputStream().flush();
            String text = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int end = text.indexOf("\r\n\r\n");
            if (!text.startsWith("HTTP/1.") || end < 0) {
                throw new IllegalStateException("not an HTTP response: " + text);
            }
            return new RawResponse(Integer.parseInt(text.substring(9, 12)), text.substring(0, end),
                    text.substring(end + 4));
        } catch (IOException e) {
            throw new IllegalStateException("raw request failed: " + path, e);
        }
    }

    static List<String> setCookies(HttpResponse<?> response) {
        return response.headers().allValues("set-cookie");
    }

    /** The full Set-Cookie header for a cookie name, if present. */
    static Optional<String> setCookie(HttpResponse<?> response, String name) {
        return setCookies(response).stream().filter(c -> c.startsWith(name + "=")).findFirst();
    }

    /** The value part of a Set-Cookie header. */
    static String cookieValue(String setCookie) {
        String pair = setCookie.split(";", 2)[0];
        return pair.substring(pair.indexOf('=') + 1);
    }
}
