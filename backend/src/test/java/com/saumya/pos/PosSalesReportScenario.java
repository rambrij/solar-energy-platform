package com.saumya.pos;

import java.math.BigDecimal;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

final class PosSalesReportScenario {
    private PosSalesReportScenario() {}

    static void verify(PosTest fixture, RequestPostProcessor reporter) throws Exception {
        fixture.configureOnline();
        fixture.update("UPDATE inventory SET quantity=10 WHERE tenant_id=1");
        fixture.as("alice", () -> fixture.checkout.cashSale("alice","shared-report-cash",fixture.sale(1,"120")));
        var online=fixture.onlineDraft("shared-report-online");

        var attempt=fixture.asCustomer("customer",()->fixture.payments.start("customer",online.id(),"UPI"));
        fixture.asCustomer("customer",()->fixture.payments.confirm("customer",online.id(),attempt.attemptId()));
        try {
            // Seed the package snapshot and matching paid amounts for this report fixture.
            fixture.update("""
                INSERT INTO solar_packages(id,tenant_id,sku,name,system_capacity_kw,package_price,tax_rate)
                VALUES(876543,1,'REPORT-PACK','Reporting package',1,50,10)
                """);
            fixture.update("""
                INSERT INTO order_package_lines(tenant_id,order_id,package_id,package_version,sku,name,brand,system_type,
                  battery_included,warranty_summary,technical_specifications,system_capacity_kw,quantity,unit_price,tax_rate,tax,total)
                VALUES(1,?,876543,0,'REPORT-PACK','Reporting package','Fixture','ON_GRID',FALSE,'Fixture','Fixture',1,1,50,10,5,55)
                """,online.id());
            fixture.update("UPDATE orders SET total=165 WHERE tenant_id=1 AND id=?",online.id());
            fixture.update("UPDATE vendor_payment_attempts SET amount=165,order_total=165 WHERE id=?",attempt.attemptId());

            String report="/api/v1/vendor/pos/reports/sales";
            fixture.mvc.perform(get(report).param("channel","ONLINE").with(reporter))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totals.sales").value(165))
                .andExpect(jsonPath("$.totals.tax").value(15)).andExpect(jsonPath("$.totals.units").value(2))
                .andExpect(jsonPath("$.totals.cashApplied").value(0));
            fixture.mvc.perform(get(report).param("channel","IN_STORE").with(reporter))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totals.sales").value(110))
                .andExpect(jsonPath("$.totals.cashApplied").value(110));
            fixture.mvc.perform(get(report).with(reporter))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totals.paidOrders").value(2))
                .andExpect(jsonPath("$.totals.sales").value(275)).andExpect(jsonPath("$.totals.tax").value(25))
                .andExpect(jsonPath("$.totals.beforeTax").value(250)).andExpect(jsonPath("$.totals.units").value(3))
                .andExpect(jsonPath("$.tenderTotals[0].appliedAmount").value(110))
                .andExpect(jsonPath("$.tenderTotals[1].appliedAmount").value(165));
            fixture.mvc.perform(get("/api/v1/vendor/reports/overview").with(reporter))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totals.sales").value(275))
                .andExpect(jsonPath("$.totals.tax").value(25)).andExpect(jsonPath("$.totals.units").value(3));
            assertThat(fixture.asScope(fixture.a,()->fixture.service.reconciliation(fixture.a,fixture.session)).cashApplied())
                .isEqualByComparingTo(new BigDecimal("110"));
        } finally {
            fixture.update("DELETE FROM order_package_lines WHERE tenant_id=1 AND order_id=? AND package_id=876543",online.id());
            fixture.update("DELETE FROM solar_packages WHERE tenant_id=1 AND id=876543");
        }
    }
}
