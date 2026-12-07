package com.saumya.pos.retail;

import com.saumya.pos.retail.internal.BranchConfiguration;
import com.saumya.pos.retail.internal.BranchConfigurationRepository;
import com.saumya.pos.identity.AuthenticationService;
import com.saumya.pos.security.AuthorizationContext;
import com.saumya.pos.security.VendorWorkspaceDisplay;
import com.saumya.pos.tenant.TenantLifecycleService;
import java.util.Optional;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.stereotype.Component;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class VendorWorkspaceDisplayServiceTest {
    @Test
    void resolvesDisplayNamesThroughOwningModuleBoundaries() {
        var authorization = mock(AuthorizationContext.class);
        var branches = mock(BranchConfigurationRepository.class);
        var tenants = mock(TenantLifecycleService.class);
        var branch = mock(BranchConfiguration.class);
        when(branch.name()).thenReturn("North Depot");
        when(authorization.current()).thenReturn(new AuthorizationContext.Context("admin@example.test",31L,41L,
                "31:admin@example.test",java.util.Set.of("POS_VIEW"),false,false,true));
        when(branches.findByTenantAndId(31L, 41L)).thenReturn(Optional.of(branch));
        when(tenants.get(31L)).thenReturn(new TenantLifecycleService.TenantSummary(
                31L, "helio-rural", "Helio Rural Energy", "Helio Rural Energy Ltd",
                null, null, null, null, "ACTIVE", null, "admin@example.test",
                null, null, 1L, null));

        var service = new VendorWorkspaceDisplayService(authorization, branches, tenants);

        assertThat(service.display())
                .contains(new VendorWorkspaceDisplay.Display("Helio Rural Energy", "North Depot"));
        verify(authorization, times(2)).current();
        verify(branches).findByTenantAndId(31L, 41L);
        verify(tenants).get(31L);
        verify(branch).name();
        verifyNoMoreInteractions(authorization, branches, tenants, branch);
    }

    @Test
    void returnsNoDisplayWhenTheBranchDoesNotBelongToTheAuthenticatedTenant() {
        var authorization = mock(AuthorizationContext.class);
        var branches = mock(BranchConfigurationRepository.class);
        var tenants = mock(TenantLifecycleService.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context("admin@example.test",31L,99L,
                "31:admin@example.test",java.util.Set.of("POS_VIEW"),false,false,true));
        when(branches.findByTenantAndId(31L, 99L)).thenReturn(Optional.empty());

        var service = new VendorWorkspaceDisplayService(authorization, branches, tenants);

        assertThat(service.display()).isEmpty();
        verify(authorization, times(2)).current();
        verify(branches).findByTenantAndId(31L, 99L);
        verifyNoMoreInteractions(authorization, branches);
        verifyNoInteractions(tenants);
    }
    @Test
    void deniesCustomerActorBeforeBranchOrTenantDisplayLookups() {
        var authorization = mock(AuthorizationContext.class);
        var branches = mock(BranchConfigurationRepository.class);
        var tenants = mock(TenantLifecycleService.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
                "customer@example.test", null, null, null,
                java.util.Set.of("CUSTOMER"), false, true, false));

        var service = new VendorWorkspaceDisplayService(authorization, branches, tenants);

        org.assertj.core.api.Assertions.assertThatThrownBy(service::display)
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        verify(authorization).current();
        verifyNoInteractions(branches, tenants);
    }

    @Test
    void displayPortHasOnlyTheAuthenticatedAccountPresentationConsumer() throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Component.class, true));

        Set<String> consumers = new TreeSet<>();
        for (BeanDefinition candidate : scanner.findCandidateComponents("com.saumya.pos")) {
            Class<?> component = Class.forName(candidate.getBeanClassName());
            boolean fieldInjection = Arrays.stream(component.getDeclaredFields())
                .anyMatch(field -> field.getType().equals(VendorWorkspaceDisplay.class));
            boolean constructorInjection = Arrays.stream(component.getDeclaredConstructors())
                .anyMatch(constructor -> Arrays.asList(constructor.getParameterTypes())
                    .contains(VendorWorkspaceDisplay.class));
            if (fieldInjection || constructorInjection) consumers.add(component.getName());
        }

        assertThat(consumers).containsExactly(AuthenticationService.class.getName());

        Path sourceRoot = Set.of(Path.of("backend/src/main/java"), Path.of("src/main/java")).stream()
            .filter(Files::isDirectory).findFirst()
            .orElseThrow(() -> new AssertionError("Cannot locate backend production Java source root"));
        Pattern invocation = Pattern.compile("\\\\bworkspaceDisplay\\\\s*\\\\.\\\\s*display\\\\s*\\\\(");
        Set<String> callSites = new TreeSet<>();
        try (Stream<Path> sources = Files.walk(sourceRoot)) {
            for (Path source : sources.filter(Files::isRegularFile)
                    .filter(file -> file.toString().endsWith(".java")).toList()) {
                if (invocation.matcher(Files.readString(source)).find()) {
                    callSites.add(sourceRoot.relativize(source).toString().replace(
                        java.io.File.separatorChar, '/'));
                }
            }
        }
        assertThat(callSites).containsExactly("com/saumya/pos/identity/AuthenticationService.java");
    }


}
