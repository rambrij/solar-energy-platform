package com.saumya.pos.retail;

import com.saumya.pos.retail.internal.BranchConfigurationRepository;
import com.saumya.pos.security.AuthorizationContext;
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
    private final AuthorizationContext authorization;
    private final BranchConfigurationRepository branches;
    private final TenantLifecycleService tenants;

    public VendorWorkspaceDisplayService(AuthorizationContext authorization,
            BranchConfigurationRepository branches, TenantLifecycleService tenants) {
        this.authorization = Objects.requireNonNull(authorization);
        this.branches = Objects.requireNonNull(branches);
        this.tenants = Objects.requireNonNull(tenants);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Display> display() {
        var ctx = authorization.current();
        ctx.requireVendorMembership();
        if (ctx.branchId() == null) return Optional.empty();
        long tenant = authorization.current().tenantId();
        long branchId = ctx.branchId();
        return branches.findByTenantAndId(tenant, branchId)
                .map(branch -> new Display(tenants.get(tenant).name(), branch.name()));
    }
}
