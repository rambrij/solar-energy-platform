package com.saumya.pos;

import java.util.Map;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

final class PosBranchAuthorizationScenario {
    private static final String POS="/api/v1/vendor/pos";

    private PosBranchAuthorizationScenario() {}

    static void verify(PosTest fixture) throws Exception {
        fixture.update("INSERT INTO branches(id,tenant_id,name) VALUES(3,1,'Other POS outlet')");
        fixture.update("INSERT INTO registers VALUES(3,1,3)");
        fixture.employee("branch-cashier",1,3);
        fixture.update("INSERT INTO inventory(tenant_id,branch_id,product_id,quantity) VALUES(1,3,1,2)");
        fixture.update("UPDATE products SET price=137 WHERE tenant_id=2 AND id=2");
        var alice=fixture.bearer("alice","StaffPasswordForTests");
        var branch=fixture.bearer("branch-cashier","StaffPasswordForTests");
        var foreign=fixture.bearer("bob","StaffPasswordForTests");
        String branchSession=open(fixture,branch,3);
        String foreignSession=open(fixture,foreign,2);
        String receipt=sell(fixture,alice,fixture.session,1,140,"scope-sale-alice");
        sell(fixture,branch,branchSession,1,150,"scope-sale-other-outlet");
        sell(fixture,branch,branchSession,1,150,"scope-sale-other-outlet-two");
        sell(fixture,foreign,foreignSession,2,150,"scope-sale-foreign");

        for(String route:java.util.List.of("/receipts/"+receipt,"/drafts/"+receipt,
                "/sessions/"+fixture.session,"/sessions/"+fixture.session+"/drawer-review")){
            fixture.mvc.perform(get(POS+route).with(alice)).andExpect(status().isOk());
            for(var other:java.util.List.of(branch,foreign))
                fixture.mvc.perform(get(POS+route).with(other).header("X-Branch-Id","1"))
                    .andExpect(status().isNotFound());
        }
        for(var other:java.util.List.of(branch,foreign)){
            fixture.mvc.perform(post(POS+"/receipts/"+receipt+"/reprint").with(csrf()).with(other)
                .contentType("application/json").content("{\"reason\":\"Copy request\"}"))
                .andExpect(status().isNotFound());
            fixture.mvc.perform(post(POS+"/receipts/"+receipt+"/guest-code").with(csrf()).with(other))
                .andExpect(status().isNotFound());
        }
        assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM pos_audit WHERE resource_id=? AND action IN ('RECEIPT_REPRINT','GUEST_RECEIPT_CODE_ISSUE')",Integer.class,receipt)).isZero();
        verifyReport(fixture,alice,1,1,110,"220.00","137.00");
        verifyReport(fixture,branch,1,3,220,"\",\"110.00\",\"","137.00");
        verifyReport(fixture,foreign,2,2,137,"110.00","220.00");
        fixture.removeAssignedRolePermission("alice","POS_REPORT_EXPORT");
        fixture.mvc.perform(post(POS+"/reports/sales/export").with(csrf()).with(alice)
            .contentType("application/json").content("{\"reason\":\"Branch review\"}")).andExpect(status().isForbidden());
        assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM report_export_audit",Integer.class)).isEqualTo(3);
    }

    private static String open(PosTest f,RequestPostProcessor actor,int register) throws Exception {
        var result=f.mvc.perform(post(POS+"/sessions").with(csrf()).with(actor).contentType("application/json")
            .content(f.json.writeValueAsString(Map.of("registerId",register,"openingFloat",0))))
            .andExpect(status().isOk()).andReturn();
        return f.json.readTree(result.getResponse().getContentAsString()).get("id").asText();
    }

    private static String sell(PosTest f,RequestPostProcessor actor,String session,int product,int cash,String key) throws Exception {
        var result=f.mvc.perform(post(POS+"/sales").with(csrf()).with(actor).header("Idempotency-Key",key)
            .contentType("application/json").content(f.json.writeValueAsString(Map.of("sessionId",session,
                "items",java.util.List.of(Map.of("productId",product,"quantity",1)),"cashReceived",cash))))
            .andExpect(status().isOk()).andReturn();
        return f.json.readTree(result.getResponse().getContentAsString()).get("id").asText();
    }

    private static void verifyReport(PosTest f,RequestPostProcessor actor,long tenant,long branch,int sales,String... excluded) throws Exception {
        f.mvc.perform(get(POS+"/reports/sales").with(actor).param("tenantId","999").param("branchId","999"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.branchId").value(branch))
            .andExpect(jsonPath("$.totals.sales").value(sales));
        var exported=f.mvc.perform(post(POS+"/reports/sales/export").with(csrf()).with(actor)
            .header("X-Tenant-Id","999").header("X-Branch-Id","999")
            .contentType("application/json").content("{\"reason\":\"Branch review\"}"))
            .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(exported.getContentAsString()).contains("\""+tenant+"\",\""+branch+"\"")
            .contains("\""+sales+".00\"").doesNotContain(excluded);
        var audit=f.db.queryForMap("SELECT tenant_id,branch_id FROM report_export_audit WHERE id=?",
            exported.getHeader("X-Export-Reference"));
        assertThat(((Number)audit.get("tenant_id")).longValue()).isEqualTo(tenant);
        assertThat(((Number)audit.get("branch_id")).longValue()).isEqualTo(branch);
    }
}
