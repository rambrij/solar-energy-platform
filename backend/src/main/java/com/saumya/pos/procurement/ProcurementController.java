package com.saumya.pos.procurement;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/vendor")
@Validated
public class ProcurementController {
    private final ProcurementService service;
    public ProcurementController(ProcurementService service){this.service=service;}

    public record SupplierWriteRequest(
        @NotBlank @Size(max=180) String name,
        @Size(max=120) String contactName,
        @Email @Size(max=254) String email,
        @Size(max=40) String phone,
        @Size(max=180) String addressLine1,
        @Size(max=180) String addressLine2,
        @Size(max=100) String city,
        @Size(max=100) String region,
        @Size(max=30) String postalCode,
        @Size(max=2) String countryCode,
        @Size(max=16) String taxIdentifierType,
        @Size(max=64) String taxIdentifierValue,
        @Size(max=100) String paymentTerms,
        @Size(max=2000) String internalNotes,
        Long expectedVersion,
        @NotBlank @Size(max=500) String reason) {}
    public record SupplierStatusRequest(long expectedVersion,boolean active,
        @NotBlank @Size(max=500) String reason) {}
    public record SupplierProductRequest(@Positive long productId,@Size(max=100) String supplierSku,
        boolean preferred,boolean active,@NotBlank @Size(max=500) String reason) {}
    public record PurchaseOrderLineRequest(@Positive long productId,@Min(1) @Max(1000000) int quantity,
        @NotNull @DecimalMin("0.00") @Digits(integer=17,fraction=2) BigDecimal unitPrice,
        @Size(max=500) String notes) {}
    public record PurchaseOrderWriteRequest(@NotBlank @Size(max=36) String supplierId,
        @NotBlank @Pattern(regexp="(?i)BRANCH|WAREHOUSE") String destinationType,Long warehouseId,
        @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate expectedDeliveryDate,
        @Size(max=2000) String notes,@NotEmpty @Size(max=100) List<@Valid PurchaseOrderLineRequest> lines,
        Long expectedVersion,@NotBlank @Size(max=500) String reason) {}
    public record PurchaseOrderTransitionRequest(long expectedVersion,
        @NotBlank @Size(max=500) String reason) {}
    public record PurchaseOrderReceiptRequest(long expectedVersion,@Positive long lineId,
        @Min(1) @Max(1000000) int quantity,@NotBlank @Size(max=250) String reason,
        @Size(max=100) List<@NotBlank @Size(max=120) String> serialNumbers) {}

