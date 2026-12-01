package com.saumya.pos.retail;

import com.saumya.pos.retail.internal.BranchConfiguration;
import com.saumya.pos.retail.internal.BranchConfigurationRepository;
import com.saumya.pos.security.VendorWorkspaceDisplay;
import com.saumya.pos.tenant.TenantLifecycleService;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class VendorWorkspaceDisplayServiceTest {
    @Test
    void resolvesDisplayNamesThroughOwningModuleBoundaries() {
        var branches = mock(BranchConfigurationRepository.class);
        var tenants = mock(TenantLifecycleService.class);
        var branch = mock(BranchConfiguration.class);
        when(branch.name()).thenReturn("North Depot");
        when(branches.findByTenantAndId(31L, 41L)).thenReturn(Optional.of(branch));
        when(tenants.get(31L)).thenReturn(new TenantLifecycleService.TenantSummary(
                31L, "helio-rural", "Helio Rural Energy", "Helio Rural Energy Ltd",
                null, null, null, null, "ACTIVE", null, "admin@example.test",
                null, null, 1L, null));

        var service = new VendorWorkspaceDisplayService(branches, tenants);

        assertThat(service.display(31L, 41L))
                .contains(new VendorWorkspaceDisplay.Display("Helio Rural Energy", "North Depot"));
        verify(branches).findByTenantAndId(31L, 41L);
        verify(tenants).get(31L);
        verify(branch).name();
        verifyNoMoreInteractions(branches, tenants, branch);
    }

    @Test
    void returnsNoDisplayWhenTheBranchDoesNotBelongToTheAuthenticatedTenant() {
        var branches = mock(BranchConfigurationRepository.class);
        var tenants = mock(TenantLifecycleService.class);
        when(branches.findByTenantAndId(31L, 99L)).thenReturn(Optional.empty());

        var service = new VendorWorkspaceDisplayService(branches, tenants);

        assertThat(service.display(31L, 99L)).isEmpty();
        verify(branches).findByTenantAndId(31L, 99L);
        verifyNoInteractions(tenants);
    }
}
