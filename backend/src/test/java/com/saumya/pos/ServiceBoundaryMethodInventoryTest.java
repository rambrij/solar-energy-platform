package com.saumya.pos;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;

import static org.assertj.core.api.Assertions.*;

class ServiceBoundaryMethodInventoryTest {
    private record Entry(List<String> methods, String policy) {}

    @Test
    void documentedInventoryMatchesManagedPublicMethodsAndIncludesEveryPublicService() throws Exception {
        Map<String, Entry> inventory = readInventory();

        // §9 deliberately includes public service implementations plus trusted
        // scheduled workers and event projections. Scan Spring components for
        // every documented row, rather than treating every row as @Service.
        var componentScanner = new ClassPathScanningCandidateComponentProvider(false);
        componentScanner.addIncludeFilter(new AnnotationTypeFilter(Component.class, true));
        Map<String, Class<?>> managedComponents = new HashMap<>();
        for (var candidate : componentScanner.findCandidateComponents("com.saumya.pos")) {
            Class<?> type = Class.forName(candidate.getBeanClassName());
            String name = type.getSimpleName();
            Class<?> previous = managedComponents.putIfAbsent(name, type);
            assertThat(previous)
                .as("managed component simple names must be unambiguous: %s", name)
                .isNull();
        }

        // Service implementations are a required subset of the complete
        // public-method inventory; a new public @Service cannot be omitted.
        var serviceScanner = new ClassPathScanningCandidateComponentProvider(false);
        serviceScanner.addIncludeFilter(new AnnotationTypeFilter(Service.class, true));
        Set<String> publicServiceNames = new TreeSet<>();
        for (var candidate : serviceScanner.findCandidateComponents("com.saumya.pos")) {
            Class<?> service = Class.forName(candidate.getBeanClassName());
            List<String> actual = publicMethods(service);
            if (!actual.isEmpty()) publicServiceNames.add(service.getSimpleName());
        }
        assertThat(inventory.keySet())
            .as("every public @Service implementation must have a §9 inventory row")
            .containsAll(publicServiceNames);

        // Conversely, every §9 entry must resolve to an actual Spring-managed
        // component with exactly the documented public methods. This includes
        // scheduled workers and event projections as well as @Service beans.
        for (var entry : inventory.entrySet()) {
            String simpleName = entry.getKey();
            Class<?> component = managedComponents.get(simpleName);
            assertThat(component)
                .as("inventory row %s must resolve to a Spring-managed component", simpleName)
                .isNotNull();

            List<String> actual = publicMethods(component);
            assertThat(actual)
                .as("public methods on %s must match the method-by-method inventory row", component.getName())
                .containsExactlyInAnyOrderElementsOf(entry.getValue().methods());

            assertThat(entry.getValue().policy())
                .as("authorization policy or trusted/public caller classification for %s", simpleName)
                .isNotBlank();
        }

        assertThat(publicServiceNames)
            .as("all concrete Spring service implementations with public methods are reconciled")
            .hasSizeGreaterThan(40);
        assertThat(inventory)
            .as("the inventory must reconcile all 90 managed component entries, including internal-only entries")
            .hasSize(90);
        int documentedPublicMethodCount = inventory.values().stream()
            .mapToInt(entry -> entry.methods().size()).sum();
        assertThat(documentedPublicMethodCount)
            .as("overloaded public methods must be counted independently")
            .isEqualTo(409);
    }

    private static List<String> publicMethods(Class<?> type) {
        List<String> actual = new ArrayList<>();
        for (Method method : type.getDeclaredMethods()) {
            int modifiers = method.getModifiers();
            if (Modifier.isPublic(modifiers)
                && !Modifier.isStatic(modifiers)
                && !method.isSynthetic()
                && !method.isBridge()) {
                actual.add(method.getName());
            }
        }
        actual.sort(String::compareTo);
        return actual;
    }

    private static Entry requireInventoryEntry(Map<String, Entry> inventory, String simpleName, String qualifiedName) {
        Entry entry = inventory.get(simpleName);
        assertThat(entry).as("method inventory row for %s", qualifiedName).isNotNull();
        return entry;
    }

    @Test
    void everyNonEmptyMethodInventoryRowLinksTestEvidenceOrTrustedCallerClassification() throws Exception {
        Map<String, Entry> inventory = readInventory();
        for (var entry : inventory.entrySet()) {
            if (entry.getValue().methods().isEmpty()) continue;
            String policy = entry.getValue().policy();
            boolean hasTestReference = java.util.regex.Pattern.compile(
                "\\b[A-Za-z0-9_$]+Test\\b").matcher(policy).find();
            boolean hasCallerClassification = java.util.regex.Pattern.compile(
                "(?i)\\b(caller|consumer|publisher|scheduled|trusted|adapter|projection|infrastructure|dispatcher|worker|package-private|no public|sole)\\b")
                .matcher(policy).find();
            assertThat(hasTestReference || hasCallerClassification)
                .as("§9 row %s must link a focused test class or state a trusted/public caller classification: %s",
                    entry.getKey(), policy)
                .isTrue();
        }
    }

    @Test
    void negativeFixtureRejectsPublicServiceMissingFromInventory() {
        assertThatThrownBy(() -> requireInventoryEntry(Map.of(), "UnlistedServiceFixture",
            "com.p204fixtures.service.UnlistedServiceFixture"))
            .isInstanceOf(AssertionError.class);
    }

    private Map<String, Entry> readInventory() throws Exception {
        Path document = locateInventory();
        String markdown = Files.readString(document);
        int start = markdown.indexOf("## 9. Complete public business-method inventory");
        assertThat(start).as("method inventory section in %s", document).isGreaterThanOrEqualTo(0);
        int end = markdown.indexOf("### 9.1", start);
        if (end < 0) end = markdown.length();

        Map<String, Entry> result = new LinkedHashMap<>();
        for (String line : markdown.substring(start, end).split("\\R")) {
            if (!line.startsWith("|")) continue;
            String[] cells = line.split("\\|", -1);
            if (cells.length < 4) continue;
            String service = cells[1].trim();
            String methodList = cells[2].trim();
            String policy = cells[3].trim();
            if (service.isBlank()
                || service.equals("Service implementation")
                || service.startsWith("---")) continue;

            List<String> methods = new ArrayList<>();
            if (!methodList.equals("—") && !methodList.equals("-")) {
                for (String method : methodList.split(",")) {
                    String name = method.trim();
                    if (!name.isBlank()) methods.add(name);
                }
            }
            methods.sort(String::compareTo);
            assertThat(result.put(service, new Entry(List.copyOf(methods), policy)))
                .as("one method inventory row per component: %s", service)
                .isNull();
        }
        return result;
    }

    private Path locateInventory() {
        for (Path cursor = Path.of("").toAbsolutePath(); cursor != null; cursor = cursor.getParent()) {
            Path candidate = cursor.resolve("docs/security/SERVICE_BOUNDARY_AUTHORIZATION_INVENTORY.md");
            if (Files.isRegularFile(candidate)) return candidate;
        }
        throw new AssertionError("Could not find docs/security/SERVICE_BOUNDARY_AUTHORIZATION_INVENTORY.md from the test working directory");
    }
}
