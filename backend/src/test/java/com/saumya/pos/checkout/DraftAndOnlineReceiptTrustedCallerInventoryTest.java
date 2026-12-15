package com.saumya.pos.checkout;

import com.saumya.pos.documents.CustomerReceiptDocumentService;
import com.saumya.pos.documents.CustomerReceiptDocumentController;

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

/**
 * POS and customer draft recovery, plus customer receipt read/copy, enter
 * through distinct actor-scoped controllers. Pin all four public service
 * methods to those exact route and component boundaries.
 */
class DraftAndOnlineReceiptTrustedCallerInventoryTest {

    @Test
    void draftRecoveryMethodsRemainExclusiveToVendorAndCustomerRecoveryController() throws Exception {
        assertCallSites(Pattern.compile("\\brecovery\\s*\\.\\s*pos\\s*\\("),
            "com/saumya/pos/checkout/DraftRecoveryController.java");
        assertCallSites(Pattern.compile("\\brecovery\\s*\\.\\s*customer\\s*\\("),
            "com/saumya/pos/checkout/DraftRecoveryController.java");
        assertConsumers(DraftRecoveryService.class, DraftRecoveryController.class);

        String controller = readSource("com/saumya/pos/checkout/DraftRecoveryController.java");
        assertThat(controller).contains(
            "@GetMapping(\"/api/v1/vendor/pos/drafts/{id}\") @PreAuthorize(\"hasAuthority('POS_VIEW')\")",
            "recovery.pos(p.getName(),id)",
            "@GetMapping(\"/api/v1/customer/checkout/drafts/{id}\") @PreAuthorize(\"hasAuthority('CUSTOMER')\")",
            "recovery.customer(p.getName(),id)");
    }

    @Test
    void onlineReceiptMethodsRemainBehindAuthenticatedCustomerReceiptFacades() throws Exception {
        assertCallSites(Pattern.compile("\\breceipts\\s*\\.\\s*read\\s*\\("),
            "com/saumya/pos/checkout/OnlineReceiptController.java");
        assertCallSites(Pattern.compile("\\breceipts\\s*\\.\\s*copy\\s*\\("),
            "com/saumya/pos/checkout/OnlineReceiptController.java",
            "com/saumya/pos/documents/CustomerReceiptDocumentService.java");
        assertCallSites(Pattern.compile("\\bdocuments\\s*\\.\\s*generate\\s*\\("),
            "com/saumya/pos/documents/CustomerReceiptDocumentController.java");
        assertConsumers(CustomerReceiptDocumentService.class, CustomerReceiptDocumentController.class);
        assertConsumers(OnlineReceiptService.class,
            OnlineReceiptController.class, CustomerReceiptDocumentService.class);

        String controller = readSource("com/saumya/pos/checkout/OnlineReceiptController.java");
        String documentService = readSource("com/saumya/pos/documents/CustomerReceiptDocumentService.java");
        String documentController = readSource("com/saumya/pos/documents/CustomerReceiptDocumentController.java");
        assertThat(controller).contains(
            "@RequestMapping(\"/api/v1/customer/orders/{id}\") @PreAuthorize(\"hasAuthority('CUSTOMER')\")",
            "@GetMapping(\"/receipt\") Object read(Principal p,@PathVariable String id){return receipts.read(p.getName(),id);}",
            "@PostMapping(\"/receipt-copy\") Object copy(Principal p,@PathVariable String id,@RequestBody CopyRequest request){return receipts.copy(p.getName(),id);}");
        assertThat(documentService).contains("receipts.copy(username, orderId)");
        assertThat(documentController).contains(
            "@RequestMapping(\"/api/v1/customer/orders/{id}\")",
            "@PreAuthorize(\"hasAuthority('CUSTOMER')\")",
            "@PostMapping(\"/receipt-document\")",
            "documents.generate(principal.getName(), id)");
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
