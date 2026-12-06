package com.saumya.pos.checkout;

import com.saumya.pos.checkout.internal.DraftOrder;
import com.saumya.pos.checkout.internal.DraftRepository;
import com.saumya.pos.checkout.internal.InvoiceSnapshot;
import com.saumya.pos.checkout.internal.InvoiceSnapshotRepository;
import com.saumya.pos.checkout.internal.PaymentAttempt;
import com.saumya.pos.checkout.internal.PaymentAttemptRepository;
import com.saumya.pos.customer.VendorCustomerCrmService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Read-only purchase history for a customer relationship owned by the current vendor.
 * Tenant authority always comes from the current persisted vendor membership.
 */
@Service
@Transactional(readOnly = true)
public class VendorCustomerPurchaseHistoryService {
    private static final int MAX_PURCHASES = 100;
    private static final String CURRENCY = "INR";

    private final VendorCustomerCrmService customerCrm;
    private final DraftRepository orders;
    private final PaymentAttemptRepository attempts;
    private final InvoiceSnapshotRepository invoices;

    public VendorCustomerPurchaseHistoryService(VendorCustomerCrmService customerCrm,
            DraftRepository orders, PaymentAttemptRepository attempts,
            InvoiceSnapshotRepository invoices) {
        this.customerCrm = customerCrm;
        this.orders = orders;
        this.attempts = attempts;
        this.invoices = invoices;
    }

    public record Payment(String attemptId, String method, String state, BigDecimal amount,
            String currency, String paymentMode, String providerKey, String providerReference,
            Instant createdAt, Instant confirmedAt) { }

    public record Purchase(String orderId, String channel, String orderStatus, BigDecimal total,
            String currency, Instant createdAt, String invoiceNumber, List<Payment> payments) { }

    private ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Customer purchase history unavailable");
    }

    public List<Purchase> forRelationship(String relationshipId) {
        if (relationshipId == null || !relationshipId.matches("[A-Za-z0-9-]{1,36}")) {
            throw unavailable();
        }

        var owner = customerCrm.purchaseHistoryOwner(relationshipId);
        long tenant = owner.tenantId();
        long customer = owner.customerId();

        Specification<DraftOrder> ownerScope = (root, query, builder) -> builder.and(
            builder.equal(root.get("tenantId"), tenant),
            builder.equal(root.get("customerId"), customer),
            root.get("channel").in("ONLINE", "IN_STORE")
        );

        var page = orders.findAll(ownerScope, PageRequest.of(0, MAX_PURCHASES,
            Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))));

        return page.getContent().stream().map(order -> purchase(tenant, order)).toList();
    }

    private Purchase purchase(long tenant, DraftOrder order) {
        List<Payment> paymentRows = attempts.findAllForHistoryByTenantAndOrder(tenant, order.id())
            .stream().map(this::payment).toList();

        String invoiceNumber = order.status().equals("PAID")
            ? invoices.findByTenantAndOrder(tenant, order.id())
                .map(InvoiceSnapshot::number).orElse(null)
            : null;

        return new Purchase(order.id(), order.channel(), order.status(), order.total(), CURRENCY,
            order.created(), invoiceNumber, paymentRows);
    }

    private Payment payment(PaymentAttempt attempt) {
        return new Payment(attempt.id(), attempt.method(), attempt.state(), attempt.amount(), CURRENCY,
            attempt.paymentMode(), attempt.providerKey(), attempt.reference(),
            attempt.createdAt(), attempt.confirmedAt());
    }
}
