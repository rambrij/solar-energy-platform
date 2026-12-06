package com.saumya.pos.marketplace;

import com.saumya.pos.marketplace.internal.MarketplaceEnquiry;
import java.util.Arrays;
import org.springframework.context.ApplicationEventPublisher;

record CustomerRequestNotice(String recipient,long tenantId,boolean vendorAudience,String vendorName,long reference,
        String requestType,String item,String status,String update,String nextAction,String page) {
    static void customer(ApplicationEventPublisher events,MarketplaceEnquiry lead,String vendorName,
            String status,String update,String nextAction,Long quotationId) {
        if(events==null)return;
        String page=lead.customerId()==null?null:quotationId==null
            ?"/customer/dashboard?request="+lead.id()
            :"/customer/quotations?quotation="+quotationId;
        events.publishEvent(new CustomerRequestNotice(lead.contactEmail(),lead.tenantId(),false,vendorName,lead.id(),
            type(lead),lead.productNameSnapshot(),status,update,nextAction,page));
    }

    static void vendor(ApplicationEventPublisher events,MarketplaceEnquiry lead,String status,
            String update,String nextAction) {
        if(events==null)return;
        events.publishEvent(new CustomerRequestNotice(lead.assignedTo(),lead.tenantId(),true,null,lead.id(),
            type(lead),lead.productNameSnapshot(),status,update,nextAction,"/vendor/enquiries?request="+lead.id()));
    }

    private static String type(MarketplaceEnquiry lead) {
        String firstLine=lead.message().lines().findFirst().orElse("");
        return Arrays.stream(MarketplaceEnquiryService.RequestType.values())
            .map(MarketplaceEnquiryService.RequestType::label)
            .filter(label->firstLine.equals("Request: "+label)||firstLine.equals(label))
            .findFirst().orElse("Marketplace enquiry");
    }
}
