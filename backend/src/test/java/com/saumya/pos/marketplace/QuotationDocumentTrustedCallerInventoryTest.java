package com.saumya.pos.marketplace;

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

/** Pins quotation PDF adapters to their distinct vendor and customer controller grants. */
class QuotationDocumentTrustedCallerInventoryTest {

    @Test
    void quotationDocumentMethodsRemainExclusiveToActorScopedQuotationController() throws Exception {
        assertCallSites(Pattern.compile("\\bdocuments\\s*\\.\\s*vendor\\s*\\("),
            "com/saumya/pos/marketplace/QuotationController.java");
        assertCallSites(Pattern.compile("\\bdocuments\\s*\\.\\s*customer\\s*\\("),
            "com/saumya/pos/marketplace/QuotationController.java");
        assertConsumers(QuotationDocumentService.class, QuotationController.class);

        String controller = readSource("com/saumya/pos/marketplace/QuotationController.java");
        assertThat(controller).contains(
            "@GetMapping(\"/api/v1/vendor/quotations/{id}/revisions/{revision}/document\")",
            "@PreAuthorize(\"hasAuthority('LEAD_VIEW')\")",
            "documents.vendor(id,revision)",
            "@GetMapping(\"/api/v1/customer/quotations/{id}/revisions/{revision}/document\")",
            "@PreAuthorize(\"hasAuthority('CUSTOMER')\")",
            "documents.customer(principal.getName(),id,revision)");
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
