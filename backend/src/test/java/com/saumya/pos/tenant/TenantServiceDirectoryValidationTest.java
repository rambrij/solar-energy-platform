package com.saumya.pos.tenant;

import com.saumya.pos.tenant.internal.Tenant;
import com.saumya.pos.tenant.internal.TenantRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class TenantServiceDirectoryValidationTest {
    @AfterEach void clearSecurity(){SecurityContextHolder.clearContext();}

    @Test void directTenantCreationRequiresPlatformGrantBeforeSequenceOrRepositoryAccess(){
        var repository=mock(TenantRepository.class);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            "vendor-operator","n/a",java.util.List.of(new SimpleGrantedAuthority("POS_VIEW"),
            new SimpleGrantedAuthority(com.saumya.pos.security.AuthorizationContext.ACTOR_CONTEXT_VENDOR))));
        var service=new TenantService(repository,null,Clock.systemUTC());
        assertThatThrownBy(()->service.create(null)).isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("Explicit Platform actor context required")
            .hasFieldOrPropertyWithValue("status",HttpStatus.FORBIDDEN);
        verifyNoInteractions(repository);
    }

    @Test void onlyThePlatformSelectedActiveTenantIsAvailableToPublicShopping(){
        var repository=mock(TenantRepository.class);
        var selection=mock(com.saumya.pos.shared.MarketplaceSelection.class);
        var selected=tenant(72,"public-seller");
        var posOnly=tenant(73,"pos-only-vendor");
        when(selection.selectedSlug()).thenReturn(Optional.of("public-seller"));
        when(repository.findBySlugAndLifecycleStatus("public-seller",TenantStatus.ACTIVE)).thenReturn(Optional.of(selected));
        when(repository.findBySlugAndLifecycleStatus("pos-only-vendor",TenantStatus.ACTIVE)).thenReturn(Optional.of(posOnly));
        var service=new TenantService(repository,null,Clock.systemUTC());
        ReflectionTestUtils.setField(service,"marketplaceSelection",selection);

        assertThat(service.selectedOnlineVendor()).get()
            .extracting(TenantLifecycleService.TenantSummary::slug).isEqualTo("public-seller");
        assertThat(service.allowsOnline("public-seller")).isTrue();
        assertThat(service.allowsOnline("pos-only-vendor")).isFalse();
        assertThat(service.activeVendor("public-seller").slug()).isEqualTo("public-seller");
        assertThatThrownBy(()->service.activeVendor("pos-only-vendor"))
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("status",HttpStatus.NOT_FOUND);
        verify(repository,never()).findBySlugAndLifecycleStatus("pos-only-vendor",TenantStatus.ACTIVE);
    }

    @Test void activeVendorEnumerationUsesOnlyActiveNonblankTenantRowsForScheduledWorkers(){
        var repository=mock(TenantRepository.class);
        var selection=mock(com.saumya.pos.shared.MarketplaceSelection.class);
        var first=tenant(74,"active-alpha");
        var legacyBlankSlug=tenant(75," ");
        var second=tenant(76,"active-beta");
        when(repository.findByLifecycleStatusAndSlugIsNotNullOrderByNameAscIdAsc(TenantStatus.ACTIVE))
            .thenReturn(List.of(first,legacyBlankSlug,second));
        var service=new TenantService(repository,null,Clock.systemUTC());
        ReflectionTestUtils.setField(service,"marketplaceSelection",selection);

        assertThat(service.activeVendors()).extracting(TenantLifecycleService.TenantSummary::slug)
            .containsExactly("active-alpha","active-beta");

        verify(repository).findByLifecycleStatusAndSlugIsNotNullOrderByNameAscIdAsc(TenantStatus.ACTIVE);
        verifyNoMoreInteractions(repository);
        verifyNoInteractions(selection);
    }

    @Test void publicShoppingIsUnavailableWhenNoSellerIsSelectedOrTheSelectedTenantIsInactive(){
        var repository=mock(TenantRepository.class);
        var selection=mock(com.saumya.pos.shared.MarketplaceSelection.class);
        when(selection.selectedSlug()).thenReturn(Optional.empty()).thenReturn(Optional.of("pending-vendor"));
        when(repository.findBySlugAndLifecycleStatus("pending-vendor",TenantStatus.ACTIVE)).thenReturn(Optional.empty());
        var service=new TenantService(repository,null,Clock.systemUTC());
        ReflectionTestUtils.setField(service,"marketplaceSelection",selection);

        assertThat(service.selectedOnlineVendor()).isEmpty();
        assertThat(service.allowsOnline("any-active-vendor")).isFalse();
        assertThat(service.selectedOnlineVendor()).isEmpty();
        assertThat(service.allowsOnline("pending-vendor")).isFalse();
    }

    @Test void everyPlatformTenantMutationAndAdministrativeReadRejectVendorBeforeRepositoryOrSequence(){
        var repository=mock(TenantRepository.class);
        var sequences=mock(com.saumya.pos.tenant.internal.TenantSequenceRepository.class);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            "vendor-operator","n/a",java.util.List.of(new SimpleGrantedAuthority("POS_VIEW"),
            new SimpleGrantedAuthority(com.saumya.pos.security.AuthorizationContext.ACTOR_CONTEXT_VENDOR))));
        var service=new TenantService(repository,sequences,Clock.systemUTC());

        assertThatThrownBy(()->service.updateProfile(7,null)).isInstanceOf(ResponseStatusException.class).hasFieldOrPropertyWithValue("status",HttpStatus.FORBIDDEN);
        assertThatThrownBy(()->service.transition(7,TenantStatus.SUSPENDED)).isInstanceOf(ResponseStatusException.class).hasFieldOrPropertyWithValue("status",HttpStatus.FORBIDDEN);
        assertThatThrownBy(()->service.assignOnlineBranch(7,12)).isInstanceOf(ResponseStatusException.class).hasFieldOrPropertyWithValue("status",HttpStatus.FORBIDDEN);
        assertThatThrownBy(service::statusCounts).isInstanceOf(ResponseStatusException.class).hasFieldOrPropertyWithValue("status",HttpStatus.FORBIDDEN);
        assertThatThrownBy(()->service.search(null,null,0,20)).isInstanceOf(ResponseStatusException.class).hasFieldOrPropertyWithValue("status",HttpStatus.FORBIDDEN);

        verifyNoInteractions(repository,sequences);
    }

    private static Tenant tenant(long id,String slug){
        Instant now=Instant.parse("2026-11-29T00:00:00Z");
        Tenant tenant=new Tenant(id,slug,slug,"Vendor Ltd",null,null,null,null,"admin@"+slug+".test",now,now);
        tenant.transitionTo(TenantStatus.UNDER_REVIEW,now.plusSeconds(1));
        tenant.transitionTo(TenantStatus.ACTIVE,now.plusSeconds(2));
        return tenant;
    }
}
