package com.saumya.pos.subscription;

import com.saumya.pos.subscription.internal.SubscriptionEventRepository;
import com.saumya.pos.subscription.internal.SubscriptionInvoiceRepository;
import com.saumya.pos.subscription.internal.SubscriptionPaymentRepository;
import com.saumya.pos.subscription.internal.SubscriptionPlanVersionRepository;
import com.saumya.pos.subscription.internal.TenantSubscriptionRepository;
import com.saumya.pos.tenant.TenantLifecycleService;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.mock;

class MockSubscriptionBillingJobPolicyTest {
    private MockSubscriptionBillingJob job(String[] profiles, boolean allowNonTestProfiles) {
        var environment = new MockEnvironment();
        environment.setActiveProfiles(profiles);
        return new MockSubscriptionBillingJob(
            mock(TenantSubscriptionRepository.class),
            mock(SubscriptionInvoiceRepository.class),
            mock(SubscriptionPaymentRepository.class),
            mock(SubscriptionPlanVersionRepository.class),
            mock(SubscriptionEventRepository.class),
            mock(TenantLifecycleService.class),
            mock(MockSubscriptionBillingReminder.class),
            Clock.systemUTC(),
            environment,
            true,
            "SUCCESS",
            2,
            60,
            allowNonTestProfiles
        );
    }

    @Test
    void localOrTestOnlyProfilesCanEnableSimulationWithoutDeploymentOptIn() {
        assertThatCode(() -> job(new String[] {"local"}, false)).doesNotThrowAnyException();
        assertThatCode(() -> job(new String[] {"test"}, false)).doesNotThrowAnyException();
    }
    
    @Test
    void deploymentAndMixedProfilesRemainFailClosedEvenWithLegacyOverride() {
        for (String[] profiles : new String[][] {
                { "staging" }, { "prod" }, { "production" }, { "test", "staging" }, { "local", "staging" }
        }) {
            assertThatThrownBy(() -> job(profiles, false))
                    .as("Profiles %s must not silently enable mock subscription billing", java.util.Arrays.toString(profiles))
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> job(profiles, true))
                    .as("Profiles %s must remain fail-closed even with the legacy override", java.util.Arrays.toString(profiles))
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void emptyActiveProfileSetNeverQualifiesEvenWithDeploymentOptIn() {
        assertThatThrownBy(() -> job(new String[] {}, true))
            .isInstanceOf(IllegalStateException.class);
    }
}
