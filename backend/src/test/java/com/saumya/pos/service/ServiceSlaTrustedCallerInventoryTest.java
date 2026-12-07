package com.saumya.pos.service;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import com.saumya.pos.warranty.WarrantyClaimService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.stereotype.Component;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins ServiceSlaService's public internal ports to their authorized domain
 * collaborators and the scheduled tenant worker. This prevents a new
 * controller or unrelated bean from bypassing the service authorization flow.
 */
class ServiceSlaTrustedCallerInventoryTest {

    @Test
    void serviceSlaHasOnlyReviewedHttpWorkerAndDomainConsumers() throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Component.class, true));

        Set<String> consumers = new TreeSet<>();
        for (BeanDefinition candidate : scanner.findCandidateComponents("com.saumya.pos")) {
            Class<?> component = Class.forName(candidate.getBeanClassName());
            boolean fieldInjection = Arrays.stream(component.getDeclaredFields())
                .anyMatch(field -> field.getType().equals(ServiceSlaService.class));
            boolean constructorInjection = Arrays.stream(component.getDeclaredConstructors())
                .anyMatch(constructor -> Arrays.asList(constructor.getParameterTypes())
                    .contains(ServiceSlaService.class));
            if (fieldInjection || constructorInjection) consumers.add(component.getName());
        }

        assertThat(consumers).containsExactlyInAnyOrder(
            ServiceRequestService.class.getName(),
            ServiceVisitService.class.getName(),
            WarrantyClaimService.class.getName(),
            ServiceSlaController.class.getName(),
            ServiceSlaEscalationWorker.class.getName());
    }

    @Test
    void policyHttpMethodsRemainBehindTheServiceSlaController() throws Exception {
        assertCallSites(Pattern.compile("\\bsla\\s*\\.\\s*policies\\s*\\("),
            "com/saumya/pos/service/ServiceSlaController.java");
        assertCallSites(Pattern.compile("\\bsla\\s*\\.\\s*dashboard\\s*\\("),
            "com/saumya/pos/service/ServiceSlaController.java");
        assertCallSites(Pattern.compile("\\bsla\\s*\\.\\s*updatePolicy\\s*\\("),
            "com/saumya/pos/service/ServiceSlaController.java");
    }

    @Test
    void customerCaseClockCreationRemainsInsideAuthorizedCaseCreationServices() throws Exception {
        assertCallSites(Pattern.compile("\\bserviceSla\\s*\\.\\s*startForServiceRequest\\s*\\("),
            "com/saumya/pos/service/ServiceRequestService.java");
        assertCallSites(Pattern.compile("\\bserviceSla\\s*\\.\\s*startForWarrantyClaim\\s*\\("),
            "com/saumya/pos/warranty/WarrantyClaimService.java");
    }

    @Test
    void actorBoundResponseAndClosurePortsRemainInsideServiceDomainCollaborators() throws Exception {
        assertCallSites(Pattern.compile("\\bserviceSla\\s*\\.\\s*recordFirstResponse\\s*\\("),
            "com/saumya/pos/service/ServiceRequestService.java",
            "com/saumya/pos/service/ServiceVisitService.java",
            "com/saumya/pos/warranty/WarrantyClaimService.java");
        assertCallSites(Pattern.compile("\\bserviceSla\\s*\\.\\s*closeCase\\s*\\("),
            "com/saumya/pos/service/ServiceRequestService.java",
            "com/saumya/pos/warranty/WarrantyClaimService.java");
    }

    @Test
    void dueSlaProcessingRemainsExclusiveToTheScheduledActiveTenantWorker() throws Exception {
        assertCallSites(Pattern.compile("\\bsla\\s*\\.\\s*processDueForTenant\\s*\\("),
            "com/saumya/pos/service/ServiceSlaEscalationWorker.java");
    }

    @Test
    void escalationServiceHasOnlyReviewedControllerAndScheduledWorkerConsumers() throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Component.class, true));

        Set<String> consumers = new TreeSet<>();
        for (BeanDefinition candidate : scanner.findCandidateComponents("com.saumya.pos")) {
            Class<?> component = Class.forName(candidate.getBeanClassName());
            boolean fieldInjection = Arrays.stream(component.getDeclaredFields())
                .anyMatch(field -> field.getType().equals(ServiceSlaEscalationService.class));
            boolean constructorInjection = Arrays.stream(component.getDeclaredConstructors())
                .anyMatch(constructor -> Arrays.asList(constructor.getParameterTypes())
                    .contains(ServiceSlaEscalationService.class));
            if (fieldInjection || constructorInjection) consumers.add(component.getName());
        }

        assertThat(consumers).containsExactlyInAnyOrder(
            ServiceSlaEscalationController.class.getName(),
            ServiceSlaEscalationEmailHandler.class.getName(),
            ServiceSlaEscalationWorker.class.getName());
    }

    @Test
    void tenantEscalationProcessingRemainsExclusiveToScheduledActiveTenantWorker() throws Exception {
        assertCallSites(Pattern.compile(
            "\\.\\s*processDueEscalationsForTenant\\s*\\("),
            "com/saumya/pos/service/ServiceSlaEscalationWorker.java");
    }

    @Test
    void activeTenantEnumerationRemainsExclusiveToTheScheduledSlaWorker() throws Exception {
        assertCallSites(Pattern.compile("\\btenants\\s*\\.\\s*activeVendors\\s*\\("),
            "com/saumya/pos/service/ServiceSlaEscalationWorker.java");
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

    private static Path sourceRoot() {
        for (Path candidate : Set.of(Path.of("backend/src/main/java"), Path.of("src/main/java"))) {
            if (Files.isDirectory(candidate)) return candidate;
        }
        throw new AssertionError("Cannot locate backend production Java source root");
    }
}
