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
    int sessionReferenceReads;
    int fullDraftReads;
    int assignmentChecks;
    int exactSessionChecks;
    int customerResolutions;
    boolean denyPos;
    boolean denyCustomer;
    boolean denyRegisterAssignment;
    boolean denyExactSessionAssignment;
    Object[] arguments;
    DraftRecoveryService service;

    @BeforeEach
    void setup() {
        var repo = (DraftRepository) Proxy.newProxyInstance(
            DraftRepository.class.getClassLoader(),
            new Class<?>[] { DraftRepository.class },
            (proxy, method, args) -> {
                reads++;
                arguments = args;
                if (method.getName().equals("recoverPosSession")) {
                    sessionReferenceReads++;
                    return Optional.of("session-1");
                }
                if (method.getName().equals("recoverPos")) {
                    fullDraftReads++;
                    assertThat(exactSessionChecks)
                        .as("retail must authorize the exact session before loading the full POS draft")
                        .isEqualTo(1);
                }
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
            public void requireAssignedSession(Scope scope, String sessionId) {
                exactSessionChecks++;
                if (denyExactSessionAssignment) {
                    throw new ResponseStatusException(
                        org.springframework.http.HttpStatus.FORBIDDEN,
                        "Exact register assignment is required");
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
    void posReferenceIsScopeCheckedThenExactSessionAuthorizedBeforeFullDraftRead() {
        assertThatThrownBy(() -> service.pos("cashier", "known-id"))
            .isInstanceOf(ResponseStatusException.class);
        assertThat(assignmentChecks).isEqualTo(1);
        assertThat(reads).isEqualTo(2);
        assertThat(sessionReferenceReads).isEqualTo(1);
        assertThat(fullDraftReads).isEqualTo(1);
        assertThat(exactSessionChecks).isEqualTo(1);
        assertThat(arguments).containsExactly(7L, 9L, "cashier", "session-1", "known-id");
    }

    @Test
    void customerReferenceUsesVerifiedPrincipalOnly() {
        assertThatThrownBy(() -> service.customer("buyer", "known-id"))
            .isInstanceOf(ResponseStatusException.class);
        assertThat(arguments).containsExactly(101L, "known-id");
        assertThat(assignmentChecks).isZero();
        assertThat(exactSessionChecks).isZero();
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
    void missingActiveRegisterAssignmentStopsBeforeSessionReferenceLookup() {
        denyRegisterAssignment = true;
        assertThatThrownBy(() -> service.pos("cashier", "known-id"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThat(assignmentChecks).isEqualTo(1);
        assertThat(reads).isZero();
    }

    @Test
    void missingExactSessionAssignmentStopsBeforeFullDraftRead() {
        denyExactSessionAssignment = true;
        assertThatThrownBy(() -> service.pos("cashier", "known-id"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThat(assignmentChecks).isEqualTo(1);
        assertThat(sessionReferenceReads).isEqualTo(1);
        assertThat(exactSessionChecks).isEqualTo(1);
        assertThat(fullDraftReads).isZero();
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
        assertThat(exactSessionChecks).isZero();
    }

    @Test
    void posRecoveryQueriesStayInsideCheckoutAndLoadOnlyAfterRetailSessionAuthorization() throws Exception {
        var sessionMethod = DraftRepository.class.getMethod(
            "recoverPosSession", long.class, long.class, String.class, String.class);
        Query sessionQuery = sessionMethod.getAnnotation(Query.class);
        assertThat(sessionQuery).isNotNull();
        assertThat(sessionQuery.nativeQuery()).isFalse();
        String sessionJpql = sessionQuery.value().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        assertThat(sessionJpql).contains(
            "select d.sessionid",
            "d.tenantid=:tenant",
            "d.branchid=:branch",
            "d.cashier=:cashier",
            "d.channel='in_store'",
            "d.expiresat is not null",
            "d.id=:id");

        var draftMethod = DraftRepository.class.getMethod(
            "recoverPos", long.class, long.class, String.class, String.class, String.class);
        Query draftQuery = draftMethod.getAnnotation(Query.class);
        assertThat(draftQuery).isNotNull();
        assertThat(draftQuery.nativeQuery()).isFalse();
        String draftJpql = draftQuery.value().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        assertThat(draftJpql).contains(
            "select d from draftorder d",
            "d.tenantid=:tenant",
            "d.branchid=:branch",
            "d.cashier=:cashier",
            "d.sessionid=:session",
            "d.channel='in_store'",
            "d.expiresat is not null",
            "d.id=:id");

        Lock lock = draftMethod.getAnnotation(Lock.class);
        assertThat(lock).isNotNull();
        assertThat(lock.value()).isEqualTo(LockModeType.PESSIMISTIC_READ);
    }
}
