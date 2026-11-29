package com.saumya.pos.platform;

import com.saumya.pos.platform.internal.PlatformConfigurationRepository;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
public class MarketplaceSelection {
    public static final String KEY = "MARKETPLACE.ONLINE_VENDOR";
    public static final String CATEGORY = "MARKETPLACE";

    private final PlatformConfigurationRepository configuration;

    public MarketplaceSelection(PlatformConfigurationRepository configuration) {
        this.configuration = configuration;
    }

    /** The public catalogue needs only the selected vendor slug. */
    public Optional<String> selectedSlug() {
        return configuration.findById(KEY)
            .filter(entry -> !entry.sensitive() && CATEGORY.equals(entry.category()))
            .map(entry -> entry.plainValue())
            .filter(value -> !value.isBlank());
    }
}
