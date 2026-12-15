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


    @Test
    void grantAndRevokeRemainExclusiveToPlatformSupportController() throws Exception {
        assertCallSites(Pattern.compile("\\bsupport\\s*\\.\\s*grant\\s*\\("),
            "com/saumya/pos/platform/PlatformAdminController.java");
        assertCallSites(Pattern.compile("\\bsupport\\s*\\.\\s*revoke\\s*\\("),
            "com/saumya/pos/platform/PlatformAdminController.java");
        assertConsumers(PlatformSupportService.class, PlatformAdminController.class);

        String controller = readSource("com/saumya/pos/platform/PlatformAdminController.java");
        assertThat(controller).contains(
            "@PostMapping(\"/support-access\")",
            "@PreAuthorize(\"hasAuthority('PLATFORM_SUPPORT_ACCESS')\")",
            "var actor=require(\"PLATFORM_SUPPORT_ACCESS\")",
            "support.grant(body.tenantId(),actor.username(),body.purpose(),body.ticketReference(),body.expiresAt(),correlation(correlation))",
            "@PostMapping(\"/support-access/{id}/revoke\")",
            "support.revoke(id,actor.username(),body.reason(),correlation(correlation))");
        int grantRoute = controller.indexOf("@PostMapping(\"/support-access\")");
        int grantCheck = controller.indexOf("var actor=require(\"PLATFORM_SUPPORT_ACCESS\")", grantRoute);
        int grantCall = controller.indexOf("support.grant(", grantRoute);
        assertThat(grantCheck).isGreaterThan(grantRoute);
        assertThat(grantCheck).isLessThan(grantCall);
        int revokeRoute = controller.indexOf("@PostMapping(\"/support-access/{id}/revoke\")");
        int revokeCheck = controller.indexOf("var actor=require(\"PLATFORM_SUPPORT_ACCESS\")", revokeRoute);
        int revokeCall = controller.indexOf("support.revoke(", revokeRoute);
        assertThat(revokeCheck).isGreaterThan(revokeRoute);
        assertThat(revokeCheck).isLessThan(revokeCall);

        String service = readSource("com/saumya/pos/platform/PlatformSupportServiceImpl.java");
        String guard = "requirePlatform(actor,\"PLATFORM_SUPPORT_ACCESS\")";
        int grantStart = service.indexOf("@Override public SupportAccess grant(");
        int revokeStart = service.indexOf("@Override public SupportAccess revoke(");
        int recentStart = service.indexOf("@Override @Transactional(readOnly=true) public List<SupportAccess> recent()");
        assertThat(grantStart).isGreaterThanOrEqualTo(0);
        assertThat(revokeStart).isGreaterThan(grantStart);
        assertThat(recentStart).isGreaterThan(revokeStart);
        String grantBody = service.substring(grantStart, revokeStart);
        String revokeBody = service.substring(revokeStart, recentStart);
        assertThat(grantBody).contains(guard, "tenants.get(tenantId)", "repository.saveAndFlush", "audit.record");
        assertThat(grantBody.indexOf(guard)).isLessThan(grantBody.indexOf("tenants.get(tenantId)"));
        assertThat(grantBody.indexOf(guard)).isLessThan(grantBody.indexOf("repository.saveAndFlush"));
        assertThat(revokeBody).contains(guard, "repository.findById(id)", "audit.record");
        assertThat(revokeBody.indexOf(guard)).isLessThan(revokeBody.indexOf("repository.findById(id)"));
    }
}
