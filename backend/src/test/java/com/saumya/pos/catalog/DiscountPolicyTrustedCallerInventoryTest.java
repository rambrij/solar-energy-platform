package com.saumya.pos.catalog;

import com.saumya.pos.checkout.SaleDiscountService;

import com.saumya.pos.marketplace.DiscountPolicyController;

import java.io.IOException;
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
import org.springframework.stereotype.Component;

import static org.assertj.core.api.Assertions.assertThat;

/** Pins tenant-wide POS discount policy methods to their permissioned controller. */
class DiscountPolicyTrustedCallerInventoryTest {

    @Test
    void discountPolicyMethodsRemainExclusiveToAuthenticatedPosController() throws Exception {
        assertCallSites(Pattern.compile("\\bpolicies\\s*\\.\\s*maximum\\s*\\("),
            "com/saumya/pos/marketplace/DiscountPolicyController.java");
        assertCallSites(Pattern.compile("\\bpolicies\\s*\\.\\s*configure\\s*\\("),
            "com/saumya/pos/marketplace/DiscountPolicyController.java");
        assertCallSites(Pattern.compile("\\bpolicy\\s*\\.\\s*maximum\\s*\\("),
            "com/saumya/pos/checkout/SaleDiscountService.java");
        assertConsumers(DiscountPolicyService.class, DiscountPolicyController.class, SaleDiscountService.class);

        String controller = readSource("com/saumya/pos/marketplace/DiscountPolicyController.java");
        assertThat(controller).contains(
            "@RequestMapping(\"/api/v1/vendor/pos/discount-policy\")",
            "@GetMapping",
            "@PreAuthorize(\"hasAuthority('POS_VIEW')\")",
            "policies.maximum(retail.scope().tenant())",
            "@PostMapping",
            "@PreAuthorize(\"hasAuthority('POS_DISCOUNT_OVERRIDE')\")",
            "policies.configure(scope.tenant(), request.maximumPercent())",
            "retail.draftAudit(scope, \"DISCOUNT_POLICY_UPDATE\", Long.toString(scope.tenant()),",
            "\"maximumPercent=\"+savedLimit");
        int configureCall = controller.indexOf("policies.configure(");
        assertThat(configureCall).isGreaterThan(0);
        assertThat(configureCall).isLessThan(controller.indexOf("retail.draftAudit(", configureCall));

        String saleDiscount = readSource("com/saumya/pos/checkout/SaleDiscountService.java");
        String calculate = saleDiscount.substring(saleDiscount.indexOf("public List<BillPricing.Line> calculate("));
        assertThat(calculate).contains(
            "actor.requireVendorMembership()",
            "actor.requirePermission(\"POS_DISCOUNT_APPLY\")",
            "actor.requireTenant(tenant)",
            "policy.maximum(tenant)");
        assertThat(calculate.indexOf("actor.requireVendorMembership()"))
            .isLessThan(calculate.indexOf("policy.maximum(tenant)"));
        assertThat(calculate.indexOf("actor.requirePermission(\"POS_DISCOUNT_APPLY\")"))
            .isLessThan(calculate.indexOf("policy.maximum(tenant)"));
        assertThat(calculate.indexOf("actor.requireTenant(tenant)"))
            .isLessThan(calculate.indexOf("policy.maximum(tenant)"));
        String saleDiscountTests = readTestSource("com/saumya/pos/SaleDiscountServiceTest.java");
        assertThat(saleDiscountTests).contains(
            "missingPermissionDeniesAppliedDiscountBeforeTenantPolicyRead",
            "customerActorWithForgedDiscountGrantIsRejectedBeforeTenantPolicyRead",
            "vendorTenantMismatchIsRejectedBeforeTenantPolicyRead");
        assertThat(saleDiscountTests).contains("assertThat(policyReads).isZero()");

        String service = readSource("com/saumya/pos/catalog/DiscountPolicyService.java");
        int maximumStart = service.indexOf("public BigDecimal maximum(");
        int configureStart = service.indexOf("public void configure(");
        assertThat(maximumStart).isGreaterThanOrEqualTo(0);
        assertThat(configureStart).isGreaterThan(maximumStart);
        String maximumBody = service.substring(maximumStart, configureStart);
        String configureBody = service.substring(configureStart);
        assertThat(maximumBody).contains(
            "c.requireVendorMembership()", "c.requirePermission(\"POS_VIEW\")",
            "if(c.tenantId()!=tenant)", "policies.findById(tenant)");
        assertThat(maximumBody.indexOf("c.requireVendorMembership()"))
            .isLessThan(maximumBody.indexOf("policies.findById(tenant)"));
        assertThat(maximumBody.indexOf("c.requirePermission(\"POS_VIEW\")"))
            .isLessThan(maximumBody.indexOf("policies.findById(tenant)"));
        assertThat(maximumBody.indexOf("if(c.tenantId()!=tenant)"))
            .isLessThan(maximumBody.indexOf("policies.findById(tenant)"));
        assertThat(configureBody).contains(
            "c.requireVendorMembership()", "c.requirePermission(\"POS_DISCOUNT_OVERRIDE\")",
            "if(c.tenantId()!=tenant)", "pricing.percent(maximum)",
            "policies.saveAndFlush(new DiscountPolicy(tenant,maximum))");
        assertThat(configureBody.indexOf("c.requirePermission(\"POS_DISCOUNT_OVERRIDE\")"))
            .isLessThan(configureBody.indexOf("pricing.percent(maximum)"));
        assertThat(configureBody.indexOf("if(c.tenantId()!=tenant)"))
            .isLessThan(configureBody.indexOf("policies.saveAndFlush"));
    }

