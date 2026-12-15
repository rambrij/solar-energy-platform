package com.saumya.pos;

import com.saumya.pos.catalog.CatalogSearchService;
import com.saumya.pos.catalog.ProductDetailService;
import com.saumya.pos.marketplace.CatalogSearchController;
import com.saumya.pos.marketplace.ProductDetailController;
import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the public catalogue projection services to their selected-seller,
 * published-only HTTP adapters. Prevents an internal controller or unrelated
 * component from becoming an unreviewed caller of these public projections.
 */
class PublicCatalogProjectionCallerInventoryTest {

    @Test
    void catalogueSearchRemainsExclusiveToItsSelectedSellerPublicController() throws Exception {
        assertConsumers(CatalogSearchService.class, CatalogSearchController.class);
        assertCallSites(Pattern.compile("\\bservice\\s*\\.\\s*search\\s*\\("),
            "com/saumya/pos/marketplace/CatalogSearchController.java");
        assertPublicReadEndpoint(CatalogSearchController.class, "search",
            String.class, String.class, String.class, String.class, String.class,
            boolean.class, int.class, int.class);
    }

    @Test
    void productDetailRemainsExclusiveToItsSelectedSellerPublicController() throws Exception {
        assertConsumers(ProductDetailService.class, ProductDetailController.class);
        assertCallSites(Pattern.compile("\\bdetails\\s*\\.\\s*detail\\s*\\("),
            "com/saumya/pos/marketplace/ProductDetailController.java");
        assertPublicReadEndpoint(ProductDetailController.class, "detail", String.class, long.class);
    }

    @Test
    void inventoryAvailabilityProjectionsRemainBehindSelectedSellerCatalogFacade() throws Exception {
        assertCallSites(Pattern.compile("\\bstock\\s*\\.\\s*publicInStock\\s*\\("),
            "com/saumya/pos/catalog/CatalogService.java");
        assertCallSites(Pattern.compile("\\bstock\\s*\\.\\s*publicAvailableAtLeast\\s*\\("),
            "com/saumya/pos/catalog/CatalogService.java");
        assertCallSites(Pattern.compile("\\bcatalogue\\s*\\.\\s*onlineAvailableAtLeast\\s*\\("),
            "com/saumya/pos/cart/CartService.java");

        Path root = sourceRoot();
        String catalogue = Files.readString(root.resolve("com/saumya/pos/catalog/CatalogService.java"));
        String availability = between(catalogue,
            "public boolean onlineAvailableAtLeast(", "public boolean onlineInStock(");
        assertInOrder(availability, "selected active seller and branch must be validated before stock lookup",
            "tenants.get(tenant)",
            "\"ACTIVE\".equals(vendor.lifecycleStatus())",
            "allowsOnline(vendor.slug())",
            "vendor.onlineBranchId()==null",
            "stock.publicAvailableAtLeast(");

        String cart = Files.readString(root.resolve("com/saumya/pos/cart/CartService.java"));
        String cartView = between(cart, "private Cart view(ShoppingCart cart){", "public Cart put(");
        assertInOrder(cartView, "cart ownership must be revalidated before online stock projection",
            "requireCustomer(cart.customerId())",
            "catalogue.onlineAvailableAtLeast(");
    }

    private static void assertConsumers(Class<?> serviceType, Class<?>... expectedConsumers)
            throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Component.class, true));

        Set<String> consumers = new TreeSet<>();
        for (BeanDefinition candidate : scanner.findCandidateComponents("com.saumya.pos")) {
            Class<?> component = Class.forName(candidate.getBeanClassName());
            boolean fieldInjection = Arrays.stream(component.getDeclaredFields())
                .anyMatch(field -> field.getType().equals(serviceType));
            boolean constructorInjection = Arrays.stream(component.getDeclaredConstructors())
                .anyMatch(constructor -> Arrays.asList(constructor.getParameterTypes())
                    .contains(serviceType));
            if (fieldInjection || constructorInjection) consumers.add(component.getName());
        }

        assertThat(consumers).containsExactlyInAnyOrder(
            Arrays.stream(expectedConsumers).map(Class::getName).toArray(String[]::new));
    }

    private static void assertPublicReadEndpoint(Class<?> controller, String methodName,
            Class<?>... parameterTypes) throws Exception {
        Method method = controller.getDeclaredMethod(methodName, parameterTypes);
        assertThat(method.getAnnotation(GetMapping.class))
            .as("%s#%s must remain an explicit GET projection", controller.getSimpleName(), methodName)
            .isNotNull();
        PreAuthorize policy = method.getAnnotation(PreAuthorize.class);
        assertThat(policy)
            .as("%s#%s must retain its public-route declaration", controller.getSimpleName(), methodName)
            .isNotNull();
        assertThat(policy.value()).isEqualTo("permitAll()");
    }

    private static void assertCallSites(Pattern invocation, String... expected) throws Exception {
        Path sourceRoot = sourceRoot();
        Set<String> callSites = new TreeSet<>();
        try (Stream<Path> paths = Files.walk(sourceRoot)) {
            for (Path source : paths.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".java")).toList()) {
                if (invocation.matcher(Files.readString(source)).find()) {
                    callSites.add(sourceRoot.relativize(source).toString().replace(File.separatorChar, '/'));
                }
            }
        }
        assertThat(callSites).containsExactlyInAnyOrder(expected);
    }

    private static String between(String source, String start, String end) {
        int from = source.indexOf(start);
        assertThat(from).as("source method start: %s", start).isGreaterThanOrEqualTo(0);
        int to = source.indexOf(end, from + start.length());
        assertThat(to).as("source method end: %s", end).isGreaterThan(from);
        return source.substring(from, to);
    }

    private static void assertInOrder(String source, String description, String... markers) {
        int previous = -1;
        for (String marker : markers) {
            int next = source.indexOf(marker, previous + 1);
            assertThat(next).as("%s; expected '%s' after offset %s", description, marker, previous)
                .isGreaterThan(previous);
            previous = next;
        }
    }

    private static Path sourceRoot() {
        for (Path candidate : Set.of(Path.of("backend/src/main/java"), Path.of("src/main/java"))) {
            if (Files.isDirectory(candidate)) return candidate;
        }
        throw new AssertionError("Cannot locate backend production Java source root");
    }
}
