package com.saumya.pos;

import com.saumya.pos.catalog.CatalogAvailabilityService;
import com.saumya.pos.inventory.InventoryService;
import com.saumya.pos.inventory.StockAvailabilityChanged;
import com.saumya.pos.retail.CashDrawerProjection;
import com.saumya.pos.retail.DraftSessionProjection;
import com.saumya.pos.shared.CashTenderRecorded;
import com.saumya.pos.shared.PosDraftStateChanged;
import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

/** Pins event projections to their sole source-domain publishers and caller transactions. */
class DomainEventProjectionTrustedCallerInventoryTest {

    @Test
    void catalogAvailabilityProjectionPublishersRemainReviewed() throws Exception {
        assertTransactionalProjection(CatalogAvailabilityService.class, "changed",
            StockAvailabilityChanged.class);
        assertPublisher(Pattern.compile("\\bnew\\s+StockAvailabilityChanged\\s*\\("),
            "com/saumya/pos/inventory/InventoryService.java",
            "com/saumya/pos/inventory/WarehouseInventoryService.java");
    }

    @Test
    void cashDrawerProjectionPublishersRemainReviewed() throws Exception {
        assertTransactionalProjection(CashDrawerProjection.class, "record",
            CashTenderRecorded.class);
        assertPublisher(Pattern.compile("\\bnew\\s+(?:[A-Za-z_$][A-Za-z0-9_$]*\\.)*CashTenderRecorded\\s*\\("),
            "com/saumya/pos/checkout/CheckoutService.java",
            "com/saumya/pos/checkout/PaymentCheckoutService.java");
    }

    @Test
    void draftSessionProjectionPublishersRemainReviewed() throws Exception {
        assertTransactionalProjection(DraftSessionProjection.class, "changed",
            PosDraftStateChanged.class);
        assertPublisher(Pattern.compile(
            "\\bnew\\s+(?:[A-Za-z_$][A-Za-z0-9_$]*\\.)*PosDraftStateChanged\\s*\\("),
            "com/saumya/pos/checkout/CheckoutService.java",
            "com/saumya/pos/checkout/PaymentCheckoutService.java");
    }