    private static void assertConsumers(Class<?> serviceType, Class<?>... expected) throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Component.class, true));
        Set<String> consumers = new TreeSet<>();
        for (BeanDefinition candidate : scanner.findCandidateComponents("com.saumya.pos")) {
            Class<?> component = Class.forName(candidate.getBeanClassName());
            boolean fieldInjection = Arrays.stream(component.getDeclaredFields())
                .anyMatch(field -> field.getType().equals(serviceType));
            boolean constructorInjection = Arrays.stream(component.getDeclaredConstructors())
                .anyMatch(constructor -> Arrays.stream(constructor.getParameterTypes())
                    .anyMatch(type -> type.equals(serviceType)));
            if (fieldInjection || constructorInjection) consumers.add(component.getName());
        }
        assertThat(consumers).containsExactlyInAnyOrder(
            Arrays.stream(expected).map(Class::getName).toArray(String[]::new));
    }

    private static void assertCallSites(Pattern invocation, String... expected) throws IOException {
        Path sourceRoot = sourceRoot();
        Set<String> callSites = new TreeSet<>();
        try (Stream<Path> paths = Files.walk(sourceRoot)) {
            for (Path source : paths.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".java")).toList()) {
                if (invocation.matcher(Files.readString(source)).find()) {
                    callSites.add(sourceRoot.relativize(source).toString()
                        .replace(java.io.File.separatorChar, '/'));
                }
            }
        }
        assertThat(callSites).containsExactlyInAnyOrder(expected);
    }

    private static String readSource(String relativePath) throws IOException {
        return Files.readString(sourceRoot().resolve(relativePath));
    }

    private static String readTestSource(String relativePath) throws IOException {
        return Files.readString(testRoot().resolve(relativePath));
    }

    private static Path testRoot() {
        for (Path candidate : Set.of(Path.of("backend/src/test/java"), Path.of("src/test/java"))) {
            if (Files.isDirectory(candidate)) return candidate;
        }
        throw new AssertionError("Cannot locate backend test Java source root");
    }

    private static Path sourceRoot() {
        for (Path candidate : Set.of(Path.of("backend/src/main/java"), Path.of("src/main/java"))) {
            if (Files.isDirectory(candidate)) return candidate;
        }
        throw new AssertionError("Cannot locate backend production Java source root");
    }
}
