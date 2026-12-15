package com.saumya.pos.platform;

import com.saumya.pos.identity.IdentityProvisioningService;
import com.saumya.pos.membership.MembershipService;
import com.saumya.pos.retail.BranchProvisioningService;
import com.saumya.pos.subscription.TenantSubscriptionService;
import com.saumya.pos.tenant.TenantLifecycleService;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.http.HttpStatus;
import com.saumya.pos.identity.VendorAdminInvitationNotifications;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class PlatformAdminServiceAuthorizationTest {
    @AfterEach void clearSecurityContext(){SecurityContextHolder.clearContext();}
    private void authenticate(String username,String... permissions){
        var authorities=java.util.stream.Stream.concat(java.util.Arrays.stream(permissions).map(SimpleGrantedAuthority::new),java.util.stream.Stream.of(new SimpleGrantedAuthority(permissions.length>0&&permissions[0].startsWith("PLATFORM_")?com.saumya.pos.security.AuthorizationContext.ACTOR_CONTEXT_PLATFORM:com.saumya.pos.security.AuthorizationContext.ACTOR_CONTEXT_VENDOR))).toList();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(username,"n/a",authorities));
    }
    private PlatformAdminService service(TenantLifecycleService tenants){
        return new PlatformAdminService(tenants,mock(BranchProvisioningService.class),mock(MembershipService.class),
            mock(IdentityProvisioningService.class),mock(PlatformAuditService.class),mock(HealthEndpoint.class),Clock.systemUTC(),
            mock(TenantSubscriptionService.class));
    }
    private record Collaborators(TenantLifecycleService tenants, BranchProvisioningService branches,
            MembershipService memberships, IdentityProvisioningService identities, PlatformAuditService audit,
            HealthEndpoint health, TenantSubscriptionService subscriptions,
            VendorAdminInvitationNotifications notifications, PlatformAdminService service) {}
    private Collaborators collaborators() {
        var tenants=mock(TenantLifecycleService.class);
        var branches=mock(BranchProvisioningService.class);
        var memberships=mock(MembershipService.class);
        var identities=mock(IdentityProvisioningService.class);
        var audit=mock(PlatformAuditService.class);
        var health=mock(HealthEndpoint.class);
        var subscriptions=mock(TenantSubscriptionService.class);
        var notifications=mock(VendorAdminInvitationNotifications.class);
        var service=new PlatformAdminService(tenants,branches,memberships,identities,audit,health,
            Clock.systemUTC(),subscriptions,notifications);
        return new Collaborators(tenants,branches,memberships,identities,audit,health,subscriptions,notifications,service);
    }
    private static void denied(String reason,
            org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        assertThatThrownBy(operation)
            .isInstanceOfSatisfying(ResponseStatusException.class,error -> {
                assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
                assertThat(error.getReason()).contains(reason);
            });
    }
    @Test void onboardingIsDeniedAtApplicationServiceWithoutCreatePermission(){
        var tenants=mock(TenantLifecycleService.class);authenticate("operator@platform.test","PLATFORM_SUPPORT_ACCESS");
        denied("PLATFORM_TENANT_CREATE",()->service(tenants).onboard(null,"operator@platform.test",null));
        verifyNoInteractions(tenants);
    }
    @Test void tenantUpdateRequiresTenantUpdatePermissionBeforeTenantReadsOrWrites(){
        var tenants=mock(TenantLifecycleService.class);
        authenticate("operator@platform.test","PLATFORM_AUDIT_VIEW");
        var update=new TenantLifecycleService.ProfileUpdate(
            "Vendor","Vendor Legal","vendor@example.test","1234567890","TAX-123","Vendor address",true);
        denied("PLATFORM_TENANT_UPDATE",()->service(tenants).update(910001L,update,"operator@platform.test",null));
        verifyNoInteractions(tenants);
    }

    @Test void actorCannotInvokeTenantUpdateForAnotherPlatformIdentity(){
        var tenants=mock(TenantLifecycleService.class);authenticate("actual@platform.test","PLATFORM_TENANT_UPDATE");
        denied("does not match",()->service(tenants).update(1,null,"forged@platform.test",null));
        verifyNoInteractions(tenants);
    }
    @Test void dashboardRequiresAnalyticsPermissionAtApplicationService(){
        var tenants=mock(TenantLifecycleService.class);authenticate("operator@platform.test","PLATFORM_AUDIT_VIEW");
        denied("PLATFORM_ANALYTICS_VIEW",()->service(tenants).dashboard());
        verifyNoInteractions(tenants);
    }
    @Test void vendorAuthorityCannotInvokePlatformOperations(){
        var tenants=mock(TenantLifecycleService.class);authenticate("vendor","VENDOR_AUDIT_VIEW");
        denied("Explicit Platform actor context required",()->service(tenants).tenants(null,null,0,20));
        verifyNoInteractions(tenants);
    }

    @Test void tenantTransitionRequiresTheSpecificLifecyclePermissionBeforeTenantReadsOrWrites(){
        var tenants=mock(TenantLifecycleService.class);
        authenticate("operator@platform.test","PLATFORM_TENANT_UPDATE");
        denied("PLATFORM_TENANT_SUSPEND",()->service(tenants).transition(910001L,
            com.saumya.pos.tenant.TenantStatus.SUSPENDED,"P0-02 denial","operator@platform.test",null));
        verifyNoInteractions(tenants);
    }
    @Test void tenantDirectoryRequiresTenantViewPermissionBeforeSearch(){
        var tenants=mock(TenantLifecycleService.class);
        authenticate("operator@platform.test","PLATFORM_AUDIT_VIEW");
        denied("PLATFORM_TENANT_VIEW",()->service(tenants).tenants(null,null,0,20));
        verifyNoInteractions(tenants);
    }

    @Test void tenantClosureRequiresClosePermissionBeforeTenantReadsOrWrites(){
        var tenants=mock(TenantLifecycleService.class);
        authenticate("operator@platform.test","PLATFORM_TENANT_UPDATE");
        denied("PLATFORM_TENANT_CLOSE",()->service(tenants).transition(910001L,
            com.saumya.pos.tenant.TenantStatus.CLOSED,"P0-02 denial","operator@platform.test",null));
        verifyNoInteractions(tenants);
    }

    @Test void everyPlatformAdminMethodRejectsVendorActorWithExact403BeforeCollaboratorAccess(){
        var f=collaborators();
        authenticate("employee@vendor.test","USER_VIEW","PRODUCT_VIEW");
        denied("Explicit Platform actor context required",
            ()->f.service().onboard(null,"employee@vendor.test",null));
        denied("Explicit Platform actor context required",
            ()->f.service().update(910001L,null,"employee@vendor.test",null));
        denied("Explicit Platform actor context required",
            ()->f.service().transition(910001L,com.saumya.pos.tenant.TenantStatus.SUSPENDED,
                "lifecycle test","employee@vendor.test",null));
        denied("Explicit Platform actor context required",
            ()->f.service().tenants(null,null,0,20));
        denied("Explicit Platform actor context required",()->f.service().dashboard());
        verifyNoInteractions(f.tenants(),f.branches(),f.memberships(),f.identities(),
            f.audit(),f.health(),f.subscriptions(),f.notifications());
    }

    @Test void tenantReactivationRequiresReactivatePermissionBeforeTenantReadsOrWrites(){
        var tenants=mock(TenantLifecycleService.class);
        authenticate("operator@platform.test","PLATFORM_TENANT_UPDATE");
        denied("PLATFORM_TENANT_REACTIVATE",()->service(tenants).transition(910001L,
            com.saumya.pos.tenant.TenantStatus.ACTIVE,"P0-02 denial","operator@platform.test",null));
        verifyNoInteractions(tenants);
    }

}
