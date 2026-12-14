package com.saumya.pos.platform;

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

/** Pins support-access history reads to the platform-only, explicitly granted controller route. */
class PlatformSupportTrustedCallerInventoryTest {

    @Test
    void recentRemainsExclusiveToPlatformSupportController() throws Exception {
        assertCallSites(Pattern.compile("\\bsupport\\s*\\.\\s*recent\\s*\\("),
            "com/saumya/pos/platform/PlatformAdminController.java");
        assertConsumers(PlatformSupportService.class, PlatformAdminController.class);

        String controller = readSource("com/saumya/pos/platform/PlatformAdminController.java");
        assertThat(controller).contains(
            "@GetMapping(\"/support-access\")",
            "@PreAuthorize(\"hasAuthority('PLATFORM_SUPPORT_ACCESS')\")",
            "require(\"PLATFORM_SUPPORT_ACCESS\")",
            "support.recent()");
        assertThat(controller.indexOf("require(\"PLATFORM_SUPPORT_ACCESS\")"))
            .as("the controller-side platform actor/grant check must precede the support history call")
            .isLessThan(controller.indexOf("support.recent()"));

        String service = readSource("com/saumya/pos/platform/PlatformSupportServiceImpl.java");
        String permissionGuard = "PlatformAuthorization.require(\"PLATFORM_SUPPORT_ACCESS\",null)";
        String repositoryRead = "repository.findTop100ByOrderByGrantedAtDesc()";
        assertThat(service).contains(permissionGuard, repositoryRead);
        assertThat(service.indexOf(permissionGuard))
            .as("the implementation must re-check the platform grant before listing support history")
            .isLessThan(service.indexOf(repositoryRead));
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
