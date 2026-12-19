package com.saumya.pos.checkout;
import com.saumya.pos.checkout.internal.*;
import com.saumya.pos.retail.PosService;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.NOT_FOUND;
@Service @Transactional
public class CheckoutReceiptService {
 private final java.security.SecureRandom random=new java.security.SecureRandom();
 private final DraftRepository orders;private final DraftLineRepository lines;private final InvoiceSnapshotRepository invoices;private final PaymentAttemptRepository tenders;private final BuyerDetailsService buyers;private final PosService retail;
 @jakarta.persistence.PersistenceContext private jakarta.persistence.EntityManager em;
 public CheckoutReceiptService(DraftRepository orders,DraftLineRepository lines,InvoiceSnapshotRepository invoices,PaymentAttemptRepository tenders,BuyerDetailsService buyers,PosService retail){this.orders=orders;this.lines=lines;this.invoices=invoices;this.tenders=tenders;this.buyers=buyers;this.retail=retail;}
 private ResponseStatusException missing(){return new ResponseStatusException(NOT_FOUND,"Receipt unavailable");}
 private Map<String,Object> fields(Object...pairs){var value=new LinkedHashMap<String,Object>();for(int i=0;i<pairs.length;i+=2)value.put((String)pairs[i],pairs[i+1]);return value;}
 private java.sql.Timestamp timestamp(java.time.Instant value){return value==null?null:java.sql.Timestamp.from(value);}
    
    @PreAuthorize("hasAuthority('POS_RECEIPT_VIEW')")
    public Map<String, Object> receipt(PosService.Scope requested, String id) {
        var order=authorizedOrder(requested,id);
        var receipt=receiptFacts(order);
        receipt.put("payment_reference",order.paymentReference());
        var confirmed=tenders.findAllByTenantAndOrderOrderByCreatedAscIdAsc(order.tenant(),id).stream().filter(row->"CONFIRMED".equals(row.state())).map(row->new PaymentCheckoutService.ReceiptTender(row.method(),row.amount(),row.orderTotal(),row.cash(),row.change(),row.reference(),row.paymentMode(),row.collectedBy(),row.collectedAt())).toList();if(!confirmed.isEmpty())receipt.put("tenders",confirmed);
        var buyer=buyers.snapshot(order.tenant(),id);if(buyer!=null){receipt.put("buyer",buyer);retail.draftAudit(requested,"BUYER_SNAPSHOT_VIEW",id);}return receipt;
    }

    private DraftOrder authorizedOrder(PosService.Scope requested,String id) {
        if (requested == null || id == null || !id.matches("[A-Za-z0-9-]{1,36}")) throw missing();
        var scope = retail.scope();
        retail.authorize(scope,scope.cashier(),"POS_RECEIPT_VIEW");
        retail.requireAssignedRegisterScope(scope,"POS_RECEIPT_VIEW");
        if (scope.tenant() != requested.tenant() || scope.branch() != requested.branch()) throw missing();
        var order = orders.lockPaidPosReceipt(scope.tenant(),scope.branch(),id).orElseThrow(this::missing);
        em.refresh(order, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
  if(!"PAID".equals(order.status())||!"IN_STORE".equals(order.channel())||!Objects.equals(order.branch(),scope.branch()))throw missing();
  if(!scope.cashier().equals(order.cashier()))
      retail.authorize(scope,scope.cashier(),"POS_RECEIPT_VIEW","POS_TENDER_MANUAL_VERIFY");
        retail.requireAssignedResourceSession(scope,order.cashier(),order.session(),"POS_RECEIPT_VIEW");
        return order;
    }

    private Map<String,Object> receiptFacts(DraftOrder order){
  String id=order.id();
  var receipt=fields("id",order.id(),"branch_id",order.branch(),"sales_channel",order.channel(),"customer_id",order.customer(),"total",order.total(),"cash_received",order.cash(),"change_given",order.change(),"payment_method",order.paymentMethod(),"payment_mode",order.paymentMode(),"receipt_number",order.receiptNumber(),"tax_invoice",order.taxInvoice(),"created_at",timestamp(order.created()),"issued_at",timestamp(order.changed()==null?order.created():order.changed()),"receipt_seller_name",order.receiptSeller(),"receipt_outlet_name",order.receiptOutlet());
  if(order.exchangeReturnId()!=null){
   receipt.put("exchange_return_id",order.exchangeReturnId());
   receipt.put("exchange_credit",order.exchangeReturnValue());
   receipt.put("exchange_difference",order.total().subtract(order.exchangeReturnValue()));
  }
  receipt.put("items",lines.lockedLines(order.tenant(),id).stream().map(line->fields("name",line.name(),"description",line.description(),"quantity",line.quantity(),"price",line.price(),"tax_rate",line.rate(),"tax",line.tax(),"total",line.total(),"list_price",line.listPrice(),"discount",line.discount(),"discount_percent",line.discountPercent())).toList());
  var invoice=invoices.findById(new InvoiceSnapshot.Key(order.tenant(),id));invoice.ifPresent(row->em.refresh(row,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE));receipt.put("invoices",invoice.map(row->List.of(fields("invoice_number",row.number(),"seller_name",row.seller(),"outlet_name",row.outlet(),"total",row.total(),"issued_at",timestamp(row.issuedAt())))).orElseGet(List::of));
        return receipt;
    }

    String issueGuestCode(String id){
        var scope=retail.scope();
        retail.authorize(scope,scope.cashier(),"POS_RECEIPT_VIEW","POS_RECEIPT_REPRINT");
        var order=authorizedOrder(scope,id);
        if(order.customer()!=null||order.receiptNumber()==null)throw missing();
        byte[] bytes=new byte[32];
        random.nextBytes(bytes);
        String code=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        order.guestReceiptDigest(codeDigest(code));
        orders.flush();
        retail.draftAudit(scope,"GUEST_RECEIPT_CODE_ISSUE",id);
        return code;
    }

    Map<String,Object> guestReceipt(String code){
        if(code==null||!code.matches("[A-Za-z0-9_-]{43}"))throw missing();
        var order=orders.lockGuestReceipt(codeDigest(code)).orElseThrow(this::missing);
        return receiptFacts(order);
    }

    private String codeDigest(String code){
        try {
            return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(code.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        } catch(java.security.NoSuchAlgorithmException error){
            throw new IllegalStateException("SHA-256 unavailable",error);
        }
    }
 @PreAuthorize("hasAuthority('POS_RECEIPT_VIEW') and hasAuthority('POS_RECEIPT_REPRINT')")
 public Map<String,Object> reprint(PosService.Scope requested,String id,String reason){
  var current=retail.scope();
  retail.authorize(current,current.cashier(),"POS_RECEIPT_VIEW","POS_RECEIPT_REPRINT");
  retail.requireAssignedRegisterScope(current,"POS_RECEIPT_REPRINT");
  if(requested==null||requested.tenant()!=current.tenant()||requested.branch()!=current.branch())throw missing();
  var receipt=receipt(current,id);
  retail.draftAudit(current,"RECEIPT_REPRINT",id,new PosService.DraftAuditEvidence(reason));
  receipt.put("copy",true);return receipt;
 }
}
