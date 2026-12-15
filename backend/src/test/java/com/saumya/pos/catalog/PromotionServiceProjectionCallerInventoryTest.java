package com.saumya.pos.catalog;

import java.io.File;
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
import com.saumya.pos.marketplace.PromotionController;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Keeps PromotionService.price behind CatalogService and PromotionService.approve
 * behind the authenticated promotion controller and the service's own authorization checks.
 */
class PromotionServiceProjectionCallerInventoryTest {

    @Test
    void promotionServiceHasOnlyTheCatalogueProjectionAndApprovalControllerConsumers() throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Component.class, true));

        Set<String> consumers = new TreeSet<>();
        for (BeanDefinition candidate : scanner.findCandidateComponents("com.saumya.pos")) {
            Class<?> component = Class.forName(candidate.getBeanClassName());
            boolean fieldInjection = Arrays.stream(component.getDeclaredFields())
                .anyMatch(field -> field.getType().equals(PromotionService.class));
            boolean constructorInjection = Arrays.stream(component.getDeclaredConstructors())
                .anyMatch(constructor -> Arrays.asList(constructor.getParameterTypes())
                    .contains(PromotionService.class));
            if (fieldInjection || constructorInjection) consumers.add(component.getName());
        }

        assertThat(consumers)
            .as("only the catalogue projection and guarded approval route may inject PromotionService")
            .containsExactly(CatalogService.class.getName(), PromotionController.class.getName());
    }

    @Test
    void promotionPriceInvocationRemainsInsideCatalogService() throws Exception {
        Path sourceRoot = sourceRoot();
        Pattern invocation = Pattern.compile("\\bpromotions\\s*\\.\\s*price\\s*\\(");
        Set<String> callSites = new TreeSet<>();

        try (Stream<Path> paths = Files.walk(sourceRoot)) {
            for (Path source : paths.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".java")).toList()) {
                if (invocation.matcher(Files.readString(source)).find()) {
                    callSites.add(sourceRoot.relativize(source).toString().replace(File.separatorChar, '/'));
                }
            }
        }

        assertThat(callSites)
            .as("only CatalogService.info may call the promotion pricing projection")
            .containsExactly("com/saumya/pos/catalog/CatalogService.java");
    }

    @Test
    void promotionApprovalInvocationRemainsInsidePromotionController() throws Exception {
        Path sourceRoot = sourceRoot();
        Pattern invocation = Pattern.compile("\\bpromotions\\s*\\.\\s*approve\\s*\\(");
        Set<String> callSites = new TreeSet<>();

        try (Stream<Path> paths = Files.walk(sourceRoot)) {
            for (Path source : paths.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".java")).toList()) {
                if (invocation.matcher(Files.readString(source)).find()) {
                    callSites.add(sourceRoot.relativize(source).toString().replace(File.separatorChar, '/'));
                }
            }
        }

        assertThat(callSites)
            .as("only PromotionController may expose the guarded approval command")
            .containsExactly("com/saumya/pos/marketplace/PromotionController.java");
    }

    private static Path sourceRoot() {
        for (Path candidate : Set.of(Path.of("backend/src/main/java"), Path.of("src/main/java"))) {
            if (Files.isDirectory(candidate)) return candidate;
        }
        throw new AssertionError("Cannot locate backend production Java source root");
    }
}
