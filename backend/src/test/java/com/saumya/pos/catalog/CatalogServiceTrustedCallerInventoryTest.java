package com.saumya.pos.catalog;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins CatalogService's privileged/tenant-bearing ports to the application
 * services that already establish the owning actor, order, quotation or POS scope.
 * Direct policy checks remain in CatalogServiceAuthorizationBoundaryTest.
 */
class CatalogServiceTrustedCallerInventoryTest {

    @Test
    void selectedSellerAndPublicCatalogueProjectionsRemainBehindReviewedAdapters() throws Exception {
        assertCallSites("selectedOnlineVendor",
            "com/saumya/pos/cart/CartService.java",
            "com/saumya/pos/marketplace/MarketplaceController.java");
        assertCallSites("products",
            "com/saumya/pos/marketplace/MarketplaceController.java");
        assertCallSites("categories",
            "com/saumya/pos/catalog/CatalogSearchService.java",
            "com/saumya/pos/marketplace/MarketplaceController.java");
    }

    @Test
    void saleAndQuotationLocksRemainInsideTheirOwnerServices() throws Exception {
        assertCallSites("lockForSale",
            "com/saumya/pos/checkout/CheckoutService.java",
            "com/saumya/pos/checkout/PaymentCheckoutService.java");
        assertCallSites("lockForSaleForPaymentReview",
            "com/saumya/pos/checkout/PaymentCheckoutService.java");
        assertCallSites("lockForQuotation",
            "com/saumya/pos/marketplace/QuotationService.java");
        assertCallSites("quotationCatalogue",
            "com/saumya/pos/marketplace/QuotationService.java");
    }

    @Test
    void posStockAndCataloguePortsRemainInsidePosService() throws Exception {
        assertCallSites("requirePosStockLocation",
            "com/saumya/pos/retail/PosService.java");
        assertCallSites("posProducts",
            "com/saumya/pos/retail/PosService.java");
        assertCallSites("requirePosStockScope");
    }

    private static void assertCallSites(String methodName, String... expected)
            throws Exception {
        Path sourceRoot = sourceRoot();
        Pattern invocation = Pattern.compile(
            "\\bcatalogue\\s*\\.\\s*" + Pattern.quote(methodName) + "\\s*\\(");
        Set<String> callSites = new TreeSet<>();

        try (Stream<Path> paths = Files.walk(sourceRoot)) {
            for (Path source : paths.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".java")).toList()) {
                if (invocation.matcher(Files.readString(source)).find()) {
                    callSites.add(sourceRoot.relativize(source).toString()
                        .replace(File.separatorChar, '/'));
                }
            }
        }

        assertThat(callSites)
            .as("reviewed production call sites for CatalogService.%s", methodName)
            .containsExactlyInAnyOrder(expected);
    }

    private static Path sourceRoot() {
        for (Path candidate : Set.of(Path.of("backend/src/main/java"), Path.of("src/main/java"))) {
            if (Files.isDirectory(candidate)) return candidate;
        }
        throw new AssertionError("Cannot locate backend production Java source root");
    }
}
