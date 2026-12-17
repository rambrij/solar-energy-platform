package com.saumya.pos.membership;

import com.saumya.pos.security.AuthorizationContext;
import com.saumya.pos.security.IdentityInvitationPort;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class VendorRoleServiceProvisioningTest {
    @Test void employeeBranchDirectoryReturnsOnlyBranchesForTheAuthenticatedTenant(){
        var db=mock(JdbcTemplate.class);
        var auth=mock(AuthorizationContext.class);
        var actor=new AuthorizationContext.Context("admin@vendor.test",7L,12L,"7:admin@vendor.test",
            java.util.Set.of("USER_CREATE"),false,false,true);
        when(auth.current()).thenReturn(actor);
        when(db.queryForList(startsWith("SELECT id,name FROM branches"),eq(7L)))
            .thenReturn(List.of(Map.of("id",12L,"name","Main branch"),Map.of("id",13L,"name","North branch")));
        var service=new VendorRoleService(db,auth,mock(IdentityInvitationPort.class),mock(MembershipService.class));
        assertThat(service.employeeBranches()).containsExactly(
            new VendorRoleService.EmployeeBranch(12L,"Main branch"),
            new VendorRoleService.EmployeeBranch(13L,"North branch"));
        verify(db).queryForList(startsWith("SELECT id,name FROM branches"),eq(7L));
        verifyNoMoreInteractions(db);
    }

    @Test
    void employeeBranchDirectoryAcceptsEachAlternativeEmployeeAdminGrantAndStaysTenantScoped() {
        for (String permission : List.of("USER_VIEW", "USER_CREATE", "USER_UPDATE")) {
            var db = mock(JdbcTemplate.class);
            var auth = mock(AuthorizationContext.class);
            var invitations = mock(IdentityInvitationPort.class);
            var memberships = mock(MembershipService.class);
            var actor = new AuthorizationContext.Context(
                "admin@vendor.test", 7L, 12L, "7:admin@vendor.test",
                java.util.Set.of(permission), false, false, true);
            when(auth.current()).thenReturn(actor);
            when(db.queryForList(startsWith("SELECT id,name FROM branches"), eq(7L)))
                .thenReturn(List.of(
                    Map.of("id", 12L, "name", "Main branch"),
                    Map.of("id", 13L, "name", "North branch")));
            var service = new VendorRoleService(db, auth, invitations, memberships);

            assertThat(service.employeeBranches()).containsExactly(
                new VendorRoleService.EmployeeBranch(12L, "Main branch"),
                new VendorRoleService.EmployeeBranch(13L, "North branch"));

            verify(db).queryForList(startsWith("SELECT id,name FROM branches"), eq(7L));
            verifyNoMoreInteractions(db);
            verifyNoInteractions(invitations, memberships);
        }
    }

    @Test void employeeBranchDirectoryRejectsActorsWithoutEmployeeAdministrationPermission(){
        var db=mock(JdbcTemplate.class);
        var auth=mock(AuthorizationContext.class);
        var invitations=mock(IdentityInvitationPort.class);
        var memberships=mock(MembershipService.class);
        var actor=new AuthorizationContext.Context("admin@vendor.test",7L,12L,"7:admin@vendor.test",
            java.util.Set.of("ROLE_VIEW"),false,false,true);
        when(auth.current()).thenReturn(actor);
        var service=new VendorRoleService(db,auth,invitations,memberships);
        assertThatThrownBy(service::employeeBranches)
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("status",org.springframework.http.HttpStatus.FORBIDDEN);
        verifyNoInteractions(db,invitations,memberships);
    }

    @Test void vendorCreatedEmployeeGetsExplicitRoleAssignmentBeforeInvitationCompletes(){
        var db=mock(JdbcTemplate.class);
        var auth=mock(AuthorizationContext.class);
        var invitations=mock(IdentityInvitationPort.class);
        var actor=new AuthorizationContext.Context("admin@vendor.test", 7L, 12L, String.valueOf(7L) + ":" + ("admin@vendor.test"), java.util.Set.of("USER_CREATE","ROLE_ASSIGN","POS_VIEW"), false, false, true);
        when(auth.current()).thenReturn(actor);
        when(db.queryForList(startsWith("SELECT id,role_key,display_name,active,version"),eq(7L),eq(41L)))
            .thenReturn(List.of(Map.of("id",41L,"role_key","cashier","display_name","Cashier","active",true,"version",0L)));
        when(db.queryForList(startsWith("SELECT permission FROM vendor_role_permissions"),eq(String.class),eq(7L),eq(41L)))
            .thenReturn(List.of("POS_VIEW"));
        when(db.queryForObject(startsWith("SELECT COUNT(*)>0 FROM branches"),eq(Boolean.class),eq(7L),eq(12L)))
            .thenReturn(true);
        when(db.queryForObject(startsWith("SELECT COUNT(*)>0 FROM employees"),eq(Boolean.class),eq(7L),eq("cashier@vendor.test")))
            .thenReturn(false);
        when(db.query(contains("SELECT v.max_users"),
            org.mockito.ArgumentMatchers.<org.springframework.jdbc.core.RowMapper<Long>>any(),eq(7L))).thenReturn(List.of(2L));
        when(db.queryForList(startsWith("SELECT username FROM employees"),eq(String.class),eq(7L),eq(1L)))
            .thenReturn(List.of("existing@vendor.test"),List.of());
        when(invitations.issueInvitation("cashier@vendor.test"))
            .thenReturn(new IdentityInvitationPort.Invitation("cashier@vendor.test","opaque-token",Instant.parse("2026-11-19T00:00:00Z"),false));
        var service=new VendorRoleService(db,auth,invitations,mock(MembershipService.class));

        assertThatThrownBy(()->service.createEmployee("Cashier@Vendor.Test",12L,41L,"approved by vendor admin"))
            .isInstanceOfSatisfying(com.saumya.pos.shared.DomainProblem.class,error->{
                assertThat(error.getStatusCode().value()).isEqualTo(403);
                assertThat(error.code()).isEqualTo("PLAN_LIMIT_REACHED");
            });
        verifyNoInteractions(invitations);
        var result=service.createEmployee("Cashier@Vendor.Test",12L,41L,"approved by vendor admin");

        assertThat(result.username()).isEqualTo("cashier@vendor.test");
        assertThat(result.invitationToken()).isEqualTo("opaque-token");
        verify(db).update(contains("INSERT INTO employees"),eq("cashier@vendor.test"),eq(7L),eq(12L));
        verify(db).update(contains("INSERT INTO employee_role_assignments"),eq(7L),eq(12L),eq("cashier@vendor.test"),eq(41L),eq("admin@vendor.test"));
        verify(invitations).issueInvitation("cashier@vendor.test");
    }

    @Test void employeeProvisioningRejectsRoleOutsideEffectivePermissionsBeforeCreatingIdentity(){
        var db=mock(JdbcTemplate.class);
        var auth=mock(AuthorizationContext.class);
        var invitations=mock(IdentityInvitationPort.class);
        var actor=new AuthorizationContext.Context("admin@vendor.test",7L,12L,"7:admin@vendor.test",
            java.util.Set.of("USER_CREATE","ROLE_ASSIGN"),false,false,true);
        when(auth.current()).thenReturn(actor);
        when(db.queryForList(startsWith("SELECT id,role_key,display_name,active,version"),eq(7L),eq(41L)))
            .thenReturn(List.of(Map.of("id",41L,"active",true)));
        when(db.queryForList(startsWith("SELECT permission FROM vendor_role_permissions"),eq(String.class),eq(7L),eq(41L)))
            .thenReturn(List.of("POS_VIEW"));
        var service=new VendorRoleService(db,auth,invitations,mock(MembershipService.class));

        assertThatThrownBy(()->service.createEmployee("cashier@vendor.test",12L,41L,"Approved"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.createEmployee("cashier@vendor.test",12L,99L,"Approved"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(404));
        verifyNoInteractions(invitations);
        verify(db,never()).update(anyString(),any(Object[].class));
    }

    @Test void roleAccessHistoryReadsOnlyCurrentTenantRoleAndIncludesRoleAssignments(){
        var db=mock(JdbcTemplate.class);var auth=mock(AuthorizationContext.class);
        var actor=new AuthorizationContext.Context("admin@vendor.test",7L,12L,"7:admin@vendor.test",java.util.Set.of("ROLE_VIEW"),false,false,true);
        when(auth.current()).thenReturn(actor);
        when(db.queryForList(startsWith("SELECT id,role_key,display_name,active,version"),eq(7L),eq(41L)))
            .thenReturn(List.of(Map.of("id",41L,"role_key","sales","display_name","Sales","active",true,"version",1L)));
        var occurred=java.sql.Timestamp.from(Instant.parse("2026-11-26T09:00:00Z"));
        when(db.queryForList(contains("FROM vendor_access_audit_events"),eq(7L),eq("41")))
            .thenReturn(List.of(Map.of("id",91L,"actor_username","admin@vendor.test","subject_username","staff@vendor.test",
                "resource_type","ROLE_ASSIGNMENT","resource_id","41","action","ROLE_ASSIGNED",
                "reason","Approved onboarding","occurred_at",occurred)));
        var service=new VendorRoleService(db,auth,mock(IdentityInvitationPort.class),mock(MembershipService.class));
        var result=service.roleAccessHistory(41L);
        assertThat(result).containsExactly(new VendorRoleService.RoleAccessEvent(91,"admin@vendor.test","staff@vendor.test",
            "ROLE_ASSIGNMENT","41","ROLE_ASSIGNED","Approved onboarding",occurred.toInstant()));
        org.mockito.ArgumentCaptor<String> sql=org.mockito.ArgumentCaptor.forClass(String.class);
        verify(db).queryForList(sql.capture(),eq(7L),eq(41L));
        verify(db).queryForList(sql.capture(),eq(7L),eq("41"));
        String auditQuery=sql.getAllValues().stream()
            .filter(statement->statement.contains("FROM vendor_access_audit_events"))
            .findFirst().orElseThrow();
        assertThat(auditQuery).contains("tenant_id=?","resource_id=?","resource_type IN",
            "ORDER BY occurred_at DESC,id DESC","LIMIT 50");
    }

    @Test void roleAccessHistoryDoesNotReadAuditForRoleOutsideTheVendorTenant(){
        var db=mock(JdbcTemplate.class);var auth=mock(AuthorizationContext.class);
        var actor=new AuthorizationContext.Context("admin@vendor.test",7L,12L,"7:admin@vendor.test",java.util.Set.of("ROLE_VIEW"),false,false,true);
        when(auth.current()).thenReturn(actor);
        when(db.queryForList(startsWith("SELECT id,role_key,display_name,active,version"),eq(7L),eq(99L)))
            .thenReturn(List.of());
        var service=new VendorRoleService(db,auth,mock(IdentityInvitationPort.class),mock(MembershipService.class));
        assertThatThrownBy(()->service.roleAccessHistory(99L))
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("status",org.springframework.http.HttpStatus.NOT_FOUND);
        verify(db,never()).queryForList(contains("FROM vendor_access_audit_events"),any(Object[].class));
    }

    @Test void employeeAccessHistoryReadsOnlyCurrentTenantSubjectAndReturnsNewestEvents(){
        var db=mock(JdbcTemplate.class);var auth=mock(AuthorizationContext.class);
        var actor=new AuthorizationContext.Context("admin@vendor.test",7L,12L,"7:admin@vendor.test",java.util.Set.of("USER_VIEW"),false,false,true);
        when(auth.current()).thenReturn(actor);
        when(db.queryForList(startsWith("SELECT username,branch_id,enabled"),eq(7L),eq("staff@vendor.test")))
            .thenReturn(List.of(Map.of("username","staff@vendor.test","branch_id",12L,"enabled",true)));
        var occurred=java.sql.Timestamp.from(Instant.parse("2026-11-26T09:00:00Z"));
        when(db.queryForList(contains("FROM vendor_access_audit_events"),eq(7L),eq("staff@vendor.test")))
            .thenReturn(List.of(Map.of("id",91L,"actor_username","admin@vendor.test","resource_type","ROLE_ASSIGNMENT",
                "resource_id","41","action","ROLE_ASSIGNED","reason","Approved onboarding","occurred_at",occurred)));
        var service=new VendorRoleService(db,auth,mock(IdentityInvitationPort.class),mock(MembershipService.class));
        var result=service.employeeAccessHistory("STAFF@VENDOR.TEST");
        assertThat(result).containsExactly(new VendorRoleService.EmployeeAccessEvent(91,"admin@vendor.test","ROLE_ASSIGNMENT","41",
            "ROLE_ASSIGNED","Approved onboarding",occurred.toInstant()));
        org.mockito.ArgumentCaptor<String> sql=org.mockito.ArgumentCaptor.forClass(String.class);
        verify(db,times(2)).queryForList(sql.capture(),eq(7L),eq("staff@vendor.test"));
        String auditQuery=sql.getAllValues().stream()
            .filter(statement->statement.contains("FROM vendor_access_audit_events"))
            .findFirst().orElseThrow();
        assertThat(auditQuery).contains("tenant_id=?","subject_username=?","ORDER BY occurred_at DESC,id DESC","LIMIT 50");
    }

    @Test void employeeAccessHistoryDoesNotQueryAuditForAnEmployeeOutsideTheVendorTenant(){
        var db=mock(JdbcTemplate.class);var auth=mock(AuthorizationContext.class);
        var actor=new AuthorizationContext.Context("admin@vendor.test",7L,12L,"7:admin@vendor.test",java.util.Set.of("USER_VIEW"),false,false,true);
        when(auth.current()).thenReturn(actor);
        when(db.queryForList(startsWith("SELECT username,branch_id,enabled"),eq(7L),eq("other@vendor.test")))
            .thenReturn(List.of());
        var service=new VendorRoleService(db,auth,mock(IdentityInvitationPort.class),mock(MembershipService.class));
        assertThatThrownBy(()->service.employeeAccessHistory("other@vendor.test"))
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("status",org.springframework.http.HttpStatus.NOT_FOUND);
        verify(db,never()).queryForList(contains("FROM vendor_access_audit_events"),any(Object[].class));
    }

    @Test void invitationStatusIsReadOnlyAndRequiresEmployeeInTheActiveTenant(){
        var db=mock(JdbcTemplate.class);var auth=mock(AuthorizationContext.class);var invitations=mock(IdentityInvitationPort.class);
        var actor=new AuthorizationContext.Context("admin@vendor.test",7L,12L,"7:admin@vendor.test",java.util.Set.of("USER_VIEW"),false,false,true);
        when(auth.current()).thenReturn(actor);
        when(db.queryForList(startsWith("SELECT username,branch_id,enabled"),eq(7L),eq("staff@vendor.test")))
            .thenReturn(List.of(Map.of("username","staff@vendor.test","branch_id",12L,"enabled",true)));
        when(invitations.invitationStatus("staff@vendor.test"))
            .thenReturn(new IdentityInvitationPort.InvitationStatus("PENDING",Instant.parse("2026-11-28T00:00:00Z")));
        var service=new VendorRoleService(db,auth,invitations,mock(MembershipService.class));
        assertThat(service.invitationStatus("STAFF@VENDOR.TEST").status()).isEqualTo("PENDING");
        verify(invitations).invitationStatus("staff@vendor.test");
        verify(db,never()).update(anyString(),any(Object[].class));
    }

    @Test void invitationStatusAndResendRejectEmployeeOutsideTenantBeforeInvitationAdapter(){
        var db=mock(JdbcTemplate.class);
        var auth=mock(AuthorizationContext.class);
        var invitations=mock(IdentityInvitationPort.class);
        var actor=new AuthorizationContext.Context("admin@vendor.test",7L,12L,"7:admin@vendor.test",
            java.util.Set.of("USER_VIEW","USER_CREATE","ROLE_ASSIGN"),false,false,true);
        when(auth.current()).thenReturn(actor,actor);
        when(db.queryForList(startsWith("SELECT username,branch_id,enabled"),eq(7L),eq("other@vendor.test")))
            .thenReturn(List.of());
        var service=new VendorRoleService(db,auth,invitations,mock(MembershipService.class));

        assertThatThrownBy(()->service.invitationStatus("OTHER@VENDOR.TEST"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(404));
        assertThatThrownBy(()->service.resendEmployeeInvitation("OTHER@VENDOR.TEST","cross-tenant probe"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(404));

        verify(db,times(2)).queryForList(
            startsWith("SELECT username,branch_id,enabled"),eq(7L),eq("other@vendor.test"));
        verifyNoMoreInteractions(db);
        verifyNoInteractions(invitations);
    }

    @Test void resendRotatesInvitationOnlyForTenantOwnedEmployeeAndAuditsReason(){
        var db=mock(JdbcTemplate.class);var auth=mock(AuthorizationContext.class);var invitations=mock(IdentityInvitationPort.class);
        var actor=new AuthorizationContext.Context("admin@vendor.test",7L,12L,"7:admin@vendor.test",java.util.Set.of("USER_CREATE","ROLE_ASSIGN"),false,false,true);
        when(auth.current()).thenReturn(actor);
        when(db.queryForList(startsWith("SELECT username,branch_id,enabled"),eq(7L),eq("staff@vendor.test")))
            .thenReturn(List.of(Map.of("username","staff@vendor.test","branch_id",12L,"enabled",true)));
        when(invitations.issueInvitation("staff@vendor.test")).thenReturn(
            new IdentityInvitationPort.Invitation("staff@vendor.test","rotated-token",Instant.parse("2026-11-28T00:00:00Z"),false));
        var service=new VendorRoleService(db,auth,invitations,mock(MembershipService.class));
        var result=service.resendEmployeeInvitation("STAFF@VENDOR.TEST","Follow up with employee");
        assertThat(result.invitationToken()).isEqualTo("rotated-token");
        assertThat(result.expiresAt()).isEqualTo("2026-11-28T00:00:00Z");
        verify(db).update(contains("INSERT INTO vendor_access_audit_events"),eq(7L),eq("admin@vendor.test"),eq("staff@vendor.test"),
            eq("EMPLOYEE_INVITATION"),eq("staff@vendor.test"),eq("EMPLOYEE_INVITATION_RESENT"),eq("Follow up with employee"));
    }

    @Test void vendorCreatedEmployeeCannotBeProvisionedWithoutAValidRole(){
        var db=mock(JdbcTemplate.class);
        var auth=mock(AuthorizationContext.class);
        var actor=new AuthorizationContext.Context("admin@vendor.test", 7L, 12L, String.valueOf(7L) + ":" + ("admin@vendor.test"), java.util.Set.of("USER_CREATE","ROLE_ASSIGN","POS_VIEW"), false, false, true);
        when(auth.current()).thenReturn(actor);
        when(db.queryForList(startsWith("SELECT id,role_key,display_name,active,version"),eq(7L),eq(41L)))
            .thenReturn(List.of(Map.of("id",41L,"role_key","disabled","display_name","Disabled","active",false,"version",0L)));
        var invitations=mock(IdentityInvitationPort.class);
        var service=new VendorRoleService(db,auth,invitations,mock(MembershipService.class));
        assertThatThrownBy(()->service.createEmployee("cashier@vendor.test",12L,41L,"reason"))
            .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(invitations);
        verify(db,never()).update(contains("INSERT INTO employees"),any(Object[].class));
    }

    @Test void crossTenantRoleIdCannotBeAssignedToAnEmployee(){
        var db=mock(JdbcTemplate.class);
        var auth=mock(AuthorizationContext.class);
        var actor=new AuthorizationContext.Context("admin@vendor.test", 7L, 12L, String.valueOf(7L) + ":" + ("admin@vendor.test"), java.util.Set.of("ROLE_ASSIGN"), false, false, true);
        when(auth.current()).thenReturn(actor);
        when(db.queryForList(startsWith("SELECT username,branch_id,enabled"),eq(7L),eq("employee@vendor.test")))
            .thenReturn(List.of(Map.of("username","employee@vendor.test","branch_id",12L,"enabled",true)));
        // The role exists in another tenant, but the tenant-scoped lookup must not find it.
        when(db.queryForList(startsWith("SELECT id,role_key,display_name,active,version"),eq(7L),eq(99L)))
            .thenReturn(List.of());
        var service=new VendorRoleService(db,auth,mock(IdentityInvitationPort.class),mock(MembershipService.class));

        assertThatThrownBy(()->service.assignRoles("employee@vendor.test",List.of(99L),"cross tenant probe"))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("status",org.springframework.http.HttpStatus.NOT_FOUND);
        verify(db,never()).update(contains("UPDATE employee_role_assignments"),any(Object[].class));
        verify(db,never()).update(contains("INSERT INTO employee_role_assignments"),any(Object[].class));
    }
    @Test void createEmployeeRequiresUserCreateAndRoleAssignIndependentlyBeforeLookupOrInvitation(){
        var db=mock(JdbcTemplate.class);
        var auth=mock(AuthorizationContext.class);
        var invitations=mock(IdentityInvitationPort.class);
        var memberships=mock(MembershipService.class);
        var roleAssignOnly=new AuthorizationContext.Context("admin@vendor.test",7L,12L,"7:admin@vendor.test",
            java.util.Set.of("ROLE_ASSIGN"),false,false,true);
        var userCreateOnly=new AuthorizationContext.Context("admin@vendor.test",7L,12L,"7:admin@vendor.test",
            java.util.Set.of("USER_CREATE"),false,false,true);
        when(auth.current()).thenReturn(roleAssignOnly,userCreateOnly);
        var service=new VendorRoleService(db,auth,invitations,memberships);

        assertThatThrownBy(()->service.createEmployee("staff@vendor.test",12L,41L,"missing USER_CREATE"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.createEmployee("staff@vendor.test",12L,41L,"missing ROLE_ASSIGN"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(403));

        verifyNoInteractions(db,invitations,memberships);
    }

    @Test void reactivateEmployeeRequiresUserUpdateAndRoleAssignIndependentlyBeforeTenantOrEmployeeReads(){
        var db=mock(JdbcTemplate.class);
        var auth=mock(AuthorizationContext.class);
        var invitations=mock(IdentityInvitationPort.class);
        var memberships=mock(MembershipService.class);
        var roleAssignOnly=new AuthorizationContext.Context("admin@vendor.test",7L,12L,"7:admin@vendor.test",
            java.util.Set.of("ROLE_ASSIGN"),false,false,true);
        var userUpdateOnly=new AuthorizationContext.Context("admin@vendor.test",7L,12L,"7:admin@vendor.test",
            java.util.Set.of("USER_UPDATE"),false,false,true);
        when(auth.current()).thenReturn(roleAssignOnly,userUpdateOnly);
        var service=new VendorRoleService(db,auth,invitations,memberships);

        assertThatThrownBy(()->service.reactivateEmployee("staff@vendor.test",List.of(41L),"missing USER_UPDATE"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.reactivateEmployee("staff@vendor.test",List.of(41L),"missing ROLE_ASSIGN"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(403));

        verifyNoInteractions(db,invitations,memberships);
    }


    @Test void employeeAndAssignmentMutationsRequireTheirSpecificGrantBeforeAnyTenantOrResourceRead(){
        var db=mock(JdbcTemplate.class);
        var auth=mock(AuthorizationContext.class);
        var invitations=mock(IdentityInvitationPort.class);
        var memberships=mock(MembershipService.class);
        var userUpdateOnly=new AuthorizationContext.Context("admin@vendor.test",7L,12L,"7:admin@vendor.test",
            java.util.Set.of("USER_UPDATE"),false,false,true);
        var roleAssignOnly=new AuthorizationContext.Context("admin@vendor.test",7L,12L,"7:admin@vendor.test",
            java.util.Set.of("ROLE_ASSIGN"),false,false,true);
        when(auth.current()).thenReturn(userUpdateOnly,userUpdateOnly,roleAssignOnly,userUpdateOnly);
        var service=new VendorRoleService(db,auth,invitations,memberships);

        assertThatThrownBy(()->service.assignRoles("staff@vendor.test",List.of(41L),"missing ROLE_ASSIGN"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.assignRegisters("staff@vendor.test",List.of(51L),"missing ROLE_ASSIGN"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.updateBranch("staff@vendor.test",13L,"missing USER_UPDATE"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.disableEmployee("staff@vendor.test","missing USER_DISABLE"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(403));

        verifyNoInteractions(db,invitations,memberships);
    }


    @Test void roleAdministrationMethodsRequireTheirSpecificGrantsBeforeAnyRoleOrTenantRead(){
        var db=mock(JdbcTemplate.class);
        var auth=mock(AuthorizationContext.class);
        var invitations=mock(IdentityInvitationPort.class);
        var memberships=mock(MembershipService.class);
        var roleCreateOnly=new AuthorizationContext.Context("admin@vendor.test",7L,12L,"7:admin@vendor.test",
            java.util.Set.of("ROLE_CREATE"),false,false,true);
        var roleViewOnly=new AuthorizationContext.Context("admin@vendor.test",7L,12L,"7:admin@vendor.test",
            java.util.Set.of("ROLE_VIEW"),false,false,true);
        var userViewOnly=new AuthorizationContext.Context("admin@vendor.test",7L,12L,"7:admin@vendor.test",
            java.util.Set.of("USER_VIEW"),false,false,true);
        when(auth.current()).thenReturn(roleCreateOnly,roleCreateOnly,userViewOnly,roleViewOnly,roleViewOnly,roleCreateOnly,roleCreateOnly);
        var service=new VendorRoleService(db,auth,invitations,memberships);

        assertThatThrownBy(()->service.roles())
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.role(41L))
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.delegablePermissions())
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.create("cashier","Cashier",List.of("POS_VIEW"),"missing ROLE_CREATE"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.applyTemplate("cashier",1,"cashier","Cashier",List.of("POS_VIEW"),"missing ROLE_CREATE"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.update(41L,0L,"Cashier",List.of("POS_VIEW"),"missing ROLE_UPDATE"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.deactivate(41L,"missing ROLE_UPDATE"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(403));

        verifyNoInteractions(db,invitations,memberships);
    }


    @Test void employeeReadAndInvitationMethodsRequireTheirSpecificGrantsBeforeAnyEmployeeOrAuditRead(){
        var db=mock(JdbcTemplate.class);
        var auth=mock(AuthorizationContext.class);
        var invitations=mock(IdentityInvitationPort.class);
        var memberships=mock(MembershipService.class);
        var userUpdateOnly=new AuthorizationContext.Context("admin@vendor.test",7L,12L,"7:admin@vendor.test",
            java.util.Set.of("USER_UPDATE"),false,false,true);
        var userCreateOnly=new AuthorizationContext.Context("admin@vendor.test",7L,12L,"7:admin@vendor.test",
            java.util.Set.of("USER_CREATE"),false,false,true);
        var roleAssignOnly=new AuthorizationContext.Context("admin@vendor.test",7L,12L,"7:admin@vendor.test",
            java.util.Set.of("ROLE_ASSIGN"),false,false,true);
        when(auth.current()).thenReturn(userUpdateOnly,userCreateOnly,roleAssignOnly,userCreateOnly,
            userCreateOnly,roleAssignOnly,userCreateOnly);
        var service=new VendorRoleService(db,auth,invitations,memberships);

        assertThatThrownBy(()->service.employees())
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.employeeAccessHistory("staff@vendor.test"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.invitationStatus("staff@vendor.test"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.effectivePermissions("staff@vendor.test"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.roleAccessHistory(41L))
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.resendEmployeeInvitation("staff@vendor.test","missing USER_CREATE"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.resendEmployeeInvitation("staff@vendor.test","missing ROLE_ASSIGN"))
            .isInstanceOfSatisfying(ResponseStatusException.class,error->
                assertThat(error.getStatusCode().value()).isEqualTo(403));

        verifyNoInteractions(db,invitations,memberships);
    }

}
