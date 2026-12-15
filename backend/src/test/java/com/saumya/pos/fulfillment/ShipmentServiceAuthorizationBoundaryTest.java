package com.saumya.pos.fulfillment;
import com.saumya.pos.checkout.OrderHistoryService;
import com.saumya.pos.security.AuthorizationContext;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
class ShipmentServiceAuthorizationBoundaryTest {
 @Test void deniedVendorCallsStopBeforePersistence(){
  var db=mock(JdbcTemplate.class);var auth=mock(AuthorizationContext.class);
  when(auth.current()).thenReturn(new AuthorizationContext.Context("v@test",7L,1L,"7:v@test",Set.of("POS_VIEW"),false,false,true));
  var service=new ShipmentService(db,auth,mock(OrderHistoryService.class));
  assertThatThrownBy(service::eligibleOrders).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));
  assertThatThrownBy(service::shipments).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));
  assertThatThrownBy(()->service.createShipment("o","c","t",null,"r")).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));
  assertThatThrownBy(()->service.addEvent(1,"IN_TRANSIT","moving","r")).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));
  assertThatThrownBy(()->service.captureSerialAssets(1,55,List.of("SN-1"),"r")).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));
  assertThatThrownBy(()->service.vendorSerialAssets(1)).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));
  verifyNoInteractions(db);
 }

 @Test void forgedCustomerShipmentPermissionsCannotEnterVendorMethods(){
  var db=mock(JdbcTemplate.class);var auth=mock(AuthorizationContext.class);
  when(auth.current()).thenReturn(new AuthorizationContext.Context("buyer@test",null,null,null,
   Set.of("SHIPMENT_VIEW","SHIPMENT_UPDATE"),false,true,false));
  var service=new ShipmentService(db,auth,mock(OrderHistoryService.class));

  assertThatThrownBy(service::eligibleOrders).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));
  assertThatThrownBy(service::shipments).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));
  assertThatThrownBy(()->service.createShipment("owned-order","Carrier","TRACK",null,"reason"))
   .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));
  assertThatThrownBy(()->service.addEvent(1L,"IN_TRANSIT","On the way","reason"))
   .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));
  assertThatThrownBy(()->service.captureSerialAssets(1L,55L,List.of("SERIAL-1"),"reason"))
   .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));
  assertThatThrownBy(()->service.vendorSerialAssets(1L)).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));

  verify(auth,times(6)).current();
  verifyNoInteractions(db);
 }

 @Test void customerShipmentMethodsPropagateAuthenticatedOrderOwnershipDenialBeforeJdbc(){
  var db=mock(JdbcTemplate.class);var history=mock(OrderHistoryService.class);
  var denied=new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,"Authenticated customer identity required");
  assertThat(denied.getStatusCode().value()).isEqualTo(403);
  when(history.customerPaidOnlineOrderReferences("vendor@test")).thenThrow(denied);
  when(history.customerOrderTenant("vendor@test","owned-order")).thenThrow(denied);
  var service=new ShipmentService(db,mock(AuthorizationContext.class),history);

  assertThatThrownBy(()->service.customerShipmentFeed("vendor@test")).isSameAs(denied);
  assertThatThrownBy(()->service.customerShipments("vendor@test","owned-order")).isSameAs(denied);
  assertThatThrownBy(()->service.customerSerialAssets("vendor@test","owned-order")).isSameAs(denied);

  verify(history).customerPaidOnlineOrderReferences("vendor@test");
  verify(history,times(2)).customerOrderTenant("vendor@test","owned-order");
  verifyNoInteractions(db);
 }

 @Test void customerTrackingUsesOnlyTheTenantFromAuthenticatedOwnedOrder(){
  var db=mock(JdbcTemplate.class);var auth=mock(AuthorizationContext.class);var orderHistory=mock(OrderHistoryService.class);
  when(orderHistory.customerOrderTenant("buyer@test","owned")).thenReturn(7L);
  var t=Timestamp.from(Instant.parse("2026-11-26T08:00:00Z"));
  when(db.queryForList(contains("FROM shipments WHERE tenant_id=? AND order_id=?"),eq(7L),eq("owned")))
   .thenReturn(List.of(Map.of("id",2L,"carrier","Carrier","tracking_reference","T-1","tracking_url","https://carrier.test/t","created_at",t)));
  when(db.queryForList(contains("FROM shipment_events WHERE tenant_id=? AND shipment_id=?"),eq(7L),eq(2L)))
   .thenReturn(List.of(Map.of("id",3L,"event_code","IN_TRANSIT","description","On the way","occurred_at",t)));
  var result=new ShipmentService(db,auth,orderHistory).customerShipments("buyer@test","owned");
  assertThat(result).hasSize(1);
  assertThat(result.getFirst().events().getFirst().description()).isEqualTo("On the way");
  verify(orderHistory).customerOrderTenant("buyer@test","owned");
 }
 @Test void customerShipmentFeedDerivesIdentityAndReturnsOnlyPaidOnlineCustomerSafeTracking(){
  var db=mock(JdbcTemplate.class);var history=mock(OrderHistoryService.class);
  when(history.customerPaidOnlineOrderReferences("buyer@test")).thenReturn(List.of(new OrderHistoryService.CustomerOrderReference("owned-order",7L,"Solar Vendor")));
  var t=Timestamp.from(Instant.parse("2026-11-26T08:00:00Z"));Map<String,Object> row=new HashMap<>();
  row.put("tenant_id",7L);row.put("id",2L);row.put("order_id","owned-order");row.put("vendor_name","Solar Vendor");row.put("carrier","Carrier");row.put("tracking_reference","T-1");row.put("tracking_url","https://carrier.test/t");row.put("created_at",t);
  when(db.queryForList(contains("FROM shipments WHERE tenant_id=? AND order_id=?"),eq(7L),eq("owned-order"))).thenReturn(List.of(Map.of("id",2L,"order_id","owned-order","carrier","Carrier","tracking_reference","T-1","tracking_url","https://carrier.test/t","created_at",t)));
  when(db.queryForList(contains("FROM shipment_events WHERE tenant_id=? AND shipment_id=?"),eq(7L),eq(2L))).thenReturn(List.of(Map.of("id",3L,"event_code","IN_TRANSIT","description","On the way","occurred_at",t)));
  var result=new ShipmentService(db,mock(AuthorizationContext.class),history).customerShipmentFeed("buyer@test");
  assertThat(result).hasSize(1);assertThat(result.getFirst().orderId()).isEqualTo("owned-order");assertThat(result.getFirst().vendorName()).isEqualTo("Solar Vendor");
  assertThat(result.getFirst().events().getFirst().description()).isEqualTo("On the way");
  assertThat(Arrays.stream(ShipmentService.CustomerEvent.class.getRecordComponents()).map(java.lang.reflect.RecordComponent::getName).toList()).containsExactly("id","eventCode","description","occurredAt");
  verify(history).customerPaidOnlineOrderReferences("buyer@test");
  verify(db).queryForList(contains("FROM shipments WHERE tenant_id=? AND order_id=?"),eq(7L),eq("owned-order"));
 }

 @Test void shipmentSerialCaptureEnforcesPaidOrderQuantityAndTenantScopedShipment(){
  var db=mock(JdbcTemplate.class);var auth=mock(AuthorizationContext.class);
  when(auth.current()).thenReturn(new AuthorizationContext.Context("manager@vendor.test",7L,2L,"7:manager",Set.of("SHIPMENT_UPDATE","SHIPMENT_VIEW"),false,false,true));
  when(db.queryForList(contains("SELECT order_id FROM shipments"),eq(7L),eq(9L)))
   .thenReturn(List.of(Map.of("order_id","paid-order")));
  when(db.queryForList(contains("SELECT sales_channel,status FROM orders"),eq(7L),eq("paid-order")))
   .thenReturn(List.of(Map.of("sales_channel","ONLINE","status","PAID")));
  when(db.query(contains("SELECT quantity FROM order_items"),any(org.springframework.jdbc.core.RowMapper.class),
   eq(7L),eq("paid-order"),eq(55L))).thenReturn(List.of(2));
  when(db.queryForObject(contains("SELECT COUNT(*) FROM shipment_serial_assets"),eq(Integer.class),
   eq(7L),eq("paid-order"),eq(55L))).thenReturn(0);
  when(db.queryForList(contains("SELECT id FROM installation_jobs"),eq(7L),eq("paid-order"))).thenReturn(List.of());
  when(db.queryForObject(contains("SELECT id FROM shipment_serial_assets"),eq(Long.class),
   eq(7L),eq("SN-001"))).thenReturn(101L);
  when(db.queryForList(contains("SELECT id FROM shipments WHERE tenant_id=? AND id=?"),eq(7L),eq(9L)))
   .thenReturn(List.of(Map.of("id",9L)));
  when(db.query(contains("SELECT a.id"),any(org.springframework.jdbc.core.RowMapper.class),eq(7L),eq(9L)))
   .thenReturn(List.of(new ShipmentService.SerialAsset(101,55,"Solar panel","SN-001","paid-order",9,null,Instant.parse("2026-11-28T10:00:00Z"))));
  var service=new ShipmentService(db,auth,mock(OrderHistoryService.class));
  var saved=service.captureSerialAssets(9,55,List.of("SN-001"),"Captured during packing");
  assertThat(saved).hasSize(1);
  assertThat(saved.getFirst().serialNumber()).isEqualTo("SN-001");
  verify(db).update(contains("INSERT INTO shipment_serial_assets"),eq(7L),eq(9L),eq("paid-order"),eq(55L),eq("SN-001"),eq("manager@vendor.test"),eq("Captured during packing"),isNull());
 }

 @Test void shipmentSerialCaptureRejectsDuplicateValuesBeforeWriting(){
  var db=mock(JdbcTemplate.class);var auth=mock(AuthorizationContext.class);
  when(auth.current()).thenReturn(new AuthorizationContext.Context("manager@vendor.test",7L,2L,"7:manager",Set.of("SHIPMENT_UPDATE"),false,false,true));
  when(db.queryForList(contains("SELECT order_id FROM shipments"),eq(7L),eq(9L))).thenReturn(List.of(Map.of("order_id","paid-order")));
  when(db.queryForList(contains("SELECT sales_channel,status FROM orders"),eq(7L),eq("paid-order"))).thenReturn(List.of(Map.of("sales_channel","ONLINE","status","PAID")));
  when(db.query(contains("SELECT quantity FROM order_items"),any(org.springframework.jdbc.core.RowMapper.class),eq(7L),eq("paid-order"),eq(55L))).thenReturn(List.of(2));
  when(db.queryForObject(contains("SELECT COUNT(*) FROM shipment_serial_assets"),eq(Integer.class),eq(7L),eq("paid-order"),eq(55L))).thenReturn(0);
  var service=new ShipmentService(db,auth,mock(OrderHistoryService.class));
  assertThatThrownBy(()->service.captureSerialAssets(9,55,List.of("SN-001"," sn-001 "),"Packing"))
   .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(400));
  verify(db,never()).update(contains("INSERT INTO shipment_serial_assets"),any(Object[].class));
 }

 @Test void shipmentSerialCaptureRejectsUnitsBeyondPaidOrderLineQuantity(){
  var db=mock(JdbcTemplate.class);var auth=mock(AuthorizationContext.class);
  when(auth.current()).thenReturn(new AuthorizationContext.Context("manager@vendor.test",7L,2L,"7:manager",Set.of("SHIPMENT_UPDATE"),false,false,true));
  when(db.queryForList(contains("SELECT order_id FROM shipments"),eq(7L),eq(9L))).thenReturn(List.of(Map.of("order_id","paid-order")));
  when(db.queryForList(contains("SELECT sales_channel,status FROM orders"),eq(7L),eq("paid-order"))).thenReturn(List.of(Map.of("sales_channel","ONLINE","status","PAID")));
  when(db.query(contains("SELECT quantity FROM order_items"),any(org.springframework.jdbc.core.RowMapper.class),eq(7L),eq("paid-order"),eq(55L))).thenReturn(List.of(1));
  when(db.queryForObject(contains("SELECT COUNT(*) FROM shipment_serial_assets"),eq(Integer.class),eq(7L),eq("paid-order"),eq(55L))).thenReturn(1);
  var service=new ShipmentService(db,auth,mock(OrderHistoryService.class));
  assertThatThrownBy(()->service.captureSerialAssets(9,55,List.of("SN-002"),"Packing"))
   .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(409));
  verify(db,never()).update(contains("INSERT INTO shipment_serial_assets"),any(Object[].class));
 }


 @Test void customerSerialLookupUsesOnlyTheTenantFromOwnedPaidOrder(){
  var db=mock(JdbcTemplate.class);var history=mock(OrderHistoryService.class);
  when(history.customerOrderTenant("buyer@test","owned")).thenReturn(7L);
  when(db.query(contains("FROM shipment_serial_assets a"),any(org.springframework.jdbc.core.RowMapper.class),
   eq(7L),eq("owned"),eq("owned"))).thenReturn(List.of(
    new ShipmentService.CustomerSerialAsset(55,"Solar panel","SN-OWNED",Instant.parse("2026-11-28T10:00:00Z"))));
  var result=new ShipmentService(db,mock(AuthorizationContext.class),history).customerSerialAssets("buyer@test","owned");
  assertThat(result).hasSize(1);
  assertThat(result.getFirst().serialNumber()).isEqualTo("SN-OWNED");
  verify(history).customerOrderTenant("buyer@test","owned");
 }

 @Test void foreignCustomerSerialLookupStopsBeforeDatabaseAccess(){
  var db=mock(JdbcTemplate.class);var history=mock(OrderHistoryService.class);
  when(history.customerOrderTenant("buyer@test","foreign")).thenThrow(new ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND,"Order unavailable"));
  assertThatThrownBy(()->new ShipmentService(db,mock(AuthorizationContext.class),history).customerSerialAssets("buyer@test","foreign"))
   .isInstanceOf(ResponseStatusException.class);
  verifyNoInteractions(db);
 }
 @Test void foreignCustomerOrderIsRejectedBeforeShipmentLookup(){
  var db=mock(JdbcTemplate.class);var orderHistory=mock(OrderHistoryService.class);
  when(orderHistory.customerOrderTenant("buyer@test","foreign")).thenThrow(new ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND,"Order unavailable"));
  assertThatThrownBy(()->new ShipmentService(db,mock(AuthorizationContext.class),orderHistory).customerShipments("buyer@test","foreign"))
   .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(404));
  verifyNoInteractions(db);
 }

    @Test
    void vendorSerialAssetsRejectsMissingShipmentViewBeforeTenantScopedRead() {
        var db = mock(JdbcTemplate.class);
        var auth = mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context(
            "vendor@test",7L,3L,"7:vendor@test",Set.of("POS_VIEW"),false,false,true));
        var service = new ShipmentService(db,auth,mock(OrderHistoryService.class));

        assertThatThrownBy(() -> service.vendorSerialAssets(42L))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        verifyNoInteractions(db);
    }


}
