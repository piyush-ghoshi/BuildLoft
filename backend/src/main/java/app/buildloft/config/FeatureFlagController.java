package app.buildloft.config;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public, read-only view of feature flags so the frontend can hide disabled features. */
@RestController
@RequestMapping("/api/v1/features")
class FeatureFlagController {

    private final BuildloftProperties properties;

    FeatureFlagController(BuildloftProperties properties) {
        this.properties = properties;
    }

    @GetMapping
    BuildloftProperties.Features features() {
        return properties.features();
    }
}
