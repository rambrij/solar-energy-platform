package com.saumya.pos.procurement;

import java.time.Instant;
import java.util.List;

record SupplierView(String id,String name,String contactName,String email,String phone,
    String addressLine1,String addressLine2,String city,String region,String postalCode,String countryCode,
    String taxIdentifierType,String taxIdentifierValue,String paymentTerms,String internalNotes,
    String status,long version,Instant createdAt,Instant updatedAt) {}
record SupplierPage(List<SupplierView> items,int page,int size,long totalElements,int totalPages) {}
record SupplierProductView(long productId,String sku,String productName,String supplierSku,
    boolean preferred,boolean active) {}
record ProcurementAuditView(String eventType,String actor,String reason,String beforeState,
    String afterState,Instant occurredAt) {}
record SupplierDetailView(SupplierView supplier,List<SupplierProductView> products,
    List<ProcurementAuditView> auditHistory) {}
record PurchaseOrderLineView(long id,long productId,String productSku,String productName,
    String supplierSku,int orderedQuantity,int receivedQuantity,int outstandingQuantity,
    java.math.BigDecimal unitPrice,String notes) {}
record PurchaseOrderView(String id,String poNumber,String status,String supplierId,String supplierName,
    long branchId,String destinationType,Long warehouseId,String currency,String expectedDeliveryDate,
    String notes,String createdBy,String submittedBy,String approvedBy,String orderedBy,
    long version,long orderedQuantity,long receivedQuantity,long outstandingQuantity,
    Instant createdAt,Instant updatedAt,List<PurchaseOrderLineView> lines,
    List<ProcurementAuditView> auditHistory) {}
record PurchaseOrderPage(List<PurchaseOrderView> items,int page,int size,long totalElements,int totalPages) {}
