package app.buildloft.identity.web;

import static app.buildloft.identity.web.RealServerClient.cookieValue;
import static app.buildloft.identity.web.RealServerClient.setCookie;
import static app.buildloft.identity.web.RealServerClient.setCookies;
import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.common.error.ApiError;
import app.buildloft.common.security.EndpointRule;
import app.buildloft.common.security.EndpointRules;
import app.buildloft.support.PostgresTestConfig;
import java.net.http.HttpResponse;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * SameSite=Strict CSRF cookie compatibility at the HTTP level (DEC-027, FR-ID-060), on the real embedded server. A
 * browser does not send a Strict cookie with a cross-site top-level navigation (a link clicked in an email client or
 * webmail) but does send it with the SPA's later same-origin requests. These tests model the server side of that: the
 * navigation request arrives without cookies and must only load the SPA; the next same-origin requests must obtain
 * and use a token. What a real browser sends is verified with Playwright in identity subtask 11, not here.
 *
 * <p>{@code GET /api/test/csrf-session} stands in for {@code GET /api/v1/session} (subtask 6), which resolves the token.
 * The local profile is active, so the cookie is {@code XSRF-TOKEN} without Secure; the {@code __Host-} form is covered
 * in {@code CsrfConfigurationTest}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "buildloft.jobs.enabled=false",
        "spring.web.resources.static-locations=classpath:/security-test-static/"
})
@Import({PostgresTestConfig.class, CsrfCompatibilityTest.Probe.class})
class CsrfCompatibilityTest {

    private static final String COOKIE = "XSRF-TOKEN";

    @Autowired WebServerApplicationContext context;
    @Autowired JsonMapper json;

    RealServerClient http;

    @RestController
    static class Probe {
        @GetMapping("/api/test/csrf-session")
        String session(CsrfToken token) {
            return token.getToken().isEmpty() ? "none" : "ok";
        }

        @PostMapping("/api/test/csrf-change")
        String change(@RequestBody String body) {
            return "changed:" + body;
        }

