package com.saumya.pos.checkout;

import com.saumya.pos.checkout.internal.*;
import com.saumya.pos.catalog.CatalogService;
import com.saumya.pos.identity.CustomerAccess;
import com.saumya.pos.retail.PosService;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.server.ResponseStatusException;

/** Read-only application API; financial and cancellation commands remain in their existing owners. */
@Service
@Transactional(readOnly=true)
public class OrderHistoryService {
    private final DraftRepository orders;
    private final DraftLineRepository lines;
    private final PaymentAttemptRepository paymentAttempts;
    private final CustomerAccess customers;
    private final PosService retail;
    private final CatalogService catalog;
    @org.springframework.beans.factory.annotation.Autowired private com.saumya.pos.security.AuthorizationContext authorization;
    @org.springframework.beans.factory.annotation.Autowired private OrderPackageLineRepository packageOrderLines;
    @org.springframework.beans.factory.annotation.Autowired private OrderPackageComponentRepository packageOrderComponents;
    public OrderHistoryService(DraftRepository orders,DraftLineRepository lines,PaymentAttemptRepository paymentAttempts,CustomerAccess customers,PosService retail,CatalogService catalog){
        this.orders=orders;this.lines=lines;this.paymentAttempts=paymentAttempts;this.customers=customers;this.retail=retail;this.catalog=catalog;
    }
    public record Filter(String status,String reference,LocalDate from,LocalDate to,int page,int size){
        public Filter {
            status=status==null?"ALL":status.toUpperCase(Locale.ROOT);
            reference=reference==null?"":reference.strip();
            if(!Set.of("ALL","DRAFT","PAID","CANCELLED","EXPIRED").contains(status))bad("Unknown order status");
            if(page<0||page>10000||size<1||size>50)bad("Page must be 0..10000 and size 1..50");
            if(!reference.isEmpty()&&!reference.matches("[0-9]{1,18}|[0-9a-fA-F-]{4,36}"))bad("Use a receipt number or at least four characters of an order reference");
            if(from!=null&&to!=null&&from.isAfter(to))bad("From date must not follow to date");
            if(to!=null&&to.equals(LocalDate.MAX))bad("Date is out of range");
        }
    }
    public record Order(String id,String vendorName,String channel,String status,Instant createdAt,Instant expiresAt,
                        BigDecimal total,Long receiptNumber,boolean taxInvoice,String paymentState){}
    public record History(List<Order> items,int page,int size,long totalElements,int totalPages){}
    public record Line(long productId,String name,int quantity,BigDecimal unitPrice,BigDecimal taxRate,BigDecimal tax,BigDecimal total,BigDecimal listPrice,BigDecimal discount,String description){}
    public record PackageComponent(long productId,String role,String sku,String name,int quantityPerPackage){}
    public record PackageLine(long packageId,String sku,String name,String brand,String systemType,boolean batteryIncluded,
        String warrantySummary,String technicalSpecifications,String description,BigDecimal systemCapacityKw,int quantity,
        BigDecimal unitPrice,BigDecimal taxRate,BigDecimal tax,BigDecimal total,List<PackageComponent> components){}
    /** Payment attempt facts are scoped by the owning order and contain no merchant credentials. */
    public record PaymentTransaction(String attemptId,String method,String state,BigDecimal amount,
        String currency,String paymentMode,String providerKey,String providerReference,Instant createdAt,Instant confirmedAt){}
    public record Detail(Order order,List<Line> items,List<PackageLine> packages,
        List<PaymentTransaction> paymentTransactions,BigDecimal cashReceived,
        BigDecimal changeGiven,String cancellationReason,Instant statusChangedAt){
        public Detail(Order order,List<Line> items,List<PackageLine> packages,BigDecimal cashReceived,
                BigDecimal changeGiven,String cancellationReason,Instant statusChangedAt){
            this(order,items,packages,List.of(),cashReceived,changeGiven,cancellationReason,statusChangedAt);
        }
        public Detail(Order order,List<Line> items,BigDecimal cashReceived,BigDecimal changeGiven,
                String cancellationReason,Instant statusChangedAt){
            this(order,items,List.of(),List.of(),cashReceived,changeGiven,cancellationReason,statusChangedAt);
        }
    }
    private static void bad(String reason){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,reason);}
    private ResponseStatusException missing(){return new ResponseStatusException(HttpStatus.NOT_FOUND,"Order unavailable");}
    private Specification<DraftOrder> customerScope(long customer){return (r,q,b)->b.equal(r.get("customerId"),customer);}
    private Specification<DraftOrder> branchScope(PosService.Scope scope) {
        boolean supervisor=authorization.current().hasPermission("POS_TENDER_MANUAL_VERIFY");
        return (order,query,criteria)->{
            var access=query.subquery(String.class);
            var session=access.from(PosOrderHistoryAccess.class);
            access.select(session.get("session")).where(
                criteria.equal(session.get("session"),order.get("sessionId")),
                criteria.equal(session.get("tenant"),scope.tenant()),
                criteria.equal(session.get("branch"),scope.branch()),
                criteria.equal(session.get("viewer"),scope.cashier()),
                criteria.equal(session.get("cashier"),order.get("cashier")));
            var assignedOrder=criteria.and(
                criteria.equal(order.get("tenantId"),scope.tenant()),
                criteria.equal(order.get("branchId"),scope.branch()),
                criteria.equal(order.get("channel"),"IN_STORE"),
                criteria.exists(access));
            return supervisor?assignedOrder:criteria.and(assignedOrder,criteria.equal(order.get("cashier"),scope.cashier()));
        };
    }
    private Specification<DraftOrder> filtered(Specification<DraftOrder> scope,Filter filter){
        return scope.and((r,q,b)->{
            var predicates=new ArrayList<jakarta.persistence.criteria.Predicate>();
            if(!filter.status().equals("ALL"))predicates.add(b.equal(r.get("status"),filter.status()));
            if(!filter.reference().isEmpty()){
                var reference=b.like(b.lower(r.get("id")),filter.reference().toLowerCase(Locale.ROOT)+"%");
                predicates.add(filter.reference().matches("[0-9]{1,18}")?b.or(reference,b.equal(r.get("receiptNumber"),Long.parseLong(filter.reference()))):reference);
            }
            if(filter.from()!=null)predicates.add(b.greaterThanOrEqualTo(r.get("createdAt"),filter.from().atStartOfDay(ZoneOffset.UTC).toInstant()));
            if(filter.to()!=null)predicates.add(b.lessThan(r.get("createdAt"),filter.to().plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant()));
            return b.and(predicates.toArray(jakarta.persistence.criteria.Predicate[]::new));
        });
    }
    
    @PreAuthorize("hasAuthority('CUSTOMER')")
    public History customer(String username, Filter filter) {
        retail.authorizeCustomer(username);
        return search(customerScope(customers.resolve(username)), filter);
    }
    
    @PreAuthorize("hasAuthority('POS_VIEW')")
    public History pos(String username, Filter filter) {
        var scope=retail.scope();retail.authorize(scope,username,"POS_VIEW");
        retail.requireAssignedRegisterScope(scope,"POS_VIEW");
        return search(branchScope(scope), filter);
    }
    
    private String paymentState(DraftOrder order, List<PaymentAttempt> attempts) {
        if ("PAID".equals(order.status())) return "CONFIRMED";
        if (attempts.stream().anyMatch(a -> "UNKNOWN_RECONCILIATION_REQUIRED".equals(a.state()))) return "RECONCILIATION_REQUIRED";
        if (attempts.stream().anyMatch(a -> "PENDING_VERIFICATION".equals(a.state()))) return "PENDING_VERIFICATION";
        BigDecimal confirmed = attempts.stream().filter(a -> "CONFIRMED".equals(a.state()))
            .map(PaymentAttempt::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (confirmed.compareTo(order.total()) >= 0) return "CONFIRMED";
        if (confirmed.signum() > 0) return "PARTIALLY_PAID";
        if (attempts.stream().anyMatch(a -> "PENDING".equals(a.state()))) return "PENDING";
        if (attempts.stream().anyMatch(a -> "FAILED".equals(a.state()))) return "FAILED";
        return attempts.isEmpty() ? ("CANCELLED".equals(order.status()) || "EXPIRED".equals(order.status()) ? "NOT_PAID" : "NOT_STARTED") : "NOT_PAID";
    }
    private Order view(DraftOrder order, Map<Long, String> names, List<PaymentAttempt> attempts) {
        return new Order(order.id(),names.computeIfAbsent(order.tenant(),id->catalog.vendor(id).name()),order.channel(),order.status(),order.created(),order.expires(),order.total(),order.receiptNumber(),order.taxInvoice(),paymentState(order, attempts));
    }
    private String paymentKey(long tenant, String order) { return tenant + ":" + order; }
    private History search(Specification<DraftOrder> scope,Filter filter){
        var page=orders.findAll(filtered(scope,filter),PageRequest.of(filter.page(),filter.size(),Sort.by(Sort.Order.desc("createdAt"),Sort.Order.desc("id"))));
        var names=new HashMap<Long,String>();
        var payments=new HashMap<String,List<PaymentAttempt>>();
        for (DraftOrder order : page.getContent()) {
            payments.put(paymentKey(order.tenant(), order.id()),
                paymentAttempts.findAllForHistoryByTenantAndOrder(order.tenant(), order.id()));
        }
        return new History(page.getContent().stream().map(o->view(o,names,payments.getOrDefault(paymentKey(o.tenant(),o.id()),List.of()))).toList(),page.getNumber(),page.getSize(),page.getTotalElements(),page.getTotalPages());
    }
    
    public record CustomerOrderReference(String orderId,long tenantId,String vendorName) {}

    @PreAuthorize("hasAuthority('CUSTOMER')")
    public List<CustomerOrderReference> customerPaidOnlineOrderReferences(String username) {
        retail.authorizeCustomer(username);
        long customer=customers.resolve(username);
        Specification<DraftOrder> scope=(r,q,b)->b.and(
            b.equal(r.get("customerId"),customer),
            b.equal(r.get("channel"),"ONLINE"),
            b.equal(r.get("status"),"PAID"));
        return orders.findAll(scope,Sort.by(Sort.Order.desc("createdAt"),Sort.Order.desc("id")))
            .stream().map(order->new CustomerOrderReference(order.id(),order.tenant(),
                order.receiptSeller()==null?"Seller not recorded":order.receiptSeller())).toList();
    }

    @PreAuthorize("hasAuthority('CUSTOMER')")
    public long customerOrderTenant(String username, String id) {
        retail.authorizeCustomer(username);
        var order = orders.findOne(customerScope(customers.resolve(username))
            .and((r,q,b)->b.equal(r.get("id"),id))).orElseThrow(this::missing);
        return order.tenant();
    }

    @PreAuthorize("hasAuthority('CUSTOMER')")
    public Detail customerDetail(String username, String id) {
        retail.authorizeCustomer(username);
        return detail(customerScope(customers.resolve(username)), id);
    }
    
    @PreAuthorize("hasAuthority('POS_VIEW')")
    public Detail posDetail(String username, String id) {
        var scope=retail.scope();retail.authorize(scope,username,"POS_VIEW");
        retail.requireAssignedRegisterScope(scope,"POS_VIEW");
        return detail(branchScope(scope), id);
    }
    
    private Detail detail(Specification<DraftOrder> scope, String id) {
        var order=orders.findOne(scope.and((r,q,b)->b.equal(r.get("id"),id))).orElseThrow(this::missing);
        var snapshots=lines.lines(order.tenant(),order.id()).stream().map(l->new Line(l.product(),l.name(),l.quantity(),l.price(),l.rate(),l.tax(),l.total(),l.listPrice(),l.discount(),l.description())).toList();
        var attempts = paymentAttempts.findAllForHistoryByTenantAndOrder(order.tenant(), order.id());
        var packages=packageOrderLines==null?List.<PackageLine>of():packageOrderLines.findByIdTenantIdAndIdOrderIdOrderByIdPackageId(order.tenant(),order.id()).stream().map(line->{
            var components=packageOrderComponents.findByIdTenantIdAndIdOrderIdOrderByIdPackageIdAscIdProductIdAsc(order.tenant(),order.id()).stream()
                .filter(component->component.packageId()==line.packageId())
                .map(component->new PackageComponent(component.productId(),component.componentRole(),component.productSkuSnapshot(),
                    component.productNameSnapshot(),component.quantityPerPackage())).toList();
            return new PackageLine(line.packageId(),line.sku(),line.name(),line.brand(),line.systemType(),line.batteryIncluded(),
                line.warrantySummary(),line.technicalSpecifications(),line.description(),line.systemCapacityKw(),
                line.quantity(),line.unitPrice(),line.taxRate(),line.tax(),line.total(),components);
        }).toList();
        var paymentTransactions=attempts.stream().map(attempt->new PaymentTransaction(
            attempt.id(),attempt.method(),attempt.state(),attempt.amount(),"INR",attempt.paymentMode(),
            attempt.providerKey(),attempt.reference(),attempt.createdAt(),attempt.confirmedAt())).toList();
        return new Detail(view(order,new HashMap<>(),attempts),snapshots,packages,paymentTransactions,
            order.cash(),order.change(),order.cancellationReason(),order.changed());
    }
}
