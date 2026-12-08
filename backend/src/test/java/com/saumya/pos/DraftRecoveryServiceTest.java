package com.saumya.pos;

import com.saumya.pos.checkout.DraftRecoveryPolicy;
import com.saumya.pos.checkout.DraftRecoveryService;
import com.saumya.pos.checkout.internal.DraftRepository;
import com.saumya.pos.identity.CustomerAccess;
import com.saumya.pos.retail.PosService;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.web.server.ResponseStatusException;
import jakarta.persistence.LockModeType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DraftRecoveryServiceTest {
    int reads;
    int assignmentChecks;
    int customerResolutions;
    boolean denyPos;
    boolean denyCustomer;
    boolean denyRegisterAssignment;
    Object[] arguments;
    DraftRecoveryService service;

    @BeforeEach
    void setup() {
        var repo = (DraftRepository) Proxy.newProxyInstance(
            DraftRepository.class.getClassLoader(),
            new Class<?>[] { DraftRepository.class },
            (proxy, method, args) -> {
                if (method.getName().equals("recoverPos")) {
                    assertThat(assignmentChecks)
                        .as("active register assignment must be verified before loading a POS draft")
                        .isEqualTo(1);
                }
                reads++;
                arguments = args;
                return Optional.empty();
            }
        );

        var retail = new PosService(null, null, null) {
            @Override
            public Scope scope() {
                return new Scope(7, 9, "cashier");
            }

            @Override
            public void authorize(Scope scope, String actor, String... permissions) {
                if (denyPos) {
                    throw new ResponseStatusException(
                        org.springframework.http.HttpStatus.FORBIDDEN,
                        "POS recovery permission required");
                }
            }

            @Override
            public void requireAssignedRegisterScope(Scope scope, String permission) {
                assignmentChecks++;
                authorize(scope, scope.cashier(), permission);
                if (denyRegisterAssignment) {
                    throw new ResponseStatusException(
                        org.springframework.http.HttpStatus.FORBIDDEN,
                        "An active register assignment is required");
                }
            }

            @Override
            public void authorizeCustomer(String actor) {
                if (denyCustomer) {
                    throw new ResponseStatusException(
                        org.springframework.http.HttpStatus.FORBIDDEN,
                        "Customer actor required");
                }
            }
        };

        var customers = new CustomerAccess(null, null) {
            @Override
            public long resolve(String username) {
                customerResolutions++;
                assertThat(username).isEqualTo("buyer");
                return 101;
            }
        };
        service = new DraftRecoveryService(
            repo, null, customers, retail, null, new DraftRecoveryPolicy(), Clock.systemUTC());
    }

    @Test
    void posReferenceUsesCanonicalTenantBranchCashierAfterAssignmentCheck() {
        assertThatThrownBy(() -> service.pos("cashier", "known-id"))
            .isInstanceOf(ResponseStatusException.class);
        assertThat(assignmentChecks).isEqualTo(1);
        assertThat(reads).isEqualTo(1);
        assertThat(arguments).containsExactly(7L, 9L, "cashier", "known-id");
    }

    @Test
    void customerReferenceUsesVerifiedPrincipalOnly() {
        assertThatThrownBy(() -> service.customer("buyer", "known-id"))
            .isInstanceOf(ResponseStatusException.class);
        assertThat(arguments).containsExactly(101L, "known-id");
        assertThat(assignmentChecks).isZero();
    }

    @Test
    void malformedReferencesStopBeforePersistence() {
        for (String id : new String[] { null, " ", "x".repeat(37) }) {
            assertThatThrownBy(() -> service.pos("cashier", id))
                .isInstanceOf(ResponseStatusException.class);
        }
        assertThat(reads).isZero();
        assertThat(assignmentChecks).isZero();
    }

    @Test
    void posAuthorizationDenialStopsBeforeRegisterOrDraftRepositoryRead() {
        denyPos = true;
        assertThatThrownBy(() -> service.pos("cashier", "known-id"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThat(assignmentChecks).isZero();
        assertThat(reads).isZero();
    }

    @Test
    void missingActiveRegisterAssignmentStopsBeforeDraftRepositoryRead() {
        denyRegisterAssignment = true;
        assertThatThrownBy(() -> service.pos("cashier", "known-id"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThat(assignmentChecks).isEqualTo(1);
        assertThat(reads).isZero();
    }

    @Test
    void customerAuthorizationDenialStopsBeforeIdentityResolutionOrDraftRead() {
        denyCustomer = true;
        assertThatThrownBy(() -> service.customer("buyer", "known-id"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThat(customerResolutions).isZero();
        assertThat(reads).isZero();
        assertThat(assignmentChecks).isZero();
    }

    @Test
    void posRecoveryRepositoryQueryRequiresTheExactActiveRegisterAssignment() throws Exception {
        var method = DraftRepository.class.getMethod(
            "recoverPos", long.class, long.class, String.class, String.class);
        Query query = method.getAnnotation(Query.class);
        assertThat(query).isNotNull();
        assertThat(query.nativeQuery()).isTrue();

        String sql = query.value().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        assertThat(sql).contains(
            "from orders d",
            "join pos_sessions s",
            "s.id=d.session_id",
            "join employee_register_assignments a",
            "a.username=s.cashier",
            "a.register_id=s.register_id",
            "a.active=true",
            "d.tenant_id=:tenant",
            "d.branch_id=:branch",
            "d.cashier=:cashier",
            "d.sales_channel='in_store'",
            "d.id=:id");

        Lock lock = method.getAnnotation(Lock.class);
        assertThat(lock).isNotNull();
        assertThat(lock.value()).isEqualTo(LockModeType.PESSIMISTIC_READ);
    }
}