        @GetMapping("/api/test/csrf-private")
        String signedInOnly() {
            return "private";
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ProbeRules {
        @Bean
        EndpointRules csrfCompatibilityProbeRules() {
            return () -> List.of(
                    EndpointRule.publicEndpoint(HttpMethod.GET, "/api/test/csrf-session"),
                    EndpointRule.publicEndpoint(HttpMethod.POST, "/api/test/csrf-change"),
                    new EndpointRule(HttpMethod.GET, "/api/test/csrf-private", EndpointRule.Access.AUTHENTICATED));
        }
    }

    @BeforeEach
    void client() {
        http = new RealServerClient("127.0.0.1", context.getWebServer().getPort());
    }

    @Test
    void aBrowserWithoutCookiesGetsAStrictTokenReadableByTheSpaFromTheFirstSessionRequest() {
        HttpResponse<String> first = http.get("/api/test/csrf-session");

        assertThat(first.statusCode()).isEqualTo(200);
        String cookie = setCookie(first, COOKIE).orElseThrow();
        assertThat(cookieValue(cookie)).isNotBlank();
        assertThat(cookie).contains("SameSite=Strict").contains("Path=/").doesNotContain("HttpOnly")
                .doesNotContain("Domain=");
        assertThat(setCookies(first)).noneMatch(c -> c.toUpperCase().startsWith("JSESSIONID")
                || c.toUpperCase().startsWith("SESSION"));
        assertThat(change(cookieValue(cookie), cookieValue(cookie)).statusCode()).isEqualTo(200);
    }

    @Test
    void anEmailLinkOpenedFromAnotherSiteLoadsOnlyTheSpaAndTheSpasSameOriginRequestsThenWork() {
        // The navigation from webmail or a desktop client: a top-level GET with no cookies (Strict is withheld).
        HttpResponse<String> navigation = http.get("/", "Sec-Fetch-Site", "cross-site", "Sec-Fetch-Mode", "navigate",
                "Sec-Fetch-Dest", "document", "Accept", "text/html");
        assertThat(navigation.statusCode()).isEqualTo(200);
        assertThat(navigation.body()).contains("static probe");
        // The token in a verification or reset link is in the fragment, which is never sent; nothing changes on GET.

        // The SPA then asks for the session state (same origin, so the browser would send any Strict cookie it holds).
        String token = latestToken(navigation, http.get("/api/test/csrf-session",
                cookieHeader(setCookie(navigation, COOKIE).map(RealServerClient::cookieValue).orElse(null))));
        HttpResponse<String> post = change(token, token);
        assertThat(post.statusCode()).isEqualTo(200);
        assertThat(post.body()).isEqualTo("changed:x");
    }

    @Test
    void everyRequestWithoutTheCookieIsIssuedOneSoTheSpaNeverStartsWithoutAToken() {
        // spa() loads the token on every request; a missing cookie is generated and set on that response.
        for (String path : new String[] {"/", "/index.html", "/assets/app.js", "/api/v1/features"}) {
            HttpResponse<String> response = http.get(path);
            assertThat(response.statusCode()).as(path).isEqualTo(200);
            assertThat(setCookie(response, COOKIE)).as(path).hasValueSatisfying(
                    c -> assertThat(c).contains("SameSite=Strict"));
        }
    }

    @Test
    void aTokenTheSpaKeptInMemoryFailsOnceTheCookieWasReplacedSoTheSpaRereadsTheCookie() {
        String old = token();
        // A navigation that did not carry the cookie led the server to issue a new one, which replaced the old cookie.
        String replaced = token();
        assertThat(replaced).isNotEqualTo(old);

        HttpResponse<String> stale = change(replaced, old);
        assertThat(stale.statusCode()).isEqualTo(403);
        assertThat(error(stale).code()).isEqualTo("CSRF_INVALID");
        assertThat(change(replaced, replaced).statusCode()).isEqualTo(200);
    }

    @Test
    void aStateChangingRequestWithoutCookieOrHeaderIsRefusedAndTheRefusalCarriesAFreshToken() {
        HttpResponse<String> refused = http.send("POST", "/api/test/csrf-change", "x", "Content-Type", "text/plain");

        assertThat(refused.statusCode()).isEqualTo(403);
        assertThat(error(refused).code()).isEqualTo("CSRF_INVALID");
        assertThat(refused.headers().firstValue("content-type")).hasValueSatisfying(
                v -> assertThat(v).startsWith("application/json"));
        // the SPA can recover from the refusal by reading the new cookie and sending the request again
        String fresh = cookieValue(setCookie(refused, COOKIE).orElseThrow());
        assertThat(fresh).isNotBlank();
        assertThat(change(fresh, fresh).statusCode()).isEqualTo(200);
    }

    @Test
    void aTokenIsStillObtainableAndUsableAfterSessionlessErrors() {
        HttpResponse<String> unauthorized = http.get("/api/test/csrf-private");
        HttpResponse<String> notFound = http.get("/api/v1/does-not-exist");
        HttpResponse<String> badToken = http.send("POST", "/api/test/csrf-change", "x", "Content-Type", "text/plain",
                "Cookie", COOKIE + "=forged", "X-XSRF-TOKEN", "other");
        assertThat(unauthorized.statusCode()).isEqualTo(401);
        assertThat(error(unauthorized).code()).isEqualTo("SESSION_REQUIRED");
        assertThat(notFound.statusCode()).isEqualTo(404);
        assertThat(badToken.statusCode()).isEqualTo(403);
        for (HttpResponse<String> response : List.of(unauthorized, notFound, badToken)) {
            assertThat(setCookies(response)).noneMatch(c -> c.toUpperCase().startsWith("JSESSIONID")
                    || c.toUpperCase().startsWith("SESSION"));
        }

        String token = token();
        assertThat(change(token, token).statusCode()).isEqualTo(200);
    }

    @Test
    void aPresentedTokenIsKeptAcrossRequestsAndTabsAndNotRotatedPerRequest() {
        String token = token();

        // Another tab of the same site sends the same cookie (same-site requests carry Strict cookies).
        HttpResponse<String> again = http.get("/api/test/csrf-session", "Cookie", COOKIE + "=" + token);
        assertThat(setCookie(again, COOKIE)).isEmpty();
        HttpResponse<String> spa = http.get("/", "Cookie", COOKIE + "=" + token);
        assertThat(setCookie(spa, COOKIE)).isEmpty();
        for (int i = 0; i < 3; i++) {
            HttpResponse<String> post = change(token, token);
            assertThat(post.statusCode()).isEqualTo(200);
            assertThat(setCookie(post, COOKIE)).isEmpty();
        }
    }

    private String token() {
        return cookieValue(setCookie(http.get("/api/test/csrf-session"), COOKIE).orElseThrow());
    }

    /** The cookie the browser would hold after these responses: the last one set wins. */
    private static String latestToken(HttpResponse<?>... responses) {
        String token = null;
        for (HttpResponse<?> response : responses) {
            token = setCookie(response, COOKIE).map(RealServerClient::cookieValue).orElse(token);
        }
        assertThat(token).as("a CSRF cookie was issued").isNotBlank();
        return token;
    }

    private static String[] cookieHeader(String token) {
        return token == null ? new String[0] : new String[] {"Cookie", COOKIE + "=" + token};
    }

    private HttpResponse<String> change(String cookie, String header) {
        return http.send("POST", "/api/test/csrf-change", "x", "Content-Type", "text/plain", "Cookie",
                COOKIE + "=" + cookie, "X-XSRF-TOKEN", header);
    }

    private ApiError error(HttpResponse<String> response) {
        return json.readValue(response.body(), ApiError.class);
    }
}
