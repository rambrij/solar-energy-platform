package com.saumya.pos.subscription;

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
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins subscription grace expiry to its scheduled, transactional worker
 * boundary. It must not become a directly invoked application-service port.
 */
class SubscriptionGraceExpiryTrustedCallerInventoryTest {

    @Test
    void graceExpiryRemainsOneScheduledTransactionalWorkerEntryPoint() throws Exception {
        assertThat(SubscriptionGraceExpiryJob.class.getAnnotation(Component.class)).isNotNull();

        Method expireGrace = SubscriptionGraceExpiryJob.class.getDeclaredMethod("expireGrace");
        assertThat(expireGrace.getAnnotation(Scheduled.class)).isNotNull();
        assertThat(expireGrace.getAnnotation(Transactional.class)).isNotNull();

        Set<String> publicMethods = Arrays.stream(SubscriptionGraceExpiryJob.class.getDeclaredMethods())
            .filter(method -> Modifier.isPublic(method.getModifiers()))
            .map(Method::getName)
            .collect(java.util.stream.Collectors.toCollection(TreeSet::new));
        assertThat(publicMethods).containsExactly("expireGrace");

        // Component scanning owns construction; no other production type
        // references the package-private worker or invokes its scheduled method.
        assertCallSites(Pattern.compile(
            "(?m)^class\\s+SubscriptionGraceExpiryJob\\b"),
            "com/saumya/pos/subscription/SubscriptionGraceExpiryJob.java");
        assertCallSites(Pattern.compile("\\.\\s*expireGrace\\s*\\("));
    }

    @Test
    void dueSelectionTransitionAndAuditEventRemainInsideTheScheduledTransaction() throws Exception {
        String source = readSource("com/saumya/pos/subscription/SubscriptionGraceExpiryJob.java");
        assertThat(source).contains(
            "@Scheduled(fixedDelayString = \"${subscriptions.grace-expiry-delay-ms:60000}\")",
            "@Transactional",
            "private static final String SYSTEM_ACTOR = \"system:subscription-grace-expiry\";",
            "findTop100ByStatusAndGraceUntilLessThanEqualOrderByGraceUntilAscIdAsc(",
            "\"GRACE_PERIOD\", now",
            "String beforeState=subscription.auditSnapshot();",
            "if (!subscription.expireGraceAt(now)) continue;",
            "events.save(new SubscriptionEvent(",
            "SYSTEM_ACTOR, \"Subscription grace period expired without payment\",beforeState,",
            "subscription.auditSnapshot(),\"subscription-grace-expiry:\"+subscription.id()+\":\"+subscription.graceUntil(),now));");

        int scheduled = source.indexOf("@Scheduled(");
        int transactional = source.indexOf("@Transactional", scheduled);
        int selection = source.indexOf("subscriptions.findTop100ByStatusAndGraceUntilLessThanEqualOrderByGraceUntilAscIdAsc(");
        int before = source.indexOf("String beforeState=subscription.auditSnapshot();");
        int transition = source.indexOf("subscription.expireGraceAt(now)");
        int event = source.indexOf("events.save(new SubscriptionEvent(");
        assertThat(scheduled).isGreaterThanOrEqualTo(0);
        assertThat(transactional).isGreaterThan(scheduled);
        assertThat(selection).isGreaterThan(transactional);
        assertThat(before).isGreaterThan(selection);
        assertThat(transition).isGreaterThan(before);
        assertThat(event).isGreaterThan(transition);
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
