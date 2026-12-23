package com.saumya.pos.subscription;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.saumya.pos.security.AuthorizationContext;
import com.saumya.pos.subscription.internal.*;
import com.saumya.pos.tenant.TenantLifecycleService;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class TenantSubscriptionServiceAuthorizationTest {
    @Test
    void subscriptionWritesAndReadsRejectVendorBeforeAnyPersistenceOrTenantLookup() {
        var subscriptions=mock(TenantSubscriptionRepository.class);
        var plans=mock(SubscriptionPlanRepository.class);
        var versions=mock(SubscriptionPlanVersionRepository.class);
        var events=mock(SubscriptionEventRepository.class);
        var invoices=mock(SubscriptionInvoiceRepository.class);
        var payments=mock(SubscriptionPaymentRepository.class);
        var tenants=mock(TenantLifecycleService.class);
        var authorization=mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context("vendor", 7L, 12L, String.valueOf(7L) + ":" + ("vendor"), java.util.Set.of("POS_VIEW"), false, false, true));
        var service=new TenantSubscriptionServiceImpl(subscriptions,plans,versions,events,invoices,
            payments,tenants,new ObjectMapper(),Clock.systemUTC());
        ReflectionTestUtils.setField(service,"authorization",authorization);

        denied(()->service.create(null,"vendor",null));
        denied(()->service.transition(1L,"CANCELLED","reason","vendor",0L,null));
        denied(()->service.forTenant(7L));
        denied(service::all);
        denied(()->service.events(1L));
        denied(()->service.billingHistory(1L));
        denied(()->service.mockInvoice(1L,2L));

        verifyNoInteractions(subscriptions,plans,versions,events,invoices,payments,tenants);
    }

    @Test
    void currentFreeTrialActivatesAtAssignmentWhilePaidPlanAwaitsPayment() {
        var now=java.time.Instant.parse("2026-12-03T12:00:00Z");
        var clock=Clock.fixed(now,java.time.ZoneOffset.UTC);
        var subscriptions=mock(TenantSubscriptionRepository.class);
        var plans=mock(SubscriptionPlanRepository.class);
        var versions=mock(SubscriptionPlanVersionRepository.class);
        var events=mock(SubscriptionEventRepository.class);
        var invoices=mock(SubscriptionInvoiceRepository.class);
        var payments=mock(SubscriptionPaymentRepository.class);
        var tenants=mock(TenantLifecycleService.class);
        var tenant=new TenantLifecycleService.TenantSummary(7L,"vendor","Vendor","Vendor Ltd",null,null,null,null,
            "ACTIVE",null,"admin@vendor.test",now,now,0L,null);
        when(tenants.get(7L)).thenReturn(tenant);
        var plan=mock(SubscriptionPlan.class);
        when(plan.active()).thenReturn(true);
        when(plan.id()).thenReturn(1L);
        when(plan.currentVersion()).thenReturn(1);
        when(plans.findById(1L)).thenReturn(java.util.Optional.of(plan));
        when(subscriptions.saveAndFlush(any(TenantSubscription.class))).thenAnswer(invocation->{
            var subscription=invocation.getArgument(0,TenantSubscription.class);
            ReflectionTestUtils.setField(subscription,"id",42L);
            return subscription;
        });
        var authorization=mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "platform",null,null,null,java.util.Set.of("PLATFORM_SUBSCRIPTION_ADJUST"),true,false,false));
        var platformAudit=mock(com.saumya.pos.shared.PlatformAuditPort.class);
        var service=new TenantSubscriptionServiceImpl(subscriptions,plans,versions,events,invoices,payments,
            tenants,new ObjectMapper(),clock,platformAudit);
        ReflectionTestUtils.setField(service,"authorization",authorization);
        var input=new TenantSubscriptionService.SubscriptionInput(7L,1L,java.time.LocalDate.now(clock),
            null,"Approved assignment",true,1);
        for (var price : java.util.List.of(java.math.BigDecimal.ZERO,java.math.BigDecimal.TEN)) {
            var version=new SubscriptionPlanVersion(1L,1,price,"INR","MONTHLY",1,512,1,0,
                "{\"features\":{\"POS\":true}}",true,0,"{}","Trial","platform",now);
            when(versions.findById(any(SubscriptionPlanVersion.Key.class))).thenReturn(java.util.Optional.of(version));
            var result=service.create(input,"platform",null);
            org.assertj.core.api.Assertions.assertThat(result.status()).isEqualTo(price.signum()==0?"ACTIVE":"PENDING");
        }
        verifyNoInteractions(invoices,payments);
        var eventRows=org.mockito.ArgumentCaptor.forClass(SubscriptionEvent.class);
        verify(events,times(2)).saveAndFlush(eventRows.capture());
        assertThat(eventRows.getAllValues()).allSatisfy(event->{
            assertThat(event.beforeState()).isNull();
            assertThat(event.afterState()).contains("\"tenantId\":7");
        });
        var afterRows=org.mockito.ArgumentCaptor.forClass(String.class);
        verify(platformAudit,times(2)).recordChange(eq("platform"),eq("TENANT_SUBSCRIPTION_CREATED"),
            eq("TENANT_SUBSCRIPTION"),eq("42"),eq(7L),eq("Approved assignment"),isNull(),isNull(),afterRows.capture());
        assertThat(afterRows.getAllValues()).allSatisfy(snapshot->assertThat(snapshot).contains("\"planId\":1"));
    }

    @Test
    void mockInvoiceUsesTheResolvedTenantAndReturnsNotFoundForAnUnrelatedInvoice() {
        var subscriptions=mock(TenantSubscriptionRepository.class);
        var invoices=mock(SubscriptionInvoiceRepository.class);
        var subscription=mock(TenantSubscription.class);
        when(subscriptions.findById(1L)).thenReturn(java.util.Optional.of(subscription));
        when(subscription.id()).thenReturn(1L);
        when(subscription.tenantId()).thenReturn(7L);
        var authorization=mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "platform",null,null,null,java.util.Set.of("PLATFORM_SUBSCRIPTION_VIEW"),true,false,false));
        var service=new TenantSubscriptionServiceImpl(subscriptions,null,null,null,invoices,null,null,null,Clock.systemUTC());
        ReflectionTestUtils.setField(service,"authorization",authorization);

        assertThatThrownBy(()->service.mockInvoice(1L,2L))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                exception->org.assertj.core.api.Assertions.assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        verify(invoices).findByIdAndSubscriptionIdAndTenantId(2L,1L,7L);
    }

    @Test
    void subscriptionMetricsRequirePlatformAnalyticsBeforeReadingAggregateCounts() {
        var subscriptions=mock(TenantSubscriptionRepository.class);
        var service=new TenantSubscriptionServiceImpl(subscriptions,null,null,null,null,null,null,null,Clock.systemUTC());
        try {
            for (String actor : java.util.List.of(AuthorizationContext.ACTOR_CONTEXT_VENDOR,AuthorizationContext.ACTOR_CONTEXT_PLATFORM)) {
                SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                    "operator","n/a",java.util.List.of(new SimpleGrantedAuthority(actor),
                    new SimpleGrantedAuthority("PLATFORM_SUBSCRIPTION_VIEW"))));
                denied(service::statusCounts);
            }
            verifyNoInteractions(subscriptions);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void staleSubscriptionVersionCannotChangeStatusOrWriteHistory() {
        var subscriptions=mock(TenantSubscriptionRepository.class);
        var subscription=mock(TenantSubscription.class);
        var events=mock(SubscriptionEventRepository.class);
        var authorization=mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context("platform",null,null,null,
            java.util.Set.of("PLATFORM_SUBSCRIPTION_ADJUST"),true,false,false));
        when(subscriptions.findById(1L)).thenReturn(java.util.Optional.of(subscription));
        when(subscription.version()).thenReturn(3L);
        var service=new TenantSubscriptionServiceImpl(subscriptions,null,null,events,null,null,null,null,Clock.systemUTC());
        ReflectionTestUtils.setField(service,"authorization",authorization);

        assertThatThrownBy(()->service.transition(1L,"SUSPENDED","reason","platform",2L,null))
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("status",HttpStatus.CONFLICT);
        verify(subscription).version();
        verifyNoMoreInteractions(subscription);
        verifyNoInteractions(events);
    }

    @Test
    void platformActorWithoutSubscriptionAdjustCannotCreateOrTransitionBeforeAnyAccess() {
        var subscriptions=mock(TenantSubscriptionRepository.class);
        var plans=mock(SubscriptionPlanRepository.class);
        var versions=mock(SubscriptionPlanVersionRepository.class);
        var events=mock(SubscriptionEventRepository.class);
        var invoices=mock(SubscriptionInvoiceRepository.class);
        var payments=mock(SubscriptionPaymentRepository.class);
        var tenants=mock(TenantLifecycleService.class);
        var authorization=mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context("platform",null,null,null,
            java.util.Set.of("PLATFORM_SUBSCRIPTION_VIEW"),true,false,false));
        var service=new TenantSubscriptionServiceImpl(subscriptions,plans,versions,events,invoices,
            payments,tenants,new ObjectMapper(),Clock.systemUTC());
        ReflectionTestUtils.setField(service,"authorization",authorization);

        denied(()->service.create(null,"platform",null));
        denied(()->service.transition(1L,"CANCELLED","Reason","platform",0L,null));

        verify(authorization,times(2)).current();
        verifyNoMoreInteractions(authorization);
        verifyNoInteractions(subscriptions,plans,versions,events,invoices,payments,tenants);
    }

    @Test
    void platformActorWithoutSubscriptionViewCannotReadSubscriptionDetailsBeforeAnyAccess() {
        var subscriptions=mock(TenantSubscriptionRepository.class);
        var plans=mock(SubscriptionPlanRepository.class);
        var versions=mock(SubscriptionPlanVersionRepository.class);
        var events=mock(SubscriptionEventRepository.class);
        var invoices=mock(SubscriptionInvoiceRepository.class);
        var payments=mock(SubscriptionPaymentRepository.class);
        var tenants=mock(TenantLifecycleService.class);
        var authorization=mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context("platform",null,null,null,
            java.util.Set.of("PLATFORM_SUBSCRIPTION_ADJUST"),true,false,false));
        var service=new TenantSubscriptionServiceImpl(subscriptions,plans,versions,events,invoices,
            payments,tenants,new ObjectMapper(),Clock.systemUTC());
        ReflectionTestUtils.setField(service,"authorization",authorization);

        denied(()->service.forTenant(7L));
        denied(service::all);
        denied(()->service.events(1L));
        denied(()->service.billingHistory(1L));
        denied(()->service.mockInvoice(1L,2L));

        verify(authorization,times(5)).current();
        verifyNoMoreInteractions(authorization);
        verifyNoInteractions(subscriptions,plans,versions,events,invoices,payments,tenants);
    }

    private static void denied(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("status", HttpStatus.FORBIDDEN);
    }
}
