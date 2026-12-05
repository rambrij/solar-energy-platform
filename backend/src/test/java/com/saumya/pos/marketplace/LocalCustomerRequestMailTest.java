package com.saumya.pos.marketplace;

import org.junit.jupiter.api.Test;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class LocalCustomerRequestMailTest {
    @Test void sendsReferenceAndSignInLinkToSubmittedAddress() {
        var sender=mock(JavaMailSender.class);
        var adapter=new LocalCustomerRequestMail(sender,"noreply@example.test","http://localhost:8080/");
        adapter.send(new CustomerRequestNotice("buyer@example.test",44L,"A quotation is ready.","/customer/quotations"));
        var message=org.mockito.ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(sender).send(message.capture());
        assertThat(message.getValue().getTo()).containsExactly("buyer@example.test");
        assertThat(message.getValue().getText()).contains("Reference".toLowerCase(), "http://localhost:8080/customer/quotations");
    }
}
