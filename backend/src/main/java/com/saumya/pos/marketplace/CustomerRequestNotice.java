package com.saumya.pos.marketplace;

import org.springframework.context.ApplicationEventPublisher;

record CustomerRequestNotice(String recipient,long reference,String update,String page) {
    static void publish(ApplicationEventPublisher events,String recipient,long reference,String update,String page) {
        if(events!=null)events.publishEvent(new CustomerRequestNotice(recipient,reference,update,page));
    }
}
