package com.saumya.pos;

import java.util.List;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

final class PosHistoryIsolationScenario {
    private PosHistoryIsolationScenario() {}

    static void verify(PosTest fixture) throws Exception {
        var receipt=fixture.as("alice",()->fixture.checkout.cashSale("alice","history-scope-sale",fixture.sale(1,"120")));
        String order=(String)receipt.get("id");
        String path="/api/v1/vendor/pos/orders";
        String password="StaffPasswordForTests";
        fixture.employee("history-peer",1,1);
        fixture.setEmployeeRolePermissions("history-peer",List.of("POS_VIEW"));
        fixture.update("INSERT INTO branches(id,tenant_id,name) VALUES(3,1,'Other history outlet')");
        fixture.update("INSERT INTO registers VALUES(3,1,3),(4,1,1)");
        fixture.employee("history-other-branch",1,3);
        var cashier=fixture.bearer("alice",password);
        var peer=fixture.bearer("history-peer",password);
        var foreignBranch=fixture.bearer("history-other-branch",password);
        var foreignTenant=fixture.bearer("bob",password);
        fixture.mvc.perform(get(path+"/"+order).with(cashier))
            .andExpect(status().isOk()).andExpect(jsonPath("$.order.id").value(order));
        for(RequestPostProcessor other:List.of(peer,foreignBranch,foreignTenant)){
            fixture.mvc.perform(get(path).with(other)).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
            fixture.mvc.perform(get(path+"/"+order).with(other)).andExpect(status().isNotFound());
        }

        fixture.setEmployeeRolePermissions("history-peer",List.of("POS_VIEW","POS_TENDER_MANUAL_VERIFY"));
        fixture.assignRegister("history-peer",1,1,4);
        fixture.update("DELETE FROM employee_register_assignments WHERE tenant_id=1 AND username='history-peer' AND register_id=1");
        var supervisor=fixture.bearer("history-peer",password);
        fixture.mvc.perform(get(path+"/"+order).with(supervisor)).andExpect(status().isNotFound());
        fixture.assignRegister("history-peer",1,1,1);
        fixture.mvc.perform(get(path+"/"+order).with(supervisor).header("X-Tenant-Id","2").header("X-Branch-Id","3"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.order.id").value(order));
        fixture.mvc.perform(get(path).with(supervisor)).andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(1));
        fixture.update("UPDATE employee_register_assignments SET active=FALSE WHERE tenant_id=1 AND username='alice' AND register_id=1");
        fixture.mvc.perform(get(path+"/"+order).with(supervisor)).andExpect(status().isNotFound());
        fixture.mvc.perform(get(path).with(supervisor)).andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(0));
    }
}
