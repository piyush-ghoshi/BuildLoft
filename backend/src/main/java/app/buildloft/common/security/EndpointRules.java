package app.buildloft.common.security;

import java.util.List;

/**
 * A module's declared endpoint rules. Each module that maps an endpoint registers one bean of this type next to its
 * controllers; the security configuration applies all of them and denies everything else (FR-ID-035).
 */
@FunctionalInterface
public interface EndpointRules {

    List<EndpointRule> rules();
}
