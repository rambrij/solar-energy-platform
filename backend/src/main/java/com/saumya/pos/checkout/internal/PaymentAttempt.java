package com.saumya.pos.checkout.internal;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity @Table(name="vendor_payment_attempts")
public class PaymentAttempt {
 @Id @Column(length=36) private String id;
 @Column(name="tenant_id",nullable=false) private long tenant;
 @Column(name="order_id",nullable=false,length=36) private String order;
 @Column(nullable=false,length=8) private String method;
 @Column(name="merchant_account",nullable=false,length=80) private String merchant;
 @Column(nullable=false,length=48) private String state;
 @Column(nullable=false,length=24) private String origin="ONLINE_MOCK";
 @Column(name="payment_mode",nullable=false,length=12) private String paymentMode="MOCK";
 @Column(length=3) private String currency;
 @Column(name="provider_key",length=40) private String providerKey="MOCK";
 @Column(name="order_total",nullable=false,precision=19,scale=2) private BigDecimal orderTotal;
 @Column(name="checkout_url",length=2048) private String checkoutUrl;
 @Column(name="collected_by",length=100) private String collectedBy;
 @JdbcTypeCode(SqlTypes.TIMESTAMP) @Column(name="collected_at") private Instant collectedAt;
 @Column(name="evidence_reference",length=100) private String evidence;
 @Column(name="reviewed_by",length=100) private String reviewer;
 @Column(name="review_reason",length=250) private String reason;
 @JdbcTypeCode(SqlTypes.TIMESTAMP) @Column(name="reviewed_at") private Instant reviewedAt;
 @Column(nullable=false,precision=19,scale=2) private BigDecimal amount;
 @Column(name="provider_reference",length=80) private String reference;
 @JdbcTypeCode(SqlTypes.TIMESTAMP) @Column(name="created_at",nullable=false) private Instant created;
 @JdbcTypeCode(SqlTypes.TIMESTAMP) @Column(name="confirmed_at") private Instant confirmed;
 @Column(name="idempotency_key",nullable=false,length=80) private String key;
 @Column(name="request_hash",nullable=false,length=64) private String hash;
 @Column(name="cash_received",precision=19,scale=2) private BigDecimal cash;
 @Column(name="change_given",precision=19,scale=2) private BigDecimal change;

 protected PaymentAttempt(){}
 public PaymentAttempt(long tenant,String order,String method,BigDecimal amount,Instant now){
  this(tenant,order,method,amount,amount,"MOCK","MOCK","mock-vendor-"+tenant,now);
 }
 private PaymentAttempt(long tenant,String order,String method,BigDecimal amount,BigDecimal orderTotal,
        String mode,String providerKey,String merchant,Instant now){
  if(amount==null||orderTotal==null||amount.signum()<0||orderTotal.compareTo(amount)<0||now==null
      ||merchant==null||merchant.isBlank()||merchant.length()>80)
   throw new IllegalArgumentException("A valid applied amount, order total and merchant account are required");
  id=java.util.UUID.randomUUID().toString();key=id;hash=id;
  this.tenant=tenant;this.order=order;this.method=method;this.amount=amount;this.orderTotal=orderTotal;
  paymentMode=mode;this.providerKey=providerKey;this.merchant=merchant;
  // 'origin' remains the legacy online-attempt grouping; payment_mode/provider_key identify live vs mock.
  origin="ONLINE_MOCK";state="PENDING";created=now;
 }
 public static PaymentAttempt online(long tenant,String order,String method,BigDecimal amount,
        BigDecimal orderTotal,String mode,String providerKey,String merchant,Instant now){
  if(!"MOCK".equals(mode)&&!"LIVE".equals(mode))throw new IllegalArgumentException("Online payment mode must be MOCK or LIVE");
  if(providerKey==null||providerKey.isBlank())throw new IllegalArgumentException("Provider key is required");
  return new PaymentAttempt(tenant,order,method,amount,orderTotal,mode,providerKey,merchant,now);
 }
 public static PaymentAttempt online(long tenant,String order,String method,BigDecimal amount,
        String mode,String merchant,Instant now){
  return online(tenant,order,method,amount,amount,mode,"MOCK".equals(mode)?"MOCK":"LEGACY",merchant,now);
 }
 public static PaymentAttempt cash(long tenant,String order,BigDecimal applied,BigDecimal received,
        String key,String hash,Instant now){
  return cash(tenant,order,applied,applied,received,key,hash,"unknown",now);
 }
 public static PaymentAttempt cash(long tenant,String order,BigDecimal applied,BigDecimal received,
        String key,String hash,String collector,Instant now){
  return cash(tenant,order,applied,applied,received,key,hash,collector,now);
 }
 public static PaymentAttempt cash(long tenant,String order,BigDecimal orderTotal,BigDecimal applied,
        BigDecimal received,String key,String hash,String collector,Instant now){
  if(orderTotal==null||applied==null||received==null||applied.signum()<0
        ||orderTotal.compareTo(applied)<0||received.compareTo(applied)<0
        ||collector==null||collector.isBlank())
   throw new IllegalArgumentException("Cash received must cover the applied cash amount and have a collector");
  var a=new PaymentAttempt(tenant,order,"CASH",applied,orderTotal,"CASH",null,"vendor-cash-"+tenant,now);
  a.origin="POS_CASH";a.state="CONFIRMED";a.cash=received;a.change=received.subtract(applied);
  a.confirmed=now;a.collectedBy=collector;a.collectedAt=now.truncatedTo(java.time.temporal.ChronoUnit.MICROS);a.command(key,hash);return a;
 }
 public static PaymentAttempt terminal(long tenant,String order,String method,String merchant,
        BigDecimal amount,Instant now){
  return terminal(tenant,order,method,merchant,amount,amount,now);
 }
 public static PaymentAttempt terminal(long tenant,String order,String method,String merchant,
        BigDecimal amount,BigDecimal orderTotal,Instant now){
  return terminal(tenant,order,method,merchant,amount,orderTotal,null,now);
 }
 public static PaymentAttempt terminal(long tenant,String order,String method,String merchant,
        BigDecimal amount,BigDecimal orderTotal,String currency,Instant now){
  var a=new PaymentAttempt(tenant,order,method,amount,orderTotal,"TERMINAL",null,merchant,now);
  a.currency=currency;
  a.origin="POS_TERMINAL";a.providerKey=null;a.state="PENDING_VERIFICATION";return a;
 }
 public String key(){return key;} public String hash(){return hash;}
 public BigDecimal cash(){return cash==null?BigDecimal.ZERO:cash;}
 public BigDecimal change(){return change==null?BigDecimal.ZERO:change;}
 public void command(String key,String hash){this.key=key;this.hash=hash;}
    
