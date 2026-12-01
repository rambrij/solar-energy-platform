package com.saumya.pos.retail;

import com.saumya.pos.retail.internal.BranchConfigurationRepository;
import com.saumya.pos.security.VendorWorkspaceDisplay;
import com.saumya.pos.tenant.TenantLifecycleService;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only presentation adapter for the authenticated vendor workspace.
 * Tenant identity is obtained through the tenant module's public service and
 * branch identity through the retail module's tenant-qualified repository.
 */
@Service
public class VendorWorkspaceDisplayService implements VendorWorkspaceDisplay {
    private final BranchConfigurationRepository branches;
    private final TenantLifecycleService tenants;

    public VendorWorkspaceDisplayService(BranchConfigurationRepository branches,
            TenantLifecycleService tenants) {
        this.branches = Objects.requireNonNull(branches);
        this.tenants = Objects.requireNonNull(tenants);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Display> display(long tenantId, long branchId) {
        return branches.findByTenantAndId(tenantId, branchId)
                .map(branch -> new Display(tenants.get(tenantId).name(), branch.name()));
    }
}
