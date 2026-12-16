package com.saumya.pos.procurement;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;

/** Pins every public procurement controller adapter to its application-service operation. */
class ProcurementControllerAuthorizationBoundaryTest {
    @Test
    void everyProcurementControllerEntryPointDelegatesToItsMatchingServiceOperation() {
        ProcurementService service=mock(ProcurementService.class);
        ProcurementController controller=new ProcurementController(service);
        var supplier=new ProcurementController.SupplierWriteRequest(
            "Supplier",null,null,null,null,null,null,null,null,null,null,null,null,null,null,"Create supplier");
        var status=new ProcurementController.SupplierStatusRequest(0,false,"Deactivate supplier");
        var product=new ProcurementController.SupplierProductRequest(101,"SUP-101",true,true,"Map supplier product");
        var line=new ProcurementController.PurchaseOrderLineRequest(101,5,new BigDecimal("10.00"),null);
        var order=new ProcurementController.PurchaseOrderWriteRequest(
            "supplier-id","BRANCH",null,null,null,List.of(line),null,"Create purchase order");
        var transition=new ProcurementController.PurchaseOrderTransitionRequest(0,"Lifecycle transition");
        var receipt=new ProcurementController.PurchaseOrderReceiptRequest(0,1,1,"Accepted delivery",List.of());

        controller.suppliers("supplier", "ACTIVE", 0, 20);
        controller.createSupplier(supplier);
        controller.supplier("supplier-id");
        controller.updateSupplier("supplier-id",supplier);
        controller.supplierStatus("supplier-id",status);
        controller.supplierProducts("supplier-id");
        controller.mapSupplierProduct("supplier-id",product);
        controller.supplierAudit("supplier-id");
        controller.purchaseOrders("purchase", "DRAFT", 0, 20);
        controller.createPurchaseOrder(order);
        controller.purchaseOrder("po-id");
        controller.updatePurchaseOrder("po-id",order);
        controller.submitPurchaseOrder("po-id",transition);
        controller.approvePurchaseOrder("po-id",transition);
        controller.markOrdered("po-id",transition);
        controller.cancelPurchaseOrder("po-id",transition);
        controller.receivePurchaseOrder("po-id","receipt-key-001",receipt);

        verify(service).suppliers("supplier","ACTIVE",0,20);
        verify(service).createSupplier(supplier);
        verify(service).supplier("supplier-id");
        verify(service).updateSupplier("supplier-id",supplier);
        verify(service).setSupplierStatus("supplier-id",status);
        verify(service).supplierProducts("supplier-id");
        verify(service).mapSupplierProduct("supplier-id",product);
        verify(service).supplierAuditHistory("supplier-id");
        verify(service).purchaseOrders("purchase","DRAFT",0,20);
        verify(service).createPurchaseOrder(order);
        verify(service).purchaseOrder("po-id");
        verify(service).updatePurchaseOrder("po-id",order);
        verify(service).submitPurchaseOrder("po-id",transition);
        verify(service).approvePurchaseOrder("po-id",transition);
        verify(service).markPurchaseOrderOrdered("po-id",transition);
        verify(service).cancelPurchaseOrder("po-id",transition);
        verify(service).receivePurchaseOrder("po-id","receipt-key-001",receipt);
        verifyNoMoreInteractions(service);
    }
}
