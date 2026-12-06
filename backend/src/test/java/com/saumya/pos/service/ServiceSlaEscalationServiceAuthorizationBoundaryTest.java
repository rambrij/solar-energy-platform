package com.saumya.pos.service;

import com.saumya.pos.security.AuthorizationContext;
import com.saumya.pos.shared.EventOutbox;
import java.time.Clock;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class ServiceSlaEscalationServiceAuthorizationBoundaryTest {
    @Test
    void policyQueueAndAcknowledgementCallsRequireOperationSpecificGrantBeforeJdbcOrOutbox() {
        var database = mock(JdbcTemplate.class);
        var authorization = mock(AuthorizationContext.class);
        var outbox = mock(EventOutbox.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "employee@vendor.test", 7L, 11L, "7:employee@vendor.test",
            Set.of(), false, false, true
        ));
        var service = new ServiceSlaEscalationService(database, authorization, outbox, Clock.systemUTC());

        assertForbidden(service::policies);
        assertForbidden(() -> service.savePolicy(new ServiceSlaEscalationService.PolicyUpdate(
            "SERVICE_REQUEST", "NORMAL", "RESPONSE", 1, 60,
            "SERVICE_MANAGER", true, "P0-02 direct denial probe")));
        assertForbidden(service::queue);
        assertForbidden(() -> service.acknowledge(
            1001L, new ServiceSlaEscalationService.Acknowledge("P0-02 direct denial probe")));

        verify(authorization, times(4)).current();
        verifyNoInteractions(database, outbox);
    }

    @Test
    void nonVendorActorCannotReadOrAcknowledgeEscalationsWithForgedServiceGrants() {
        var database = mock(JdbcTemplate.class);
        var authorization = mock(AuthorizationContext.class);
        var outbox = mock(EventOutbox.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "customer@example.test", null, null, null,
            Set.of("SERVICE_VIEW", "SERVICE_UPDATE", "SERVICE_ASSIGN"), false, true, false
        ));
        var service = new ServiceSlaEscalationService(database, authorization, outbox, Clock.systemUTC());

        assertForbidden(service::queue);
        assertForbidden(() -> service.acknowledge(
            1001L, new ServiceSlaEscalationService.Acknowledge("P0-02 actor-domain probe")));

        verify(authorization, times(2)).current();
        verifyNoInteractions(database, outbox);
    }

    private static void assertForbidden(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(ResponseStatusException.class,
            error -> org.assertj.core.api.Assertions.assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }
}
