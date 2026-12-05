package com.saumya.pos.marketplace;

import com.saumya.pos.membership.MembershipService;
import com.saumya.pos.tenant.TenantLifecycleService;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

/** Local request mail uses the configured Mailpit SMTP adapter. */
@Component
@Profile("local & !prod & !production")
class LocalCustomerRequestMail {
    private final JavaMailSender mail;
    private final MembershipService memberships;
    private final TenantLifecycleService tenants;
    private final String from;
    private final String publicUrl;

    LocalCustomerRequestMail(JavaMailSender mail,MembershipService memberships,TenantLifecycleService tenants,
            @Value("${app.mail.from:noreply@somya.local}") String from,
            @Value("${app.public-url:http://localhost:8080}") String publicUrl) {
        this.mail=mail;
        this.memberships=memberships;
        this.tenants=tenants;
        this.from=from;
        this.publicUrl=publicUrl.replaceAll("/+$","");
    }

    @TransactionalEventListener
    @Transactional(propagation=Propagation.REQUIRES_NEW,readOnly=true)
    public void send(CustomerRequestNotice notice) {
        String recipient=notice.recipient();
        String vendorName=notice.vendorName();
        if(notice.vendorAudience()) {
            var tenant=tenants.get(notice.tenantId());
            boolean managerQueue=recipient==null;
            recipient=managerQueue?tenant.initialVendorAdminUsername():recipient;
            if(recipient==null||!recipient.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$"))return;
            boolean permitted=memberships.access(recipient).filter(access->access.tenant()==tenant.id()
                &&access.permissions().contains("LEAD_VIEW")
                &&(!managerQueue||access.permissions().contains("LEAD_ASSIGN"))).isPresent();
            if(!permitted)return;
            vendorName=tenant.name();
        } else if(vendorName==null) {
            vendorName=tenants.get(notice.tenantId()).name();
        }

        var message=new SimpleMailMessage();
        message.setTo(recipient);
        message.setFrom(from);
        message.setSubject(notice.requestType()+" #"+notice.reference()+" - "+notice.status());
        message.setText(notice.update()
            +"\n\nRequest #"+notice.reference()+" | "+notice.requestType()
            +(vendorName==null?"":"\nVendor: "+vendorName)
            +(notice.item()==null?"":"\nItem: "+notice.item())
            +"\nStatus: "+notice.status()+"\n\nNext action: "+notice.nextAction()
            +(notice.page()==null?"":"\nOpen request: "+publicUrl+notice.page()+"\nSign in if prompted."));
        try {
            mail.send(message);
        } catch(MailException failure) {
            LoggerFactory.getLogger(LocalCustomerRequestMail.class)
                .warn("Could not send local request notice for reference {}",notice.reference());
        }
    }
}
