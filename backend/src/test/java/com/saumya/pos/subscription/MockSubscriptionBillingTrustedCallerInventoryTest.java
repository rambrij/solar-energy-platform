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
 * Pins the opt-in mock subscription billing path to its scheduled,
 * transactional, active-tenant worker boundary.
 */
class MockSubscriptionBillingTrustedCallerInventoryTest {

    @Test
    void mockBillingRemainsOneScheduledTransactionalWorkerEntryPoint() throws Exception {
        assertThat(MockSubscriptionBillingJob.class.getAnnotation(Component.class)).isNotNull();

        Method runDueBilling = MockSubscriptionBillingJob.class.getDeclaredMethod("runDueBilling");
        assertThat(runDueBilling.getAnnotation(Scheduled.class)).isNotNull();
        assertThat(runDueBilling.getAnnotation(Transactional.class)).isNotNull();

        Set<String> publicMethods = Arrays.stream(MockSubscriptionBillingJob.class.getDeclaredMethods())
            .filter(method -> Modifier.isPublic(method.getModifiers()))
            .map(Method::getName)
            .collect(java.util.stream.Collectors.toCollection(TreeSet::new));
        assertThat(publicMethods).containsExactly("runDueBilling");

        // This package-private component is created by Spring component
        // scanning; no production service may invoke the billing worker.
        assertCallSites(Pattern.compile(
            "(?m)^class\\s+MockSubscriptionBillingJob\\b"),
            "com/saumya/pos/subscription/MockSubscriptionBillingJob.java");
        assertCallSites(Pattern.compile("\\.\\s*runDueBilling\\s*\\("));
    }

    @Test
    void optInAndActiveTenantGatesPrecedeBoundedBillingWork() throws Exception {
        String source = readSource("com/saumya/pos/subscription/MockSubscriptionBillingJob.java");
        assertThat(source).contains(
            "@Scheduled(fixedDelayString=\"${subscriptions.mock.poll-ms:60000}\")",
            "@Transactional",
            "@Value(\"${subscriptions.mock.enabled:false}\")",
            "@Value(\"${subscriptions.mock.allow-non-test-profiles:false}\")",
            "if (enabled && (!localOrTestOnly || profiles.stream().anyMatch(profile -> \"prod\".equalsIgnoreCase(profile) || \"production\".equalsIgnoreCase(profile))))",
            "if(!enabled)return;",
            "lockMockBillingCandidates(TenantStatus.ACTIVE,today,now,PageRequest.of(0,50))",
            "if(tenants.lockActive(subscription.tenantId())) process(subscription.tenantId(),subscription,today,now);");

        int scheduled = source.indexOf("@Scheduled(");
        int transactional = source.indexOf("@Transactional", scheduled);
        int disabled = source.indexOf("if(!enabled)return;");
        int selection = source.indexOf("subscriptions.lockMockBillingCandidates(");
        int activeTenant = source.indexOf("tenants.lockActive(subscription.tenantId())");
        int process = source.indexOf("process(subscription.tenantId(),subscription,today,now)");

        assertThat(scheduled).isGreaterThanOrEqualTo(0);
        assertThat(transactional).isGreaterThan(scheduled);
        assertThat(disabled).isGreaterThan(transactional);
        assertThat(selection).isGreaterThan(disabled);
        assertThat(activeTenant).isGreaterThan(selection);
        assertThat(process).isGreaterThan(activeTenant);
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
