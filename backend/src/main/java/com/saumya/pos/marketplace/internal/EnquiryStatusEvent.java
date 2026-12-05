package com.saumya.pos.marketplace.internal;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name="marketplace_enquiry_status_events")
public class EnquiryStatusEvent {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY)
    private Long id;
    @Column(name="tenant_id",nullable=false) private long tenantId;
    @Column(name="enquiry_id",nullable=false) private long enquiryId;
    @Column(nullable=false,length=20) private String status;
    @Column(name="occurred_at",nullable=false) private Instant occurredAt;

    protected EnquiryStatusEvent() {}

    public EnquiryStatusEvent(long tenantId,long enquiryId,String status,Instant occurredAt) {
        this.tenantId=tenantId;
        this.enquiryId=enquiryId;
        this.status=status;
        this.occurredAt=occurredAt;
    }
}
