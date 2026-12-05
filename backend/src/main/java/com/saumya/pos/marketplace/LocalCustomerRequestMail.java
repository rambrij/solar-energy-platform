package com.saumya.pos.marketplace;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/** Local lifecycle mail uses the configured Mailpit SMTP adapter. */
@Component
@Profile("local & !prod & !production")
class LocalCustomerRequestMail {
    private final JavaMailSender mail;
    private final String from;
    private final String publicUrl;

    LocalCustomerRequestMail(JavaMailSender mail,
            @Value("${app.mail.from:noreply@somya.local}") String from,
            @Value("${app.public-url:http://localhost:8080}") String publicUrl) {
        this.mail=mail;
        this.from=from;
        this.publicUrl=publicUrl.replaceAll("/+$","");
    }

    @TransactionalEventListener
    public void send(CustomerRequestNotice notice) {
        var message=new SimpleMailMessage();
        message.setTo(notice.recipient());
        message.setFrom(from);
        message.setSubject("Saumya Solar request #"+notice.reference());
        message.setText(notice.update()+"\n\nRequest reference: #"+notice.reference()
            +(notice.page()==null?"":"\nSign in to view details: "+publicUrl+notice.page()));
        try {
            mail.send(message);
        } catch(MailException failure) {
            LoggerFactory.getLogger(LocalCustomerRequestMail.class)
                .warn("Could not send local request notice for reference {}",notice.reference());
        }
    }
}
