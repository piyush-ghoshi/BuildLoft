package app.buildloft.email;

import app.buildloft.config.BuildloftProperties;
import java.util.List;
import java.util.Locale;

/**
 * Decides whether an address may receive mail from this environment. Production allows every valid address.
 * Every other environment allows only the configured domains, so staging and development can never email a
 * real person by accident (FR-EMAIL-003). Entries are an exact domain ({@code example.com}) or a suffix
 * wildcard ({@code *.test}, which matches {@code a.test} and {@code x.y.test} but not {@code test} itself).
 */
public final class RecipientPolicy {

    private final boolean production;
    private final List<String> allowed;

    public RecipientPolicy(BuildloftProperties.Environment environment, List<String> allowedDomains) {
        this.production = environment == BuildloftProperties.Environment.PRODUCTION;
        this.allowed = allowedDomains.stream().map(d -> d.toLowerCase(Locale.ROOT).strip()).toList();
    }

    public boolean allows(String address) {
        if (production) {
            return true;
        }
        String domain = AddressValidator.domainOf(address);
        for (String entry : allowed) {
            if (entry.startsWith("*.")) {
                if (domain.endsWith(entry.substring(1))) {
                    return true;
                }
            } else if (domain.equals(entry)) {
                return true;
            }
        }
        return false;
    }
}