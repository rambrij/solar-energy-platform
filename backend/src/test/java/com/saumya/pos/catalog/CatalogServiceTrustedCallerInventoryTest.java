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
 * services and controllers that establish the owning actor, order, quotation or POS scope.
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

    @Test
    void tenantBearingCataloguePortsHaveOnlyReviewedApplicationCallers() throws Exception {
        assertTypedCatalogCallSites("vendor",
            "com/saumya/pos/cart/CartService.java",
            "com/saumya/pos/catalog/SolarPackageService.java",
            "com/saumya/pos/checkout/CheckoutService.java",
            "com/saumya/pos/checkout/CustomerAssociationService.java",
            "com/saumya/pos/checkout/DraftRecoveryService.java",
            "com/saumya/pos/checkout/OrderHistoryService.java",
            "com/saumya/pos/checkout/PaymentCheckoutService.java",
            "com/saumya/pos/checkout/SaleDocumentsService.java",
            "com/saumya/pos/marketplace/MarketplaceEnquiryService.java",
            "com/saumya/pos/marketplace/QuotationService.java");
        assertTypedCatalogCallSites("onlineBranch",
            "com/saumya/pos/checkout/CheckoutService.java",
            "com/saumya/pos/checkout/PaymentCheckoutService.java");
        assertTypedCatalogCallSites("publishedCategories",
            "com/saumya/pos/catalog/PosCatalogService.java");
        assertTypedCatalogCallSites("product",
            "com/saumya/pos/cart/CartService.java",
            "com/saumya/pos/marketplace/StockReceivingController.java",
            "com/saumya/pos/procurement/ProcurementService.java");
        assertTypedCatalogCallSites("allowsOnline",
            "com/saumya/pos/cart/CartService.java");
    }

    @Test
    void stockReceivingProductLookupRemainsBehindInventoryAndRetailScopeGuards() throws Exception {
        Path controller = sourceRoot().resolve("com/saumya/pos/marketplace/StockReceivingController.java");
        String source = Files.readString(controller);
        int postMapping = source.indexOf("@PostMapping");
        int nextMapping = source.indexOf("@GetMapping", postMapping);
        assertThat(postMapping).isGreaterThanOrEqualTo(0);
        assertThat(nextMapping).isGreaterThan(postMapping);
        String receive = source.substring(postMapping, nextMapping);

        assertThat(receive).contains("@PreAuthorize(\"hasAuthority('INVENTORY_RECEIVE')\")");
        int scope = receive.indexOf("retail.scope()");
        int locationLock = receive.indexOf("retail.lockInventoryOutlet(scope)");
        int productLookup = receive.indexOf("catalog.product(scope.tenant(), input.productId())");
        int receiptMutation = receive.indexOf("receiving.receive(scope.tenant(), scope.branch(), scope.cashier(), key, input)");

        assertThat(scope).as("authenticated retail scope must be resolved").isGreaterThanOrEqualTo(0);
        assertThat(locationLock).as("stock outlet must be locked before product lookup").isGreaterThan(scope);
        assertThat(productLookup).as("tenant-scoped product lookup must follow both guards").isGreaterThan(locationLock);
        assertThat(receiptMutation).as("receipt mutation must follow scoped product validation").isGreaterThan(productLookup);
    }

    private static void assertTypedCatalogCallSites(String methodName, String... expected) throws Exception {
        Path root = sourceRoot();
        Pattern declaration = Pattern.compile(
            "\\bCatalogService\\s+([A-Za-z_$][A-Za-z0-9_$]*)");
        Set<String> callSites = new TreeSet<>();

        try (Stream<Path> paths = Files.walk(root)) {
            for (Path file : paths.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".java"))
                    .filter(path -> !path.getFileName().toString().equals("CatalogService.java"))
                    .toList()) {
                String source = Files.readString(file);
                var variables = declaration.matcher(source);
                while (variables.find()) {
                    String variable = variables.group(1);
                    Pattern invocation = Pattern.compile(
                        "\\b" + Pattern.quote(variable) + "\\s*\\.\\s*"
                            + Pattern.quote(methodName) + "\\s*\\(");
                    if (invocation.matcher(source).find()) {
                        callSites.add(root.relativize(file).toString()
                            .replace(File.separatorChar, '/'));
                    }
                }
            }
        }

        assertThat(callSites)
            .as("CatalogService.%s must retain only its reviewed production call sites", methodName)
            .containsExactlyInAnyOrder(expected);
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