    @Test
    void cashDrawerProjectionEvidenceLinksValidationAndPersistedTender() throws Exception {
        Path productionRoot = sourceRoot();
        Path repositoryRoot = repositoryRoot();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        if (!Files.isDirectory(testRoot)) testRoot = repositoryRoot.resolve("src/test/java");

        String checkout = Files.readString(productionRoot.resolve(
            "com/saumya/pos/checkout/CheckoutService.java"));
        String paymentCheckout = Files.readString(productionRoot.resolve(
            "com/saumya/pos/checkout/PaymentCheckoutService.java"));
        String projection = Files.readString(productionRoot.resolve(
            "com/saumya/pos/retail/CashDrawerProjection.java"));
        String projectionTest = Files.readString(testRoot.resolve(
            "com/saumya/pos/CashDrawerProjectionTest.java"));
        String posTest = Files.readString(testRoot.resolve(
            "com/saumya/pos/PosTest.java"));

        String cashSale = methodBody(checkout, "public Map<String, Object> cashSale(");
        String finalizeCash = methodBody(checkout, "private Map<String,Object> finalizeOwnedCash(");
        String tender = methodBody(paymentCheckout, "public TenderSummary tender(");
        String invalidFacts = methodBody(projectionTest, "@Test void invalidCashFactsCannotReachPersistence()");
        String persistedTender = methodBody(posTest,
            "@Test void partialCashImmediatelyAppearsInDrawerAndRetriesCannotDoubleCount()");

        assertThat(cashSale).contains(
            "retail.authorize(scope,username,\"POS_SALE_CREATE\",\"POS_TENDER_CASH_RECORD\",\"POS_RECEIPT_VIEW\")",
            "retail.lockOutlet(scope)", "reservePos(", "finalizeOwnedCash(");
        assertThat(cashSale.indexOf("retail.authorize")).isLessThan(cashSale.indexOf("reservePos("));

        assertThat(finalizeCash).contains(
            "owned(s,order)", "retail.requireOpen(s,order.session())",
            "PaymentAttempt.cash(", "events.publishEvent",
            "CashTenderRecorded(tender.id(),order.tenant(),order.branch(),order.session()");
        assertThat(finalizeCash.indexOf("retail.requireOpen"))
            .isLessThan(finalizeCash.indexOf("events.publishEvent"));

        assertThat(tender).contains(
            "retail.authorize(scope,username", "owned(username,id,false)",
            "attempts.saveAndFlush(attempt)", "if(\"CASH\".equals(attempt.method()))events.publishEvent",
            "CashTenderRecorded(attempt.id(),order.tenant(),order.branch(),order.session()");
        assertThat(tender.indexOf("retail.authorize"))
            .isLessThan(tender.indexOf("owned(username,id,false)"));
        assertThat(tender.indexOf("owned(username,id,false)"))
            .isLessThan(tender.indexOf("attempts.saveAndFlush(attempt)"));
        assertThat(tender.indexOf("attempts.saveAndFlush(attempt)"))
            .isLessThan(tender.indexOf("events.publishEvent"));

        assertThat(projection).contains(
            "@EventListener @Transactional(propagation=Propagation.MANDATORY)",
            "if(event==null", "db.update(\"INSERT INTO pos_drawer_tenders");
        assertThat(invalidFacts).contains(
            "new CashDrawerProjection(null)", "projection.record(",
            "IllegalArgumentException", "BigDecimal.TEN");
        assertThat(persistedTender).contains(
            "payments.tender(", "service.reconciliation(",
            "pos_drawer_tenders", "cash_received", "change_given",
            "assertThat(asScope(scope, () -> service.reconciliation(scope,session))).isEqualTo(first)",
            "payments.finalizeTenders(");

        String inventoryRow = Files.readAllLines(repositoryRoot.resolve(
            "docs/security/SERVICE_BOUNDARY_AUTHORIZATION_INVENTORY.md")).stream()
            .filter(line -> line.startsWith("| CashDrawerProjection |")).findFirst().orElseThrow();
        String evidenceRow = Files.readAllLines(repositoryRoot.resolve(
            "docs/security/GAP-01_AUTHORIZATION_MATRIX.md")).stream()
            .filter(line -> line.startsWith("| `EVID-003` |")).findFirst().orElseThrow();
        String methodRow = Files.readAllLines(repositoryRoot.resolve(
            "docs/security/GAP-01_AUTHORIZATION_MATRIX.md")).stream()
            .filter(line -> line.startsWith("| `CashDrawerProjection#record` |"))
            .findFirst().orElseThrow();
        for (String reference : new String[] {
                "DomainEventProjectionTrustedCallerInventoryTest#cashDrawerProjectionPublishersRemainReviewed",
                "CashDrawerProjectionTest#invalidCashFactsCannotReachPersistence",
                "PosTest#partialCashImmediatelyAppearsInDrawerAndRetriesCannotDoubleCount",
                "DomainEventProjectionTrustedCallerInventoryTest#cashDrawerProjectionEvidenceLinksValidationAndPersistedTender" }) {
            String linked = "`" + reference + "`";
            assertThat(inventoryRow).contains(linked);
            assertThat(evidenceRow).contains(linked);
            assertThat(methodRow).contains(linked);
        }
    }

    private static void assertTransactionalProjection(Class<?> component, String methodName,
            Class<?> eventType) throws Exception {
        assertThat(AnnotatedElementUtils.hasAnnotation(component, Component.class))
            .as("%s must remain a Spring-managed projection component", component.getSimpleName())
            .isTrue();
        Method listener = component.getDeclaredMethod(methodName, eventType);
        assertThat(AnnotatedElementUtils.hasAnnotation(listener, EventListener.class))
            .as("%s#%s must remain an event listener", component.getSimpleName(), methodName)
            .isTrue();
        Transactional transaction = AnnotatedElementUtils.findMergedAnnotation(
            listener, Transactional.class);
        assertThat(transaction)
            .as("%s#%s must declare its transaction boundary", component.getSimpleName(), methodName)
            .isNotNull();
        assertThat(transaction.propagation()).isEqualTo(Propagation.MANDATORY);
    }

