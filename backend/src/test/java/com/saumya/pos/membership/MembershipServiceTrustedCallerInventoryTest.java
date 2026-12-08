package com.saumya.pos.membership;

import com.saumya.pos.identity.AuthenticationService;
import com.saumya.pos.identity.PlatformMfaService;
import com.saumya.pos.platform.PlatformAdminService;
import com.saumya.pos.security.AuthorizationContext;
import com.saumya.pos.security.VendorMembershipResolver;
import com.saumya.pos.tenant.TenantLifecycleService;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.saumya.pos.membership.internal.EmployeeMembershipRepository;

class MembershipServiceTrustedCallerInventoryTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void concreteMembershipServiceConsumersRemainLimitedToRoleAdministrationAndPlatformOnboarding()
            throws Exception {
        assertConsumers(MembershipService.class,
            VendorRoleService.class, PlatformAdminService.class);
    }

    @Test
    void localCustomerRequestMailRemainsAProfileBoundMembershipConsumer() throws Exception {
        Class<?> adapter = Class.forName("com.saumya.pos.marketplace.LocalCustomerRequestMail");
        assertThat(adapter.getAnnotation(Component.class)).isNotNull();
        assertThat(adapter.getAnnotation(Profile.class).value())
            .containsExactly("local & !prod & !production");
        assertThat(Arrays.stream(adapter.getDeclaredFields())
            .anyMatch(field -> field.getType().equals(MembershipService.class))).isTrue();
        assertThat(Arrays.stream(adapter.getDeclaredConstructors())
            .anyMatch(constructor -> Arrays.asList(constructor.getParameterTypes())
                .contains(MembershipService.class))).isTrue();

        var send = Arrays.stream(adapter.getDeclaredMethods())
            .filter(method -> method.getName().equals("send"))
            .findFirst().orElseThrow();
        assertThat(send.getAnnotation(TransactionalEventListener.class)).isNotNull();
        assertThat(send.getAnnotation(Transactional.class).propagation())
            .isEqualTo(Propagation.REQUIRES_NEW);
    }

    @Test
    void membershipResolverPortsRemainLimitedToAuthenticationAndActorContextConstruction()
            throws Exception {
        assertAssignableConsumers(VendorMembershipResolver.class,
            AuthenticationService.class, PlatformMfaService.class, AuthorizationContext.class);
    }

    @Test
    void eachMembershipMethodRetainsItsReviewedProductionCallSites() throws Exception {
        assertCallSites(Pattern.compile("\\bmemberships\\s*\\.\\s*resolve\\s*\\("),
            "com/saumya/pos/identity/AuthenticationService.java",
            "com/saumya/pos/security/AuthorizationContext.java");
        assertCallSites(Pattern.compile("\\bmemberships\\s*\\.\\s*hasMembership\\s*\\("),
            "com/saumya/pos/identity/AuthenticationService.java",
            "com/saumya/pos/identity/PlatformMfaService.java");
        assertCallSites(Pattern.compile("\\bmemberships\\s*\\.\\s*access\\s*\\("),
            "com/saumya/pos/membership/VendorRoleService.java",
            "com/saumya/pos/marketplace/LocalCustomerRequestMail.java");
        assertCallSites(Pattern.compile("\\bmemberships\\s*\\.\\s*provisionInitialVendorAdmin\\s*\\("),
            "com/saumya/pos/platform/PlatformAdminService.java");
        assertCallSites(Pattern.compile("\\bmemberships\\s*\\.\\s*require\\s*\\("));
    }

    @Test
    void initialVendorAdminProvisioningRejectsVendorBeforeMembershipTenantOrJdbcAccess() {
        var membershipRepository = mock(EmployeeMembershipRepository.class);
        var tenants = mock(TenantLifecycleService.class);
        var jdbc = mock(JdbcTemplate.class);
        var entitlements = mock(TenantEntitlementPolicy.class);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            "vendor-operator", "n/a", List.of(
                new SimpleGrantedAuthority(AuthorizationContext.ACTOR_CONTEXT_VENDOR),
                new SimpleGrantedAuthority("POS_VIEW"))));

        var service = new MembershipService(membershipRepository, tenants, jdbc, entitlements);
        assertThatThrownBy(() -> service.provisionInitialVendorAdmin(
                7L, 12L, "admin@vendor.test"))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(error -> assertThat(((ResponseStatusException) error)
                .getStatusCode().value()).isEqualTo(403));

        verifyNoInteractions(membershipRepository, tenants, jdbc, entitlements);
    }

    private static void assertConsumers(Class<?> serviceType, Class<?>... expected)
            throws Exception {
        assertConsumerSet(serviceType, false, expected);
    }

    private static void assertAssignableConsumers(Class<?> serviceType, Class<?>... expected)
            throws Exception {
        assertConsumerSet(serviceType, true, expected);
    }

    private static void assertConsumerSet(Class<?> serviceType, boolean assignable,
            Class<?>... expected) throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Component.class, true));
        Set<String> consumers = new TreeSet<>();
        for (BeanDefinition candidate : scanner.findCandidateComponents("com.saumya.pos")) {
            Class<?> component = Class.forName(candidate.getBeanClassName());
            boolean fieldInjection = Arrays.stream(component.getDeclaredFields())
                .anyMatch(field -> matches(serviceType, field.getType(), assignable));
            boolean constructorInjection = Arrays.stream(component.getDeclaredConstructors())
                .anyMatch(constructor -> Arrays.stream(constructor.getParameterTypes())
                    .anyMatch(type -> matches(serviceType, type, assignable)));
            if (fieldInjection || constructorInjection) consumers.add(component.getName());
        }
        assertThat(consumers).containsExactlyInAnyOrder(
            Arrays.stream(expected).map(Class::getName).toArray(String[]::new));
    }

    private static boolean matches(Class<?> expected, Class<?> actual, boolean assignable) {
        return assignable ? actual.isInterface() && expected.isAssignableFrom(actual) : expected.equals(actual);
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
