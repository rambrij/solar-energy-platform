package com.saumya.pos;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

final class PosCustomerLookupScenario {
    private PosCustomerLookupScenario() {}

    static void verifyProof(PosTest fixture) throws Exception {
        var cashier=fixture.bearer("alice","StaffPasswordForTests");
        var foreign=fixture.bearer("bob","StaffPasswordForTests");
        String pos="/api/v1/vendor/pos";
        var sale=fixture.mvc.perform(post(pos+"/sales").with(csrf()).with(cashier)
            .header("Idempotency-Key","pos038-guest-proof").contentType("application/json").content("""
                {"sessionId":"%s","items":[{"productId":1,"quantity":1}],"cashReceived":120,
                 "invoiceRequested":true,"buyer":{"name":"Private guest","contact":"5550100"}}
                """.formatted(fixture.session)))
            .andExpect(status().isOk()).andReturn();
        String id=fixture.json.readTree(sale.getResponse().getContentAsString()).get("id").asText();
        String issue=pos+"/receipts/"+id+"/guest-code";
        String lookup="/api/v1/marketplace/guest-receipts/access";
        fixture.mvc.perform(post(issue).with(csrf()).with(foreign)).andExpect(status().isNotFound());
        fixture.mvc.perform(post(issue).with(csrf()).with(anonymous())).andExpect(status().isUnauthorized());
        String code=issue(fixture,issue,cashier);
        org.assertj.core.api.Assertions.assertThat(code).matches("[A-Za-z0-9_-]{43}");
        org.assertj.core.api.Assertions.assertThat(fixture.db.queryForObject(
            "SELECT guest_receipt_digest FROM orders WHERE id=?",String.class,id))
            .isNotEqualTo(code).matches("[0-9a-f]{64}");
        fixture.mvc.perform(post(lookup).with(csrf()).with(anonymous()).contentType("application/json")
            .content("{\"code\":\""+id+"\"}")).andExpect(status().isNotFound());
        fixture.mvc.perform(post(lookup).with(csrf()).with(anonymous()).contentType("application/json")
            .content("{\"code\":\""+"A".repeat(43)+"\"}")).andExpect(status().isNotFound());
        fixture.mvc.perform(post(lookup).with(anonymous()).contentType("application/json")
            .content("{\"code\":\""+code+"\"}")).andExpect(status().isForbidden());
        fixture.mvc.perform(post(lookup).with(csrf()).with(anonymous()).header("X-Tenant-Id","2").contentType("application/json")
            .content("{\"code\":\""+code+"\"}"))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.id").value(id)).andExpect(jsonPath("$.receipt_number").value(1))
            .andExpect(jsonPath("$.invoices[0].invoice_number").value("INV-1-1"))
            .andExpect(jsonPath("$.buyer").doesNotExist()).andExpect(jsonPath("$.tenders").doesNotExist())
            .andExpect(jsonPath("$.payment_reference").doesNotExist());

        String replacement=issue(fixture,issue,cashier);
        org.assertj.core.api.Assertions.assertThat(replacement).isNotEqualTo(code);
        fixture.mvc.perform(post(lookup).with(csrf()).with(anonymous()).contentType("application/json")
            .content("{\"code\":\""+code+"\"}")).andExpect(status().isNotFound());
        fixture.mvc.perform(post(lookup).with(csrf()).with(anonymous()).contentType("application/json")
            .content("{\"code\":\""+replacement+"\"}")).andExpect(status().isOk());
        fixture.removeAssignedRolePermission("alice","POS_RECEIPT_REPRINT");
        fixture.mvc.perform(post(issue).with(csrf()).with(cashier)).andExpect(status().isForbidden());
        org.assertj.core.api.Assertions.assertThat(fixture.db.queryForObject(
            "SELECT COUNT(*) FROM pos_audit WHERE resource_id=? AND action='GUEST_RECEIPT_CODE_ISSUE'",Integer.class,id)).isEqualTo(2);
        org.assertj.core.api.Assertions.assertThat(fixture.db.queryForList(
            "SELECT reason FROM pos_audit WHERE resource_id=?",id).toString()).doesNotContain(code,replacement);
    }

    private static String issue(PosTest fixture,String path,
            org.springframework.test.web.servlet.request.RequestPostProcessor cashier) throws Exception {
        var response=fixture.mvc.perform(post(path).with(csrf()).with(cashier))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andReturn();
        return fixture.json.readTree(response.getResponse().getContentAsString()).get("code").asText();
    }


    static void verify(PosTest fixture) throws Exception {
        fixture.customers();
        fixture.update("UPDATE customer_profiles SET display_name='Linked buyer' WHERE id=100");
        fixture.update("INSERT INTO tenant_customers(id,tenant_id,customer_id,consent_at,provenance) "
            + "VALUES('tenant-a-buyer',1,100,CURRENT_TIMESTAMP,'CUSTOMER_AUTHENTICATED_POS_CONSENT'),"
            + "('tenant-b-buyer',2,101,CURRENT_TIMESTAMP,'CUSTOMER_AUTHENTICATED_POS_CONSENT')");
        var cashier=fixture.bearer("alice","StaffPasswordForTests");
        var foreignCashier=fixture.bearer("bob","StaffPasswordForTests");
        var customer=fixture.bearer("customer","CustomerPassword");
        String lookup="/api/v1/vendor/customers";
        fixture.mvc.perform(get(lookup).with(cashier).header("X-Tenant-Id","2").param("tenantId","2"))
            .andExpect(status().isOk()).andExpect(jsonPath("$",hasSize(1)))
            .andExpect(jsonPath("$[0].relationshipId").value("tenant-a-buyer"))
            .andExpect(jsonPath("$[0].displayName").value("Linked buyer"))
            .andExpect(jsonPath("$[0].email").doesNotExist());
        fixture.mvc.perform(get(lookup).with(foreignCashier))
            .andExpect(status().isOk()).andExpect(jsonPath("$",hasSize(1)))
            .andExpect(jsonPath("$[0].relationshipId").value("tenant-b-buyer"));
        fixture.mvc.perform(get(lookup).with(customer)).andExpect(status().isForbidden());

        String pos="/api/v1/vendor/pos";
        var sale=fixture.mvc.perform(post(pos+"/sales").with(csrf()).with(cashier)
            .header("Idempotency-Key","pos038-guest-receipt").contentType("application/json").content("""
                {"sessionId":"%s","items":[{"productId":1,"quantity":1}],"cashReceived":120}
                """.formatted(fixture.session)))
            .andExpect(status().isOk()).andReturn();
        String id=fixture.json.readTree(sale.getResponse().getContentAsString()).get("id").asText();
        fixture.mvc.perform(get(pos+"/receipts/"+id).with(cashier)).andExpect(status().isOk());
        fixture.mvc.perform(get(pos+"/receipts/"+id).with(foreignCashier)).andExpect(status().isNotFound());
        fixture.mvc.perform(get("/api/v1/customer/orders/"+id+"/receipt").with(customer))
            .andExpect(status().isNotFound());

        fixture.update("UPDATE users SET enabled=FALSE WHERE id=100");
        fixture.mvc.perform(get(lookup).with(cashier))
            .andExpect(status().isOk()).andExpect(jsonPath("$",hasSize(0)));
        fixture.removeAssignedRolePermission("alice","CUSTOMER_RELATION_VIEW");
        fixture.mvc.perform(get(lookup).with(cashier)).andExpect(status().isForbidden());
    }
}
