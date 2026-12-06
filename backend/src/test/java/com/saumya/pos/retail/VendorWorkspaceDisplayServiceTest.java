package com.saumya.pos.retail;

import com.saumya.pos.retail.internal.BranchConfiguration;
import com.saumya.pos.retail.internal.BranchConfigurationRepository;
import com.saumya.pos.security.AuthorizationContext;
import com.saumya.pos.security.VendorWorkspaceDisplay;
import com.saumya.pos.tenant.TenantLifecycleService;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class VendorWorkspaceDisplayServiceTest {
    @Test
    void resolvesDisplayNamesThroughOwningModuleBoundaries() {
        var authorization = mock(AuthorizationContext.class);
        var branches = mock(BranchConfigurationRepository.class);
        var tenants = mock(TenantLifecycleService.class);
        var branch = mock(BranchConfiguration.class);
        when(branch.name()).thenReturn("North Depot");
        when(authorization.current()).thenReturn(new AuthorizationContext.Context("admin@example.test",31L,41L,
                "31:admin@example.test",java.util.Set.of("POS_VIEW"),false,false,true));
        when(branches.findByTenantAndId(31L, 41L)).thenReturn(Optional.of(branch));
        when(tenants.get(31L)).thenReturn(new TenantLifecycleService.TenantSummary(
                31L, "helio-rural", "Helio Rural Energy", "Helio Rural Energy Ltd",
                null, null, null, null, "ACTIVE", null, "admin@example.test",
                null, null, 1L, null));

        var service = new VendorWorkspaceDisplayService(authorization, branches, tenants);

        assertThat(service.display())
                .contains(new VendorWorkspaceDisplay.Display("Helio Rural Energy", "North Depot"));
        verify(authorization, times(2)).current();
        verify(branches).findByTenantAndId(31L, 41L);
        verify(tenants).get(31L);
        verify(branch).name();
        verifyNoMoreInteractions(authorization, branches, tenants, branch);
    }

    @Test
    void returnsNoDisplayWhenTheBranchDoesNotBelongToTheAuthenticatedTenant() {
        var authorization = mock(AuthorizationContext.class);
        var branches = mock(BranchConfigurationRepository.class);
        var tenants = mock(TenantLifecycleService.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context("admin@example.test",31L,99L,
                "31:admin@example.test",java.util.Set.of("POS_VIEW"),false,false,true));
        when(branches.findByTenantAndId(31L, 99L)).thenReturn(Optional.empty());

        var service = new VendorWorkspaceDisplayService(authorization, branches, tenants);

        assertThat(service.display()).isEmpty();
        verify(authorization, times(2)).current();
        verify(branches).findByTenantAndId(31L, 99L);
        verifyNoMoreInteractions(authorization, branches);
        verifyNoInteractions(tenants);
    }
    @Test
    void deniesCustomerActorBeforeBranchOrTenantDisplayLookups() {
        var authorization = mock(AuthorizationContext.class);
        var branches = mock(BranchConfigurationRepository.class);
        var tenants = mock(TenantLifecycleService.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
                "customer@example.test", null, null, null,
                java.util.Set.of("CUSTOMER"), false, true, false));

        var service = new VendorWorkspaceDisplayService(authorization, branches, tenants);

        org.assertj.core.api.Assertions.assertThatThrownBy(service::display)
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        verify(authorization).current();
        verifyNoInteractions(branches, tenants);
    }

}
