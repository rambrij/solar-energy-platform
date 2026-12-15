package com.saumya.pos.identity;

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
 * The email-verification service intentionally exposes public token-flow
 * methods, not authenticated actor operations. Keep those methods behind the
 * authentication registration/resend/verify facade and its permitAll routes.
 */
class CustomerEmailVerificationServiceTrustedCallerInventoryTest {

    @Test
    void onlyAuthenticationServiceCanInvokeCustomerEmailVerificationMethods() throws Exception {
        assertCallSites(Pattern.compile("\\bemailVerification\\s*\\.\\s*sendInitial\\s*\\("),
            "com/saumya/pos/identity/AuthenticationService.java");
        assertCallSites(Pattern.compile("\\bemailVerification\\s*\\.\\s*resend\\s*\\("),
            "com/saumya/pos/identity/AuthenticationService.java");
        assertCallSites(Pattern.compile("\\bemailVerification\\s*\\.\\s*verify\\s*\\("),
            "com/saumya/pos/identity/AuthenticationService.java");
        assertConsumers(CustomerEmailVerificationService.class, AuthenticationService.class);

        String authentication = readSource("com/saumya/pos/identity/AuthenticationService.java");
        assertThat(authentication).contains(
            "private CustomerEmailVerificationService emailVerification;",
            "emailVerification.sendInitial(user)",
            "public void verifyCustomerEmail(String token){emailVerification.verify(token);}",
            "public void resendCustomerVerification(String email){emailVerification.resend(email);}");

        String controller = readSource("com/saumya/pos/identity/AuthenticationController.java");
        assertThat(controller).contains(
            "@PostMapping(\"/register\") @PreAuthorize(\"permitAll()\")",
            "service.register(credentials.username(),credentials.password())",
            "@PostMapping(\"/email-verification/verify\") @PreAuthorize(\"permitAll()\")",
            "service.verifyCustomerEmail(request.token())",
            "@PostMapping(\"/email-verification/resend\") @PreAuthorize(\"permitAll()\")",
            "service.resendCustomerVerification(request.email())",
            "If this account needs verification, an email will be sent.");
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
