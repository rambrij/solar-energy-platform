package com.saumya.pos.checkout.internal;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
@Entity @Table(name="orders")
public class DraftOrder {
    @Id @Column(length=36) private String id;
    @Column(name="tenant_id",nullable=false) private long tenantId;
    @Column(name="customer_id") private Long customerId;
    @Column(name="branch_id") private Long branchId;
    @Column(length=100) private String cashier;
    @Column(name="session_id",length=36) private String sessionId;
    @Column(name="sales_channel",nullable=false,length=16) private String channel;
    @Column(name="idempotency_key",nullable=false,length=80) private String key;
    @Column(name="request_hash",nullable=false,length=64) private String hash;
    @Column(nullable=false,precision=19,scale=2) private BigDecimal total;
    @Column(name="cash_received",precision=19,scale=2) private BigDecimal cashReceived;
    @Column(name="change_given",precision=19,scale=2) private BigDecimal changeGiven;
    @Column(name="receipt_number") private Long receiptNumber;
    @Column(name="guest_receipt_digest",length=64) private String guestReceiptDigest;
    public void guestReceiptDigest(String digest){guestReceiptDigest=digest;}
    @Column(name="tax_invoice",nullable=false) private boolean taxInvoice;
    @Column(name="payment_method",nullable=false,length=16) private String paymentMethod="CASH";
    @Column(name="payment_mode",nullable=false,length=12) private String paymentMode="CASH";
    @Column(name="payment_reference",length=80) private String paymentReference;
    @Column(name="receipt_seller_name",length=160) private String receiptSeller;
    @Column(name="receipt_outlet_name",length=160) private String receiptOutlet;
    @Column(name="invoice_requested",nullable=false) private boolean invoiceRequested;
    @Column(nullable=false,length=24) private String status;
    @JdbcTypeCode(SqlTypes.TIMESTAMP) @Column(name="expires_at") private Instant expiresAt;
    @Column(name="stock_branch_id") private Long stockBranch;
    @Column(name="draft_owner",length=80) private String draftOwner;
    @Column(name="cancellation_reason",length=250) private String cancellationReason;
    @JdbcTypeCode(SqlTypes.TIMESTAMP) @Column(name="status_changed_at") private Instant statusChangedAt;
    @JdbcTypeCode(SqlTypes.TIMESTAMP) @Column(name="created_at",insertable=false,updatable=false) private Instant createdAt;
    @Column(name="exchange_return_id",length=36) private String exchangeReturnId;
    @Column(name="exchange_return_value",precision=19,scale=2) private BigDecimal exchangeReturnValue;
    public void markExchange(String returnId,BigDecimal returnValue){exchangeReturnId=returnId;exchangeReturnValue=returnValue;}
    public String exchangeReturnId(){return exchangeReturnId;}
    public BigDecimal exchangeReturnValue(){return exchangeReturnValue;}
    @Column(name="discount_reason",length=250) private String discountReason;
    public void discountReason(String value){discountReason=value==null?null:value.strip();}
    protected DraftOrder(){}
    public DraftOrder(String id,long tenant,Long customer,Long branch,String cashier,String session,String channel,String key,String hash,BigDecimal total,long stockBranch,String owner,Instant expires,boolean invoice){
        this.id=id;tenantId=tenant;customerId=customer;branchId=branch;this.cashier=cashier;sessionId=session;this.channel=channel;this.key=key;this.hash=hash;this.total=total;this.stockBranch=stockBranch;draftOwner=owner;expiresAt=expires;invoiceRequested=invoice;status="DRAFT";
    }
    public void associate(long customer){if(!"IN_STORE".equals(channel)||customerId!=null)throw new IllegalStateException("Order cannot be associated");customerId=customer;}
    public String id(){return id;} public long tenant(){return tenantId;} public Long customer(){return customerId;} public Long branch(){return branchId;}
    public String cashier(){return cashier;} public String session(){return sessionId;} public String channel(){return channel;} public String hash(){return hash;}
    public BigDecimal total(){return total;} public BigDecimal cash(){return cashReceived;} public String status(){return status;} public Instant expires(){return expiresAt;}
    public Instant created(){return createdAt;} public Long receiptNumber(){return receiptNumber;} public BigDecimal change(){return changeGiven;} public boolean taxInvoice(){return taxInvoice;} public String cancellationReason(){return cancellationReason;} public Instant changed(){return statusChangedAt;}
    public boolean invoiceRequested(){return invoiceRequested;}
    public long stockBranch(){return stockBranch;}
    public String paymentMethod(){return paymentMethod;}
    public String paymentMode(){return paymentMode;}
    public void receiptIdentity(String seller,String outlet){if(receiptSeller!=null||receiptOutlet!=null)throw new IllegalStateException("Issued receipt identity is immutable");receiptSeller=seller;receiptOutlet=outlet;}
    public String paymentReference(){return paymentReference;}
    public String receiptSeller(){return receiptSeller;}
    public String receiptOutlet(){return receiptOutlet;}
    public void payOnline(String method,String mode,boolean invoice,Instant now){if(!"ONLINE".equals(channel)||!("MOCK".equals(mode)||"LIVE".equals(mode)))throw new IllegalStateException("Online payment mode or channel is invalid");paymentMethod="MOCK".equals(mode)?"MOCK_"+method:method;paymentMode=mode;taxInvoice=invoice;finish("PAID",now);}
    /** Compatibility for existing unit fixtures; production checkout uses the selected adapter mode. */
    public void payOnlineMock(String method,boolean invoice,Instant now){payOnline(method,"MOCK",invoice,now);}
    public void payTerminal(String method,String reference,long receipt,boolean invoice,Instant now){paymentMethod=method;paymentMode="TERMINAL";paymentReference=reference;receiptNumber=receipt;taxInvoice=invoice;cashReceived=BigDecimal.ZERO;changeGiven=BigDecimal.ZERO;finish("PAID",now);}
    public void payTenders(String method,String reference,BigDecimal received,BigDecimal change,long receipt,boolean invoice,Instant now){paymentMethod=method;paymentMode="CASH".equals(method)?"CASH":"SPLIT".equals(method)?"MIXED":"TERMINAL";paymentReference=reference;cashReceived=received;changeGiven=change;receiptNumber=receipt;taxInvoice=invoice;finish("PAID",now);}
    public void finish(String state,Instant now){status=state;draftOwner=null;statusChangedAt=now.truncatedTo(java.time.temporal.ChronoUnit.MICROS);}
    public void cancel(String reason,Instant now){cancellationReason=reason;finish("CANCELLED",now);}
    public void settleExchange(long receipt,Instant now){
        if(exchangeReturnId==null||!"DRAFT".equals(status))throw new IllegalStateException("Order is not an exchange hold");
        paymentMethod="EXCHANGE";paymentMode="MOCK";receiptNumber=receipt;
        cashReceived=BigDecimal.ZERO;changeGiven=BigDecimal.ZERO;finish("PAID",now);
    }
    public void pay(BigDecimal cash,long receipt,boolean invoice,Instant now){paymentMethod="CASH";paymentMode="CASH";cashReceived=cash;changeGiven=cash.subtract(total);receiptNumber=receipt;taxInvoice=invoice;finish("PAID",now);}
}
