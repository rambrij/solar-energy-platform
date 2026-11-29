package com.saumya.pos.platform;

import com.saumya.pos.platform.internal.PlatformConfigurationRepository;
import com.saumya.pos.shared.MarketplaceSelection;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
public class PlatformMarketplaceSelection implements MarketplaceSelection {
    public static final String KEY = "MARKETPLACE.ONLINE_VENDOR";
    public static final String CATEGORY = "MARKETPLACE";

    private final PlatformConfigurationRepository configuration;

    public PlatformMarketplaceSelection(PlatformConfigurationRepository configuration) {
        this.configuration = configuration;
    }

    /** The public catalogue needs only the selected vendor slug. */
    @Override
    public Optional<String> selectedSlug() {
        return configuration.findById(KEY)
            .filter(entry -> !entry.sensitive() && CATEGORY.equals(entry.category()))
            .map(entry -> entry.plainValue())
            .filter(value -> !value.isBlank());
    }
}
