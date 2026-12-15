package com.saumya.pos.checkout;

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

/**
 * POS customer-association commands must enter through the authenticated
 * vendor cashier or global-customer controller boundary only.
 */
class CustomerAssociationServiceTrustedCallerInventoryTest {

    @Test
    void customerAssociationCommandsRemainExclusiveToTheirAuthenticatedController() throws Exception {
        assertCallSites(Pattern.compile("\\bassociations\\s*\\.\\s*create\\s*\\("),
            "com/saumya/pos/checkout/CustomerAssociationController.java");
        assertCallSites(Pattern.compile("\\bassociations\\s*\\.\\s*preview\\s*\\("),
            "com/saumya/pos/checkout/CustomerAssociationController.java");
        assertCallSites(Pattern.compile("\\bassociations\\s*\\.\\s*approve\\s*\\("),
            "com/saumya/pos/checkout/CustomerAssociationController.java");
        assertConsumers(CustomerAssociationService.class, CustomerAssociationController.class);

        String controller = readSource("com/saumya/pos/checkout/CustomerAssociationController.java");
        assertThat(controller).contains(
            "@PostMapping(\"/api/v1/vendor/pos/sales/{id}/customer-association\") @PreAuthorize(\"hasAuthority('POS_SALE_CREATE')\")",
            "associations.create(actor.getName(),id,request.customerRequested())",
            "@PostMapping(\"/api/v1/customer/pos-association/preview\") @PreAuthorize(\"hasAuthority('CUSTOMER')\")",
            "associations.preview(actor.getName(),request.token())",
            "@PostMapping(\"/api/v1/customer/pos-association/approve\") @PreAuthorize(\"hasAuthority('CUSTOMER')\")",
            "associations.approve(actor.getName(),request.token(),request.consent())");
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

    private static Path sourceRoot() {
        for (Path candidate : Set.of(Path.of("backend/src/main/java"), Path.of("src/main/java"))) {
            if (Files.isDirectory(candidate)) return candidate;
        }
        throw new AssertionError("Cannot locate backend production Java source root");
    }
}