    @GetMapping("/suppliers")
    @PreAuthorize("hasAuthority('SUPPLIER_VIEW')")
    public SupplierPage suppliers(@RequestParam(required=false) String q,
            @RequestParam(required=false) String status,@RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="20") int size) {
        return service.suppliers(q,status,page,size);
    }
    @PostMapping("/suppliers")
    @PreAuthorize("hasAuthority('SUPPLIER_MANAGE')")
    public SupplierView createSupplier(@Valid @RequestBody SupplierWriteRequest request) {
        return service.createSupplier(request);
    }
    @GetMapping("/suppliers/{id}")
    @PreAuthorize("hasAuthority('SUPPLIER_VIEW')")
    public SupplierDetailView supplier(@PathVariable String id) {
        return service.supplier(id);
    }
    @PutMapping("/suppliers/{id}")
    @PreAuthorize("hasAuthority('SUPPLIER_MANAGE')")
    public SupplierView updateSupplier(@PathVariable String id,@Valid @RequestBody SupplierWriteRequest request) {
        return service.updateSupplier(id,request);
    }
    @PatchMapping("/suppliers/{id}/status")
    @PreAuthorize("hasAuthority('SUPPLIER_MANAGE')")
    public SupplierView supplierStatus(@PathVariable String id,@Valid @RequestBody SupplierStatusRequest request) {
        return service.setSupplierStatus(id,request);
    }
    @GetMapping("/suppliers/{id}/products")
    @PreAuthorize("hasAuthority('SUPPLIER_VIEW') and hasAuthority('PRODUCT_VIEW')")
    public List<SupplierProductView> supplierProducts(@PathVariable String id) {
        return service.supplierProducts(id);
    }
    @PostMapping("/suppliers/{id}/products")
    @PreAuthorize("hasAuthority('SUPPLIER_MANAGE') and hasAuthority('PRODUCT_VIEW')")
    public SupplierProductView mapSupplierProduct(@PathVariable String id,@Valid @RequestBody SupplierProductRequest request) {
        return service.mapSupplierProduct(id,request);
    }
    @GetMapping("/suppliers/{id}/audit")
    @PreAuthorize("hasAuthority('SUPPLIER_VIEW')")
    public List<ProcurementAuditView> supplierAudit(@PathVariable String id) {
        return service.supplierAuditHistory(id);
    }

    @GetMapping("/purchase-orders")
    @PreAuthorize("hasAuthority('PURCHASE_ORDER_VIEW')")
    public PurchaseOrderPage purchaseOrders(@RequestParam(required=false) String q,
            @RequestParam(required=false) String status,@RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="20") int size) {
        return service.purchaseOrders(q,status,page,size);
    }
    @PostMapping("/purchase-orders")
    @PreAuthorize("hasAuthority('PURCHASE_ORDER_CREATE') and hasAuthority('SUPPLIER_VIEW') and hasAuthority('PRODUCT_VIEW')")
    public PurchaseOrderView createPurchaseOrder(@Valid @RequestBody PurchaseOrderWriteRequest request) {
        return service.createPurchaseOrder(request);
    }
    @GetMapping("/purchase-orders/{id}")
    @PreAuthorize("hasAuthority('PURCHASE_ORDER_VIEW')")
    public PurchaseOrderView purchaseOrder(@PathVariable String id) {
        return service.purchaseOrder(id);
    }
    @PutMapping("/purchase-orders/{id}")
    @PreAuthorize("hasAuthority('PURCHASE_ORDER_UPDATE') and hasAuthority('SUPPLIER_VIEW') and hasAuthority('PRODUCT_VIEW')")
    public PurchaseOrderView updatePurchaseOrder(@PathVariable String id,@Valid @RequestBody PurchaseOrderWriteRequest request) {
        return service.updatePurchaseOrder(id,request);
    }
    @PostMapping("/purchase-orders/{id}/submit")
    @PreAuthorize("hasAuthority('PURCHASE_ORDER_SUBMIT')")
    public PurchaseOrderView submitPurchaseOrder(@PathVariable String id,@Valid @RequestBody PurchaseOrderTransitionRequest request) {
        return service.submitPurchaseOrder(id,request);
    }
    @PostMapping("/purchase-orders/{id}/approve")
    @PreAuthorize("hasAuthority('PURCHASE_ORDER_APPROVE')")
    public PurchaseOrderView approvePurchaseOrder(@PathVariable String id,@Valid @RequestBody PurchaseOrderTransitionRequest request) {
        return service.approvePurchaseOrder(id,request);
    }
    @PostMapping("/purchase-orders/{id}/order")
    @PreAuthorize("hasAuthority('PURCHASE_ORDER_ORDER')")
    public PurchaseOrderView markOrdered(@PathVariable String id,@Valid @RequestBody PurchaseOrderTransitionRequest request) {
        return service.markPurchaseOrderOrdered(id,request);
    }
    @PostMapping("/purchase-orders/{id}/cancel")
    @PreAuthorize("hasAuthority('PURCHASE_ORDER_CANCEL')")
    public PurchaseOrderView cancelPurchaseOrder(@PathVariable String id,@Valid @RequestBody PurchaseOrderTransitionRequest request) {
        return service.cancelPurchaseOrder(id,request);
    }
    @PostMapping("/purchase-orders/{id}/receipts")
    @PreAuthorize("hasAuthority('PURCHASE_ORDER_RECEIVE') and hasAuthority('INVENTORY_RECEIVE')")
    public PurchaseOrderView receivePurchaseOrder(@PathVariable String id,
            @RequestHeader("Idempotency-Key") String commandKey,
            @Valid @RequestBody PurchaseOrderReceiptRequest request) {
        return service.receivePurchaseOrder(id,commandKey,request);
    }
}
