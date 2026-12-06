package com.saumya.pos.shared;

import java.util.Optional;

/** Read-only port for the platform-selected public marketplace vendor. */
public interface MarketplaceSelection {
    Optional<String> selectedSlug();
}
