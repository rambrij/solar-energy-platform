package com.saumya.pos;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.saumya.pos.membership.TenantEntitlementPolicy;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TenantEntitlementPolicyTest {
    private static final Clock CLOCK=Clock.fixed(Instant.parse("2026-11-16T12:00:00Z"),ZoneOffset.UTC);
    private TenantEntitlementPolicy policy(JdbcTemplate db){
        return new TenantEntitlementPolicy(db,new ObjectMapper(),CLOCK);
    }
    private Map<String,Object> subscription(String state,LocalDate end,Instant grace,Object entitlements){
        Map<String,Object> row=new HashMap<>();row.put("status",state);row.put("plan_active",true);row.put("billing_period_end",Date.valueOf(end));
        row.put("grace_until",grace==null?null:Timestamp.from(grace));row.put("entitlements",entitlements);return row;
    }
    private void rows(JdbcTemplate db,Map<String,Object> row){
        when(db.queryForList(anyString(),eq(10L))).thenReturn(List.of(row));
    }
    @Test void noSubscriptionIsDeniedInEveryRuntimeProfileIncludingLocalAndTest(){
        JdbcTemplate db=mock(JdbcTemplate.class);when(db.queryForList(anyString(),eq(10L))).thenReturn(List.of());
        assertThat(policy(db).permissions(10,List.of("POS_VIEW","POS_SALE_CREATE"))).isEmpty();
    }
    @Test void h2NativeJsonByteArrayEntitlementsAreParsedAndApplied(){
        JdbcTemplate db=mock(JdbcTemplate.class);
        byte[] entitlements="{\"features\":{\"POS\":true,\"ADMINISTRATION\":true}}"
            .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        rows(db,subscription("ACTIVE",LocalDate.parse("2026-12-01"),null,entitlements));

        assertThat(policy(db).permissions(10,List.of("ROLE_CREATE","ROLE_VIEW","POS_VIEW","POS_SALE_CREATE")))
            .containsExactly("ROLE_CREATE","ROLE_VIEW","POS_VIEW","POS_SALE_CREATE");
    }

    @Test void jsonStringWrappedByJdbcDriverIsUnwrappedBeforeEntitlementEvaluation(){
        JdbcTemplate db=mock(JdbcTemplate.class);
        String plainJson="{\"features\":{\"POS\":true,\"ADMINISTRATION\":true}}";
        String encodedJson="\"" + plainJson.replace("\"", "\\\"") + "\"";
        rows(db,subscription("ACTIVE",LocalDate.parse("2026-12-01"),null,encodedJson));

        assertThat(policy(db).permissions(10,List.of("ROLE_CREATE","ROLE_VIEW","POS_VIEW","POS_SALE_CREATE")))
            .containsExactly("ROLE_CREATE","ROLE_VIEW","POS_VIEW","POS_SALE_CREATE");
    }

    @Test void activeSubscriptionRequiresExplicitFeatureEntitlement(){
        JdbcTemplate db=mock(JdbcTemplate.class);
        rows(db,subscription("ACTIVE",LocalDate.parse("2026-12-01"),null,"{\"features\":{\"POS\":true,\"CATALOG\":false}}"));
        assertThat(policy(db).permissions(10,List.of("POS_VIEW","POS_SALE_CREATE","PRODUCT_VIEW")))
            .containsExactly("POS_VIEW","POS_SALE_CREATE");
    }
    @Test void activeWithMissingFeatureIsDeniedByDefault(){
        JdbcTemplate db=mock(JdbcTemplate.class);
        rows(db,subscription("ACTIVE",LocalDate.parse("2026-12-01"),null,"{}"));
        assertThat(policy(db).permissions(10,List.of("POS_VIEW","POS_SALE_CREATE"))).isEmpty();
    }
    @Test void livePlanCanRestrictRoleGrantsAndDisableAccess(){
        JdbcTemplate db=mock(JdbcTemplate.class);
        var current=subscription("ACTIVE",LocalDate.parse("2026-12-01"),null,
            "{\"features\":{\"POS\":true,\"ORDERS\":true},\"allowedPermissions\":[\"POS_VIEW\"]}");
        rows(db,current);
        var policy=policy(db);
        assertThat(policy.permissions(10,List.of("POS_VIEW","POS_SALE_CREATE","ORDER_VIEW"))).containsExactly("POS_VIEW");
        assertThatCode(()->policy.requireFeature(10,"ORDERS",true)).doesNotThrowAnyException();
        current.put("plan_active",false);
        assertThat(policy.permissions(10,List.of("POS_VIEW"))).isEmpty();
        assertThatThrownBy(()->policy.requireFeature(10,"ORDERS",true))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        verify(db,atLeastOnce()).queryForList(contains("v.version=p.current_version"),eq(10L));
    }
    @Test void gracePeriodAllowsWritesOnlyUntilTheConfiguredGraceInstant(){
        JdbcTemplate db=mock(JdbcTemplate.class);
        rows(db,subscription("GRACE_PERIOD",LocalDate.parse("2026-11-01"),CLOCK.instant().plusSeconds(60),"{\"features\":{\"POS\":true,\"ADMINISTRATION\":true}}"));
        assertThat(policy(db).permissions(10,List.of("POS_VIEW","POS_SALE_CREATE"))).containsExactly("POS_VIEW","POS_SALE_CREATE");
        rows(db,subscription("PAST_DUE",LocalDate.parse("2026-11-01"),CLOCK.instant().minusSeconds(1),"{\"features\":{\"POS\":true}}"));
        assertThat(policy(db).permissions(10,List.of("POS_VIEW","POS_SALE_CREATE"))).containsExactly("POS_VIEW");
    }
    @Test void suspendedSubscriptionRetainsOnlyApprovedReadPermissions(){
        JdbcTemplate db=mock(JdbcTemplate.class);
        rows(db,subscription("SUSPENDED",LocalDate.parse("2026-11-01"),null,"{\"features\":{\"POS\":true,\"ADMINISTRATION\":true}}"));
        assertThat(policy(db).permissions(10,List.of("POS_VIEW","POS_SALE_CREATE","ROLE_VIEW","ROLE_ASSIGN")))
            .containsExactly("POS_VIEW","ROLE_VIEW");
    }
    @Test void featureGateAllowsActiveEntitlementAndBlocksExpiredOrMissingOrderFeature(){
        JdbcTemplate db=mock(JdbcTemplate.class);
        rows(db,subscription("ACTIVE",LocalDate.parse("2026-12-01"),null,"{\"features\":{\"ORDERS\":true,\"CATALOG\":true}}"));
        assertThatCode(()->policy(db).requireFeature(10,"ORDERS",true)).doesNotThrowAnyException();
        assertThatCode(()->policy(db).requireFeature(10,"CATALOG",false)).doesNotThrowAnyException();
        rows(db,subscription("ACTIVE",LocalDate.parse("2026-11-15"),null,"{\"features\":{\"ORDERS\":true,\"CATALOG\":true}}"));
        assertThatThrownBy(()->policy(db).requireFeature(10,"ORDERS",true))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThatCode(()->policy(db).requireFeature(10,"ORDERS",false)).doesNotThrowAnyException();
        rows(db,subscription("ACTIVE",LocalDate.parse("2026-12-01"),null,"{\"features\":{\"CATALOG\":true}}"));
        assertThatThrownBy(()->policy(db).requireFeature(10,"ORDERS",true))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }
    @Test void procurementPermissionsShareInventoryEntitlementAndRemainReadOnlyWhenSuspended(){
        JdbcTemplate db=mock(JdbcTemplate.class);
        List<String> procurement=List.of(
            "SUPPLIER_VIEW","SUPPLIER_MANAGE",
            "PURCHASE_ORDER_VIEW","PURCHASE_ORDER_CREATE","PURCHASE_ORDER_UPDATE",
            "PURCHASE_ORDER_SUBMIT","PURCHASE_ORDER_APPROVE","PURCHASE_ORDER_ORDER",
            "PURCHASE_ORDER_RECEIVE","PURCHASE_ORDER_CANCEL",
            "INVENTORY_VIEW","INVENTORY_RECEIVE");
        rows(db,subscription("ACTIVE",LocalDate.parse("2026-12-01"),null,
            "{\"features\":{\"INVENTORY\":true}}"));
        assertThat(policy(db).permissions(10,procurement)).containsExactlyElementsOf(procurement);

        rows(db,subscription("SUSPENDED",LocalDate.parse("2026-11-01"),null,
            "{\"features\":{\"INVENTORY\":true}}"));
        assertThat(policy(db).permissions(10,procurement))
            .containsExactly("SUPPLIER_VIEW","PURCHASE_ORDER_VIEW","INVENTORY_VIEW");

        rows(db,subscription("ACTIVE",LocalDate.parse("2026-12-01"),null,
            "{\"features\":{\"INVENTORY\":false}}"));
        assertThat(policy(db).permissions(10,procurement)).isEmpty();
    }

    @Test void expiredPeriodBlocksWritesEvenWhenStatusSaysActive(){
        JdbcTemplate db=mock(JdbcTemplate.class);
        rows(db,subscription("ACTIVE",LocalDate.parse("2026-11-15"),null,"{\"features\":{\"POS\":true}}"));
        assertThat(policy(db).permissions(10,List.of("POS_VIEW","POS_SALE_CREATE"))).containsExactly("POS_VIEW");
    }
}
