package com.saumya.pos.integration;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the integration outbox dispatcher and its persistence transitions to
 * the reviewed scheduler-only production call graph.
 */
class IntegrationOutboxTrustedCallerInventoryTest {
    private static final String WORKER_SOURCE =
        "com/saumya/pos/integration/IntegrationOutboxWorker.java";

    private static final String[] EVENT_OUTBOX_CALLERS = {
        "com/saumya/pos/installation/InstallationService.java",
        "com/saumya/pos/returns/OnlineOrderService.java",
        "com/saumya/pos/service/ServiceRequestService.java",
        "com/saumya/pos/service/ServiceSlaEscalationService.java",
        "com/saumya/pos/service/ServiceSlaService.java",
        "com/saumya/pos/service/ServiceVisitService.java",
        "com/saumya/pos/warranty/WarrantyClaimService.java",
        "com/saumya/pos/warranty/WarrantyService.java"
    };

    @Test
    void dispatchEntryPointsRemainOwnedByTheScheduledWorker() throws Exception {
        assertThat(IntegrationOutboxWorker.class.getAnnotation(Component.class)).isNotNull();

        Method scheduled = IntegrationOutboxWorker.class.getDeclaredMethod("scheduledDispatch");
        Method dispatch = IntegrationOutboxWorker.class.getDeclaredMethod("dispatchOnce");
        assertThat(scheduled.getAnnotation(Scheduled.class)).isNotNull();
        assertThat(dispatch.getAnnotation(Scheduled.class)).isNull();

        Set<String> publicMethods = Arrays.stream(IntegrationOutboxWorker.class.getDeclaredMethods())
            .filter(method -> Modifier.isPublic(method.getModifiers()))
            .map(Method::getName)
            .collect(java.util.stream.Collectors.toCollection(TreeSet::new));
        assertThat(publicMethods).containsExactlyInAnyOrder("dispatchOnce", "scheduledDispatch");

        // dispatchOnce is deliberately public for deterministic tests and
        // controlled operations, but production code invokes it only from
        // the scheduled worker entry point.
        assertCallSites(Pattern.compile("(?m)^public class IntegrationOutboxWorker\\b"), WORKER_SOURCE);
        assertCallSites(Pattern.compile("\\bdispatchOnce\\s*\\("), WORKER_SOURCE);
        assertCallSites(Pattern.compile("\\bscheduledDispatch\\s*\\("), WORKER_SOURCE);

        String source = readSource(WORKER_SOURCE);
        assertThat(Pattern.compile(
            "void\\s+scheduledDispatch\\s*\\(\\s*\\)\\s*\\{\\s*dispatchOnce\\s*\\(\\s*\\);\\s*\\}")
            .matcher(source).find()).isTrue();
    }

    @Test
    void outboxClaimAndStateTransitionsAreTransactionalAndDispatcherOnly() throws Exception {
        assertPackagePrivateTransactional("claim", String.class, int.class, Duration.class);
        assertPackagePrivateTransactional("claimForTypes",
            String.class, int.class, Duration.class, Set.class);
        assertPackagePrivateTransactional("published", String.class, String.class);
        assertPackagePrivateTransactional("failed", String.class, String.class, Throwable.class);

        // The repository-backed claim/acknowledge/retry methods are not public
        // service APIs and their only production caller is this dispatcher.
        assertIntegrationPackageCallSites(
            Pattern.compile("\\b(?:outbox|events)\\s*\\.\\s*claim\\s*\\("));
        assertCallSites(Pattern.compile("\\boutbox\\s*\\.\\s*claimForTypes\\s*\\("), WORKER_SOURCE);
        assertCallSites(Pattern.compile("\\boutbox\\s*\\.\\s*published\\s*\\("), WORKER_SOURCE);
        assertCallSites(Pattern.compile("\\boutbox\\s*\\.\\s*failed\\s*\\("), WORKER_SOURCE);
    }

    @Test
    void appendPortRemainsAtTheReviewedSourceDomainCallSites() throws Exception {
        Method append = IntegrationOutboxService.class.getDeclaredMethod(
            "append", Long.class, String.class, String.class, String.class,
            String.class, String.class, Map.class);
        assertThat(Modifier.isPublic(append.getModifiers())).isTrue();
        assertThat(append.getAnnotation(Transactional.class)).isNotNull();

        // Catch new EventOutbox consumers as well as new append() production
        // call sites; every domain caller must carry its own actor/tenant guard.
        assertCallSites(Pattern.compile(
            "(?m)^import\\s+com\\.saumya\\.pos\\.shared\\.EventOutbox\\s*;"),
            "com/saumya/pos/installation/InstallationService.java",
            "com/saumya/pos/returns/OnlineOrderService.java",
            "com/saumya/pos/integration/IntegrationOutboxService.java",
            "com/saumya/pos/service/ServiceRequestService.java",
            "com/saumya/pos/service/ServiceSlaEscalationService.java",
            "com/saumya/pos/service/ServiceSlaService.java",
            "com/saumya/pos/service/ServiceVisitService.java",
            "com/saumya/pos/warranty/WarrantyClaimService.java",
            "com/saumya/pos/warranty/WarrantyService.java");
        assertCallSites(Pattern.compile("\\bEventOutbox\\b"),
            "com/saumya/pos/installation/InstallationService.java",
            "com/saumya/pos/returns/OnlineOrderService.java",
            "com/saumya/pos/integration/IntegrationOutboxService.java",
            "com/saumya/pos/service/ServiceRequestService.java",
            "com/saumya/pos/service/ServiceSlaEscalationService.java",
            "com/saumya/pos/service/ServiceSlaService.java",
            "com/saumya/pos/service/ServiceVisitService.java",
            "com/saumya/pos/shared/EventOutbox.java",
            "com/saumya/pos/warranty/WarrantyClaimService.java",
            "com/saumya/pos/warranty/WarrantyService.java");
        assertCallSites(Pattern.compile(
            "\\b(?:outbox|events)\\s*\\.\\s*append\\s*\\("), EVENT_OUTBOX_CALLERS);
    }

    private static void assertPackagePrivateTransactional(
            String methodName, Class<?>... parameterTypes) throws Exception {
        Method method = IntegrationOutboxService.class.getDeclaredMethod(methodName, parameterTypes);
        assertThat(Modifier.isPublic(method.getModifiers())).isFalse();
        assertThat(Modifier.isProtected(method.getModifiers())).isFalse();
        assertThat(Modifier.isPrivate(method.getModifiers())).isFalse();
        assertThat(method.getAnnotation(Transactional.class)).isNotNull();
    }

    private static void assertCallSites(Pattern invocation, String... expected) throws IOException {
        Path sourceRoot = sourceRoot();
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
        assertThat(callSites).containsExactlyInAnyOrder(expected);
    }

    private static void assertIntegrationPackageCallSites(Pattern invocation, String... expected)
            throws IOException {
        Path sourceRoot = sourceRoot();
        Path integrationRoot = sourceRoot.resolve("com/saumya/pos/integration");
        Set<String> callSites = new TreeSet<>();
        try (Stream<Path> paths = Files.walk(integrationRoot)) {
            for (Path source : paths.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".java")).toList()) {
                if (invocation.matcher(Files.readString(source)).find()) {
                    callSites.add(sourceRoot.relativize(source).toString()
                        .replace(File.separatorChar, '/'));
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
