package com.saumya.pos.customer;

import com.saumya.pos.customer.internal.VendorAccessAuditRepository;
import com.saumya.pos.security.AuthorizationContext;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class VendorAccessAuditServiceAuthorizationBoundaryTest {
    @Test
    void everyDirectAuditEntryPointRequiresVendorMembershipAndOperationGrantBeforePersistence() {
        var repository = mock(VendorAccessAuditRepository.class);
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "employee@vendor.test", 7L, 11L, "7:employee@vendor.test",
            Set.of(), false, false, true
        ));
        var service = new VendorAccessAuditService(repository, authorization);

        assertThatThrownBy(service::recordLeadAssigneesRead)
            .isInstanceOfSatisfying(ResponseStatusException.class,error ->
                org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                    .isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.recordLeadMutation(
            101L, "employee@vendor.test", "LEAD_ASSIGNED", "P0-02 denial probe"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error ->
                org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                    .isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
        assertThatThrownBy(service::recordLeadInboxRead)
            .isInstanceOfSatisfying(ResponseStatusException.class,error ->
                org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                    .isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
        assertThatThrownBy(service::recordSiteSurveyRead)
            .isInstanceOfSatisfying(ResponseStatusException.class,error ->
                org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                    .isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.recordQuotationMutation(
            202L, "QUOTATION_SENT", "P0-02 denial probe"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error ->
                org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                    .isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.recordSiteSurveyMutation(
            303L, "SITE_SURVEY_CREATED", "P0-02 denial probe"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error ->
                org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                    .isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));

        verify(authorization, times(6)).current();
        verifyNoInteractions(repository);
    }

    @Test
    void nonVendorActorCannotWriteVendorAuditEvenWithLeadGrant() {
        var repository = mock(VendorAccessAuditRepository.class);
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "customer@example.test", null, null, null,
            Set.of("LEAD_UPDATE", "LEAD_ASSIGN", "LEAD_VIEW"), false, true, false
        ));
        var service = new VendorAccessAuditService(repository, authorization);

        assertThatThrownBy(service::recordLeadInboxRead)
            .isInstanceOfSatisfying(ResponseStatusException.class,error ->
                org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                    .isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
        assertThatThrownBy(service::recordLeadAssigneesRead)
            .isInstanceOfSatisfying(ResponseStatusException.class,error ->
                org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                    .isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.recordLeadMutation(
            101L, "customer@example.test", "LEAD_ASSIGNED", "P0-02 actor-domain probe"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error ->
                org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                    .isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
        assertThatThrownBy(service::recordSiteSurveyRead)
            .isInstanceOfSatisfying(ResponseStatusException.class,error ->
                org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                    .isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.recordQuotationMutation(
            202L, "QUOTATION_SENT", "P0-02 actor-domain probe"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error ->
                org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                    .isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.recordSiteSurveyMutation(
            303L, "SITE_SURVEY_CREATED", "P0-02 actor-domain probe"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error ->
                org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                    .isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
        verify(authorization, times(6)).current();
        verifyNoInteractions(repository);
    }
}
