package com.saumya.pos.checkout;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the draft-expiry worker as the only production component allowed to
 * select due drafts and elevate into the checkout expiry system principal.
 */
class DraftExpiryTrustedCallerInventoryTest {

    @Test
    void workerRemainsTheOnlyScheduledComponentWithTwoReviewedPublicEntryPoints() throws Exception {
        assertThat(DraftExpiryJob.class.getAnnotation(Component.class)).isNotNull();

        Method scheduledCleanup = DraftExpiryJob.class.getDeclaredMethod("scheduledCleanup");
        assertThat(scheduledCleanup.getAnnotation(Scheduled.class)).isNotNull();

        Set<String> publicMethods = Arrays.stream(DraftExpiryJob.class.getDeclaredMethods())
            .filter(method -> Modifier.isPublic(method.getModifiers()))
            .map(Method::getName)
            .collect(java.util.stream.Collectors.toCollection(TreeSet::new));
        assertThat(publicMethods).containsExactly("runBatch", "scheduledCleanup");

        // The retained compatibility facade is the only additional production
        // reference, and it must delegate to the scheduled entry point only.
        assertCallSites(Pattern.compile("(?m)^(?:import\\s+com\\.saumya\\.pos\\.checkout\\.DraftExpiryJob\\s*;|public\\s+class\\s+DraftExpiryJob\\b)"),
            "com/saumya/pos/checkout/DraftExpiryJob.java",
            "com/saumya/pos/checkout/internal/ReservationCleanup.java");
        assertCallSites(Pattern.compile("\\bexpiry\\s*\\.\\s*scheduledCleanup\\s*\\("),
            "com/saumya/pos/checkout/internal/ReservationCleanup.java");
    }

    @Test
    void dueRowSelectionBatchEntryAndCheckoutElevationRemainExclusiveToWorker() throws Exception {
        String worker = "com/saumya/pos/checkout/DraftExpiryJob.java";
        assertCallSites(Pattern.compile("\\brunBatch\\s*\\("), worker);
        assertCallSites(Pattern.compile(
            "\\borders\\s*\\.\\s*findTop100ByStatusAndExpiresAtLessThanEqualOrderByExpiresAtAsc\\s*\\("),
            worker);
        assertCallSites(Pattern.compile("\\bcheckout\\s*\\.\\s*expire\\s*\\("), worker);

        String source = readSource(worker);
        assertThat(source).contains(
            "@Scheduled(fixedDelayString = \"\u0024{checkout.cleanup-delay-ms:60000}\")",
            "if (enabled) runBatch();",
            "asSystem(() -> checkout.expire(order.tenant(), order.id()));",
            "findTop100ByStatusAndExpiresAtLessThanEqualOrderByExpiresAtAsc(",
            "\"DRAFT\", clock.instant())");
    }

    @Test
    void checkoutExpiryChecksWorkerIdentityAndActiveTenantBeforeLockingTheDraft() throws Exception {
        String source = readSource("com/saumya/pos/checkout/CheckoutService.java");
        int methodStart = source.indexOf("public void expire(long tenant,String id){");
        assertThat(methodStart).isGreaterThanOrEqualTo(0);
        String method = source.substring(methodStart);

        int authenticated = method.indexOf("authentication==null||!authentication.isAuthenticated()");
        int workerName = method.indexOf("\"system:draft-expiry\"");
        int workerGrant = method.indexOf("\"SYSTEM_DRAFT_EXPIRY\"");
        int activeTenant = method.indexOf("tenantLifecycle.lockActive(tenant)");
        int draftLock = method.indexOf("orders.lock(tenant,id)");

        assertThat(authenticated).isGreaterThanOrEqualTo(0);
        assertThat(workerName).isGreaterThan(authenticated);
        assertThat(workerGrant).isGreaterThan(workerName);
        assertThat(activeTenant).isGreaterThan(workerGrant);
        assertThat(draftLock).isGreaterThan(activeTenant);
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
