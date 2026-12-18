package app.buildloft.email;

import app.buildloft.config.BuildloftProperties;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Startup checks that make a dangerous email configuration impossible to run in production, and an
 * incomplete one impossible to run anywhere (SEC-EMAIL-008, FR-EMAIL-013, FR-CONF-001, FR-CONF-002).
 * Returns every problem at once so an operator can fix them in one pass.
 */
public final class EmailProductionGuard {

    private static final int MIN_SECRET_BYTES = 32;

    private EmailProductionGuard() {}

    public static List<String> violations(BuildloftProperties app, EmailProperties email) {
        List<String> problems = new ArrayList<>();
        boolean production = app.environment() == BuildloftProperties.Environment.PRODUCTION;
        EmailProperties.Provider provider = email.provider();

        // Needed everywhere: a provider that sends or records needs a sender identity (no domain default).
        if (provider != EmailProperties.Provider.NONE && email.fromAddress() == null) {
            problems.add("buildloft.email.from-address is required when the provider is not none");
        }
        if (provider == EmailProperties.Provider.SMTP && (email.smtp().host() == null || email.smtp().host().isBlank())) {
            problems.add("buildloft.email.smtp.host is required when the provider is smtp");
        }
        if (email.linkBaseUrl() != null && !isHttpUrl(email.linkBaseUrl())) {
            problems.add("buildloft.email.link-base-url must be an absolute http(s) URL");
        }

        if (production) {
            if (provider == EmailProperties.Provider.LOG || provider == EmailProperties.Provider.RECORDING) {
                problems.add("buildloft.email.provider must not be " + provider.name().toLowerCase(Locale.ROOT) + " in production");
            }
            if (email.hashSecret() == null || email.hashSecret().getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
                problems.add("buildloft.email.hash-secret is required in production and must be at least 32 bytes");
            }
            if (provider == EmailProperties.Provider.SMTP) {
                if (!email.smtp().starttls()) {
                    problems.add("buildloft.email.smtp.starttls must be true in production");
                }
                if (email.smtp().host() != null && isLocalOrPrivateHost(email.smtp().host())) {
                    problems.add("buildloft.email.smtp.host must not be a loopback, private or mail-catcher host in production");
                }
            }
            requireHttpsPublic(problems, "buildloft.public-base-url", app.publicBaseUrl());
            if (email.linkBaseUrl() != null) {
                requireHttpsPublic(problems, "buildloft.email.link-base-url", email.linkBaseUrl());
            }
        }
        return problems;
    }

    /** Throws one exception listing every violation. */
    public static void check(BuildloftProperties app, EmailProperties email) {
        List<String> problems = violations(app, email);
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Unsafe or incomplete email configuration: " + String.join("; ", problems));
        }
    }

    private static void requireHttpsPublic(List<String> problems, String property, String url) {
        if (url == null || !isHttpUrl(url)) {
            problems.add(property + " must be an absolute https URL in production");
            return;
        }
        URI uri = URI.create(url);
        if (!"https".equals(uri.getScheme())) {
            problems.add(property + " must use https in production");
        }
        if (isLocalOrPrivateHost(uri.getHost())) {
            problems.add(property + " must not point at a loopback or private host in production");
        }
    }

    private static boolean isHttpUrl(String url) {
        try {
            URI uri = URI.create(url);
            return uri.getHost() != null && ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Loopback, private ranges, link-local, single-label names and the local mail catcher. Textual check only: no DNS. */
    static boolean isLocalOrPrivateHost(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        if (h.startsWith("[") && h.endsWith("]")) {
            h = h.substring(1, h.length() - 1);
        }
        if (h.equals("localhost") || h.endsWith(".localhost") || h.equals("mailpit") || h.endsWith(".local")
                || h.equals("::1") || h.equals("0.0.0.0") || h.equals("::")) {
            return true;
        }
        if (h.matches("\\d{1,3}(\\.\\d{1,3}){3}")) {
            String[] p = h.split("\\.");
            int a = Integer.parseInt(p[0]);
            int b = Integer.parseInt(p[1]);
            return a == 127 || a == 10 || a == 0 || (a == 192 && b == 168) || (a == 172 && b >= 16 && b <= 31)
                    || (a == 169 && b == 254);
        }
        if (h.contains(":")) {
            return h.startsWith("fc") || h.startsWith("fd") || h.startsWith("fe80");
        }
        return !h.contains(".");
    }
}