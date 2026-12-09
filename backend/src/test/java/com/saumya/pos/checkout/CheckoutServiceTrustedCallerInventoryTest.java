package com.saumya.pos.checkout;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Pins accepted-quotation conversion to the authenticated quotation decision flow. */
class CheckoutServiceTrustedCallerInventoryTest {

    @Test
    void acceptedQuotationConversionPortRemainsInsideQuotationService() throws Exception {
        assertCallSites(Pattern.compile(
            "\\bcheckout\\s*\\.\\s*fromAcceptedQuotation\\s*\\("),
            "com/saumya/pos/marketplace/QuotationService.java");
    }

    @Test
    void acceptedQuotationPortRevalidatesAuthenticatedCustomerBeforeTenantAndOrderAccess() throws Exception {
        String checkout = readSource("com/saumya/pos/checkout/CheckoutService.java");
        String method = methodBody(checkout, "public Draft fromAcceptedQuotation(");
        assertInOrder(method,
            "authentication==null||!authentication.isAuthenticated()",
            "customers.resolve(authentication.getName())",
            "resolved!=customer",
            "customers.lock(customer)",
            "orders.findByTenantIdAndKey(tenant,orderKey)",
            "catalogue.vendor(tenant)",
            "catalogue.onlineBranch(tenant)");

        String quotation = readSource("com/saumya/pos/marketplace/QuotationService.java");
        String decision = methodBody(quotation, "public CustomerDecision decide(");
        assertInOrder(decision,
            "customers.resolve(username)",
            "customers.lock(customer)",
            "quotations.lockByCustomerIdAndId(customer,quotationId)",
            "checkout.fromAcceptedQuotation(");
    }

    private static void assertCallSites(Pattern invocation, String... expected) throws IOException {
        Path root = sourceRoot();
        Set<String> callSites = new TreeSet<>();
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path file : paths.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".java")).toList()) {
                if (invocation.matcher(Files.readString(file)).find()) {
                    callSites.add(root.relativize(file).toString().replace(File.separatorChar, '/'));
                }
            }
        }
        assertThat(callSites).containsExactlyInAnyOrder(expected);
    }

    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertThat(start).as("method signature: %s", signature).isGreaterThanOrEqualTo(0);
        int open = source.indexOf('{', start);
        assertThat(open).isGreaterThan(start);
        int depth = 0;
        for (int i = open; i < source.length(); i++) {
            if (source.charAt(i) == '{') depth++;
            else if (source.charAt(i) == '}' && --depth == 0) {
                return source.substring(open + 1, i);
            }
        }
        throw new AssertionError("Unclosed method body: " + signature);
    }

    private static void assertInOrder(String source, String... tokens) {
        int previous = -1;
        for (String token : tokens) {
            int current = source.indexOf(token);
            assertThat(current).as("expected token %s", token).isGreaterThanOrEqualTo(0);
            assertThat(current).as("guard order for %s", token).isGreaterThan(previous);
            previous = current;
        }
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
