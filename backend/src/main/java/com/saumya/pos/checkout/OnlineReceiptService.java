package com.saumya.pos.checkout;

import com.saumya.pos.checkout.internal.*;
import com.saumya.pos.identity.CustomerAccess;
import com.saumya.pos.retail.PosService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.NOT_FOUND;

@Service @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
public class OnlineReceiptService {
 @org.springframework.beans.factory.annotation.Autowired private BuyerDetailsService buyers;
 @org.springframework.beans.factory.annotation.Autowired private OrderPackageLineRepository packageOrderLines;
 @org.springframework.beans.factory.annotation.Autowired private OrderPackageComponentRepository packageOrderComponents;
 private final DraftRepository orders;private final DraftLineRepository lines;private final InvoiceSnapshotRepository invoices;private final CustomerAccess customers;private final PosService retail;
 public OnlineReceiptService(DraftRepository orders,DraftLineRepository lines,InvoiceSnapshotRepository invoices,CustomerAccess customers,PosService retail){this.orders=orders;this.lines=lines;this.invoices=invoices;this.customers=customers;this.retail=retail;}
 public record Line(long productId,String name,int quantity,BigDecimal unitPrice,BigDecimal taxRate,BigDecimal discount,BigDecimal tax,BigDecimal total,String description){
  public Line(long productId,String name,int quantity,BigDecimal unitPrice,BigDecimal taxRate,BigDecimal discount,BigDecimal tax,BigDecimal total){
   this(productId,name,quantity,unitPrice,taxRate,discount,tax,total,null);
  }
 }
 public record PackageComponent(long productId,String role,String sku,String name,int quantityPerPackage,
     BigDecimal ratedPowerWatts,BigDecimal maxPvArrayWatts,Integer batteryBusVoltageV,BigDecimal nominalCapacityWh,String datasheetUrl){}
 public record PackageLine(long packageId,String sku,String name,String brand,String systemType,boolean batteryIncluded,
     String warrantySummary,String technicalSpecifications,String description,BigDecimal systemCapacityKw,int quantity,
     BigDecimal unitPrice,BigDecimal taxRate,BigDecimal tax,BigDecimal total,List<PackageComponent> components){}
 public record Invoice(String number,String seller,String outlet,BigDecimal total){}
 public record Receipt(String orderId,String seller,String outlet,Instant issuedAt,BigDecimal total,String paymentMethod,
     List<Line> items,List<PackageLine> packages,List<Invoice> invoices,boolean copy,BuyerDetailsPolicy.Input buyer){
     public Receipt(String orderId,String seller,String outlet,Instant issuedAt,BigDecimal total,String paymentMethod,
             List<Line> items,List<Invoice> invoices,boolean copy,BuyerDetailsPolicy.Input buyer){
         this(orderId,seller,outlet,issuedAt,total,paymentMethod,items,List.of(),invoices,copy,buyer);
     }
 }
 private ResponseStatusException missing(){return new ResponseStatusException(NOT_FOUND,"Online receipt unavailable");}
 private DraftOrder owned(String username,String id){
  if(id==null||!id.matches("[A-Za-z0-9-]{1,36}"))throw missing();
  retail.authorizeCustomer(username);
  long customer=customers.resolve(username);var order=orders.lockLinkedCustomer(customer,id).orElseThrow(this::missing);
  if(!"PAID".equals(order.status()))throw missing();
  return order;
 }
 private Receipt view(DraftOrder order,boolean copy){
  var items=lines.lines(order.tenant(),order.id()).stream().map(l->new Line(l.product(),l.name(),l.quantity(),l.price(),l.rate(),l.discount(),l.tax(),l.total(),l.description())).toList();
  var saved=invoices.findById(new InvoiceSnapshot.Key(order.tenant(),order.id())).map(i->List.of(new Invoice(i.number(),i.seller(),i.outlet(),i.total()))).orElseGet(List::of);
  var packages=packageOrderLines==null?List.<PackageLine>of():packageOrderLines.findByIdTenantIdAndIdOrderIdOrderByIdPackageId(order.tenant(),order.id()).stream().map(line->{
   var components=packageOrderComponents.findByIdTenantIdAndIdOrderIdOrderByIdPackageIdAscIdProductIdAsc(order.tenant(),order.id()).stream()
    .filter(component->component.packageId()==line.packageId())
    .map(component->new PackageComponent(component.productId(),component.componentRole(),component.productSkuSnapshot(),
      component.productNameSnapshot(),component.quantityPerPackage(),component.ratedPowerWatts(),component.maxPvArrayWatts(),
      component.batteryBusVoltageV(),component.nominalCapacityWh(),component.datasheetUrl())).toList();
   return new PackageLine(line.packageId(),line.sku(),line.name(),line.brand(),line.systemType(),line.batteryIncluded(),
     line.warrantySummary(),line.technicalSpecifications(),line.description(),line.systemCapacityKw(),line.quantity(),
     line.unitPrice(),line.taxRate(),line.tax(),line.total(),components);
  }).toList();
  var buyer="IN_STORE".equals(order.channel())?buyers.snapshot(order.tenant(),order.id()):null;if(buyer!=null)retail.customerDraftAudit(order.tenant(),order.stockBranch(),order.customer(),"CUSTOMER_BUYER_SNAPSHOT_VIEW",order.id());
  return new Receipt(order.id(),order.receiptSeller(),order.receiptOutlet(),order.changed()==null?order.created():order.changed(),order.total(),order.paymentMethod(),items,packages,saved,copy,buyer);
 }
 public Receipt read(String username,String id){return view(owned(username,id),false);}
 public Receipt copy(String username,String id){var order=owned(username,id);var receipt=view(order,true);retail.customerDraftAudit(order.tenant(),order.stockBranch(),order.customer(),"CUSTOMER_RECEIPT_COPY",id);return receipt;}
}