    private static void assertPublisher(Pattern eventConstruction, String... expected)
            throws Exception {
        Path sourceRoot = sourceRoot();
        Set<String> publishers = new TreeSet<>();
        try (Stream<Path> paths = Files.walk(sourceRoot)) {
            for (Path source : paths.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".java")).toList()) {
                if (eventConstruction.matcher(Files.readString(source)).find()) {
                    publishers.add(sourceRoot.relativize(source).toString()
                        .replace(File.separatorChar, '/'));
                }
            }
        }
        assertThat(publishers).containsExactlyInAnyOrder(expected);
    }

    private static Path repositoryRoot() {
        for (Path candidate = sourceRoot().toAbsolutePath(); candidate != null;
                candidate = candidate.getParent()) {
            if (Files.isDirectory(candidate.resolve("docs/security"))) return candidate;
        }
        throw new AssertionError("Cannot locate repository root containing docs/security");
    }

    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        if (start < 0) throw new AssertionError("Cannot locate source method: " + signature);
        int opening = source.indexOf('{', start);
        if (opening < 0) throw new AssertionError("Cannot locate method body: " + signature);

        // Count Java braces only in code, not in regex/string literals, chars,
        // comments or text blocks embedded in the method body.
        int depth = 1;
        int end = opening + 1;
        boolean stringLiteral = false;
        boolean characterLiteral = false;
        boolean textBlock = false;
        boolean lineComment = false;
        boolean blockComment = false;
        boolean escaped = false;
        while (end < source.length()) {
            char current = source.charAt(end);
            char next = end + 1 < source.length() ? source.charAt(end + 1) : '\\0';

            if (textBlock) {
                if (current == '"' && end + 2 < source.length()
                        && source.charAt(end + 1) == '"' && source.charAt(end + 2) == '"') {
                    textBlock = false;
                    end += 3;
                    continue;
                }
                end++;
                continue;
            }
            if (stringLiteral || characterLiteral) {
                if (escaped) {
                    escaped = false;
                } else if (current == '\\\\') {
                    escaped = true;
                } else if (stringLiteral && current == '"') {
                    stringLiteral = false;
                } else if (characterLiteral && current == '\\'') {
                    characterLiteral = false;
                }
                end++;
                continue;
            }
            if (lineComment) {
                if (current == '\\n') lineComment = false;
                end++;
                continue;
            }
            if (blockComment) {
                if (current == '*' && next == '/') {
                    blockComment = false;
                    end += 2;
                } else {
                    end++;
                }
                continue;
            }
            if (current == '/' && next == '/') {
                lineComment = true;
                end += 2;
                continue;
            }
            if (current == '/' && next == '*') {
                blockComment = true;
                end += 2;
                continue;
            }
            if (current == '"' && end + 2 < source.length()
                    && source.charAt(end + 1) == '"' && source.charAt(end + 2) == '"') {
                textBlock = true;
                end += 3;
                continue;
            }
            if (current == '"') {
                stringLiteral = true;
                end++;
                continue;
            }
            if (current == '\\'') {
                characterLiteral = true;
                end++;
                continue;
            }
            if (current == '{') {
                depth++;
            } else if (current == '}') {
                depth--;
                if (depth == 0) return source.substring(start, end + 1);
                if (depth < 0) throw new AssertionError("Unbalanced method body: " + signature);
            }
            end++;
        }
        throw new AssertionError("Unterminated method body: " + signature);
    }

    private static Path sourceRoot() {
        for (Path candidate : Set.of(Path.of("backend/src/main/java"), Path.of("src/main/java"))) {
            if (Files.isDirectory(candidate)) return candidate;
        }
        throw new AssertionError("Cannot locate backend production Java source root");
    }
}
