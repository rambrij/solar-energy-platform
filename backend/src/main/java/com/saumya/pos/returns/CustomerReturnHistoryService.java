package com.saumya.pos.returns;

import com.saumya.pos.checkout.OrderHistoryService;
import com.saumya.pos.returns.internal.CashRefund;
import com.saumya.pos.returns.internal.CashRefundRepository;
import com.saumya.pos.returns.internal.ReturnCase;
import com.saumya.pos.returns.internal.ReturnItemRepository;
import com.saumya.pos.returns.internal.ReturnRepository;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Customer-safe read projection for existing POS-originated returns. */
@Service
@Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
public class CustomerReturnHistoryService {
    private final OrderHistoryService orders;
    private final ReturnRepository returns;
    private final ReturnItemRepository items;
    private final CashRefundRepository refunds;

    public CustomerReturnHistoryService(OrderHistoryService orders,
                                        ReturnRepository returns,
                                        ReturnItemRepository items,
                                        CashRefundRepository refunds) {
        this.orders=orders;
        this.returns=returns;
        this.items=items;
        this.refunds=refunds;
    }

    public record CustomerItem(String name, int quantity) {}
    public record ReturnStatus(
        String id,
        String state,
        java.time.Instant requestedAt,
        java.time.Instant reviewedAt,
        java.time.Instant inspectedAt,
        String cashRefundStatus,
        BigDecimal cashRefundAmount,
        java.time.Instant cashRefundedAt,
        List<CustomerItem> items
    ) {}
    public record History(String orderId, List<ReturnStatus> returns) {}

    private ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Order unavailable");
    }

    @PreAuthorize("hasAuthority('CUSTOMER')")
    public History history(String username, String orderId) {
        if (orderId == null || !orderId.matches("[A-Za-z0-9-]{1,36}")) throw missing();

        // customerDetail enforces CUSTOMER identity and the existing global order ownership scope.
        var order = orders.customerDetail(username, orderId).order();
        // The implemented POS return workflow covers paid IN_STORE orders only.
        if (!"IN_STORE".equals(order.channel()) || !"PAID".equals(order.status())) {
            return new History(orderId, List.of());
        }

        // This existing helper independently verifies the authenticated customer and owned order,
        // then returns the persisted tenant. It never accepts a tenant identifier from the client.
        long tenant = orders.customerOrderTenant(username, orderId);

        // Keep every read bound to the authenticated owned order and its server-derived tenant.
        var cases = returns.findTop20ByTenantAndOrderIdOrderByCreatedDescIdDesc(tenant, orderId);
        if (cases.isEmpty()) return new History(orderId, List.of());

        var returnIds = cases.stream().map(ReturnCase::id).toList();
        var refundByReturn = new HashMap<String, CashRefund>();
        for (CashRefund refund : refunds.findAllByTenantAndReturnIdIn(tenant, returnIds)) {
            refundByReturn.putIfAbsent(refund.returned(), refund);
        }

        var result = cases.stream()
            .map(returned -> {
                var customerItems = items.customerItems(tenant, returned.id()).stream()
                    .map(item -> new CustomerItem(item.name(), item.quantity()))
                    .toList();
                return project(returned, refundByReturn.get(returned.id()), customerItems);
            })
            .toList();
        return new History(orderId, result);
    }

    private ReturnStatus project(ReturnCase returned, CashRefund refund, List<CustomerItem> customerItems) {
        return new ReturnStatus(
            returned.id(), returned.state(), returned.created(), returned.reviewedAt(), returned.inspectedAt(),
            refund == null ? "NOT_INITIATED" : "CASH".equals(refund.method()) ? "PAID" : "MOCK_REFUNDED",
            refund == null ? null : refund.amount(),
            refund == null ? null : refund.paid(),
            customerItems
        );
    }
}
