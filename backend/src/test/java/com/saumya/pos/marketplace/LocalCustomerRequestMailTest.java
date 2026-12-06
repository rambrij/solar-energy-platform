package com.saumya.pos.marketplace;

import com.saumya.pos.marketplace.internal.MarketplaceEnquiry;
import com.saumya.pos.membership.MembershipService;
import com.saumya.pos.tenant.TenantLifecycleService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class LocalCustomerRequestMailTest {
    private final JavaMailSender mail=mock(JavaMailSender.class);
    private final MembershipService memberships=mock(MembershipService.class);
    private final TenantLifecycleService tenants=mock(TenantLifecycleService.class);
    private final ApplicationEventPublisher events=mock(ApplicationEventPublisher.class);
    private final LocalCustomerRequestMail listener=
        new LocalCustomerRequestMail(mail,memberships,tenants,"solar@example.test","https://solar.example.test/");

    private TenantLifecycleService.TenantSummary tenant() {
        return new TenantLifecycleService.TenantSummary(7,"seller","Seller","Seller Ltd",
            null,null,null,null,"ACTIVE",17L,"admin@example.test",Instant.EPOCH,Instant.EPOCH,0,Instant.EPOCH);
    }

    private MarketplaceEnquiry lead(Long customerId) {
        var lead=new MarketplaceEnquiry(7,customerId,null,"Solar package","Private customer",
            "buyer@example.test","123456789","Request: Get a Quotation\nVendor: Seller\n\nPrivate message",
            Instant.EPOCH,"hash",Instant.EPOCH);
        org.springframework.test.util.ReflectionTestUtils.setField(lead,"id",42L);
        return lead;
    }

    private void deliverPublishedNotice() {
        var event=ArgumentCaptor.forClass(CustomerRequestNotice.class);
        verify(events).publishEvent(event.capture());
        listener.send(event.getValue());
    }

    private SimpleMailMessage sentMessage() {
        var message=ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail).send(message.capture());
        return message.getValue();
    }

    @Test void aLinkedCustomerGetsContextAndAnAuthorizedQuotationUrl() {
        CustomerRequestNotice.customer(events,lead(12L),"Seller","SENT","Quote ready",
            "Review the offer before it expires.",89L);
        deliverPublishedNotice();
        SimpleMailMessage message=sentMessage();
        assertThat(message.getTo()).containsExactly("buyer@example.test");
        assertThat(message.getSubject()).contains("Get a Quotation","SENT","42");
        assertThat(message.getText()).contains("Seller","Solar package","Next action:",
            "https://solar.example.test/customer/quotations?quotation=89")
            .doesNotContain("Private message","123456789");
    }

    @Test void aGuestGetsFollowUpInstructionsWithoutAPrivateUrl() {
        CustomerRequestNotice.customer(events,lead(null),"Seller","SCHEDULED","Survey scheduled",
            "Contact the vendor to confirm.",null);
        deliverPublishedNotice();
        assertThat(sentMessage().getText()).contains("SCHEDULED","Contact the vendor to confirm")
            .doesNotContain("/customer/", "Private message");
    }

    @Test void sendsNewRequestsOnlyToTheAuthorizedQueueOwner() {
        when(tenants.get(7)).thenReturn(tenant());
        when(memberships.access("admin@example.test")).thenReturn(Optional.of(
            new MembershipService.Access(7,17,"admin@example.test",List.of("LEAD_VIEW","LEAD_ASSIGN"))));
        CustomerRequestNotice.vendor(events,lead(null),"NEW","New request","Review and assign the enquiry.");
        deliverPublishedNotice();
        var message=sentMessage();
        assertThat(message.getTo()).containsExactly("admin@example.test");
        assertThat(message.getText()).contains("/vendor/enquiries?request=42","Review and assign the enquiry.")
            .doesNotContain("Private customer","Private message","buyer@example.test");
    }

    @Test void blocksMailWhenTheAssigneeNoLongerBelongsToThatTenant() {
        when(tenants.get(7)).thenReturn(tenant());
        when(memberships.access("staff@example.test")).thenReturn(Optional.of(
            new MembershipService.Access(8,18,"staff@example.test",List.of("LEAD_VIEW"))));
        var lead=lead(12L);
        lead.assignTo("staff@example.test","vendor",Instant.EPOCH);
        CustomerRequestNotice.vendor(events,lead,"NEW","Assigned to you","Review the enquiry.");
        deliverPublishedNotice();
        verifyNoInteractions(mail);
    }
}