    public String id() {
        return id;
    }
    
    public long tenantId() {
        return tenant;
    }
    
    public String order() {
        return order;
    }
    
    public String method() {
        return method;
    }
    
    public String merchant() {
        return merchant;
    }
    
    public String state() {
        return state;
    }
    
    public BigDecimal amount() {
        return amount;
    }
    
    public BigDecimal orderTotal() {
        return orderTotal;
    }
 public String currency(){return currency;}
 public String paymentMode(){return paymentMode;} public String providerKey(){return providerKey;}
 public String checkoutUrl(){return checkoutUrl;}
 public String collectedBy(){return collectedBy;} public Instant collectedAt(){return collectedAt;}
 public Instant createdAt(){return created;} public Instant confirmedAt(){return confirmed;}
 public void useAdapter(String mode,String providerKey,String merchant){
  if(!"PENDING".equals(state)||(!"MOCK".equals(mode)&&!"LIVE".equals(mode))
       ||providerKey==null||providerKey.isBlank()||merchant==null||merchant.isBlank())
   throw new IllegalStateException("Payment adapter selection is invalid");
  paymentMode=mode;this.providerKey=providerKey;this.merchant=merchant;
 }
 public void checkoutUrl(String value){checkoutUrl=value;}
 public String origin(){return origin;}
 public void confirm(Instant now,String reference){state="CONFIRMED";confirmed=now;this.reference=reference;checkoutUrl=null;}
 public void fail(Instant now,String reference){state="FAILED";confirmed=null;this.reference=reference;checkoutUrl=null;}
 public void pending(String reference){state="PENDING";this.reference=reference;}
 public boolean terminal(){return "POS_TERMINAL".equals(origin);}
 public boolean unresolved(){return terminal()&&java.util.Set.of("PENDING_VERIFICATION","UNKNOWN_RECONCILIATION_REQUIRED").contains(state);}
 /** Store the external terminal reference as lookup metadata only; it never confirms payment. */
 public void recordTerminalReference(String value){
  if(!terminal()||!unresolved()||value==null||value.isBlank()||value.length()>80)
   throw new IllegalArgumentException("A valid terminal reference is required for an unresolved terminal tender");
  if(reference!=null&&!reference.equals(value))
   throw new IllegalStateException("Terminal reference is immutable once recorded");
  reference=value;
 }
 public void unknown(){state="UNKNOWN_RECONCILIATION_REQUIRED";}
 public String reference(){return reference;} public String reviewer(){return reviewer;}
 public String evidence(){return evidence;} public String reason(){return reason;} public Instant reviewedAt(){return reviewedAt;}
 public void review(String actor,String decision,String reference,String evidence,String reason,Instant now){
  reviewer=actor;this.reference=reference;this.evidence=evidence;this.reason=reason;reviewedAt=now;
  state=decision.equals("CONFIRM")?"CONFIRMED":"FAILED";confirmed=decision.equals("CONFIRM")?now:null;
 }
}
