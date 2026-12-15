package com.saumya.pos.catalog;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the payment-only package revalidation port to checkout after the order
 * has already been resolved and authorized. This port is not a public catalogue
 * or customer-selected tenant lookup.
 */
class SolarPackageServiceTrustedCallerInventoryTest {

    private static final String PAYMENT_CHECKOUT =
        "com/saumya/pos/checkout/PaymentCheckoutService.java";

    @Test
    void paymentValidationPortHasOnlyTheReviewedPaymentCheckoutCaller() throws Exception {
        Path sourceRoot = sourceRoot();
        Pattern invocation = Pattern.compile(
            "\\bsolarPackages\\s*\\.\\s*publicPackageForPaymentValidation\\s*\\(");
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

        assertThat(callSites)
            .as("only payment checkout may invoke the payment-time package validation port")
            .containsExactly(PAYMENT_CHECKOUT);

        String paymentSource = Files.readString(sourceRoot.resolve(PAYMENT_CHECKOUT));
        assertThat(invocation.matcher(paymentSource).results()).hasSize(1);
        assertThat(paymentSource).contains(
            "solarPackages.publicPackageForPaymentValidation(\n"
                + "        order.tenant(),packageLine.packageId());");
    }

    @Test
    void everyPaymentValidationPathLoadsTheOwningOrderBeforePackageRevalidation() throws Exception {
        String source = Files.readString(sourceRoot().resolve(PAYMENT_CHECKOUT));

        assertOrder(source, "public TenderSummary tender(",
            "owned(username,id,false)", "payable(order");
        assertOrder(source, "public TenderSummary finalizeTenders(",
            "owned(username,id,false)", "payable(order");
        assertOrder(source, "public View start(",
            "owned(username,id,true)", "payable(order");
        assertOrder(source, "public View confirm(",
            "owned(username,id,true)", "payable(order");
        assertOrder(source, "public View finalizeVerified(",
            "retail.authorize(scope,username,\"POS_TENDER_MANUAL_VERIFY\")",
            "supervisorOrder(scope,id,false)", "payable(order");
    }

    private static void assertOrder(String source, String methodSignature, String... tokens) {
        int methodStart = source.indexOf(methodSignature);
        assertThat(methodStart)
            .as("payment entry point must exist: %s", methodSignature)
            .isGreaterThanOrEqualTo(0);

        int bodyStart = source.indexOf('{', methodStart);
        assertThat(bodyStart).as("method body for %s", methodSignature)
            .isGreaterThan(methodStart);
        int bodyEnd = matchingBrace(source, bodyStart);
        String body = source.substring(bodyStart + 1, bodyEnd);

        int previous = -1;
        for (String token : tokens) {
            int current = body.indexOf(token);
            assertThat(current)
                .as("%s must contain %s", methodSignature, token)
                .isGreaterThanOrEqualTo(0);
            assertThat(current)
                .as("%s must establish scope before %s", methodSignature, token)
                .isGreaterThan(previous);
            previous = current;
        }
    }

    private static int matchingBrace(String source, int openBrace) {
        int depth = 0;
        for (int i = openBrace; i < source.length(); i++) {
            if (source.charAt(i) == '{') depth++;
            else if (source.charAt(i) == '}' && --depth == 0) return i;
        }
        throw new AssertionError("Unclosed Java method body");
    }

    private static Path sourceRoot() {
        for (Path candidate : Set.of(Path.of("backend/src/main/java"), Path.of("src/main/java"))) {
            if (Files.isDirectory(candidate)) return candidate;
        }
        throw new AssertionError("Cannot locate backend production Java source root");
    }
}
