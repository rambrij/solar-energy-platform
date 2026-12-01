package com.saumya.pos.security;

import java.util.Optional;

/** Resolves display labels for a verified vendor membership. */
public interface VendorWorkspaceDisplay {
    record Display(String vendorName, String branchName) {}
    Optional<Display> display(long tenantId, long branchId);
}
