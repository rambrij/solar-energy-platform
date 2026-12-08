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

    private static Path sourceRoot() {
        for (Path candidate : Set.of(Path.of("backend/src/main/java"), Path.of("src/main/java"))) {
            if (Files.isDirectory(candidate)) return candidate;
        }
        throw new AssertionError("Cannot locate backend production Java source root");
    }
}
