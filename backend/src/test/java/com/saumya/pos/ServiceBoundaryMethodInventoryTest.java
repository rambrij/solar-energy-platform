package com.saumya.pos;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.nio.charset.StandardCharsets;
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
            .as("the inventory must reconcile all 91 managed component entries, including internal-only entries")
            .hasSize(92);
        int documentedPublicMethodCount = inventory.values().stream()
            .mapToInt(entry -> entry.methods().size()).sum();
        assertThat(documentedPublicMethodCount)
            .as("overloaded public methods must be counted independently")
            .isEqualTo(416);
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
            boolean hasMethodEvidenceReference = java.util.regex.Pattern.compile(
                "\\b[A-Za-z0-9_$]+Test#[A-Za-z_$][A-Za-z0-9_$]*\\b").matcher(policy).find();
            assertThat(hasTestReference || hasCallerClassification)
                .as("§9 row %s must link a focused test class or state a trusted/public caller classification: %s",
                    entry.getKey(), policy)
                .isTrue();
            assertThat(hasMethodEvidenceReference)
                .as("§9 public-method row %s must include an exact Test#method evidence anchor: %s",
                    entry.getKey(), policy)
                .isTrue();
        }
    }

    @Test
    void everyLinkedTestClassAndMethodInTheInventoryResolvesToTestSource() throws Exception {
        Path document = locateInventory();
        Path repositoryRoot = document.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        if (!Files.isDirectory(testRoot)) testRoot = repositoryRoot.resolve("src/test/java");
        assertThat(testRoot).as("backend test source root").isDirectory();

        Map<String, Path> testSources = new HashMap<>();
        try (var paths = Files.walk(testRoot)) {
            for (Path source : paths.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith("Test.java")).toList()) {
                String simpleName = source.getFileName().toString().replaceFirst("\\.java$", "");
                Path previous = testSources.putIfAbsent(simpleName, source);
                assertThat(previous).as("test class simple names must be unique: %s", simpleName).isNull();
            }
        }
        String markdown = Files.readString(document);
        int start = markdown.indexOf("## 9. Complete public business-method inventory");
        assertThat(start).isGreaterThanOrEqualTo(0);
        int end = markdown.indexOf("### 9.1", start);
        if (end < 0) end = markdown.length();
        String matrixDocument = Files.readString(document.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md"));
        String section = markdown.substring(start, end) + "\\n" + matrixDocument;
        var classPattern = java.util.regex.Pattern.compile("\\b([A-Z][A-Za-z0-9_$]*Test)\\b");
        var methodPattern = java.util.regex.Pattern.compile("\\b([A-Z][A-Za-z0-9_$]*Test)#([A-Za-z_$][A-Za-z0-9_$]*)\\b");
        Set<String> classes = new TreeSet<>();
        Map<String, Set<String>> methodsByClass = new TreeMap<>();
        var classMatcher = classPattern.matcher(section);
        while (classMatcher.find()) classes.add(classMatcher.group(1));
        var methodMatcher = methodPattern.matcher(section);
        while (methodMatcher.find()) {
            classes.add(methodMatcher.group(1));
            methodsByClass.computeIfAbsent(methodMatcher.group(1), ignored -> new TreeSet<>()).add(methodMatcher.group(2));
        }
        assertThat(classes).isNotEmpty();
        for (String testClass : classes) {
            Path source = testSources.get(testClass);
            assertThat(source).as("§9 evidence class %s must resolve to checked-in test source", testClass).isNotNull();
            String sourceText = Files.readString(source);
            for (String method : methodsByClass.getOrDefault(testClass, Set.of())) {
                boolean declared = java.util.regex.Pattern.compile(
                    "\\b" + java.util.regex.Pattern.quote(method) + "\\s*\\(").matcher(sourceText).find();
                assertThat(declared)
                    .as("§9 evidence link %s#%s must resolve to a method in %s", testClass, method, source)
                    .isTrue();
            }
        }
    }

    @Test
    void gap01AuthorizationMatrixListsEveryPublicMethodExactlyOnce() throws Exception {
        Map<String, Entry> inventory = readInventory();
        Path matrix = locateInventory().getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(matrix).as("GAP-01 authorization matrix").isRegularFile();
        String markdown = Files.readString(matrix);
        int componentStart = markdown.indexOf("## 4. Component policy and evidence-set index");
        int crosswalkStart = markdown.indexOf("## 5. Method-level evidence crosswalk");
        int crosswalkEnd = markdown.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(componentStart).isGreaterThanOrEqualTo(0);
        assertThat(crosswalkStart).isGreaterThan(componentStart);
        assertThat(crosswalkEnd).isGreaterThan(crosswalkStart);

        // Reconcile each component row in §4 with the authoritative §9 service
        // inventory: component identity, sequential SVC/EVID IDs and method count.
        Map<String, String> actualComponents = new LinkedHashMap<>();
        var componentPattern = java.util.regex.Pattern.compile(
            "(?m)^\\| \\x60(SVC-[0-9]{3})\\x60 \\| \\x60([^\\x60]+)\\x60 \\| ([0-9]+) \\| \\x60(EVID-[0-9]{3})\\x60 \\|$");
        var componentMatcher = componentPattern.matcher(
            markdown.substring(componentStart, crosswalkStart));
        while (componentMatcher.find()) {
            String component = componentMatcher.group(2);
            String mapping = componentMatcher.group(1) + "|"
                + componentMatcher.group(3) + "|" + componentMatcher.group(4);
            assertThat(actualComponents.put(component, mapping))
                .as("component %s must occur once in §4", component)
                .isNull();
        }

        Map<String, String> expectedComponents = new LinkedHashMap<>();
        Map<String, String> expectedMethods = new LinkedHashMap<>();
        int componentOrdinal = 0;
        int expectedMethodCount = 0;
        for (var entry : inventory.entrySet()) {
            componentOrdinal++;
            String service = entry.getKey();
            String policyId = String.format("SVC-%03d", componentOrdinal);
            String evidenceId = String.format("EVID-%03d", componentOrdinal);
            expectedComponents.put(service, policyId + "|"
                + entry.getValue().methods().size() + "|" + evidenceId);

            Map<String, Integer> totals = new HashMap<>();
            for (String method : entry.getValue().methods()) {
                totals.merge(method, 1, Integer::sum);
            }
            Map<String, Integer> occurrences = new HashMap<>();
            for (String method : entry.getValue().methods()) {
                int ordinal = occurrences.merge(method, 1, Integer::sum);
                String methodEntry = service + "#" + method;
                if (totals.get(method) > 1) {
                    methodEntry += " overload " + ordinal + "/" + totals.get(method);
                }
                assertThat(expectedMethods.put(methodEntry, policyId + "|" + evidenceId))
                    .as("method entry %s must be unique in the service inventory", methodEntry)
                    .isNull();
                expectedMethodCount++;
            }
        }
        assertThat(inventory).as("all managed components, including zero-public-method components")
            .hasSize(92);
        assertThat(actualComponents)
            .as("§4 must reconcile every SVC/EVID component row with §9")
            .containsExactlyInAnyOrderEntriesOf(expectedComponents);

        // Check all 416 crosswalk entries by their exact component and evidence
        // IDs, not merely by row count and method name.
        Map<String, String> actualMethods = new LinkedHashMap<>();
        var rowPattern = java.util.regex.Pattern.compile(
            "(?m)^\\| \\x60([^\\x60]+)\\x60 \\| \\x60(SVC-[0-9]{3})\\x60 \\| \\x60(EVID-[0-9]{3})\\x60 \\| ([^|]+) \\| ([^|]+) \\|$");
        var matcher = rowPattern.matcher(markdown.substring(crosswalkStart, crosswalkEnd));
        var evidencePattern = java.util.regex.Pattern.compile(
            "\\b[A-Za-z0-9_$]+Test#[A-Za-z_$][A-Za-z0-9_$]*\\b");
        while (matcher.find()) {
            String methodEntry = matcher.group(1);
            String mapping = matcher.group(2) + "|" + matcher.group(3);
            assertThat(evidencePattern.matcher(matcher.group(4)).find())
                .as("method crosswalk row %s must retain an exact Test#method anchor", methodEntry)
                .isTrue();
            assertThat(matcher.group(5).trim()).as("coverage interpretation for %s", methodEntry)
                .isNotBlank();
            assertThat(actualMethods.put(methodEntry, mapping))
                .as("method crosswalk row %s must occur exactly once", methodEntry)
                .isNull();
        }

        assertThat(expectedMethodCount).isEqualTo(416);
        assertThat(expectedMethods)
            .as("§9 must contain exactly 416 public method entries")
            .hasSize(416);
        assertThat(actualMethods)
            .as("§5 must map all 416 methods to the correct SVC/EVID pair")
            .hasSize(416)
            .containsExactlyInAnyOrderEntriesOf(expectedMethods);
    }

    @Test
    void gap01SharedReferencesAreExplicitlyNotIndependentBehavioralProof() throws Exception {
        Path matrix = locateInventory().getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        String markdown = Files.readString(matrix);
        assertThat(markdown).contains(
            "Any row marked `UNVERIFIED SHARED REFERENCE` is explicitly open",
            "must not be counted as INV-SVC-008 proof");

        var rowPattern = java.util.regex.Pattern.compile(
            "(?m)^\\| `[^|]+` \\| `SVC-[0-9]{3}` \\| `EVID-[0-9]{3}` \\| ([^|]+) \\| `([^|]+)` \\|$");
        var matcher = rowPattern.matcher(markdown);
        int rowCount = 0;
        int unverifiedCount = 0;
        while (matcher.find()) {
            rowCount++;
            String interpretation = matcher.group(2);
            if (interpretation.contains("UNVERIFIED SHARED REFERENCE")) {
                unverifiedCount++;
                assertThat(interpretation)
                    .as("a shared reference must never be counted as method-level proof")
                    .contains("NOT INDEPENDENT BEHAVIORAL PROOF");
            }
        }

        assertThat(rowCount)
            .as("every public method crosswalk row must declare a coverage interpretation")
            .isEqualTo(416);
        assertThat(unverifiedCount)
            .as("every public method must have method-specific or source-backed accepted evidence; unverified shared references cannot be counted")
            .isZero();
    }

    @Test
    void gap01EvidenceSetsMirrorServiceInventoryTestMethodAnchors() throws Exception {
        Map<String, Entry> inventory = readInventory();
        Path matrix = locateInventory().getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(matrix).as("GAP-01 authorization matrix").isRegularFile();
        List<String> matrixLines = Files.readAllLines(matrix);
        var evidencePattern = java.util.regex.Pattern.compile(
            "\\b[A-Za-z0-9_$]+Test#[A-Za-z_$][A-Za-z0-9_$]*\\b");

        int componentIndex = 0;
        for (var entry : inventory.entrySet()) {
            componentIndex++;
            String evidenceId = String.format("EVID-%03d", componentIndex);
            String prefix = "| `" + evidenceId + "` |";
            String evidenceRow = matrixLines.stream()
                .filter(line -> line.startsWith(prefix))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing evidence-set row " + evidenceId));

            java.util.Set<String> inventoryAnchors = new java.util.LinkedHashSet<>();
            var inventoryMatcher = evidencePattern.matcher(entry.getValue().policy());
            while (inventoryMatcher.find()) inventoryAnchors.add(inventoryMatcher.group());

            java.util.Set<String> matrixAnchors = new java.util.LinkedHashSet<>();
            var matrixMatcher = evidencePattern.matcher(evidenceRow);
            while (matrixMatcher.find()) matrixAnchors.add(matrixMatcher.group());

            assertThat(matrixAnchors)
                .as("evidence set %s for component %s must mirror §9 test-method anchors",
                    evidenceId, entry.getKey())
                .containsExactlyInAnyOrderElementsOf(inventoryAnchors);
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

    @Test
    void directMethodEvidenceMustInvokeItsMethodInAReferencedTestBody() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(testRoot).as("backend test source root").isDirectory();
        assertThat(matrix).as("GAP-01 method crosswalk").isRegularFile();

        Map<String, Path> testSources = new HashMap<>();
        try (var files = Files.walk(testRoot)) {
            files.filter(Files::isRegularFile)
                .filter(path -> path.toString().endsWith(".java"))
                .forEach(path -> testSources.put(path.getFileName().toString().replaceFirst("\\.java$", ""), path));
        }

        Map<String, String> sourceCache = new HashMap<>();
        List<String> missing = new ArrayList<>();
        var anchorPattern = java.util.regex.Pattern.compile(
            "([A-Za-z0-9_$]+Test)#([A-Za-z_$][A-Za-z0-9_$]*)");

        for (String line : Files.readAllLines(matrix)) {
            if (!line.startsWith("|")) continue;
            String[] cells = line.split("\\|", -1);
            if (cells.length < 7) continue;
            String methodKey = cells[1].trim().replace(String.valueOf((char) 96), "");
            String interpretation = cells[5].replace(String.valueOf((char) 96), "").trim();
            if (!interpretation.startsWith("DIRECT")) continue;

            int separator = methodKey.lastIndexOf('#');
            if (separator < 1) {
                missing.add(methodKey + " (invalid method key)");
                continue;
            }
            String methodName = methodKey.substring(separator + 1)
                .replaceFirst(" overload [0-9]+/[0-9]+$", "");
            var anchors = anchorPattern.matcher(cells[4]);
            boolean invoked = false;
            boolean foundReference = false;
            while (anchors.find()) {
                String className = anchors.group(1);
                String testMethod = anchors.group(2);
                Path sourcePath = testSources.get(className);
                if (sourcePath == null) continue;
                foundReference = true;
                String source = sourceCache.computeIfAbsent(className, ignored -> {
                    try {
                        return Files.readString(sourcePath);
                    } catch (Exception failure) {
                        throw new IllegalStateException("Could not read referenced test " + sourcePath, failure);
                    }
                });
                String body = referencedTestBody(source, testMethod);
                if (body == null) continue;
                var invocation = java.util.regex.Pattern.compile(
                    "(?<![A-Za-z0-9_$])(?:[A-Za-z_$][A-Za-z0-9_$]*\\s*\\.\\s*)?"
                        + java.util.regex.Pattern.quote(methodName) + "\\s*\\(");
                var methodReference = java.util.regex.Pattern.compile(
                    "::\\s*" + java.util.regex.Pattern.quote(methodName) + "\\b");
                if (invocation.matcher(body).find() || methodReference.matcher(body).find()) {
                    invoked = true;
                    break;
                }
            }
            if (!foundReference || !invoked) {
                missing.add(methodKey + (foundReference
                    ? " (no referenced test body invokes this method)"
                    : " (no referenced test source found)"));
            }
        }

        assertThat(missing)
            .as("DIRECT method rows need a referenced test body that invokes the named method")
            .isEmpty();
    }

    private static String referencedTestBody(String source, String methodName) {
        var declaration = java.util.regex.Pattern.compile(
            "\\bvoid\\s+" + java.util.regex.Pattern.quote(methodName) + "\\s*\\([^)]*\\)");
        var matcher = declaration.matcher(source);
        if (!matcher.find()) return null;
        int bodyStart = source.indexOf('{', matcher.end());
        if (bodyStart < 0) return null;
        bodyStart++;
        int nextTest = source.indexOf("@Test", bodyStart);
        int bodyEnd = nextTest < 0 ? source.length() : nextTest;
        return source.substring(bodyStart, bodyEnd);
    }


    @Test
    void overloadedMethodEvidenceInvokesEveryDeclaredArity() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");

        var componentScanner = new ClassPathScanningCandidateComponentProvider(false);
        componentScanner.addIncludeFilter(new AnnotationTypeFilter(Component.class, true));
        Map<String, Class<?>> managedComponents = new HashMap<>();
        for (var candidate : componentScanner.findCandidateComponents("com.saumya.pos")) {
            Class<?> type = Class.forName(candidate.getBeanClassName());
            managedComponents.put(type.getSimpleName(), type);
        }

        Map<String, Path> testSources = new HashMap<>();
        try (var paths = Files.walk(testRoot)) {
            for (Path source : paths.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith("Test.java")).toList()) {
                testSources.put(source.getFileName().toString().replaceFirst("\\.java$", ""), source);
            }
        }

        Map<String, Map<String, Map<String, Set<Integer>>>> parsedTests = new HashMap<>();
        Set<String> checked = new TreeSet<>();
        var anchorPattern = java.util.regex.Pattern.compile(
            "\\b([A-Za-z0-9_$]+Test)#([A-Za-z_$][A-Za-z0-9_$]*)\\b");

        List<String> matrixLines = Files.readAllLines(matrix);
        int start = matrixLines.indexOf("## 5. Method-level evidence crosswalk");
        int end = matrixLines.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        for (String line : matrixLines.subList(start, end)) {
            if (!line.startsWith("|")) continue;
            String[] cells = line.split("\\|", -1);
            if (cells.length < 7) continue;
            String methodKey = cells[1].trim().replace((char) 96 + "", "");
            int separator = methodKey.lastIndexOf('#');
            if (separator < 1) continue;
            String componentName = methodKey.substring(0, separator);
            String methodName = methodKey.substring(separator + 1)
                .replaceFirst(" overload [0-9]+/[0-9]+$", "");
            String identity = componentName + "#" + methodName;
            if (checked.contains(identity)) continue;

            Class<?> component = managedComponents.get(componentName);
            assertThat(component).as("overloaded component %s resolves", componentName).isNotNull();
            List<Method> overloads = Arrays.stream(component.getDeclaredMethods())
                .filter(method -> method.getName().equals(methodName))
                .filter(method -> Modifier.isPublic(method.getModifiers()))
                .filter(method -> !Modifier.isStatic(method.getModifiers()))
                .filter(method -> !method.isSynthetic() && !method.isBridge())
                .toList();
            if (overloads.size() < 2) continue;

            Set<Integer> requiredArities = new TreeSet<>();
            for (Method overload : overloads) requiredArities.add(overload.getParameterCount());
            assertThat(requiredArities)
                .as("%s must have distinct overload arities; duplicate-arity overloads need signature-aware proof", identity)
                .hasSameSizeAs(overloads);

            Set<Integer> observedArities = new TreeSet<>();
            var anchors = anchorPattern.matcher(cells[4]);
            while (anchors.find()) {
                String testClass = anchors.group(1);
                String testMethod = anchors.group(2);
                Path source = testSources.get(testClass);
                assertThat(source).as("source for %s#%s", testClass, testMethod).isNotNull();
                Map<String, Map<String, Set<Integer>>> methods =
                    parsedTests.computeIfAbsent(testClass, ignored -> {
                        try {
                            return invocationAritiesByTest(source);
                        } catch (Exception failure) {
                            throw new IllegalStateException("Could not parse referenced test " + source, failure);
                        }
                    });
                Map<String, Set<Integer>> calls = methods.get(testMethod);
                if (calls != null) observedArities.addAll(calls.getOrDefault(methodName, Set.of()));
            }

            assertThat(observedArities)
                .as("%s must be invoked at every declared overload arity %s from its referenced test bodies",
                    identity, requiredArities)
                .containsAll(requiredArities);
            checked.add(identity);
        }

        assertThat(checked)
            .as("the GAP-01 crosswalk must audit the actual overloaded component methods")
            .contains("CartService#archivePurchased",
                "MarketplaceEnquiryService#leads",
                "VendorCustomerService#associate",
                "AuthenticationService#login",
                "WarehouseInventoryService#createTransfer",
                "WarehouseInventoryService#receive",
                "PosService#close");
    }


    @Test
    void warehouseInventoryMethodEvidencePairsInvocationDenialAndNoSideEffects() throws Exception {
        Path matrix = locateInventory().getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        Path testRoot = locateInventory().getParent().getParent().getParent()
            .resolve("backend/src/test/java");
        Path warehouseTest = testRoot.resolve("com/saumya/pos/WarehouseInventoryServiceAuthorizationTest.java");
        assertThat(warehouseTest).isRegularFile();
        String source = Files.readString(warehouseTest);
        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        var anchorPattern = java.util.regex.Pattern.compile(
            "WarehouseInventoryServiceAuthorizationTest#([A-Za-z_$][A-Za-z0-9_$]*)");
        var required = new TreeSet<String>();
        int checkedRows = 0;
        for (String line : rows.subList(start, end)) {
            if (!line.startsWith("| `WarehouseInventoryService#")) continue;
            String[] cells = line.split("\\|", -1);
            assertThat(cells).hasSizeGreaterThan(6);
            String methodKey = cells[1].trim().replace(String.valueOf((char) 96), "");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#') + 1)
                .replaceFirst(" overload [0-9]+/[0-9]+$", "");
            required.add(methodKey);
            checkedRows++;

            boolean pairedProof = false;
            var anchors = anchorPattern.matcher(cells[4]);
            while (anchors.find()) {
                String testMethod = anchors.group(1);
                String body = referencedTestBody(source, testMethod);
                if (body == null) continue;
                var invocation = java.util.regex.Pattern.compile(
                    "(?<![A-Za-z0-9_$])(?:[A-Za-z_$][A-Za-z0-9_$]*\\s*\\.\\s*)?"
                        + java.util.regex.Pattern.quote(methodName) + "\\s*\\(");
                var methodReference = java.util.regex.Pattern.compile(
                    "::\\s*" + java.util.regex.Pattern.quote(methodName) + "\\b");
                boolean called = invocation.matcher(body).find() || methodReference.matcher(body).find();
                boolean denied = body.contains("assertForbidden(") || body.contains("assertThatThrownBy(");
                boolean untouched = body.contains("verifyNoInteractions(jdbc,events)")
                    || body.contains("verifyNoInteractions(jdbc, events)");
                if (called && denied && untouched) {
                    pairedProof = true;
                    break;
                }
            }
            assertThat(pairedProof)
                .as("%s needs an exact denial assertion and zero JDBC/event interactions in its linked service test",
                    methodKey)
                .isTrue();
        }

        assertThat(checkedRows).isEqualTo(13);
        assertThat(required).contains(
            "WarehouseInventoryService#warehouses",
            "WarehouseInventoryService#warehouseStock",
            "WarehouseInventoryService#createWarehouse",
            "WarehouseInventoryService#updateWarehouse",
            "WarehouseInventoryService#transfers",
            "WarehouseInventoryService#transfer",
            "WarehouseInventoryService#createTransfer overload 1/2",
            "WarehouseInventoryService#createTransfer overload 2/2",
            "WarehouseInventoryService#approve",
            "WarehouseInventoryService#cancel",
            "WarehouseInventoryService#dispatch",
            "WarehouseInventoryService#receive overload 1/2",
            "WarehouseInventoryService#receive overload 2/2");
    }


    @Test
    void inventoryServiceMethodEvidencePairsInvocationDenialAndNoSideEffects() throws Exception {
        Path matrix = locateInventory().getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        Path testRoot = locateInventory().getParent().getParent().getParent()
            .resolve("backend/src/test/java");
        Path inventoryTest = testRoot.resolve("com/saumya/pos/InventoryServiceAuthorizationBoundaryTest.java");
        assertThat(inventoryTest).isRegularFile();
        String source = Files.readString(inventoryTest);
        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        var anchorPattern = java.util.regex.Pattern.compile(
            "InventoryServiceAuthorizationBoundaryTest#([A-Za-z_$][A-Za-z0-9_$]*)");
        var required = new TreeSet<String>();
        int checkedRows = 0;
        for (String line : rows.subList(start, end)) {
            if (!line.startsWith("| `InventoryService#")) continue;
            String[] cells = line.split("\\|", -1);
            assertThat(cells).hasSizeGreaterThan(6);
            String interpretation = cells[5].replace(String.valueOf((char) 96), "").trim();
            if (!interpretation.startsWith("DIRECT")) continue;

            String methodKey = cells[1].trim().replace(String.valueOf((char) 96), "");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#') + 1)
                .replaceFirst(" overload [0-9]+/[0-9]+$", "");
            required.add(methodKey);
            checkedRows++;

            boolean pairedProof = false;
            var anchors = anchorPattern.matcher(cells[4]);
            while (anchors.find()) {
                String testMethod = anchors.group(1);
                String body = referencedTestBody(source, testMethod);
                if (body == null) continue;
                var invocation = java.util.regex.Pattern.compile(
                    "(?<![A-Za-z0-9_$])(?:[A-Za-z_$][A-Za-z0-9_$]*\\s*\\.\\s*)?"
                        + java.util.regex.Pattern.quote(methodName) + "\\s*\\(");
                var methodReference = java.util.regex.Pattern.compile(
                    "::\\s*" + java.util.regex.Pattern.quote(methodName) + "\\b");
                boolean called = invocation.matcher(body).find() || methodReference.matcher(body).find();
                boolean denied = body.contains("denied(") || body.contains("assertThatThrownBy(");
                boolean untouched = body.contains("verifyNoInteractions(");
                if (called && denied && untouched) {
                    pairedProof = true;
                    break;
                }
            }
            assertThat(pairedProof)
                .as("%s needs a linked method invocation, denial assertion, and zero collaborator interactions",
                    methodKey)
                .isTrue();
        }

        String lifecycleAlternatives = referencedTestBody(source,
            "releaseAndConsumeAcceptEachDeclaredOperationGrantBeforeOrderLookup");
        assertThat(lifecycleAlternatives).contains(
            "POS_SALE_CANCEL", "POS_TENDER_MANUAL_VERIFY", "POS_TENDER_EXTERNAL_RECORD",
            "POS_SALE_CREATE", "POS_TENDER_EXTERNAL_CONFIRM",
            "orders.findByTenantIdAndId", "isEqualTo(404)", "verifyNoInteractions(");
        assertThat(checkedRows).isEqualTo(11);
        assertThat(required).contains(
            "InventoryService#available",
            "InventoryService#atBranch",
            "InventoryService#atBranchForPos",
            "InventoryService#requirePosStockLocation",
            "InventoryService#requirePosStockScope",
            "InventoryService#issue",
            "InventoryService#receive",
            "InventoryService#reserve",
            "InventoryService#release",
            "InventoryService#consume",
            "InventoryService#inspectReturn");
    }



    @Test
    void vendorCustomerAssociationPortHasOnlyVerifiedConsentProductionCallers() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path productionRoot = repositoryRoot.resolve("backend/src/main/java");
        Path testsRoot = repositoryRoot.resolve("backend/src/test/java");
        Path customerAssociationFile = productionRoot.resolve(
            "com/saumya/pos/checkout/CustomerAssociationService.java");
        Path marketplaceServiceFile = productionRoot.resolve(
            "com/saumya/pos/marketplace/MarketplaceEnquiryService.java");
        Path marketplaceControllerFile = productionRoot.resolve(
            "com/saumya/pos/marketplace/MarketplaceEnquiryController.java");
        Path vendorCustomerFile = productionRoot.resolve(
            "com/saumya/pos/customer/VendorCustomerService.java");
        Path vendorCustomerTests = testsRoot.resolve(
            "com/saumya/pos/VendorCustomerServiceTest.java");
        Path marketplaceTests = testsRoot.resolve(
            "com/saumya/pos/MarketplaceEnquiryServiceAuthorizationBoundaryTest.java");
        assertThat(customerAssociationFile).isRegularFile();
        assertThat(marketplaceServiceFile).isRegularFile();
        assertThat(marketplaceControllerFile).isRegularFile();
        assertThat(vendorCustomerFile).isRegularFile();
        assertThat(vendorCustomerTests).isRegularFile();
        assertThat(marketplaceTests).isRegularFile();

        Set<String> productionTypeReferences = new TreeSet<>();
        Set<String> associationCallSites = new TreeSet<>();
        int associationCallCount = 0;
        var callPattern = java.util.regex.Pattern.compile(
            "\\brelationships\\s*\\.\\s*associate\\s*\\(");
        try (var files = Files.walk(productionRoot)) {
            for (Path source : files.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".java")).toList()) {
                String sourceText = Files.readString(source);
                String relative = productionRoot.relativize(source).toString()
                    .replace(java.io.File.separatorChar, '/');
                if (sourceText.contains("VendorCustomerService")) productionTypeReferences.add(relative);
                var calls = callPattern.matcher(sourceText);
                while (calls.find()) {
                    associationCallCount++;
                    associationCallSites.add(relative);
                }
            }
        }
        assertThat(productionTypeReferences).containsExactlyInAnyOrder(
            "com/saumya/pos/checkout/CustomerAssociationService.java",
            "com/saumya/pos/customer/VendorCustomerService.java",
            "com/saumya/pos/marketplace/MarketplaceEnquiryService.java");
        assertThat(associationCallCount)
            .as("the trusted relationship port has exactly two reviewed production calls")
            .isEqualTo(2);
        assertThat(associationCallSites).containsExactlyInAnyOrder(
            "com/saumya/pos/checkout/CustomerAssociationService.java",
            "com/saumya/pos/marketplace/MarketplaceEnquiryService.java");

        String association = Files.readString(customerAssociationFile);
        int approveStart = association.indexOf("public Preview approve(");
        int delegateStart = association.indexOf("private void associateWithVerifiedConsent(", approveStart);
        int associationEnd = association.lastIndexOf("\n}");
        assertThat(approveStart).isGreaterThanOrEqualTo(0);
        assertThat(delegateStart).isGreaterThan(approveStart);
        assertThat(associationEnd).isGreaterThan(delegateStart);
        String approval = association.substring(approveStart, delegateStart);
        String delegation = association.substring(delegateStart, associationEnd);
        assertInSourceOrder(approval,
            "explicit customer consent and owned, open POS draft are checked before the relationship write",
            "if(!consent)",
            "retail.authorizeCustomer(username)",
            "customers.lock(customer)",
            "challenges.locked(tokenHash)",
            "orders.lock(challenge.tenant(),challenge.order())",
            "retail.requireOpenForCustomer(",
            "associateWithVerifiedConsent(",
            "order.associate(customer)");
        assertInSourceOrder(delegation,
            "temporary internal authority is exact and the previous customer context is always restored",
            "var previous=SecurityContextHolder.getContext()",
            "SecurityContextHolder.createEmptyContext()",
            "VendorCustomerService.APPROVAL_PRINCIPAL",
            "VendorCustomerService.APPROVAL_AUTHORITY",
            "SecurityContextHolder.setContext(delegated)",
            "try{",
            "relationships.associate(tenant,customer,consent)",
            "finally{",
            "SecurityContextHolder.setContext(previous)");

        String marketplace = Files.readString(marketplaceServiceFile);
        int submitStart = marketplace.indexOf("public Receipt submit(");
        int submitEnd = marketplace.indexOf("public record CustomerSurvey", submitStart);
        int marketplaceDelegateStart = marketplace.indexOf(
            "private void associateWithVerifiedConsent(", submitStart);
        int hashAddressStart = marketplace.indexOf("private String hashAddress(", marketplaceDelegateStart);
        assertThat(submitStart).isGreaterThanOrEqualTo(0);
        assertThat(submitEnd).isGreaterThan(submitStart);
        assertThat(marketplaceDelegateStart).isGreaterThan(submitStart);
        assertThat(hashAddressStart).isGreaterThan(marketplaceDelegateStart);
        String submit = marketplace.substring(submitStart, submitEnd);
        String marketplaceDelegation = marketplace.substring(marketplaceDelegateStart, hashAddressStart);
        assertInSourceOrder(submit,
            "public intake consent and linked-customer checks precede relationship persistence",
            "if(request==null||!request.consent())",
            "catalogue.activeVendor(slug)",
            "tenants.lockActive(vendor.id())",
            "if(request.linkToAccount())",
            "if(username==null||username.isBlank())",
            "if(!email.equals(username.strip().toLowerCase(Locale.ROOT)))",
            "customers.resolve(username)",
            "customers.lock(customerId)",
            "associateWithVerifiedConsent(vendor.id(),customerId,now)",
            "enquiries.saveAndFlush(");
        assertInSourceOrder(marketplaceDelegation,
            "marketplace linking uses the same exact, temporary system approval and restores caller context",
            "var previous=SecurityContextHolder.getContext()",
            "SecurityContextHolder.createEmptyContext()",
            "VendorCustomerService.APPROVAL_PRINCIPAL",
            "VendorCustomerService.APPROVAL_AUTHORITY",
            "SecurityContextHolder.setContext(delegated)",
            "try {",
            "relationships.associate(tenant,customer,consent,VendorCustomerService.MARKETPLACE_ENQUIRY_CONSENT)",
            "finally {",
            "SecurityContextHolder.setContext(previous)");

        String controller = Files.readString(marketplaceControllerFile);
        int endpointStart = controller.indexOf("@PostMapping(\"/api/v1/marketplace/vendors/{slug}/enquiries\")");
        int endpointEnd = controller.indexOf("\n    }", endpointStart);
        assertThat(endpointStart).isGreaterThanOrEqualTo(0);
        assertThat(endpointEnd).isGreaterThan(endpointStart);
        String endpoint = controller.substring(endpointStart, endpointEnd);
        assertInSourceOrder(endpoint,
            "public enquiry endpoint is anonymous-capable while only forwarding the authenticated Principal when present",
            "@PreAuthorize(\"permitAll()\")",
            "public MarketplaceEnquiryService.Receipt submit(",
            "actor==null?null:actor.getName()");

        String port = Files.readString(vendorCustomerFile);
        int shortOverload = port.indexOf("public void associate(long tenant,long customer,Instant consent){");
        int longOverload = port.indexOf(
            "public void associate(long tenant,long customer,Instant consent,String provenance){");
        int portEnd = port.lastIndexOf("\n}");
        assertThat(shortOverload).isGreaterThanOrEqualTo(0);
        assertThat(longOverload).isGreaterThan(shortOverload);
        assertThat(portEnd).isGreaterThan(longOverload);
        assertThat(port.substring(0, shortOverload))
            .contains("@Transactional(propagation=Propagation.MANDATORY)");
        assertThat(port.substring(shortOverload, longOverload))
            .contains("associate(tenant,customer,consent,\"CUSTOMER_AUTHENTICATED_POS_CONSENT\")");
        assertThat(port.substring(shortOverload, portEnd))
            .contains("@Transactional(propagation=Propagation.MANDATORY)");
        String guardedWrite = port.substring(longOverload, portEnd);
        assertInSourceOrder(guardedWrite,
            "the trusted principal and authority are checked before tenant/customer repository access",
            "SecurityContextHolder.getContext().getAuthentication()",
            "!APPROVAL_PRINCIPAL.equals(actor.getName())",
            "APPROVAL_AUTHORITY.equals(grant.getAuthority())",
            "relationships.existsByTenantAndCustomer(tenant,customer)",
            "relationships.saveAndFlush(");
        assertThat(guardedWrite)
            .contains("MARKETPLACE_ENQUIRY_CONSENT")
            .contains("CUSTOMER_AUTHENTICATED_POS_CONSENT");

        String vendorTests = Files.readString(vendorCustomerTests);
        String denied = referencedTestBody(
            vendorTests, "associationWriteRejectsUntrustedCallersBeforeRepositoryAccess");
        assertThat(denied)
            .contains("service.associate(7,9,Instant.now())",
                "service.associate(7,9,Instant.now(),VendorCustomerService.MARKETPLACE_ENQUIRY_CONSENT)",
                "assertThatThrownBy",
                "assertThat(calls).hasValue(0)");
        String positive = referencedTestBody(
            vendorTests, "repeatedVerifiedConsentDoesNotDuplicateOrQueryAnotherVendorRelationship");
        assertThat(positive)
            .contains("authorizeInternal()",
                "service.associate(7,9,Instant.now())",
                "assertThat(saved.get()).isEqualTo(1)");

        String marketplaceTestSource = Files.readString(marketplaceTests);
        String explicitConsentDenial = referencedTestBody(
            marketplaceTestSource, "publicSubmissionRequiresExplicitSharingConsentBeforeTenantLookup");
        assertThat(explicitConsentDenial)
            .contains("service.submit(",
                "verifyNoInteractions(catalogue,enquiries,customers,relationships,tenants)");
        String linkedPositive = referencedTestBody(
            marketplaceTestSource, "linkedEnquiryUsesExactDelegatedConsentAndRestoresCustomerContext");
        assertThat(linkedPositive)
            .contains("service.submit(\"vendor\", request, \"192.0.2.10\", \"buyer@example.test\")",
                "customers.resolve(\"buyer@example.test\")",
                "verify(customers).lock(919L)",
                "VendorCustomerService.MARKETPLACE_ENQUIRY_CONSENT",
                "assertThat(SecurityContextHolder.getContext()).isSameAs(original)");
    }
    private static void assertInSourceOrder(String source, String description, String... markers) {
        int previous = -1;
        for (String marker : markers) {
            int next = source.indexOf(marker, previous + 1);
            assertThat(next).as("%s; expected '%s' after offset %s", description, marker, previous)
                .isGreaterThan(previous);
            previous = next;
        }
    }



    @Test
    void stockReceivingAndSerialTrackingMethodEvidenceFollowsDenialHelpers() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testsRoot = repositoryRoot.resolve("backend/src/test/java");
        Path catalogFile = testsRoot.resolve(
            "com/saumya/pos/catalog/CatalogProductSerialTrackingPolicyAuthorizationBoundaryTest.java");
        Path stockFile = testsRoot.resolve(
            "com/saumya/pos/inventory/StockReceivingServiceAuthorizationBoundaryTest.java");
        Path runtimeFile = testsRoot.resolve("com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java");
        Path runtimeMatrix = repositoryRoot.resolve("backend/src/test/resources/runtime-authorization-matrix.json");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(catalogFile).isRegularFile();
        assertThat(stockFile).isRegularFile();
        assertThat(runtimeFile).isRegularFile();
        assertThat(runtimeMatrix).isRegularFile();
        assertThat(matrix).isRegularFile();

        String catalog = Files.readString(catalogFile);
        List<String> catalogScenarios = List.of(
            "missingInventoryReceivePermissionIsDeniedBeforeProductLock",
            "foreignTenantIsDeniedBeforeProductLock",
            "foreignBranchIsDeniedBeforeProductLock",
            "mismatchedActorIsDeniedBeforeProductLock",
            "nonVendorActorIsDeniedBeforeProductLockEvenWhenPermissionIsForged");
        for (String scenario : catalogScenarios) {
            String testBody = referencedTestBody(catalog, scenario);
            assertThat(testBody)
                .as("serial-tracking scenario %s must route through the shared denial fixture", scenario)
                .contains("assertDeniedBeforeProductRead(");
        }
        String catalogDenialHelper = referencedTestBody(catalog, "assertDeniedBeforeProductRead");
        assertThat(catalogDenialHelper)
            .contains("service.serialTrackingRequired(",
                "assertThatThrownBy(",
                "verifyNoInteractions(products)");

        String stock = Files.readString(stockFile);
        String receiveTest = referencedTestBody(
            stock, "receiveRejectsCustomerActorsAndForgedTenantBranchOrActorBeforeAnyCollaboratorAccess");
        String listTest = referencedTestBody(
            stock, "listRejectsCustomerActorsAndForgedTenantOrBranchBeforeRepositoryRead");
        String warehouseReceiveTest = referencedTestBody(
            stock, "receiveAtWarehouseRejectsCustomerActorsAndForgedTenantBranchOrActorBeforeAnyCollaboratorAccess");
        assertThat(receiveTest).contains("assertReceiveDenied(", "Set.of(\"INVENTORY_VIEW\")");
        assertThat(listTest).contains("assertListDenied(");
        assertThat(warehouseReceiveTest).contains(
            "assertWarehouseReceiveDenied(", "Set.of(\"CUSTOMER\", \"INVENTORY_RECEIVE\")");

        String receiveHelper = referencedTestBody(stock, "assertReceiveDenied");
        String listHelper = referencedTestBody(stock, "assertListDenied");
        String warehouseReceiveHelper = referencedTestBody(stock, "assertWarehouseReceiveDenied");
        String collaboratorGuard = referencedTestBody(stock, "verifyNoCollaboratorInteractions");
        String denialHelper = referencedTestBody(stock, "assertDenied");
        assertThat(receiveHelper)
            .contains("fixture.service().receive(",
                "assertDenied(",
                "verifyNoCollaboratorInteractions(fixture)");
        assertThat(listHelper)
            .contains("fixture.service().list(",
                "assertDenied(",
                "verifyNoCollaboratorInteractions(fixture)");
        assertThat(warehouseReceiveHelper)
            .contains("fixture.service().receiveAtWarehouse(",
                "assertDenied(",
                "verifyNoCollaboratorInteractions(fixture)");
        assertThat(denialHelper)
            .contains("assertThatThrownBy(",
                ".isEqualTo(403)");
        assertThat(collaboratorGuard)
            .contains("verifyNoInteractions(",
                "fixture.receipts()",
                "fixture.stock()",
                "fixture.trackingPolicy()",
                "fixture.serialAssets()",
                "fixture.jdbc()",
                "fixture.warehouseInventory()");

        List<String> matrixLines = Files.readAllLines(matrix);
        int start = matrixLines.indexOf("## 5. Method-level evidence crosswalk");
        int end = matrixLines.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String catalogRow = matrixLines.subList(start, end).stream()
            .filter(line -> line.startsWith("| `CatalogProductSerialTrackingPolicy#serialTrackingRequired`"))
            .findFirst().orElseThrow();
        String[] catalogCells = catalogRow.split("\\|", -1);
        var catalogAnchorPattern = java.util.regex.Pattern.compile(
            "CatalogProductSerialTrackingPolicyAuthorizationBoundaryTest#([A-Za-z_$][A-Za-z0-9_$]*)");
        var catalogAnchors = catalogAnchorPattern.matcher(catalogCells[4]);
        Set<String> documentedCatalogScenarios = new TreeSet<>();
        while (catalogAnchors.find()) documentedCatalogScenarios.add(catalogAnchors.group(1));
        assertThat(documentedCatalogScenarios).containsExactlyInAnyOrderElementsOf(catalogScenarios);

        List<String> stockRows = matrixLines.subList(start, end).stream()
            .filter(line -> line.startsWith("| `StockReceivingService#"))
            .toList();
        assertThat(stockRows).hasSize(3);
        assertThat(stockRows.stream().anyMatch(line ->
            line.startsWith("| `StockReceivingService#receive`") &&
            line.contains("StockReceivingServiceAuthorizationBoundaryTest#receiveRejectsCustomerActorsAndForgedTenantBranchOrActorBeforeAnyCollaboratorAccess")))
            .isTrue();
        assertThat(stockRows.stream().anyMatch(line ->
            line.startsWith("| `StockReceivingService#list`") &&
            line.contains("StockReceivingServiceAuthorizationBoundaryTest#listRejectsCustomerActorsAndForgedTenantOrBranchBeforeRepositoryRead")))
            .isTrue();
        assertThat(stockRows.stream().anyMatch(line ->
            line.startsWith("| `StockReceivingService#receiveAtWarehouse`") &&
            line.contains("StockReceivingServiceAuthorizationBoundaryTest#receiveAtWarehouseRejectsMissingInventoryPermissionBeforeAnyCollaboratorAccess") &&
            line.contains("StockReceivingServiceAuthorizationBoundaryTest#receiveAtWarehouseRejectsCustomerActorsAndForgedTenantBranchOrActorBeforeAnyCollaboratorAccess")))
            .isTrue();

        String persistedAnchor = "RuntimeAuthorizationPersistedRoleTest#persistedStockReceiptListSelectorsStayInsideAuthenticatedTenantBranchAndProductScope";
        String sameRoleBranchAnchor = "RuntimeAuthorizationPersistedRoleTest#persistedRoleIsBoundToSameTenantBranchAndAssignedRegisterResources";
        String persistedSource = Files.readString(runtimeFile);
        String sameRoleBranchReceipts = referencedTestBody(
            persistedSource, "persistedRoleIsBoundToSameTenantBranchAndAssignedRegisterResources");
        assertThat(sameRoleBranchReceipts).contains(
            "sameRoleBranchAUser", "branchUser", "branchRoleId", "employee_role_assignments",
            "containsExactly(\"INVENTORY_VIEW\", \"POS_VIEW\")",
            "runtime-stock-receipt-branch-a", "runtime-stock-receipt-branch-b",
            "X-Tenant-ID", "X-Branch-ID", "status().isForbidden()",
            "stockReceiptsBeforeDeniedMutation");
        String runtimeMatrixContent = Files.readString(runtimeMatrix);
        assertThat(runtimeMatrixContent).contains(
            "GAP01-STOCK-RECEIPT-BRANCH-A-VIEWER-WRITE-DENIED",
            "GAP01-STOCK-RECEIPT-BRANCH-B-VIEWER-WRITE-DENIED",
            sameRoleBranchAnchor);
        String persistedReceipts = referencedTestBody(persistedSource,"persistedStockReceiptListSelectorsStayInsideAuthenticatedTenantBranchAndProductScope");
        assertThat(persistedReceipts).contains(
            "/api/v1/vendor/inventory/receipts","X-Tenant-ID","X-Branch-ID",
            "totalElements","status().isForbidden()","inventory_receipts");
        String evidenceSet = matrixLines.stream()
            .filter(line -> line.startsWith("| `EVID-061` |")).findFirst().orElseThrow();
        assertThat(evidenceSet).contains(persistedAnchor, sameRoleBranchAnchor,
            "StockReceivingServiceAuthorizationBoundaryTest#receiveAtWarehouseRejectsMissingInventoryPermissionBeforeAnyCollaboratorAccess",
            "StockReceivingServiceAuthorizationBoundaryTest#receiveAtWarehouseRejectsCustomerActorsAndForgedTenantBranchOrActorBeforeAnyCollaboratorAccess");
        String stockListRow = stockRows.stream()
            .filter(line -> line.startsWith("| `StockReceivingService#list`")).findFirst().orElseThrow();
        assertThat(stockListRow).contains(persistedAnchor, sameRoleBranchAnchor);
        String stockReceiveRow = stockRows.stream()
            .filter(line -> line.startsWith("| `StockReceivingService#receive`")).findFirst().orElseThrow();
        assertThat(stockReceiveRow).contains(persistedAnchor);
        assertThat(persistedReceipts).contains(
            "runtime.stock.receipt.receiver@example.test",
            "containsExactly(\"INVENTORY_RECEIVE\")",
            "status().isOk()",
            "tenantAReceiptsBeforeGranted",
            "tenantBReceiptsBeforeGranted",
            "availableAfter");
        List<String> inventoryLines = Files.readAllLines(inventory);
        int inventoryStart = -1;
        int inventoryEnd = -1;
        for (int lineIndex = 0; lineIndex < inventoryLines.size(); lineIndex++) {
            String line = inventoryLines.get(lineIndex);
            if (inventoryStart < 0
                    && line.startsWith("## 9. Complete public business-method inventory")) {
                inventoryStart = lineIndex;
            } else if (inventoryStart >= 0 && line.startsWith("### 9.1")) {
                inventoryEnd = lineIndex;
                break;
            }
        }
        assertThat(inventoryStart).isGreaterThanOrEqualTo(0);
        assertThat(inventoryEnd).isGreaterThan(inventoryStart);
        String stockInventoryRow = inventoryLines.subList(inventoryStart,inventoryEnd).stream()
            .filter(line -> line.startsWith("| StockReceivingService |")).findFirst().orElseThrow();
        assertThat(stockInventoryRow).contains(persistedAnchor, sameRoleBranchAnchor,
            "StockReceivingServiceAuthorizationBoundaryTest#receiveAtWarehouseRejectsCustomerActorsAndForgedTenantBranchOrActorBeforeAnyCollaboratorAccess");

    }


    @Test
    void posServiceMethodEvidencePairsInvocationDenialAndNoSideEffects() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path testFile = testRoot.resolve("com/saumya/pos/PosServiceBoundaryTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(testFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String source = Files.readString(testFile);


        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        var anchorPattern = java.util.regex.Pattern.compile(
            "PosServiceBoundaryTest#([A-Za-z_$][A-Za-z0-9_$]*)");
        var required = new TreeSet<String>();
        int checkedRows = 0;
        for (String line : rows.subList(start, end)) {
            if (!line.startsWith("| `PosService#")) continue;
            String[] cells = line.split("\\|", -1);
            assertThat(cells).hasSizeGreaterThan(6);

            String methodKey = cells[1].trim().replace(String.valueOf((char) 96), "");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#') + 1)
                .replaceFirst(" overload [0-9]+/[0-9]+$", "");
            required.add(methodKey);
            checkedRows++;

            boolean pairedProof = false;
            var anchors = anchorPattern.matcher(cells[4]);
            while (anchors.find()) {
                String testMethod = anchors.group(1);
                String body = referencedTestBody(source, testMethod);
                if (body == null) continue;
                var invocation = java.util.regex.Pattern.compile(
                    "(?<![A-Za-z0-9_$])(?:[A-Za-z_$][A-Za-z0-9_$]*\\s*\\.\\s*)?"
                        + java.util.regex.Pattern.quote(methodName) + "\\s*\\(");
                var methodReference = java.util.regex.Pattern.compile(
                    "::\\s*" + java.util.regex.Pattern.quote(methodName) + "\\b");
                boolean called = invocation.matcher(body).find() || methodReference.matcher(body).find();
                boolean denied = body.contains("assertThatThrownBy(");
                boolean exactForbiddenStatus = body.contains("isEqualTo(403)");
                boolean noJdbcAccess = java.util.regex.Pattern.compile(
                    "verifyNoInteractions\\s*\\(\\s*db\\b").matcher(body).find();
                if (called && denied && exactForbiddenStatus && noJdbcAccess) {
                    pairedProof = true;
                    break;
                }
            }
            assertThat(pairedProof)
                .as("%s needs a linked PosService invocation, exact HTTP 403 assertion and zero JDBC interactions",
                    methodKey)
                .isTrue();
        }

        assertThat(checkedRows).isEqualTo(34);
        assertThat(required).contains(
            "PosService#scope",
            "PosService#authorize",
            "PosService#authorizeCustomer",
            "PosService#requireAssignedRegisterScope",
            "PosService#requireOpenPosScope",
            "PosService#products",
            "PosService#activeSessions",
            "PosService#sessionDetails",
            "PosService#resume",
            "PosService#open",
            "PosService#reopen",
            "PosService#requireOpen",
            "PosService#requireOpenForTender",
            "PosService#requireAssignedSession",
            "PosService#requireOpenForPaymentReview",
            "PosService#requireOpenResourceSession",
            "PosService#requireAssignedResourceSession",
            "PosService#requireOpenForCustomer",
            "PosService#lockOutlet",
            "PosService#lockInventoryOutlet",
            "PosService#allocateReceipt",
            "PosService#allocateReceiptForCustomer",
            "PosService#draftAudit overload 1/2",
            "PosService#draftAudit overload 2/2",
            "PosService#customerDraftAudit",
            "PosService#closeStatus",
            "PosService#close overload 1/3",
            "PosService#close overload 2/3",
            "PosService#close overload 3/3",
            "PosService#pendingVariances",
            "PosService#reviewVariance",
            "PosService#cashMovement",
            "PosService#reconciliation",
            "PosService#reviewDrawer");

        Path persistedTestFile = testRoot.resolve("com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java");
        assertThat(persistedTestFile).isRegularFile();
        String persistedSource = Files.readString(persistedTestFile);
        String persistedBody = referencedTestBody(persistedSource,
            "persistedPosShiftAndDrawerSelectorsStayInsideAssignedTenantBranchAndRegisterResources");
        assertThat(persistedBody).isNotNull();
        assertThat(persistedBody).contains(
            "POS_SESSION_CLOSE", "POS_CASH_IN", "POS_SHIFT_VARIANCE_APPROVE",
            "wrongRegisterReviewer", "unassignedReviewer", "branchReviewer",
            "roleRevoked", "registerRevoked", "status().isForbidden()", "status().isNotFound()",
            "CASH_IN", "expectedCash", "SHIFT_VARIANCE_APPROVE", "CLOSED");
        String posInventoryRow = Files.readAllLines(inventory).stream()
            .filter(line -> line.startsWith("| PosService |")).findFirst().orElseThrow();
        String posEvidenceRow = rows.stream()
            .filter(line -> line.startsWith("| `EVID-074` |")).findFirst().orElseThrow();
        assertThat(posInventoryRow).contains("`RuntimeAuthorizationPersistedRoleTest#persistedPosShiftAndDrawerSelectorsStayInsideAssignedTenantBranchAndRegisterResources`");
        assertThat(posEvidenceRow).contains("`RuntimeAuthorizationPersistedRoleTest#persistedPosShiftAndDrawerSelectorsStayInsideAssignedTenantBranchAndRegisterResources`");
    }



    @Test
    void posServiceDrawerReviewPairsIndependentGrantsWithPersistedRegisterScope() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java/com/saumya/pos");
        Path retailRoot = repositoryRoot.resolve("backend/src/main/java/com/saumya/pos/retail");
        Path boundaryFile = testRoot.resolve("PosServiceBoundaryTest.java");
        Path persistedFile = testRoot.resolve("RuntimeAuthorizationPersistedRoleTest.java");
        Path serviceFile = retailRoot.resolve("PosService.java");
        Path controllerFile = retailRoot.resolve("PosController.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        Path inventoryFile = inventory;
        Path runtimeMatrixFile = repositoryRoot.resolve("backend/src/test/resources/runtime-authorization-matrix.json");
        assertThat(boundaryFile).isRegularFile();
        assertThat(persistedFile).isRegularFile();
        assertThat(serviceFile).isRegularFile();
        assertThat(controllerFile).isRegularFile();
        assertThat(matrix).isRegularFile();
        assertThat(runtimeMatrixFile).isRegularFile();

        String boundary = Files.readString(boundaryFile);
        String missingReportGrant = referencedTestBody(boundary,
            "drawerReviewRequiresReportPermissionBeforeCatalogueOrJdbc");
        assertThat(missingReportGrant).contains(
            "POS_VIEW", "reviewDrawer", "isEqualTo(403)",
            "Missing required permission: POS_REPORT_VIEW", "verifyNoInteractions(db,catalogue)");
        String forgedCustomer = referencedTestBody(boundary,
            "customerCannotReviewDrawerWithForgedVendorGrantsBeforeCatalogueOrJdbc");
        assertThat(forgedCustomer).contains(
            "CUSTOMER", "POS_VIEW", "POS_REPORT_VIEW", "reviewDrawer",
            "isEqualTo(403)", "verifyNoInteractions(db,catalogue)");
        String forgedTenant = referencedTestBody(boundary,
            "drawerReviewRejectsClientSelectedTenantBeforeCatalogueOrJdbc");
        assertThat(forgedTenant).contains(
            "71L", "forgedScope", "reviewDrawer", "isEqualTo(403)",
            "verifyNoInteractions(db,catalogue)");

        String implementation = Files.readString(serviceFile);
        int methodStart = implementation.indexOf("public DrawerReview reviewDrawer(");
        assertThat(methodStart).isGreaterThanOrEqualTo(0);
        int methodEnd = implementation.indexOf("private Reconciliation reconciliationInternal(", methodStart);
        assertThat(methodEnd).isGreaterThan(methodStart);
        String implementationBody = implementation.substring(methodStart, methodEnd);
        assertInSourceOrder(implementationBody,
            "reviewDrawer authorizes both grants before scoped data access",
            "authorize(reviewer,reviewer.cashier(),",
            "catalogue.requirePosStockLocation(reviewer.tenant(),reviewer.branch())",
            "JOIN employee_register_assignments assignment",
            "assignment.register_id=p.register_id",
            "assignment.username=? AND assignment.active=TRUE",
            "WHERE p.tenant_id=? AND p.branch_id=? AND p.id=?",
            "reconciliationInternal(new Scope(reviewer.tenant(),reviewer.branch(),cashier),sessionId)",
            "audit(reviewer,\"SUPERVISOR_DRAWER_VIEW\",sessionId)");

        String controller = Files.readString(controllerFile);
        assertThat(controller).contains(
            "@GetMapping(\"/sessions/{id}/drawer-review\")",
            "@PreAuthorize(\"hasAuthority('POS_VIEW') and hasAuthority('POS_REPORT_VIEW')\")",
            "service.reviewDrawer(service.scope(), id)");

        String persisted = referencedTestBody(Files.readString(persistedFile),
            "persistedPosShiftAndDrawerSelectorsStayInsideAssignedTenantBranchAndRegisterResources");
        assertThat(persisted).contains(
            "POS_REPORT_VIEW", "drawerReviewPath", "wrongRegisterToken",
            "unassignedToken", "branchToken", "roleRevoked", "registerRevoked",
            "SUPERVISOR_DRAWER_VIEW", ".hasSize(3)",
            "status().isNotFound()", "status().isForbidden()", "status().isOk()");

        String tick = String.valueOf((char)96);
        List<String> matrixLines = Files.readAllLines(matrix);
        int start = matrixLines.indexOf("## 5. Method-level evidence crosswalk");
        int end = matrixLines.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String methodRow = matrixLines.subList(start,end).stream()
            .filter(line -> line.startsWith("| " + tick + "PosService#reviewDrawer" + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing PosService#reviewDrawer crosswalk"));
        String gate = "ServiceBoundaryMethodInventoryTest#posServiceDrawerReviewPairsIndependentGrantsWithPersistedRegisterScope";
        assertThat(methodRow).contains(
            "PosServiceBoundaryTest#drawerReviewRequiresReportPermissionBeforeCatalogueOrJdbc",
            "PosServiceBoundaryTest#customerCannotReviewDrawerWithForgedVendorGrantsBeforeCatalogueOrJdbc",
            "RuntimeAuthorizationPersistedRoleTest#persistedPosShiftAndDrawerSelectorsStayInsideAssignedTenantBranchAndRegisterResources",
            gate, "DIRECT DENIAL");
        String evidenceRow = matrixLines.stream()
            .filter(line -> line.startsWith("| " + tick + "EVID-074" + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-074"));
        assertThat(evidenceRow).contains(
            "PosServiceBoundaryTest#drawerReviewRequiresReportPermissionBeforeCatalogueOrJdbc",
            "RuntimeAuthorizationPersistedRoleTest#persistedPosShiftAndDrawerSelectorsStayInsideAssignedTenantBranchAndRegisterResources",
            gate);
        String selectorRow = matrixLines.stream().filter(line -> line.startsWith("| 88 |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing persisted drawer-review selector row 88"));
        assertThat(selectorRow).contains(
            "GAP01-POS-DRAWER-REVIEW-ASSIGNED-200",
            "GAP01-POS-DRAWER-REVIEW-WRONG-REGISTER-404",
            "GAP01-POS-DRAWER-REVIEW-ROLE-REVOKED-403",
            "GAP01-POS-DRAWER-REVIEW-REGISTER-RESTORED-200");

        String component = Files.readAllLines(inventoryFile).stream()
            .filter(line -> line.startsWith("| PosService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing PosService inventory row"));
        assertThat(component).contains(gate,
            "PosServiceBoundaryTest#drawerReviewRequiresReportPermissionBeforeCatalogueOrJdbc",
            "RuntimeAuthorizationPersistedRoleTest#persistedPosShiftAndDrawerSelectorsStayInsideAssignedTenantBranchAndRegisterResources");

        String runtimeMatrix = Files.readString(runtimeMatrixFile);
        assertThat(runtimeMatrix).contains(
            "\"PosController#reviewDrawer\"",
            "RuntimeAuthorizationPersistedRoleTest#persistedPosShiftAndDrawerSelectorsStayInsideAssignedTenantBranchAndRegisterResources");
    }

    @Test
    void vendorRoleServiceMethodEvidencePairsIdentityDenialAndNoSideEffects() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path testFile = testRoot.resolve(
            "com/saumya/pos/VendorRoleServiceAuthorizationBoundaryTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(testFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String source = Files.readString(testFile);
        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        var anchorPattern = java.util.regex.Pattern.compile(
            "VendorRoleServiceAuthorizationBoundaryTest#([A-Za-z_$][A-Za-z0-9_$]*)");
        var required = new TreeSet<String>();
        int checkedRows = 0;
        for (String line : rows.subList(start, end)) {
            if (!line.startsWith("| `VendorRoleService#")) continue;
            String[] cells = line.split("\\|", -1);
            assertThat(cells).hasSizeGreaterThan(6);
            String methodKey = cells[1].trim().replace(String.valueOf((char) 96), "");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#') + 1);
            required.add(methodKey);
            checkedRows++;

            boolean pairedProof = false;
            var anchors = anchorPattern.matcher(cells[4]);
            while (anchors.find()) {
                String testMethod = anchors.group(1);
                String body = referencedTestBody(source, testMethod);
                if (body == null) continue;
                var invocation = java.util.regex.Pattern.compile(
                    "(?<![A-Za-z0-9_$])(?:[A-Za-z_$][A-Za-z0-9_$]*\\s*\\.\\s*)?"
                        + java.util.regex.Pattern.quote(methodName) + "\\s*\\(");
                boolean called = invocation.matcher(body).find();
                boolean denied = body.contains("denied(");
                boolean untouched = body.contains("verifyNoInteractions(db, invitations, memberships)");
                if (called && denied && untouched) {
                    pairedProof = true;
                    break;
                }
            }
            assertThat(pairedProof)
                .as("%s needs a linked VendorRoleService invocation, the shared 403 denial helper, and no JDBC/invitation/membership interactions",
                    methodKey)
                .isTrue();
        }

        assertThat(checkedRows).isEqualTo(20);
        assertThat(required).contains(
            "VendorRoleService#roles",
            "VendorRoleService#delegablePermissions",
            "VendorRoleService#role",
            "VendorRoleService#create",
            "VendorRoleService#applyTemplate",
            "VendorRoleService#update",
            "VendorRoleService#deactivate",
            "VendorRoleService#employeeBranches",
            "VendorRoleService#employees",
            "VendorRoleService#createEmployee",
            "VendorRoleService#assignRoles",
            "VendorRoleService#assignRegisters",
            "VendorRoleService#updateBranch",
            "VendorRoleService#reactivateEmployee",
            "VendorRoleService#disableEmployee",
            "VendorRoleService#employeeAccessHistory",
            "VendorRoleService#roleAccessHistory",
            "VendorRoleService#invitationStatus",
            "VendorRoleService#resendEmployeeInvitation",
            "VendorRoleService#effectivePermissions");

        Path provisioningFile = testRoot.resolve(
            "com/saumya/pos/membership/VendorRoleServiceProvisioningTest.java");
        assertThat(provisioningFile).isRegularFile();
        String provisioning = Files.readString(provisioningFile);
        String createEmployeeGrants = referencedTestBody(provisioning,
            "createEmployeeRequiresUserCreateAndRoleAssignIndependentlyBeforeLookupOrInvitation");
        String reactivateEmployeeGrants = referencedTestBody(provisioning,
            "reactivateEmployeeRequiresUserUpdateAndRoleAssignIndependentlyBeforeTenantOrEmployeeReads");
        assertThat(createEmployeeGrants).contains(
            "service.createEmployee(", "java.util.Set.of(\"ROLE_ASSIGN\")",
            "java.util.Set.of(\"USER_CREATE\")", "getStatusCode().value()).isEqualTo(403)",
            "verifyNoInteractions(db,invitations,memberships)");
        assertThat(reactivateEmployeeGrants).contains(
            "service.reactivateEmployee(", "java.util.Set.of(\"ROLE_ASSIGN\")",
            "java.util.Set.of(\"USER_UPDATE\")", "getStatusCode().value()).isEqualTo(403)",
            "verifyNoInteractions(db,invitations,memberships)");

        String mutationGrantEvidence = referencedTestBody(provisioning,
            "employeeAndAssignmentMutationsRequireTheirSpecificGrantBeforeAnyTenantOrResourceRead");
        assertThat(mutationGrantEvidence).contains(
            "service.assignRoles(", "service.assignRegisters(", "service.updateBranch(", "service.disableEmployee(",
            "java.util.Set.of(\"USER_UPDATE\")", "java.util.Set.of(\"ROLE_ASSIGN\")",
            "missing ROLE_ASSIGN", "missing USER_UPDATE", "missing USER_DISABLE",
            "getStatusCode().value()).isEqualTo(403)", "verifyNoInteractions(db,invitations,memberships)");
        String mutationGrantAnchor = "VendorRoleServiceProvisioningTest#employeeAndAssignmentMutationsRequireTheirSpecificGrantBeforeAnyTenantOrResourceRead";
        for (String methodName : List.of("assignRoles", "assignRegisters", "updateBranch", "disableEmployee")) {
            String methodRow = rows.stream()
                .filter(line -> line.startsWith("| `VendorRoleService#" + methodName + "` |"))
                .findFirst().orElseThrow(() -> new AssertionError("Missing VendorRoleService#" + methodName));
            assertThat(methodRow).contains(mutationGrantAnchor, "INDEPENDENT METHOD GRANT DENIAL");
        }

        String createAnchor = "VendorRoleServiceProvisioningTest#createEmployeeRequiresUserCreateAndRoleAssignIndependentlyBeforeLookupOrInvitation";
        String reactivateAnchor = "VendorRoleServiceProvisioningTest#reactivateEmployeeRequiresUserUpdateAndRoleAssignIndependentlyBeforeTenantOrEmployeeReads";
        String methodGateAnchor = "ServiceBoundaryMethodInventoryTest#vendorRoleServiceMethodEvidencePairsIdentityDenialAndNoSideEffects";
        for (String methodName : List.of("createEmployee", "reactivateEmployee")) {
            String methodRow = rows.stream()
                .filter(line -> line.startsWith("| `VendorRoleService#" + methodName + "` |"))
                .findFirst().orElseThrow(() -> new AssertionError("Missing VendorRoleService#" + methodName));
            assertThat(methodRow).contains(createAnchor, reactivateAnchor, methodGateAnchor, "INDEPENDENT GRANT PAIR");
        }
        String evidenceRow = rows.stream()
            .filter(line -> line.startsWith("| `EVID-065` |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-065"));
        assertThat(evidenceRow).contains(createAnchor, reactivateAnchor, methodGateAnchor);
        String employeeBranchPositiveGrantAnchor =
            "VendorRoleServiceProvisioningTest#employeeBranchDirectoryAcceptsEachAlternativeEmployeeAdminGrantAndStaysTenantScoped";
        assertThat(evidenceRow).contains(employeeBranchPositiveGrantAnchor);
        assertThat(evidenceRow).contains(mutationGrantAnchor,
            "RuntimeAuthorizationPersistedRoleTest#persistedVendorEmployeeBranchTransferRebindsSameBearerAndInvalidatesOldBranchResources");

        Path persistedRuntimeFile = testRoot.resolve(
            "com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java");
        assertThat(persistedRuntimeFile).isRegularFile();
        String persistedRuntime = Files.readString(persistedRuntimeFile);
        String branchTransfer = referencedTestBody(persistedRuntime,
            "persistedVendorEmployeeBranchTransferRebindsSameBearerAndInvalidatesOldBranchResources");
        assertThat(branchTransfer).contains(
            "MockMvcRequestBuilders.patch(", "/api/v1/vendor/employees/",
            "View-only actor cannot change branch", "Approved employee branch transfer",
            "status().isForbidden()", "status().isOk()",
            "/api/v1/vendor/inventory/warehouses", "X-Tenant-ID", "X-Branch-ID",
            "INSERT INTO pos_stock_locations", "entityManager.clear()", "REGISTER_ASSIGNMENT_REVOKED_ON_BRANCH_CHANGE",
            "REGISTER_ASSIGNMENT_REVOKED_ON_BRANCH_CHANGE");
        String branchTransferAnchor = "RuntimeAuthorizationPersistedRoleTest#persistedVendorEmployeeBranchTransferRebindsSameBearerAndInvalidatesOldBranchResources";
        String updateBranchRow = rows.stream()
            .filter(line -> line.startsWith("| `VendorRoleService#updateBranch` |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing VendorRoleService#updateBranch"));
        assertThat(updateBranchRow).contains(branchTransferAnchor, "PERSISTED BRANCH TRANSFER");
        String evidenceWithBranchTransfer = rows.stream()
            .filter(line -> line.startsWith("| `EVID-065` |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-065"));
        assertThat(evidenceWithBranchTransfer).contains(branchTransferAnchor);

        String employeeBranchSelectorAnchor =
            "RuntimeAuthorizationPersistedRoleTest#persistedEmployeeBranchDirectoryHonoursAlternativeGrantsAndTenantScope";
        String employeeBranchMethodRow = rows.stream()
            .filter(line -> line.startsWith("| `VendorRoleService#employeeBranches` |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing VendorRoleService#employeeBranches"));
        assertThat(employeeBranchMethodRow).contains(employeeBranchSelectorAnchor,
            "PERSISTED ALTERNATIVE-GRANT SELECTOR");
        String evidenceWithEmployeeBranchSelector = rows.stream()
            .filter(line -> line.startsWith("| `EVID-065` |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-065"));
        assertThat(evidenceWithEmployeeBranchSelector).contains(employeeBranchSelectorAnchor);

        String roleAdministrationGrants = referencedTestBody(provisioning,
            "roleAdministrationMethodsRequireTheirSpecificGrantsBeforeAnyRoleOrTenantRead");
        assertThat(roleAdministrationGrants).contains(
            "service.roles()", "service.role(41L)", "service.delegablePermissions()",
            "service.create(", "service.applyTemplate(", "service.update(", "service.deactivate(",
            "java.util.Set.of(\"ROLE_CREATE\")", "java.util.Set.of(\"ROLE_VIEW\")",
            "java.util.Set.of(\"USER_VIEW\")", "missing ROLE_CREATE", "missing ROLE_UPDATE",
            "getStatusCode().value()).isEqualTo(403)", "verifyNoInteractions(db,invitations,memberships)");
        String roleAdministrationGrantAnchor = "VendorRoleServiceProvisioningTest#roleAdministrationMethodsRequireTheirSpecificGrantsBeforeAnyRoleOrTenantRead";
        for (String methodName : List.of("roles", "role", "delegablePermissions", "create",
                "applyTemplate", "update", "deactivate")) {
            String methodRow = rows.stream()
                .filter(line -> line.startsWith("| `VendorRoleService#" + methodName + "` |"))
                .findFirst().orElseThrow(() -> new AssertionError("Missing VendorRoleService#" + methodName));
            assertThat(methodRow).contains(roleAdministrationGrantAnchor, "INDEPENDENT METHOD GRANT DENIAL");
        }


        String employeeBranchGrant = referencedTestBody(provisioning,
            "employeeBranchDirectoryRejectsActorsWithoutEmployeeAdministrationPermission");
        assertThat(employeeBranchGrant).contains(
            "service::employeeBranches", "java.util.Set.of(\"ROLE_VIEW\")",
            "HttpStatus.FORBIDDEN", "verifyNoInteractions(db,invitations,memberships)");
        String employeeBranchPositiveGrant = referencedTestBody(provisioning,
            "employeeBranchDirectoryAcceptsEachAlternativeEmployeeAdminGrantAndStaysTenantScoped");
        Path vendorRoleServiceFile = repositoryRoot.resolve(
            "backend/src/main/java/com/saumya/pos/membership/VendorRoleService.java");
        assertThat(vendorRoleServiceFile).isRegularFile();
        String vendorRoleServiceSource = Files.readString(vendorRoleServiceFile);
        assertThat(vendorRoleServiceSource).contains(
            "c.hasAnyPermission(\"USER_VIEW\",\"USER_CREATE\",\"USER_UPDATE\")",
            "SELECT id,name FROM branches WHERE tenant_id=? ORDER BY name,id");

        assertThat(employeeBranchPositiveGrant).contains(
            "List.of(\"USER_VIEW\", \"USER_CREATE\", \"USER_UPDATE\")",
            "java.util.Set.of(permission)",
            "service.employeeBranches()",
            "startsWith(\"SELECT id,name FROM branches\")",
            "eq(7L)",
            "verifyNoMoreInteractions(db)",
            "verifyNoInteractions(invitations, memberships)");

        String employeeBranchSelector = referencedTestBody(persistedRuntime,
            "persistedEmployeeBranchDirectoryHonoursAlternativeGrantsAndTenantScope");
        assertThat(employeeBranchSelector).contains(
            "USER_VIEW", "USER_CREATE", "USER_UPDATE", "ROLE_VIEW",
            "/api/v1/vendor/employees/branches", "X-Tenant-ID", "X-Branch-ID",
            "status().isForbidden()", "status().isOk()", "91001L", "91003L", "91002",
            "/api/v1/vendor/employees", "runtime.directory.samebranch@example.test",
            "runtime.directory.foreign@example.test", "doesNotContain(foreignTenantEmployee)");
        String employeeListMethodRow = rows.stream()
            .filter(line -> line.startsWith("| `VendorRoleService#employees` |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing VendorRoleService#employees"));
        assertThat(employeeListMethodRow).contains(employeeBranchSelectorAnchor,
            "PERSISTED USER_VIEW-ONLY TENANT-BOUND EMPLOYEE LIST SELECTOR");

        String employeeReadGrants = referencedTestBody(provisioning,
            "employeeReadAndInvitationMethodsRequireTheirSpecificGrantsBeforeAnyEmployeeOrAuditRead");
        assertThat(employeeReadGrants).contains(
            "service.employees()", "service.employeeAccessHistory(", "service.invitationStatus(",
            "service.effectivePermissions(", "service.roleAccessHistory(", "service.resendEmployeeInvitation(",
            "java.util.Set.of(\"USER_UPDATE\")", "java.util.Set.of(\"USER_CREATE\")",
            "java.util.Set.of(\"ROLE_ASSIGN\")", "missing USER_CREATE", "missing ROLE_ASSIGN",
            "getStatusCode().value()).isEqualTo(403)", "verifyNoInteractions(db,invitations,memberships)");
        String employeeBranchAnchor =
            "VendorRoleServiceProvisioningTest#employeeBranchDirectoryRejectsActorsWithoutEmployeeAdministrationPermission";
        String employeeReadAnchor =
            "VendorRoleServiceProvisioningTest#employeeReadAndInvitationMethodsRequireTheirSpecificGrantsBeforeAnyEmployeeOrAuditRead";
        String[] employeeGrantMethods = {
            "employeeBranches", "employees", "employeeAccessHistory", "roleAccessHistory",
            "invitationStatus", "resendEmployeeInvitation", "effectivePermissions"
        };
        for (String methodName : employeeGrantMethods) {
            String methodRow = rows.stream()
                .filter(line -> line.startsWith("| `VendorRoleService#" + methodName + "` |"))
                .findFirst().orElseThrow(() -> new AssertionError("Missing VendorRoleService#" + methodName));
            if (methodName.equals("employeeBranches")) {
                assertThat(methodRow).contains(employeeBranchAnchor, employeeBranchPositiveGrantAnchor,
                    "ALTERNATIVE EMPLOYEE ADMIN GRANT");
            } else {
                assertThat(methodRow).contains(employeeReadAnchor, "INDEPENDENT METHOD GRANT DENIAL");
            }
        }

        String roleAssignmentPeer = referencedTestBody(persistedRuntime,
            "removingPersistedRoleAssignmentImmediatelyRemovesEffectivePermission");
        assertThat(roleAssignmentPeer).contains(
            "bearerToken(peer, peerPassword)", "same-tenant, same-branch peer",
            "/api/v1/vendor/roles", "status().isForbidden()", "status().isOk()",
            "employee_role_assignments", "rolePermissionsBefore", "finally");
        String rolesPeerRow = rows.stream()
            .filter(line -> line.startsWith("| `VendorRoleService#roles` |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing VendorRoleService#roles"));
        String peerAssignmentAnchor =
            "RuntimeAuthorizationPersistedRoleTest#removingPersistedRoleAssignmentImmediatelyRemovesEffectivePermission";
        assertThat(rolesPeerRow).contains(peerAssignmentAnchor, "PERSISTED SAME-ROLE PEER CONTINUITY");
        String evidenceWithPeerAssignment = rows.stream()
            .filter(line -> line.startsWith("| `EVID-065` |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-065"));
        assertThat(evidenceWithPeerAssignment).contains(peerAssignmentAnchor);

        String denialHelper = referencedTestBody(source, "denied");
        assertThat(denialHelper)
            .contains("assertThatThrownBy(call)",
                ".hasFieldOrPropertyWithValue(\"status\", HttpStatus.FORBIDDEN)");
    }


    @Test
    void cartServiceMethodEvidencePairsVendorAndCustomerDenialBeforeCollaborators() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path testFile = testRoot.resolve(
            "com/saumya/pos/CartServiceAuthorizationBoundaryTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(testFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String source = Files.readString(testFile);
        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        String vendorDenial = referencedTestBody(
            source, "everyPublicCartMethodRejectsVendorBeforeCustomerOrCartDataAccess");
        String customerMismatch = referencedTestBody(
            source, "everyPublicCartMethodBindsCustomerIdToAuthenticatedCustomerBeforeAnyCartAccess");
        assertThat(vendorDenial)
            .contains("denied(",
                "verifyNoInteractions(carts,items,customers,catalogue,stock,pricing)");
        assertThat(customerMismatch)
            .contains("unavailable(",
                "verifyNoInteractions(carts,items,catalogue,stock,pricing,packageItems,solarPackages,entitlements)",
                "verifyNoMoreInteractions(customers)");

        String deniedHelper = referencedTestBody(source, "denied");
        String unavailableHelper = referencedTestBody(source, "unavailable");
        assertThat(deniedHelper)
            .contains("assertThatThrownBy(call)",
                "hasFieldOrPropertyWithValue(\"status\",HttpStatus.FORBIDDEN)");
        assertThat(unavailableHelper)
            .contains("assertThatThrownBy(call)",
                "e.getStatusCode()",
                "HttpStatus.NOT_FOUND");

        var requiredTestMethods = Set.of(
            "everyPublicCartMethodRejectsVendorBeforeCustomerOrCartDataAccess",
            "everyPublicCartMethodBindsCustomerIdToAuthenticatedCustomerBeforeAnyCartAccess");
        int checkedRows = 0;
        var required = new TreeSet<String>();
        for (String line : rows.subList(start, end)) {
            if (!line.startsWith("| `CartService#")) continue;
            String[] cells = line.split("\\|", -1);
            assertThat(cells).hasSizeGreaterThan(6);

            String methodKey = cells[1].trim().replace(String.valueOf((char) 96), "");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#') + 1)
                .replaceFirst(" overload [0-9]+/[0-9]+$", "");
            required.add(methodKey);
            checkedRows++;

            boolean vendorCalled = invocationOrReference(vendorDenial, methodName);
            boolean customerCalled = invocationOrReference(customerMismatch, methodName);
            assertThat(vendorCalled)
                .as("%s must be invoked in the linked vendor-actor 403 test", methodKey)
                .isTrue();
            assertThat(customerCalled)
                .as("%s must be invoked in the linked mismatched-customer 404 test", methodKey)
                .isTrue();

            var anchors = java.util.regex.Pattern.compile(
                "CartServiceAuthorizationBoundaryTest#([A-Za-z_$][A-Za-z0-9_$]*)")
                .matcher(cells[4]);
            Set<String> linkedTests = new TreeSet<>();
            while (anchors.find()) linkedTests.add(anchors.group(1));
            assertThat(linkedTests).containsAll(requiredTestMethods);
        }

        assertThat(checkedRows).isEqualTo(11);
        assertThat(required).contains(
            "CartService#cart",
            "CartService#put",
            "CartService#putPackage",
            "CartService#remove",
            "CartService#removePackage",
            "CartService#packageItemsForCheckout",
            "CartService#quote",
            "CartService#archivePurchased overload 1/2",
            "CartService#archivePurchased overload 2/2",
            "CartService#history",
            "CartService#restore");
    }

    @Test
    void returnServiceMethodEvidencePairsAllPublicMethodsWithDenialBeforeSideEffects() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path testFile = testRoot.resolve(
            "com/saumya/pos/returns/ReturnServiceAuthorizationBoundaryTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(testFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String source = Files.readString(testFile);
        String denial = referencedTestBody(
            source, "everyPublicReturnEntryPointDeniesBeforeRepositoryAndInventoryAccess");
        String denialHelper = referencedTestBody(source, "assertDenied");
        String eligibilityDenial = referencedTestBody(
            source, "eligibilityRequiresReturnViewAndCreatePermissionsIndependentlyBeforeScopeOrSaleRead");
        String createDenial = referencedTestBody(
            source, "createRequiresReturnViewAndCreatePermissionsIndependentlyBeforeAnyWrite");
        String reviewDenial = referencedTestBody(
            source, "reviewRequiresReturnViewAndApprovePermissionsIndependentlyBeforeResourceRead");
        String inspectDenial = referencedTestBody(
            source, "inspectRequiresReturnViewAndInspectPermissionsIndependentlyBeforeInventoryWrite");
        String getDenial = referencedTestBody(
            source, "getRequiresPosAndReturnViewPermissionsIndependentlyBeforeResourceRead");
        int permissionsWithoutStart = source.indexOf("private static Set<String> withoutPermission(");
        int fixtureStart = source.indexOf("private static BoundaryFixture fixture(", permissionsWithoutStart);
        assertThat(permissionsWithoutStart).isGreaterThanOrEqualTo(0);
        assertThat(fixtureStart).isGreaterThan(permissionsWithoutStart);
        String permissionsWithout = source.substring(permissionsWithoutStart, fixtureStart);
        String noCollaboratorAccess = referencedTestBody(source, "verifyNoCollaboratorInteractions");
        assertThat(denial)
            .contains("assertDenied(",
                "verifyNoInteractions(cases, items, events, sales, stock)");
        assertThat(denialHelper)
            .contains("assertThatThrownBy(operation)", "HttpStatus.FORBIDDEN");
        assertThat(permissionsWithout).contains("POS_RETURN_VIEW", "POS_RETURN_CREATE");
        assertThat(eligibilityDenial).contains(
            "fixture.service().eligibility(", "withoutPermission(missing)",
            "fixture.verifyNoCollaboratorInteractions()");
        assertThat(createDenial).contains(
            "fixture.service().create(", "withoutPermission(missing)",
            "fixture.verifyNoCollaboratorInteractions()");
        assertThat(reviewDenial).contains(
            "fixture.service().review(", "withoutPermission(grants, missing)",
            "POS_RETURN_APPROVE", "fixture.verifyNoCollaboratorInteractions()");
        assertThat(inspectDenial).contains(
            "fixture.service().inspect(", "withoutPermission(grants, missing)",
            "POS_RETURN_INSPECT", "fixture.verifyNoCollaboratorInteractions()");
        assertThat(getDenial).contains(
            "fixture.service().get(", "withoutPermission(grants, missing)",
            "POS_VIEW", "POS_RETURN_VIEW", "fixture.verifyNoCollaboratorInteractions()");
        assertThat(noCollaboratorAccess).contains(
            "verifyNoInteractions(cases, items, events, sales, stock, catalogue, jdbc, rules)");

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        var required = new TreeSet<String>();
        int checkedRows = 0;
        for (String line : rows.subList(start, end)) {
            if (!line.startsWith("| `ReturnService#")) continue;
            String[] cells = line.split("\\|", -1);
            assertThat(cells).hasSizeGreaterThan(6);
            String methodKey = cells[1].trim().replace(String.valueOf((char) 96), "");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#') + 1);
            String classification = cells[5].trim().replace(String.valueOf((char) 96), "");
            assertThat(classification).startsWith("DIRECT");
            assertThat(cells[4])
                .contains("ReturnServiceAuthorizationBoundaryTest#everyPublicReturnEntryPointDeniesBeforeRepositoryAndInventoryAccess");
            if (methodKey.equals("ReturnService#eligibility")) {
                assertThat(cells[4]).contains(
                    "ReturnServiceAuthorizationBoundaryTest#eligibilityRequiresReturnViewAndCreatePermissionsIndependentlyBeforeScopeOrSaleRead",
                    "ServiceBoundaryMethodInventoryTest#returnServiceMethodEvidencePairsAllPublicMethodsWithDenialBeforeSideEffects");
            }
            if (methodKey.equals("ReturnService#create")) {
                assertThat(cells[4]).contains(
                    "ReturnServiceAuthorizationBoundaryTest#createRequiresReturnViewAndCreatePermissionsIndependentlyBeforeAnyWrite",
                    "ServiceBoundaryMethodInventoryTest#returnServiceMethodEvidencePairsAllPublicMethodsWithDenialBeforeSideEffects");
            }
            if (methodKey.equals("ReturnService#review")) {
                assertThat(cells[4]).contains(
                    "ReturnServiceAuthorizationBoundaryTest#reviewRequiresReturnViewAndApprovePermissionsIndependentlyBeforeResourceRead");
            }
            if (methodKey.equals("ReturnService#inspect")) {
                assertThat(cells[4]).contains(
                    "ReturnServiceAuthorizationBoundaryTest#inspectRequiresReturnViewAndInspectPermissionsIndependentlyBeforeInventoryWrite");
            }
            if (methodKey.equals("ReturnService#get")) {
                assertThat(cells[4]).contains(
                    "ReturnServiceAuthorizationBoundaryTest#getRequiresPosAndReturnViewPermissionsIndependentlyBeforeResourceRead");
            }
            assertThat(invocationOrReference(denial, methodName))
                .as("%s must be directly invoked by its linked 403/no-side-effect test", methodKey)
                .isTrue();
            required.add(methodKey);
            checkedRows++;
        }

        assertThat(checkedRows).isEqualTo(5);
        assertThat(required).containsExactlyInAnyOrder(
            "ReturnService#eligibility",
            "ReturnService#create",
            "ReturnService#review",
            "ReturnService#inspect",
            "ReturnService#get");
    }


    @Test
    void cashRefundServiceMethodEvidenceMatchesPermissionAndRegisterDenials() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path testFile = testRoot.resolve(
            "com/saumya/pos/returns/CashRefundServiceAuthorizationBoundaryTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(testFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String source = Files.readString(testFile);
        String permissionDenial = referencedTestBody(
            source, "everyPublicRefundEntryPointDeniesMissingPermissionBeforePersistenceOrAudit");
        String registerDenial = referencedTestBody(
            source, "assignedRegisterDenialStopsAllRefundReadAndCopyMethodsBeforePersistenceOrAudit");
        String independentWritePermissions = referencedTestBody(
            source, "quoteAndPayRequireEveryRefundPermissionIndependentlyBeforePersistence");
        String independentReadPermissions = referencedTestBody(
            source, "refundReadsRequireViewAndCopiesRequirePrintIndependentlyBeforeAnyReadOrAudit");
        String denialHelper = referencedTestBody(source, "assertDenied");
        String noCollaboratorAccess =
            "verifyNoInteractions(refunds, amounts, returns, returnedItems, events, sales, allocation, rules)";
        assertThat(permissionDenial).contains("assertDenied(", noCollaboratorAccess);
        assertThat(registerDenial).contains("assertDenied(", noCollaboratorAccess);
        assertThat(independentWritePermissions).contains(
            "withoutPermission(required, missing)", "POS_VIEW", "POS_REFUND_VIEW",
            "POS_REFUND_APPROVE", "POS_REFUND_CASH_RECORD",
            "assertDenied(", "verifyNoCollaborators(boundary)");
        assertThat(independentReadPermissions).contains(
            "withoutPermission(viewGrants, missing)",
            "withoutPermission(copyGrants, \"POS_REFUND_PRINT\")",
            "POS_REFUND_PRINT", "boundary.service().get(", "boundary.service().byReturn(",
            "boundary.service().list(", "boundary.service().copy(",
            "assertDenied(", "verifyNoCollaborators(boundary)");
        assertThat(referencedTestBody(source, "verifyNoCollaborators"))
            .contains("verifyNoInteractions(");
        assertThat(denialHelper).contains("assertThatThrownBy(operation)", "HttpStatus.FORBIDDEN");

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        var required = new TreeSet<String>();
        int checkedRows = 0;
        for (String line : rows.subList(start, end)) {
            if (!line.startsWith("| `CashRefundService#")) continue;
            String[] cells = line.split("\\|", -1);
            assertThat(cells).hasSizeGreaterThan(6);
            String methodKey = cells[1].trim().replace(String.valueOf((char) 96), "");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#') + 1);
            String classification = cells[5].trim().replace(String.valueOf((char) 96), "");
            assertThat(classification).contains("DIRECT DENIAL");
            assertThat(cells[4])
                .contains("CashRefundServiceAuthorizationBoundaryTest#everyPublicRefundEntryPointDeniesMissingPermissionBeforePersistenceOrAudit");
            assertThat(invocationOrReference(permissionDenial, methodName))
                .as("%s must be invoked by its linked permission-denial test", methodKey)
                .isTrue();
            if (Set.of("quote", "pay").contains(methodName)) {
                assertThat(cells[4]).contains(
                    "CashRefundServiceAuthorizationBoundaryTest#quoteAndPayRequireEveryRefundPermissionIndependentlyBeforePersistence");
                assertThat(invocationOrReference(independentWritePermissions, methodName))
                    .as("%s must have independent missing-grant probes", methodKey)
                    .isTrue();
            }
            if (Set.of("get", "byReturn", "list", "copy").contains(methodName)) {
                assertThat(cells[4]).contains(
                    "CashRefundServiceAuthorizationBoundaryTest#refundReadsRequireViewAndCopiesRequirePrintIndependentlyBeforeAnyReadOrAudit");
                assertThat(invocationOrReference(independentReadPermissions, methodName))
                    .as("%s must have independent view/print missing-grant probes", methodKey)
                    .isTrue();
                assertThat(cells[4])
                    .contains("CashRefundServiceAuthorizationBoundaryTest#assignedRegisterDenialStopsAllRefundReadAndCopyMethodsBeforePersistenceOrAudit");
                assertThat(invocationOrReference(registerDenial, methodName))
                    .as("%s must also be invoked by its linked register-denial test", methodKey)
                    .isTrue();
            }
            required.add(methodKey);
            checkedRows++;
        }

        assertThat(checkedRows).isEqualTo(6);
        assertThat(required).containsExactlyInAnyOrder(
            "CashRefundService#quote",
            "CashRefundService#pay",
            "CashRefundService#get",
            "CashRefundService#byReturn",
            "CashRefundService#list",
            "CashRefundService#copy");
    }


    @Test
    void customerProfileServiceMethodsPairIdentityAndActorDenialsBeforeRepositoryAccess() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path testFile = testRoot.resolve(
            "com/saumya/pos/identity/CustomerProfileServiceAuthorizationBoundaryTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(testFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String source = Files.readString(testFile);
        String identityDenial = referencedTestBody(
            source, "mismatchedAuthenticatedCustomerCannotReadOrUpdateAnotherUsernameBeforeRepositoryAccess");
        String vendorDenial = referencedTestBody(
            source, "vendorActorCannotReadOrUpdateCustomerProfileBeforeRepositoryAccess");
        String denialHelper = referencedTestBody(source, "assertForbidden");

        assertThat(identityDenial)
            .contains("profiles.read(\"attacker\")", "profiles.update(",
                "assertForbidden", "verifyNoInteractions(customers)");
        assertThat(vendorDenial)
            .contains("profiles.read(\"vendor-operator\")",
                "profiles.update(", "assertForbidden", "verifyNoInteractions(customers)");
        assertThat(denialHelper)
            .contains("assertThatThrownBy(operation)", ".isEqualTo(403)");

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        var required = new TreeSet<String>();
        int checkedRows = 0;
        for (String line : rows.subList(start, end)) {
            if (!line.startsWith("| `CustomerProfileService#")) continue;
            String[] cells = line.split("\\|", -1);
            assertThat(cells).hasSizeGreaterThan(6);
            String methodKey = cells[1].trim().replace(String.valueOf((char) 96), "");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#') + 1);
            assertThat(cells[5].trim().replace(String.valueOf((char) 96), ""))
                .startsWith("DIRECT DENIAL");
            assertThat(cells[4])
                .contains(
                    "CustomerProfileServiceAuthorizationBoundaryTest#mismatchedAuthenticatedCustomerCannotReadOrUpdateAnotherUsernameBeforeRepositoryAccess",
                    "CustomerProfileServiceAuthorizationBoundaryTest#vendorActorCannotReadOrUpdateCustomerProfileBeforeRepositoryAccess",
                    "ServiceBoundaryMethodInventoryTest#customerProfileServiceMethodsPairIdentityAndActorDenialsBeforeRepositoryAccess");
            assertThat(invocationOrReference(identityDenial, methodName))
                .as("%s must be invoked by the identity-mismatch denial test", methodKey)
                .isTrue();
            assertThat(invocationOrReference(vendorDenial, methodName))
                .as("%s must be invoked by the wrong-actor denial test", methodKey)
                .isTrue();
            required.add(methodKey);
            checkedRows++;
        }

        assertThat(checkedRows).isEqualTo(2);
        assertThat(required).containsExactlyInAnyOrder(
            "CustomerProfileService#read",
            "CustomerProfileService#update");
    }


    @Test
    void vendorTenantProfileMethodEvidencePairsBothOperationDenialsAndActorBoundary() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path testFile = testRoot.resolve(
            "com/saumya/pos/tenant/VendorTenantProfileServiceAuthorizationBoundaryTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(testFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String source = Files.readString(testFile);
        String readDenial = referencedTestBody(
            source, "readRequiresTenantProfileViewBeforeTenantRepositoryRead");
        String updateDenial = referencedTestBody(
            source, "updateRequiresTenantProfileUpdateBeforeLockingOrAuditing");
        String actorDenial = referencedTestBody(
            source, "customerActorCannotReadOrUpdateVendorProfileWithForgedProfileGrants");
        String denialHelper = referencedTestBody(source, "assertForbidden");
        String noCollaborators = "verifyNoInteractions(tenants, audit)";

        assertThat(readDenial)
            .contains("service::read", "assertForbidden", noCollaborators);
        assertThat(updateDenial)
            .contains("service.update(request)", "assertForbidden", noCollaborators);
        assertThat(actorDenial)
            .contains("service::read", "service.update(request)", "assertForbidden", noCollaborators);
        assertThat(denialHelper)
            .contains("assertThatThrownBy(action)", "HttpStatus.FORBIDDEN");

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        var required = new TreeSet<String>();
        int checkedRows = 0;
        for (String line : rows.subList(start, end)) {
            if (!line.startsWith("| `VendorTenantProfileService#")) continue;
            String[] cells = line.split("\\|", -1);
            assertThat(cells).hasSizeGreaterThan(6);
            String methodKey = cells[1].trim().replace(String.valueOf((char) 96), "");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#') + 1);
            assertThat(cells[5].trim().replace(String.valueOf((char) 96), ""))
                .startsWith("DIRECT DENIAL");
            assertThat(cells[4])
                .contains("VendorTenantProfileServiceAuthorizationBoundaryTest#readRequiresTenantProfileViewBeforeTenantRepositoryRead",
                    "VendorTenantProfileServiceAuthorizationBoundaryTest#updateRequiresTenantProfileUpdateBeforeLockingOrAuditing",
                    "VendorTenantProfileServiceAuthorizationBoundaryTest#customerActorCannotReadOrUpdateVendorProfileWithForgedProfileGrants");
            String operationDenial = "read".equals(methodName) ? readDenial : updateDenial;
            assertThat(invocationOrReference(operationDenial, methodName))
                .as("%s must be invoked by its operation-specific denial test", methodKey)
                .isTrue();
            assertThat(invocationOrReference(actorDenial, methodName))
                .as("%s must also be invoked by the forged-customer actor denial test", methodKey)
                .isTrue();
            required.add(methodKey);
            checkedRows++;
        }

        assertThat(checkedRows).isEqualTo(2);
        assertThat(required).containsExactlyInAnyOrder(
            "VendorTenantProfileService#read",
            "VendorTenantProfileService#update");
    }


    @Test
    void tenantReportingServiceMethodsPairPermissionDenialsAndPersistedTenantEvidence() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(matrix).isRegularFile();

        Map<String, List<String>> denialMethods = Map.of(
            "VendorTenantReportService", List.of(
                "nonVendorActorCannotQueryTenantReportingData",
                "vendorWithoutReportPermissionCannotQueryTenantReportingData",
                "customerWithForgedReportPermissionCannotQueryTenantReportingData"),
            "VendorTenantRefundAnalyticsService", List.of(
                "vendorWithoutRefundPermissionIsRejectedBeforeReads",
                "vendorWithoutReportPermissionIsRejectedBeforeReads",
                "customerWithForgedRefundPermissionsIsRejectedBeforeReads"));
        Map<String, String> sourcePaths = Map.of(
            "VendorTenantReportService",
            "com/saumya/pos/checkout/VendorTenantReportServiceAuthorizationBoundaryTest.java",
            "VendorTenantRefundAnalyticsService",
            "com/saumya/pos/returns/VendorTenantRefundAnalyticsServiceAuthorizationBoundaryTest.java");
        Map<String, String> persistedAnchors = Map.of(
            "VendorTenantReportService",
            "RuntimeAuthorizationPersistedRoleTest#persistedVendorTenantReportTotalsAndTopProductsStayInsideAuthenticatedTenant",
            "VendorTenantRefundAnalyticsService",
            "RuntimeAuthorizationPersistedRoleTest#persistedVendorRefundReportAggregatesOnlyAuthenticatedTenantRefunds");

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        for (String serviceName : denialMethods.keySet()) {
            Path testFile = testRoot.resolve(sourcePaths.get(serviceName));
            assertThat(testFile).isRegularFile();
            String source = Files.readString(testFile);
            for (String testMethod : denialMethods.get(serviceName)) {
                String body = referencedTestBody(source, testMethod);
                assertThat(body)
                    .as("%s#%s must invoke the report method, assert exact 403 and avoid repository access",
                        serviceName, testMethod)
                    .contains("service.report(null, null)",
                        "assertThatThrownBy(",
                        "isEqualTo(403)",
                        "verifyNoInteractions(repository)");
            }

            String methodKey = serviceName + "#report";
            List<String> serviceRows = rows.subList(start, end).stream()
                .filter(line -> line.startsWith("| `" + methodKey + "`"))
                .toList();
            assertThat(serviceRows).as("one crosswalk row for %s", methodKey).hasSize(1);
            String[] cells = serviceRows.getFirst().split("\\|", -1);
            assertThat(cells).hasSizeGreaterThan(6);
            assertThat(cells[5].trim().replace(String.valueOf((char) 96), ""))
                .startsWith("DIRECT DENIAL");
            for (String testMethod : denialMethods.get(serviceName)) {
                assertThat(cells[4])
                    .contains(serviceName + "AuthorizationBoundaryTest#" + testMethod);
            }
            assertThat(cells[4]).contains(persistedAnchors.get(serviceName));
        }
    }


    private static boolean invocationOrReference(String source, String method) {
        var invocation = java.util.regex.Pattern.compile(
            "(?<![A-Za-z0-9_$])(?:[A-Za-z_$][A-Za-z0-9_$]*\\s*\\.\\s*)?"
                + java.util.regex.Pattern.quote(method) + "\\s*\\(");
        var reference = java.util.regex.Pattern.compile(
            "::\\s*" + java.util.regex.Pattern.quote(method) + "\\b");
        return invocation.matcher(source).find() || reference.matcher(source).find();
    }



    @Test
    void persistedServiceAssignmentLifecycleSelectorsAreRevalidatedForRequestsAndVisits() throws Exception {
        String gateName = "ServiceBoundaryMethodInventoryTest#persistedServiceAssignmentLifecycleSelectorsAreRevalidatedForRequestsAndVisits";
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path runtimeTest = repositoryRoot.resolve(
            "backend/src/test/java/com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java");
        Path runtimeMatrix = repositoryRoot.resolve(
            "backend/src/test/resources/runtime-authorization-matrix.json");
        Path gapMatrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(runtimeTest).isRegularFile();
        assertThat(runtimeMatrix).isRegularFile();
        assertThat(gapMatrix).isRegularFile();

        String source = Files.readString(runtimeTest);
        String lifecycle = referencedTestBody(source,
            "persistedServiceRequestAndVisitAssignmentsRestrictSameRolePeersOnListAndIdSelectors");
        assertThat(lifecycle).contains(
            "UPDATE service_requests SET assigned_to=?",
            "UPDATE service_visits SET assigned_to=?",
            "outsideAssignment",
            "runtime.service-visit.outside-scope@example.test",
            "UPDATE service_requests SET assigned_to=?",
            "UPDATE service_visits SET assigned_to=?",
            "primaryToken", "peerToken", "X-Tenant-ID", "X-Branch-ID",
            "/api/v1/vendor/service-requests", "/api/v1/vendor/service-visits",
            "status().isNotFound()", "status().isOk()",
            "requestCountBeforeAssignmentLifecycle", "visitCountBeforeAssignmentLifecycle",
            "doesNotContain(Long.toString(primaryRequestId))",
            "doesNotContain(Long.toString(primaryVisitId))");
        assertThat(lifecycle).contains(
            "DELETE FROM employee_role_assignments",
            "primaryRoleBranchId",
            "primaryRoleAssignedBy",
            "serviceRolePermissionsBefore",
            "finally",
            "status().isForbidden()",
            "status().isOk()",
            "peerRequestsDuringRoleRevocation",
            "peerVisitsDuringRoleRevocation",
            "primaryRequestsAfterRoleRestore",
            "primaryVisitsAfterRoleRestore");

        String matrixText = Files.readString(runtimeMatrix);
        var parsed = new com.fasterxml.jackson.databind.ObjectMapper().readTree(matrixText);
        Map<String, Integer> expected = Map.ofEntries(
            Map.entry("GAP01-SERVICE-REQUEST-OUTSIDE-PEER-SCOPE-404", 404),
            Map.entry("GAP01-SERVICE-REQUEST-TRANSFERRED-OLD-OWNER-404", 404),
            Map.entry("GAP01-SERVICE-REQUEST-TRANSFERRED-NEW-OWNER-200", 200),
            Map.entry("GAP01-SERVICE-REQUEST-RESTORED-OWNER-200", 200),
            Map.entry("GAP01-SERVICE-VISIT-OUTSIDE-PEER-SCOPE-404", 404),
            Map.entry("GAP01-SERVICE-VISIT-TRANSFERRED-OLD-OWNER-404", 404),
            Map.entry("GAP01-SERVICE-VISIT-TRANSFERRED-NEW-OWNER-200", 200),
            Map.entry("GAP01-SERVICE-VISIT-RESTORED-OWNER-200", 200),
            Map.entry("GAP01-SERVICE-REQUEST-ROLE-REVOKED-LIST-403", 403),
            Map.entry("GAP01-SERVICE-REQUEST-ROLE-REVOKED-DETAIL-403", 403),
            Map.entry("GAP01-SERVICE-REQUEST-ROLE-RESTORED-LIST-200", 200),
            Map.entry("GAP01-SERVICE-REQUEST-ROLE-RESTORED-DETAIL-200", 200),
            Map.entry("GAP01-SERVICE-VISIT-ROLE-REVOKED-LIST-403", 403),
            Map.entry("GAP01-SERVICE-VISIT-ROLE-REVOKED-DETAIL-403", 403),
            Map.entry("GAP01-SERVICE-VISIT-ROLE-RESTORED-LIST-200", 200),
            Map.entry("GAP01-SERVICE-VISIT-ROLE-RESTORED-DETAIL-200", 200));
        Set<String> found = new TreeSet<>();
        for (var scenario : parsed.path("runtimeScenarios")) {
            String id = scenario.path("id").asText();
            if (!expected.containsKey(id)) continue;
            found.add(id);
            assertThat(scenario.path("expected").asInt()).isEqualTo(expected.get(id));
            assertThat(scenario.path("test").asText()).isEqualTo(
                "RuntimeAuthorizationPersistedRoleTest#persistedServiceRequestAndVisitAssignmentsRestrictSameRolePeersOnListAndIdSelectors");
        }
        assertThat(found).containsExactlyInAnyOrderElementsOf(expected.keySet());

        List<String> rows = Files.readAllLines(gapMatrix);
        String requestScenario = rows.stream().filter(line -> line.startsWith("| 54 |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing GAP-01 selector row 54"));
        String visitScenario = rows.stream().filter(line -> line.startsWith("| 55 |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing GAP-01 selector row 55"));
        assertThat(requestScenario).contains(
            "persistedServiceRequestAndVisitAssignmentsRestrictSameRolePeersOnListAndIdSelectors",
            "GAP01-SERVICE-REQUEST-OUTSIDE-PEER-SCOPE-404",
            "GAP01-SERVICE-REQUEST-TRANSFERRED-OLD-OWNER-404",
            "GAP01-SERVICE-REQUEST-TRANSFERRED-NEW-OWNER-200",
            "GAP01-SERVICE-REQUEST-RESTORED-OWNER-200",
            "GAP01-SERVICE-REQUEST-ROLE-REVOKED-LIST-403",
            "GAP01-SERVICE-REQUEST-ROLE-REVOKED-DETAIL-403",
            "GAP01-SERVICE-REQUEST-ROLE-RESTORED-LIST-200",
            "GAP01-SERVICE-REQUEST-ROLE-RESTORED-DETAIL-200");
        assertThat(visitScenario).contains(
            "persistedServiceRequestAndVisitAssignmentsRestrictSameRolePeersOnListAndIdSelectors",
            "GAP01-SERVICE-VISIT-OUTSIDE-PEER-SCOPE-404",
            "GAP01-SERVICE-VISIT-TRANSFERRED-OLD-OWNER-404",
            "GAP01-SERVICE-VISIT-TRANSFERRED-NEW-OWNER-200",
            "GAP01-SERVICE-VISIT-RESTORED-OWNER-200",
            "GAP01-SERVICE-VISIT-ROLE-REVOKED-LIST-403",
            "GAP01-SERVICE-VISIT-ROLE-REVOKED-DETAIL-403",
            "GAP01-SERVICE-VISIT-ROLE-RESTORED-LIST-200",
            "GAP01-SERVICE-VISIT-ROLE-RESTORED-DETAIL-200");

        String backtick = String.valueOf((char) 96);
        for (String method : List.of(
                "ServiceRequestService#vendorList", "ServiceRequestService#vendorGet",
                "ServiceVisitService#vendorList", "ServiceVisitService#vendorGet")) {
            String prefix = "| " + backtick + method + backtick + " |";
            String row = rows.stream().filter(line -> line.startsWith(prefix))
                .findFirst().orElseThrow(() -> new AssertionError("Missing method crosswalk row " + method));
            assertThat(row).contains(gateName);
        }

        String inventoryText = Files.readString(inventory);
        assertThat(inventoryText).contains(gateName);
        String requestEvidence = rows.stream()
            .filter(line -> line.startsWith("| " + backtick + "EVID-031" + backtick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-031"));
        String visitEvidence = rows.stream()
            .filter(line -> line.startsWith("| " + backtick + "EVID-032" + backtick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-032"));
        assertThat(requestEvidence).contains(gateName);
        assertThat(visitEvidence).contains(gateName);
    }

    @Test
    void serviceRequestServiceMethodEvidenceMatchesActorAndOwnershipDenials() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path testFile = testRoot.resolve(
            "com/saumya/pos/service/ServiceRequestServiceAuthorizationBoundaryTest.java");
        Path runtimeTestFile = repositoryRoot.resolve(
            "backend/src/test/java/com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(testFile).isRegularFile();
        assertThat(runtimeTestFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String source = Files.readString(testFile);
        String unrelatedGrant = referencedTestBody(
            source, "unrelatedShipmentGrantCannotReadOrMutateServiceRequests");
        String transitionDenial = referencedTestBody(
            source, "statusTransitionPermissionAndSupportedTargetAreCheckedBeforeRequestLookup");
        String assigneeDenial = referencedTestBody(
            source, "eligibleAssigneesRequiresServiceAssignBeforeEmployeeOrRoleReads");
        String customerReads = referencedTestBody(
            source, "customerOwnedReadMethodsPropagateIdentityDenialBeforeRequestQueries");
        String customerCreate = referencedTestBody(
            source, "customerCreateRejectsVendorAndMismatchedCustomerBeforeOrderOrPersistenceAccess");
        String denialHelper = referencedTestBody(source, "assertForbidden");

        assertThat(denialHelper)
            .contains("assertThatThrownBy(operation)", ".isEqualTo(403)");
        assertThat(unrelatedGrant)
            .contains("assertForbidden", "verifyNoInteractions(db,orders,outbox,serviceSla)");
        assertThat(transitionDenial)
            .contains("updateStatus(", "isEqualTo(403)",
                "verifyNoInteractions(db,orders,outbox,serviceSla)");
        assertThat(assigneeDenial)
            .contains("eligibleAssignees", "isEqualTo(403)",
                "verifyNoInteractions(db, orders, outbox, serviceSla)");
        assertThat(customerReads)
            .contains("eligibleCustomerOrders(", "customerList(", "customerGet(",
                "isSameAs(denial)", "HttpStatus.FORBIDDEN",
                "verifyNoInteractions(db, outbox, serviceSla)");
        assertThat(customerCreate)
            .contains("createForCustomer(", "isEqualTo(403)",
                "verifyNoInteractions(db, orders, outbox, serviceSla)");

        String persistedCustomerRequests = referencedTestBody(
            Files.readString(runtimeTestFile),"persistedCustomerServiceRequestSelectorsStayInsideOwnedPaidOrders");
        assertThat(persistedCustomerRequests).contains(
            "orderASecondVendor",
            "runtime-service-request-vendor-b",
            "X-Tenant-ID","X-Tenant-Id",
            "hasSize(2)",
            "status().isNotFound()");

        Map<String, String> denialByMethod = Map.ofEntries(
            Map.entry("eligibleVendorOrders", "unrelatedShipmentGrantCannotReadOrMutateServiceRequests"),
            Map.entry("eligibleCustomerOrders", "customerOwnedReadMethodsPropagateIdentityDenialBeforeRequestQueries"),
            Map.entry("eligibleAssignees", "eligibleAssigneesRequiresServiceAssignBeforeEmployeeOrRoleReads"),
            Map.entry("vendorList", "unrelatedShipmentGrantCannotReadOrMutateServiceRequests"),
            Map.entry("vendorGet", "unrelatedShipmentGrantCannotReadOrMutateServiceRequests"),
            Map.entry("createForVendor", "unrelatedShipmentGrantCannotReadOrMutateServiceRequests"),
            Map.entry("createForCustomer", "customerCreateRejectsVendorAndMismatchedCustomerBeforeOrderOrPersistenceAccess"),
            Map.entry("assign", "unrelatedShipmentGrantCannotReadOrMutateServiceRequests"),
            Map.entry("updateStatus", "statusTransitionPermissionAndSupportedTargetAreCheckedBeforeRequestLookup"),
            Map.entry("customerList", "customerOwnedReadMethodsPropagateIdentityDenialBeforeRequestQueries"),
            Map.entry("customerGet", "customerOwnedReadMethodsPropagateIdentityDenialBeforeRequestQueries"));

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        var required = new TreeSet<String>();
        int checkedRows = 0;
        for (String line : rows.subList(start, end)) {
            if (!line.startsWith("| `ServiceRequestService#")) continue;
            String[] cells = line.split("\\|", -1);
            assertThat(cells).hasSizeGreaterThan(6);
            String methodKey = cells[1].trim().replace(String.valueOf((char) 96), "");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#') + 1);
            String testMethod = denialByMethod.get(methodName);
            assertThat(testMethod).as("linked denial test for %s", methodKey).isNotNull();
            String denialBody = referencedTestBody(source, testMethod);
            assertThat(invocationOrReference(denialBody, methodName))
                .as("%s must be invoked by its linked actor/ownership denial test", methodKey)
                .isTrue();
            assertThat(cells[4])
                .contains("ServiceRequestServiceAuthorizationBoundaryTest#" + testMethod,
                    "ServiceBoundaryMethodInventoryTest#serviceRequestServiceMethodEvidenceMatchesActorAndOwnershipDenials");

            String classification = cells[5].trim().replace(String.valueOf((char) 96), "");
            if (Set.of("eligibleCustomerOrders", "createForCustomer", "customerList", "customerGet")
                    .contains(methodName)) {
                assertThat(classification).startsWith("DELEGATED CUSTOMER GUARD");
                if (!"createForCustomer".equals(methodName)) {
                    assertThat(denialBody)
                        .contains("isSameAs(denial)", "HttpStatus.FORBIDDEN",
                            "verifyNoInteractions(db, outbox, serviceSla)");
                    assertThat(cells[4])
                        .contains("RuntimeAuthorizationPersistedRoleTest#persistedCustomerServiceRequestSelectorsStayInsideOwnedPaidOrders");
                } else {
                    assertThat(denialBody)
                        .contains("isEqualTo(403)", "verifyNoInteractions(db, orders, outbox, serviceSla)");
                }
            } else {
                assertThat(classification).startsWith("DIRECT DENIAL");
                assertThat(denialBody).contains("verifyNoInteractions");
                if ("unrelatedShipmentGrantCannotReadOrMutateServiceRequests".equals(testMethod)) {
                    assertThat(denialBody).contains("assertForbidden");
                } else {
                    assertThat(denialBody).contains("isEqualTo(403)");
                }
            }
            required.add(methodKey);
            checkedRows++;
        }

        assertThat(checkedRows).isEqualTo(11);
        assertThat(required).containsExactlyInAnyOrder(
            "ServiceRequestService#eligibleVendorOrders",
            "ServiceRequestService#eligibleCustomerOrders",
            "ServiceRequestService#eligibleAssignees",
            "ServiceRequestService#vendorList",
            "ServiceRequestService#vendorGet",
            "ServiceRequestService#createForVendor",
            "ServiceRequestService#createForCustomer",
            "ServiceRequestService#assign",
            "ServiceRequestService#updateStatus",
            "ServiceRequestService#customerList",
            "ServiceRequestService#customerGet");
    }


    @Test
    void installationServiceMethodEvidenceMatchesDenialAndOwnershipContracts() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path testFile = testRoot.resolve(
            "com/saumya/pos/installation/InstallationServiceAuthorizationBoundaryTest.java");
        Path runtimeFile = testRoot.resolve(
            "com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(testFile).isRegularFile();
        assertThat(runtimeFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String source = Files.readString(testFile);
        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        String vendorDenial = referencedTestBody(
            source, "unrelatedShipmentGrantCannotReadOrMutateInstallationData");
        String forgedCustomerDenial = referencedTestBody(
            source, "customerActorWithForgedInstallationPermissionsCannotInvokeVendorMethodsBeforeAnyCollaboratorAccess");
        String checklistDenial = referencedTestBody(
            source, "engineerWithoutInstallationUpdateCannotCompleteChecklistBeforeAnyDatabaseOrOutboxAccess");
        String transitionDenial = referencedTestBody(
            source, "commissionAndCancelPermissionsAreRequiredBeforeInstallationLookup");
        String customerList = referencedTestBody(
            source, "customerListUsesOnlyPaidOrderReferencesReturnedForTheCustomer");
        String customerGet = referencedTestBody(
            source, "customerDetailPropagatesAuthenticatedOrderOwnershipDenialBeforeInstallationReads");

        assertThat(vendorDenial)
            .contains("assertThatThrownBy(",
                "verifyNoInteractions(db,orders,eventOutbox)",
                "vendorContext(Set.of(\"INSTALLATION_VIEW\"))",
                "denied(service::eligibleOrders)",
                "denied(service::eligibleEngineers)",
                "service.create(new InstallationService.Create(",
                "service.assign(10,new InstallationService.Assign(",
                "service.updateStatus(10,",
                "vendorContext(Set.of(\"INSTALLATION_ASSIGN\"))",
                "denied(service::vendorList)",
                "denied(()->service.vendorGet(10))");
        assertThat(forgedCustomerDenial)
            .contains("customer@example.test", "INSTALLATION_VIEW", "INSTALLATION_ASSIGN",
                "INSTALLATION_UPDATE", "INSTALLATION_COMMISSION",
                "denied(service::eligibleOrders)",
                "denied(service::eligibleEngineers)",
                "denied(service::vendorList)",
                "denied(()->service.vendorGet(10))",
                "service.create(new InstallationService.Create(",
                "service.assign(10, new InstallationService.Assign(",
                "service.completeChecklistItem(10,",
                "service.updateStatus(10,",
                "verifyNoInteractions(db, orders, eventOutbox)");
        assertThat(checklistDenial)
            .contains("getStatusCode().value()).isEqualTo(403)");
        assertThat(source)
            .contains("private static void denied(",
                "error -> assertThat(error.getStatusCode().value()).isEqualTo(403)");
        assertThat(checklistDenial)
            .contains("service().completeChecklistItem(",
                "assertThatThrownBy(",
                "verifyNoInteractions(db,orders,eventOutbox)");
        assertThat(transitionDenial)
            .contains("service().updateStatus(",
                "assertThatThrownBy(",
                "verifyNoInteractions(db,orders,eventOutbox)");
        assertThat(customerList)
            .contains("service().customerList(\"customer@example.test\")",
                "customerPaidOnlineOrderReferences(\"customer@example.test\")",
                "verify(orders).customerPaidOnlineOrderReferences(\"customer@example.test\")",
                "WHERE tenant_id=? AND order_id=?");
        assertThat(customerGet)
            .contains("service().customerGet(\"attacker@example.test\", 91)",
                "customerPaidOnlineOrderReferences(\"attacker@example.test\")",
                "isSameAs(denial)",
                "verifyNoInteractions(db, eventOutbox)");

        String persistedCustomerSelectors = referencedTestBody(
            Files.readString(runtimeFile),"persistedCustomerInstallationSelectorsStayInsideOwnedPaidOrders");
        assertThat(persistedCustomerSelectors).contains(
            "runtime.installation.vendor.b.",
            "orderASecondVendor",
            "X-Tenant-ID","X-Tenant-Id",
            "Customer A installation site - Vendor B",
            "hasSize(2)",
            "status().isNotFound()");

        String persistedAssignmentLifecycle = referencedTestBody(
            Files.readString(runtimeFile),"persistedInstallationAssignmentRestrictsSameRolePeersOnListAndIdSelectors");
        String persistedTenantSelectors = referencedTestBody(
            Files.readString(runtimeFile),"persistedInstallationAssignmentRestrictsSameRolePeersOnListAndIdSelectors");
        assertThat(persistedTenantSelectors).contains(
            "foreignVendor", "foreignOrderId", "foreignJobId",
            "X-Tenant-ID", "X-Tenant-Id", "X-Branch-ID", "X-Branch-Id",
            "Foreign vendor installation site", "status().isNotFound()");
        assertThat(persistedTenantSelectors).contains(
            "removedPrimaryAssignment", "DELETE FROM employee_role_assignments",
            "sameRolePeerDuringRevocation", "status().isForbidden()",
            "restoredRoleList", "installationRolePermissionsBefore",
            "primaryRoleBranchId");
        assertThat(persistedAssignmentLifecycle).contains(
            "managerToken", "INSTALLATION_VIEW", "INSTALLATION_ASSIGN",
            "runtime-installation-assignment-manager", "/assignment",
            "expectedVersion", "assigned_to", "previousOwnerList",
            "newOwnerList", "restoredPrimaryList", "status().isNotFound()");

        var anchorPattern = java.util.regex.Pattern.compile(
            "InstallationServiceAuthorizationBoundaryTest#([A-Za-z_$][A-Za-z0-9_$]*)");
        var required = new TreeSet<String>();
        int checkedRows = 0;
        for (String line : rows.subList(start, end)) {
            if (!line.startsWith("| `InstallationService#")) continue;
            String[] cells = line.split("\\|", -1);
            assertThat(cells).hasSizeGreaterThan(6);
            String methodKey = cells[1].trim().replace(String.valueOf((char) 96), "");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#') + 1);
            String classification = cells[5].trim().replace(String.valueOf((char) 96), "");
            required.add(methodKey);
            checkedRows++;

            if (classification.startsWith("DIRECT")) {
                boolean invoked = false;
                var anchors = anchorPattern.matcher(cells[4]);
                while (anchors.find()) {
                    String testMethod = anchors.group(1);
                    String body = referencedTestBody(source, testMethod);
                    if (body == null || !body.contains("assertThatThrownBy(")
                            || !body.contains("verifyNoInteractions(db,orders,eventOutbox)")) continue;
                    var invocation = java.util.regex.Pattern.compile(
                        "(?<![A-Za-z0-9_$])(?:[A-Za-z_$][A-Za-z0-9_$]*\\s*\\.\\s*)?"
                            + java.util.regex.Pattern.quote(methodName) + "\\s*\\(");
                    var methodReference = java.util.regex.Pattern.compile(
                        "::\\s*" + java.util.regex.Pattern.quote(methodName) + "\\b");
                    if (invocation.matcher(body).find() || methodReference.matcher(body).find()) {
                        invoked = true;
                        break;
                    }
                }
                assertThat(invoked)
                    .as("%s needs its own linked direct-denial assertion and untouched collaborators", methodKey)
                    .isTrue();
                if (methodKey.equals("InstallationService#vendorList")
                        || methodKey.equals("InstallationService#vendorGet")) {
                    assertThat(cells[4]).contains(
                        "RuntimeAuthorizationPersistedRoleTest#persistedInstallationAssignmentRestrictsSameRolePeersOnListAndIdSelectors");
                    assertThat(classification).contains(
                        "PERSISTED CROSS-TENANT FILTER", "PERSISTED ROLE-REVOCATION LIFECYCLE");
                }
            } else if (methodKey.equals("InstallationService#customerList")) {
                assertThat(customerList).contains("service().customerList(");
                assertThat(cells[4]).contains(
                    "RuntimeAuthorizationPersistedRoleTest#persistedCustomerInstallationSelectorsStayInsideOwnedPaidOrders");
            } else if (methodKey.equals("InstallationService#customerGet")) {
                assertThat(customerGet).contains("service().customerGet(");
                assertThat(cells[4]).contains(
                    "RuntimeAuthorizationPersistedRoleTest#persistedCustomerInstallationSelectorsStayInsideOwnedPaidOrders");
            } else {
                throw new AssertionError("Unclassified InstallationService method evidence: " + methodKey);
            }
        }

        assertThat(checkedRows).isEqualTo(10);
        assertThat(required).contains(
            "InstallationService#eligibleOrders",
            "InstallationService#eligibleEngineers",
            "InstallationService#vendorList",
            "InstallationService#create",
            "InstallationService#assign",
            "InstallationService#completeChecklistItem",
            "InstallationService#updateStatus",
            "InstallationService#customerList",
            "InstallationService#customerGet",
            "InstallationService#vendorGet");
        String assignRow = rows.subList(start,end).stream()
            .filter(line -> line.startsWith("| `InstallationService#assign` |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing InstallationService#assign crosswalk row"));
        assertThat(assignRow).contains(
            "RuntimeAuthorizationPersistedRoleTest#persistedInstallationAssignmentRestrictsSameRolePeersOnListAndIdSelectors");
    }


    @Test
    void warrantyClaimServiceMethodEvidenceFollowsActorAndOwnershipDenial() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path testFile = testRoot.resolve(
            "com/saumya/pos/warranty/WarrantyClaimServiceAuthorizationBoundaryTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(testFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String source = Files.readString(testFile);
        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        var anchorPattern = java.util.regex.Pattern.compile(
            "WarrantyClaimServiceAuthorizationBoundaryTest#([A-Za-z_$][A-Za-z0-9_$]*)");
        var required = new TreeSet<String>();
        int checkedRows = 0;
        for (String line : rows.subList(start, end)) {
            if (!line.startsWith("| `WarrantyClaimService#")) continue;
            String[] cells = line.split("\\|", -1);
            assertThat(cells).hasSizeGreaterThan(6);
            String methodKey = cells[1].trim().replace(String.valueOf((char) 96), "");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#') + 1);
            String classification = cells[5].trim().replace(String.valueOf((char) 96), "");
            required.add(methodKey);
            checkedRows++;

            boolean pairedProof = false;
            var anchors = anchorPattern.matcher(cells[4]);
            while (anchors.find()) {
                String testMethod = anchors.group(1);
                String body = referencedTestBody(source, testMethod);
                if (body == null) continue;
                var invocation = java.util.regex.Pattern.compile(
                    "(?<![A-Za-z0-9_$])(?:[A-Za-z_$][A-Za-z0-9_$]*\\s*\\.\\s*)?"
                        + java.util.regex.Pattern.quote(methodName) + "\\s*\\(");
                var methodReference = java.util.regex.Pattern.compile(
                    "::\\s*" + java.util.regex.Pattern.quote(methodName) + "\\b");
                boolean called = invocation.matcher(body).find() || methodReference.matcher(body).find();
                boolean denied = body.contains("assertThatThrownBy(");
                boolean noSensitiveEffects = java.util.regex.Pattern.compile(
                    "verifyNoInteractions\\s*\\(\\s*(?:db|outbox|storage|serviceSla)\\b")
                    .matcher(body).find()
                    || body.contains("verify(db,never()).update(");
                if (called && denied && noSensitiveEffects) {
                    pairedProof = true;
                    break;
                }
            }
            assertThat(pairedProof)
                .as("%s needs a referenced method invocation, actor/ownership denial and no JDBC/storage/outbox/SLA side effect",
                    methodKey)
                .isTrue();

            if (classification.contains("DELEGATED CUSTOMER GUARD")) {
                assertThat(cells[4])
                    .as("%s must retain its customer-owned selector evidence", methodKey)
                    .contains("WarrantyClaimServiceAuthorizationBoundaryTest#customerClaimListsAndEvidenceRejectMismatchedIdentityBeforeOwnershipLookup");
            }
        }

        Path runtimeFile = testRoot.resolve("com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java");
        assertThat(runtimeFile).isRegularFile();
        String persistedRuntime = Files.readString(runtimeFile);
        String globalCustomerClaims = referencedTestBody(
            persistedRuntime,"persistedCustomerWarrantySelectorsStayInsideOwnedOrders");
        assertThat(globalCustomerClaims).contains(
            "claimASecondVendorId","claimBId","/api/v1/customer/warranty-claims",
            "claimsA","claimsB","status().isNotFound()");
        for (String customerMethod : List.of("customerList","customerGet")) {
            String row = rows.subList(start,end).stream()
                .filter(line -> line.startsWith("| `WarrantyClaimService#" + customerMethod + "`"))
                .findFirst().orElseThrow();
            assertThat(row).contains(
                "RuntimeAuthorizationPersistedRoleTest#persistedCustomerWarrantySelectorsStayInsideOwnedOrders");
        }

        assertThat(checkedRows).isEqualTo(13);
        assertThat(required).contains(
            "WarrantyClaimService#submit",
            "WarrantyClaimService#vendorList",
            "WarrantyClaimService#vendorGet",
            "WarrantyClaimService#assign",
            "WarrantyClaimService#inspect",
            "WarrantyClaimService#decide",
            "WarrantyClaimService#resolve",
            "WarrantyClaimService#customerList",
            "WarrantyClaimService#customerGet",
            "WarrantyClaimService#uploadCustomerEvidence",
            "WarrantyClaimService#uploadVendorEvidence",
            "WarrantyClaimService#vendorEvidence",
            "WarrantyClaimService#customerEvidence");
    }

    private static Map<String, Map<String, Set<Integer>>> invocationAritiesByTest(Path source)
            throws java.io.IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertThat(compiler).as("a JDK compiler is required for AST-backed overload parsing").isNotNull();
        try (StandardJavaFileManager manager =
                compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            Iterable<? extends JavaFileObject> input = manager.getJavaFileObjects(source.toFile());
            JavacTask parser = (JavacTask) compiler.getTask(
                null, manager, null, List.of("-proc:none"), null, input);
            Map<String, Map<String, Set<Integer>>> result = new HashMap<>();
            for (CompilationUnitTree unit : parser.parse()) {
                new TreePathScanner<Void, Void>() {
                    @Override
                    public Void visitMethod(MethodTree method, Void unused) {
                        if (method.getBody() != null) {
                            Map<String, Set<Integer>> calls = new HashMap<>();
                            new TreePathScanner<Void, Void>() {
                                @Override
                                public Void visitMethodInvocation(MethodInvocationTree invocation, Void ignored) {
                                    ExpressionTree selected = invocation.getMethodSelect();
                                    String invokedName = selected instanceof MemberSelectTree member
                                        ? member.getIdentifier().toString()
                                        : selected instanceof IdentifierTree identifier
                                            ? identifier.getName().toString() : null;
                                    if (invokedName != null) {
                                        calls.computeIfAbsent(invokedName, key -> new TreeSet<>())
                                            .add(invocation.getArguments().size());
                                    }
                                    return super.visitMethodInvocation(invocation, ignored);
                                }
                            }.scan(new TreePath(getCurrentPath(), method.getBody()), null);
                            result.put(method.getName().toString(), calls);
                        }
                        return super.visitMethod(method, unused);
                    }
                }.scan(unit, null);
            }
            return result;
        }
    }


    @Test
    void shipmentVendorSerialAssetEvidencePairsDirectDenialWithPersistedTenantSelectors() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path boundaryFile = testRoot.resolve(
            "com/saumya/pos/fulfillment/ShipmentServiceAuthorizationBoundaryTest.java");
        Path runtimeFile = testRoot.resolve(
            "com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        Path runtimeMatrix = repositoryRoot.resolve("backend/src/test/resources/runtime-authorization-matrix.json");
        assertThat(boundaryFile).isRegularFile();
        assertThat(runtimeFile).isRegularFile();
        assertThat(matrix).isRegularFile();
        assertThat(runtimeMatrix).isRegularFile();

        String boundarySource = Files.readString(boundaryFile);
        String directDenial = referencedTestBody(
            boundarySource,"vendorSerialAssetsRejectsMissingShipmentViewBeforeTenantScopedRead");
        assertThat(directDenial).contains("service.vendorSerialAssets(42L)",
            "assertThatThrownBy(","isEqualTo(403)","verifyNoInteractions(db)");

        String runtimeSource = Files.readString(runtimeFile);
        String persistedSelectors = referencedTestBody(
            runtimeSource,"persistedVendorShipmentTenantSelectorsStayInsideAuthenticatedMembershipAndShipmentGrant");
        assertThat(persistedSelectors).contains(
            "String shipmentRoot = \"/api/v1/vendor/shipments\";",
            "get(shipmentRoot + \"/orders\")","get(shipmentRoot)","/serial-assets",
            "andExpect(status().isNotFound())","andExpect(status().isForbidden())",
            "shipment_serial_assets","vendor_access_audit_events");

        String customerSelectors = referencedTestBody(
            runtimeSource,"persistedCustomerShipmentFeedTrackingAndSerialSelectorsStayInsideOwnedOrders");
        assertThat(customerSelectors).contains(
            "runtime.shipment.vendor.b@example.test",
            "orderASecondVendor",
            "TRACK-A-TENANT-B",
            "SERIAL-A-TENANT-B",
            "X-Tenant-ID",
            "/api/v1/customer/shipments",
            "status().isNotFound()");
        List<String> matrixLines = Files.readAllLines(matrix);
        String selectorRow = matrixLines.stream()
            .filter(line -> line.startsWith("| 35 |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing persisted vendor shipment selector row"));
        assertThat(selectorRow).contains(
            "persistedVendorShipmentTenantSelectorsStayInsideAuthenticatedMembershipAndShipmentGrant");

        String methodRow = matrixLines.stream()
            .filter(line -> line.startsWith("| `ShipmentService#vendorSerialAssets`"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing ShipmentService#vendorSerialAssets crosswalk row"));
        assertThat(methodRow).contains(
            "ShipmentServiceAuthorizationBoundaryTest#vendorSerialAssetsRejectsMissingShipmentViewBeforeTenantScopedRead");

        String inventoryText = Files.readString(inventory);
        assertThat(inventoryText).contains(
            "RuntimeAuthorizationPersistedRoleTest#persistedVendorShipmentTenantSelectorsStayInsideAuthenticatedMembershipAndShipmentGrant",
            "ShipmentServiceAuthorizationBoundaryTest#vendorSerialAssetsRejectsMissingShipmentViewBeforeTenantScopedRead");
        String crossVendorCustomerRow = matrixLines.stream()
            .filter(line -> line.startsWith("| 48 |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing cross-vendor customer shipment selector row"));
        assertThat(crossVendorCustomerRow).contains(
            "persistedCustomerShipmentFeedTrackingAndSerialSelectorsStayInsideOwnedOrders",
            "GAP01-CUSTOMER-SHIPMENT-CROSS-VENDOR-FEED-OWN",
            "GAP01-CUSTOMER-SHIPMENT-CROSS-VENDOR-DETAIL-OWN",
            "GAP01-CUSTOMER-SHIPMENT-CROSS-VENDOR-SERIALS-PEER-DENIED");
        String runtimeScenarios = Files.readString(runtimeMatrix);
        assertThat(runtimeScenarios).contains(
            "GAP01-SHIPMENT-QUEUE-TENANT-A","GAP01-SHIPMENT-QUEUE-TENANT-B",
            "GAP01-SHIPMENT-LIST-TENANT-A","GAP01-SHIPMENT-LIST-TENANT-B",
            "GAP01-SHIPMENT-SERIAL-ASSETS-TENANT-A","GAP01-SHIPMENT-SERIAL-ASSETS-TENANT-B",
            "GAP01-SHIPMENT-FOREIGN-SERIAL-ASSETS-DENIED",
            "GAP01-SHIPMENT-VIEW-ONLY-CREATE-DENIED",
            "GAP01-SHIPMENT-VIEW-ONLY-CAPTURE-DENIED",
            "GAP01-SHIPMENT-VIEW-ONLY-EVENT-DENIED");
        assertThat(runtimeScenarios).contains(
            "GAP01-CUSTOMER-SHIPMENT-CROSS-VENDOR-FEED-OWN",
            "GAP01-CUSTOMER-SHIPMENT-CROSS-VENDOR-DETAIL-OWN",
            "GAP01-CUSTOMER-SHIPMENT-CROSS-VENDOR-DETAIL-PEER-DENIED",
            "GAP01-CUSTOMER-SHIPMENT-CROSS-VENDOR-SERIALS-OWN",
            "GAP01-CUSTOMER-SHIPMENT-CROSS-VENDOR-SERIALS-PEER-DENIED");
    }



    @Test
    void shipmentServiceMethodsPairVendorAndCustomerDenialsWithPersistedTenantEvidence() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path boundaryFile = testRoot.resolve(
            "com/saumya/pos/fulfillment/ShipmentServiceAuthorizationBoundaryTest.java");
        Path runtimeFile = testRoot.resolve(
            "com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(boundaryFile).isRegularFile();
        assertThat(runtimeFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String boundarySource = Files.readString(boundaryFile);
        String missingGrant = referencedTestBody(
            boundarySource,"deniedVendorCallsStopBeforePersistence");
        String wrongActor = referencedTestBody(
            boundarySource,"forgedCustomerShipmentPermissionsCannotEnterVendorMethods");
        String customerDenied = referencedTestBody(
            boundarySource,"customerShipmentMethodsPropagateAuthenticatedOrderOwnershipDenialBeforeJdbc");
        assertThat(missingGrant).contains("verifyNoInteractions(db)","isEqualTo(403)");
        assertThat(wrongActor).contains("verifyNoInteractions(db)","isEqualTo(403)");
        assertThat(customerDenied).contains("verifyNoInteractions(db)","isEqualTo(403)");

        List<String> vendorMethods = List.of(
            "eligibleOrders","shipments","createShipment","addEvent","captureSerialAssets","vendorSerialAssets");
        List<String> customerMethods = List.of(
            "customerShipments","customerShipmentFeed","customerSerialAssets");
        for (String method : vendorMethods) {
            assertThat(invocationOrReference(missingGrant,method))
                .as("ShipmentService#%s must be invoked by its missing-grant 403 probe",method)
                .isTrue();
            assertThat(invocationOrReference(wrongActor,method))
                .as("ShipmentService#%s must be invoked by its forged customer actor 403 probe",method)
                .isTrue();
        }
        for (String method : customerMethods) {
            assertThat(invocationOrReference(customerDenied,method))
                .as("ShipmentService#%s must propagate the owned-order actor denial before JDBC",method)
                .isTrue();
        }

        List<String> matrixLines = Files.readAllLines(matrix);
        String evidenceSet = matrixLines.stream()
            .filter(line -> line.startsWith("| `EVID-064` |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing ShipmentService EVID-064 row"));
        String inventoryText = Files.readString(inventory);
        List<String> inventoryLines = Files.readAllLines(inventory);
        int inventoryStart = -1;
        int inventoryEnd = -1;
        for (int lineIndex = 0; lineIndex < inventoryLines.size(); lineIndex++) {
            String line = inventoryLines.get(lineIndex);
            if (inventoryStart < 0
                    && line.startsWith("## 9. Complete public business-method inventory")) {
                inventoryStart = lineIndex;
            } else if (inventoryStart >= 0 && line.startsWith("### 9.1")) {
                inventoryEnd = lineIndex;
                break;
            }
        }
        assertThat(inventoryStart).isGreaterThanOrEqualTo(0);
        assertThat(inventoryEnd).isGreaterThan(inventoryStart);
        String componentRow = inventoryLines.subList(inventoryStart, inventoryEnd).stream()
            .filter(line -> line.startsWith("| ShipmentService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing ShipmentService §9 row"));
        String gateAnchor = "ServiceBoundaryMethodInventoryTest#shipmentServiceMethodsPairVendorAndCustomerDenialsWithPersistedTenantEvidence";
        assertThat(evidenceSet).contains(gateAnchor);
        assertThat(componentRow).contains(gateAnchor);

        Set<String> expected = new LinkedHashSet<>();
        expected.addAll(vendorMethods);
        expected.addAll(customerMethods);
        Set<String> seen = new LinkedHashSet<>();
        for (String line : matrixLines) {
            if (!line.startsWith("| `ShipmentService#")) continue;
            String[] cells = line.split("\\|",-1);
            assertThat(cells).hasSize(7);
            String methodKey = cells[1].trim().replace("`","");
            String method = methodKey.substring(methodKey.lastIndexOf('#') + 1);
            boolean vendorMethod = vendorMethods.contains(method);
            boolean customerMethod = customerMethods.contains(method);
            assertThat(vendorMethod || customerMethod)
                .as("Unexpected ShipmentService method crosswalk row: %s",method).isTrue();
            assertThat(cells[4]).contains(gateAnchor);
            if (vendorMethod) {
                assertThat(cells[4]).contains(
                    "ShipmentServiceAuthorizationBoundaryTest#deniedVendorCallsStopBeforePersistence",
                    "ShipmentServiceAuthorizationBoundaryTest#forgedCustomerShipmentPermissionsCannotEnterVendorMethods");
                assertThat(cells[5].trim()).startsWith("`DIRECT DENIAL");
            } else {
                assertThat(cells[4]).contains(
                    "ShipmentServiceAuthorizationBoundaryTest#customerShipmentMethodsPropagateAuthenticatedOrderOwnershipDenialBeforeJdbc");
                assertThat(cells[5].trim()).startsWith("`DELEGATED CUSTOMER GUARD");
            }
            assertThat(seen.add(method)).as("ShipmentService method appears once: %s",method).isTrue();
        }
        assertThat(seen).containsExactlyInAnyOrderElementsOf(expected);
        String runtimeSource = Files.readString(runtimeFile);
        String persistedShipment = referencedTestBody(
            runtimeSource,"persistedVendorShipmentTenantSelectorsStayInsideAuthenticatedMembershipAndShipmentGrant");
        assertThat(persistedShipment).contains(
            "runtime.shipment.vendor.a.updater@example.test",
            "'SHIPMENT_UPDATE'",
            "X-Tenant-ID","X-Tenant-Id",
            "status().isCreated()",
            "tenantBShipmentsBefore","tenantBEventsBefore","tenantBAuditBefore");
    }


    @Test
    void serviceSlaPublicMethodsPairDirectDenialsWithReviewedTrustedCallers() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        Path slaBoundaryFile = testRoot.resolve(
            "com/saumya/pos/service/ServiceSlaServiceAuthorizationBoundaryTest.java");
        Path escalationBoundaryFile = testRoot.resolve(
            "com/saumya/pos/service/ServiceSlaEscalationServiceAuthorizationBoundaryTest.java");
        Path trustedFile = testRoot.resolve(
            "com/saumya/pos/service/ServiceSlaTrustedCallerInventoryTest.java");
        assertThat(matrix).isRegularFile();
        assertThat(slaBoundaryFile).isRegularFile();
        assertThat(escalationBoundaryFile).isRegularFile();
        assertThat(trustedFile).isRegularFile();

        String slaSource = Files.readString(slaBoundaryFile);
        String slaDenied = referencedTestBody(
            slaSource,"unrelatedVendorPermissionsCannotReadOrChangeServiceSla");
        assertThat(slaDenied).contains("verifyNoInteractions(db,outbox)");
        Map<String,String> slaDirect = Map.of(
            "policies","policies",
            "dashboard","dashboard",
            "updatePolicy","updatePolicy",
            "recordFirstResponse","recordFirstResponse",
            "closeCase","closeCase");
        for (var entry : slaDirect.entrySet()) {
            assertThat(invocationOrReference(slaDenied,entry.getKey()))
                .as("ServiceSlaService#%s must be invoked by its direct denial probe",entry.getKey())
                .isTrue();
        }

        String escalationSource = Files.readString(escalationBoundaryFile);
        String escalationDenied = referencedTestBody(
            escalationSource,"policyQueueAndAcknowledgementCallsRequireOperationSpecificGrantBeforeJdbcOrOutbox");
        assertThat(escalationDenied).contains("verifyNoInteractions(database, outbox)");
        String forbiddenHelper = referencedTestBody(escalationSource,"assertForbidden");
        assertThat(forbiddenHelper).contains("HttpStatus.FORBIDDEN");
        for (String method : List.of("policies","savePolicy","queue","acknowledge")) {
            assertThat(invocationOrReference(escalationDenied,method))
                .as("ServiceSlaEscalationService#%s must be invoked by its operation-specific denial probe",method)
                .isTrue();
        }

        String trustedSource = Files.readString(trustedFile);
        String clockCreation = referencedTestBody(
            trustedSource,"customerCaseClockCreationRemainsInsideAuthorizedCaseCreationServices");
        assertThat(clockCreation).contains(
            "startForServiceRequest","ServiceRequestService.java",
            "startForWarrantyClaim","WarrantyClaimService.java");
        String responseAndClosure = referencedTestBody(
            trustedSource,"actorBoundResponseAndClosurePortsRemainInsideServiceDomainCollaborators");
        assertThat(responseAndClosure).contains(
            "recordFirstResponse","ServiceRequestService.java",
            "ServiceVisitService.java","WarrantyClaimService.java",
            "closeCase","ServiceRequestService.java");
        String dueSlaWorker = referencedTestBody(
            trustedSource,"dueSlaProcessingRemainsExclusiveToTheScheduledActiveTenantWorker");
        assertThat(dueSlaWorker).contains(
            "processDueForTenant","ServiceSlaEscalationWorker.java");
        String dueEscalationWorker = referencedTestBody(
            trustedSource,"tenantEscalationProcessingRemainsExclusiveToScheduledActiveTenantWorker");
        assertThat(dueEscalationWorker).contains(
            "processDueEscalationsForTenant","ServiceSlaEscalationWorker.java");

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        Map<String,String> expectedSla = Map.ofEntries(
            Map.entry("policies","DIRECT"),
            Map.entry("updatePolicy","DIRECT"),
            Map.entry("startForServiceRequest","TRUSTED"),
            Map.entry("startForWarrantyClaim","TRUSTED"),
            Map.entry("recordFirstResponse","TRUSTED"),
            Map.entry("closeCase","TRUSTED"),
            Map.entry("dashboard","DIRECT"),
            Map.entry("processDueForTenant","TRUSTED"));
        Map<String,String> expectedEscalation = Map.of(
            "policies","DIRECT",
            "savePolicy","DIRECT",
            "processDueEscalationsForTenant","TRUSTED",
            "queue","DIRECT",
            "acknowledge","DIRECT");
        Set<String> seenSla = new TreeSet<>();
        Set<String> seenEscalation = new TreeSet<>();
        String gateAnchor = "ServiceBoundaryMethodInventoryTest#serviceSlaPublicMethodsPairDirectDenialsWithReviewedTrustedCallers";

        for (String line : rows.subList(start,end)) {
            if (!line.startsWith("| `ServiceSlaService#")
                    && !line.startsWith("| `ServiceSlaEscalationService#")) continue;
            String[] cells = line.split("\\|",-1);
            assertThat(cells).hasSizeGreaterThan(6);
            String methodKey = cells[1].trim().replace(String.valueOf((char)96),"");
            String service = methodKey.substring(0,methodKey.indexOf('#'));
            String method = methodKey.substring(methodKey.indexOf('#')+1);
            String classification = cells[5].trim().replace(String.valueOf((char)96),"");
            assertThat(cells[4]).contains(gateAnchor);
            if ("ServiceSlaService".equals(service)) {
                assertThat(expectedSla).containsKey(method);
                if ("DIRECT".equals(expectedSla.get(method))) {
                    assertThat(classification).startsWith("DIRECT");
                    assertThat(cells[4]).contains(
                        "ServiceSlaServiceAuthorizationBoundaryTest#unrelatedVendorPermissionsCannotReadOrChangeServiceSla");
                } else {
                    assertThat(classification).startsWith("TRUSTED");
                    assertThat(cells[4]).contains("ServiceSlaTrustedCallerInventoryTest#");
                }
                seenSla.add(method);
            } else {
                assertThat(expectedEscalation).containsKey(method);
                if ("DIRECT".equals(expectedEscalation.get(method))) {
                    assertThat(classification).startsWith("DIRECT");
                    assertThat(cells[4]).contains(
                        "ServiceSlaEscalationServiceAuthorizationBoundaryTest#policyQueueAndAcknowledgementCallsRequireOperationSpecificGrantBeforeJdbcOrOutbox");
                } else {
                    assertThat(classification).startsWith("TRUSTED");
                    assertThat(cells[4]).contains(
                        "ServiceSlaTrustedCallerInventoryTest#tenantEscalationProcessingRemainsExclusiveToScheduledActiveTenantWorker");
                }
                seenEscalation.add(method);
            }
        }
        assertThat(seenSla).containsExactlyInAnyOrderElementsOf(expectedSla.keySet());
        assertThat(seenEscalation).containsExactlyInAnyOrderElementsOf(expectedEscalation.keySet());
    }


    @Test
    void serviceSlaDashboardTenantAndAssignmentSelectorsHavePersistedRoleEvidence() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path runtimeFile = testRoot.resolve("com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        Path runtimeMatrix = repositoryRoot.resolve("backend/src/test/resources/runtime-authorization-matrix.json");
        assertThat(runtimeFile).isRegularFile();
        assertThat(matrix).isRegularFile();
        assertThat(runtimeMatrix).isRegularFile();

        String persisted = referencedTestBody(Files.readString(runtimeFile),
            "persistedServiceSlaDashboardStaysInsideTenantAndAssignedCaseSelectors");
        assertThat(persisted).contains(
            "SERVICE_VIEW",
            "SERVICE_ASSIGN",
            "Tenant A own assigned SLA case",
            "Tenant A peer assigned SLA case",
            "Tenant B assigned SLA case",
            "X-Tenant-ID",
            "dashboardA",
            "dashboardPeer",
            "dashboardManager",
            "dashboardB");

        String runtimeMatrixText = Files.readString(runtimeMatrix);
        assertThat(runtimeMatrixText).contains(
            "SLA_DASHBOARD_TENANT_A_ASSIGNED_VIEW_ONLY",
            "SLA_DASHBOARD_TENANT_A_PEER_ASSIGNED_VIEW_ONLY",
            "SLA_DASHBOARD_TENANT_A_SERVICE_ASSIGN_MANAGER",
            "SLA_DASHBOARD_TENANT_B_ASSIGNED_VIEW_ONLY",
            "GAP01-SLA-DASHBOARD-TENANT-A-ASSIGNED-ONLY",
            "GAP01-SLA-DASHBOARD-TENANT-A-FORGED-TENANT",
            "GAP01-SLA-DASHBOARD-TENANT-A-PEER-ASSIGNED-ONLY",
            "GAP01-SLA-DASHBOARD-TENANT-A-SERVICE-ASSIGN-TENANT-WIDE",
            "GAP01-SLA-DASHBOARD-TENANT-B-ASSIGNED-ONLY");

        List<String> matrixLines = Files.readAllLines(matrix);
        String dashboardRow = matrixLines.stream()
            .filter(line -> line.startsWith("| `ServiceSlaService#dashboard`")).findFirst()
            .orElseThrow(() -> new AssertionError("Missing ServiceSlaService#dashboard crosswalk row"));
        assertThat(dashboardRow).contains(
            "RuntimeAuthorizationPersistedRoleTest#persistedServiceSlaDashboardStaysInsideTenantAndAssignedCaseSelectors",
            "ServiceBoundaryMethodInventoryTest#serviceSlaDashboardTenantAndAssignmentSelectorsHavePersistedRoleEvidence",
            "DIRECT DENIAL + TENANT/ASSIGNMENT FILTER");
        assertThat(matrixLines).anyMatch(line -> line.startsWith("| 38 |"));

        String inventoryText = Files.readString(inventory);
        assertThat(inventoryText).contains(
            "RuntimeAuthorizationPersistedRoleTest#persistedServiceSlaDashboardStaysInsideTenantAndAssignedCaseSelectors",
            "ServiceBoundaryMethodInventoryTest#serviceSlaDashboardTenantAndAssignmentSelectorsHavePersistedRoleEvidence",
            "### 10.88");
    }

    @Test
    void serviceSlaPolicyUpdateUsesPersistedServiceAssignAndAuthenticatedTenant() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path runtimeFile = testRoot.resolve("com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        Path runtimeMatrix = repositoryRoot.resolve("backend/src/test/resources/runtime-authorization-matrix.json");
        assertThat(runtimeFile).isRegularFile();
        assertThat(matrix).isRegularFile();
        assertThat(runtimeMatrix).isRegularFile();

        String persisted = referencedTestBody(Files.readString(runtimeFile),
            "persistedServiceSlaPoliciesStayInsideAuthenticatedVendorTenantAndViewGrant");
        assertThat(persisted).contains(
            "SERVICE_ASSIGN",
            "tokenManager",
            "status().isForbidden()",
            "status().isOk()",
            "X-Tenant-ID",
            "SELECT response_target_minutes FROM service_sla_policies",
            "SELECT COUNT(*) FROM service_sla_policy_audit");

        String runtimeMatrixText = Files.readString(runtimeMatrix);
        assertThat(runtimeMatrixText).contains(
            "SLA_POLICY_TENANT_A_SERVICE_ASSIGN",
            "GAP01-SLA-POLICY-TENANT-A-SERVICE-ASSIGN-UPDATE");

        List<String> matrixLines = Files.readAllLines(matrix);
        String updateRow = matrixLines.stream()
            .filter(line -> line.startsWith("| `ServiceSlaService#updatePolicy`")).findFirst()
            .orElseThrow(() -> new AssertionError("Missing ServiceSlaService#updatePolicy crosswalk row"));
        assertThat(updateRow).contains(
            "RuntimeAuthorizationPersistedRoleTest#persistedServiceSlaPoliciesStayInsideAuthenticatedVendorTenantAndViewGrant",
            "ServiceBoundaryMethodInventoryTest#serviceSlaPolicyUpdateUsesPersistedServiceAssignAndAuthenticatedTenant",
            "DIRECT DENIAL");
        assertThat(matrixLines).anyMatch(line -> line.startsWith("| 39 |"));

        String inventoryText = Files.readString(inventory);
        assertThat(inventoryText).contains(
            "RuntimeAuthorizationPersistedRoleTest#persistedServiceSlaPoliciesStayInsideAuthenticatedVendorTenantAndViewGrant",
            "ServiceBoundaryMethodInventoryTest#serviceSlaPolicyUpdateUsesPersistedServiceAssignAndAuthenticatedTenant",
            "### 10.89");
    }

    @Test
    void vendorPaymentAccountSubmitPairsPersistedUpdateGrantWithTenantScopedAudit() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path runtimeFile = testRoot.resolve("com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        Path runtimeMatrix = repositoryRoot.resolve("backend/src/test/resources/runtime-authorization-matrix.json");
        assertThat(runtimeFile).isRegularFile();
        assertThat(matrix).isRegularFile();
        assertThat(runtimeMatrix).isRegularFile();

        String persisted = referencedTestBody(Files.readString(runtimeFile),
            "persistedVendorPaymentAccountListIsTenantScopedAndViewOnlyCannotSubmit");
        assertThat(persisted).contains(
            "TENANT_PROFILE_UPDATE",
            "paymentManager",
            "paymentUpdatePeer",
            "paymentManagerToken",
            "paymentUpdatePeerToken",
            "removedPaymentManagerAssignment",
            "revokedManagerSubmission",
            "Same-role peer update while primary assignment is revoked",
            "merchant-account-A-PEER-2468",
            "Restored same-bearer update-role lifecycle submission",
            "status().isForbidden()",
            "status().isOk()",
            "X-Tenant-ID",
            "merchant-account-A-NEW-9876",
            "merchant-account-B-SECRET-4321",
            "vendor_payment_account_events");

        Path serviceFile = repositoryRoot.resolve(
            "backend/src/main/java/com/saumya/pos/checkout/VendorPaymentAccountService.java");
        Path controllerFile = repositoryRoot.resolve(
            "backend/src/main/java/com/saumya/pos/checkout/VendorPaymentAccountController.java");
        assertThat(serviceFile).isRegularFile();
        assertThat(controllerFile).isRegularFile();
        String implementation = Files.readString(serviceFile);
        int submitMethod = implementation.indexOf("public View submit(Submit request)");
        int submitGuard = implementation.indexOf("var actor=actor(" + String.valueOf((char)34)
            + "TENANT_PROFILE_UPDATE" + String.valueOf((char)34) + ")",submitMethod);
        int accountLock = implementation.indexOf(
            "accounts.lockTenantProvider(actor.tenantId(),provider)",submitMethod);
        int accountWrite = implementation.indexOf("accounts.saveAndFlush",submitMethod);
        int eventWrite = implementation.indexOf("events.saveAndFlush",submitMethod);
        int actorHelper = implementation.indexOf("private AuthorizationContext.Context actor(String permission)");
        int membershipGuard = implementation.indexOf("actor.requireVendorMembership()",actorHelper);
        int permissionGuard = implementation.indexOf("actor.requirePermission(permission)",actorHelper);
        assertThat(submitMethod).isGreaterThanOrEqualTo(0);
        assertThat(submitGuard).isGreaterThan(submitMethod);
        assertThat(accountLock).isGreaterThan(submitGuard);
        assertThat(accountWrite).isGreaterThan(accountLock);
        assertThat(eventWrite).isGreaterThan(accountWrite);
        assertThat(membershipGuard).isGreaterThan(actorHelper);
        assertThat(permissionGuard).isGreaterThan(membershipGuard);

        String controller = Files.readString(controllerFile);
        assertThat(controller).contains(
            "@RequestMapping(" + String.valueOf((char)34) + "/api/v1/vendor/payment-accounts"
                + String.valueOf((char)34) + ")",
            "@PutMapping",
            "@PreAuthorize(" + String.valueOf((char)34)
                + "hasAuthority('TENANT_PROFILE_UPDATE')" + String.valueOf((char)34) + ")",
            "accounts.submit(");

        String runtimeMatrixText = Files.readString(runtimeMatrix);
        assertThat(runtimeMatrixText).contains(
            "VENDOR_PAYMENT_ACCOUNT_TENANT_A_UPDATE_ONLY",
            "GAP01-PAYMENT-ACCOUNT-TENANT-A-UPDATE-GRANTED");

        List<String> matrixLines = Files.readAllLines(matrix);
        String submitRow = matrixLines.stream()
            .filter(line -> line.startsWith("| `VendorPaymentAccountService#submit`")).findFirst()
            .orElseThrow(() -> new AssertionError("Missing VendorPaymentAccountService#submit crosswalk row"));
        assertThat(submitRow).contains(
            "RuntimeAuthorizationPersistedRoleTest#persistedVendorPaymentAccountListIsTenantScopedAndViewOnlyCannotSubmit",
            "ServiceBoundaryMethodInventoryTest#vendorPaymentAccountSubmitPairsPersistedUpdateGrantWithTenantScopedAudit",
            "DIRECT DENIAL");
        assertThat(matrixLines).anyMatch(line -> line.startsWith("| 40 |"));

        String inventoryText = Files.readString(inventory);
        assertThat(inventoryText).contains(
            "RuntimeAuthorizationPersistedRoleTest#persistedVendorPaymentAccountListIsTenantScopedAndViewOnlyCannotSubmit",
            "ServiceBoundaryMethodInventoryTest#vendorPaymentAccountSubmitPairsPersistedUpdateGrantWithTenantScopedAudit",
            "### 10.90");
    }

    @Test
    void quotationServiceMethodsPairAllNinePublicMethodsWithActorAndGrantDenials() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testFile = repositoryRoot.resolve(
            "backend/src/test/java/com/saumya/pos/marketplace/QuotationServiceAuthorizationBoundaryTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(testFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String source = Files.readString(testFile);
        Path runtimeFile = repositoryRoot.resolve(
            "backend/src/test/java/com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java");
        assertThat(runtimeFile).isRegularFile();
        String runtimeSource = Files.readString(runtimeFile);
        String persistedQuotation = referencedTestBody(
            runtimeSource,"persistedQuotationSelectorsRespectAssignedLeadAndCustomerOwnership");
        assertThat(persistedQuotation).contains(
            "relationshipASecondVendor","quotationASecondVendor","customerQuotesA).hasSize(2)",
            "X-Tenant-ID","quotation_audit_events","status().isNotFound()");
        String catalogueGrantDenied = referencedTestBody(
            source,"vendorCatalogueRequiresLeadViewBeforeDelegatingToCatalogue");
        String catalogueWrongActor = referencedTestBody(
            source,"nonVendorActorCannotInvokeVendorQuotationCatalogue");
        String vendorGrantDenied = referencedTestBody(
            source,"everyVendorQuotationEntryPointRejectsMissingMethodPermissionBeforeRepositories");
        String vendorWrongActor = referencedTestBody(
            source,"customerActorWithForgedLeadGrantsCannotInvokeAnyVendorQuotationEntryPoint");
        String customerDenied = referencedTestBody(
            source,"customerQuotationEntryPointsRejectVendorIdentityBeforeQuotationPersistence");

        assertThat(catalogueGrantDenied)
            .contains("service::vendorCatalogue","HttpStatus.FORBIDDEN","verifyNoInteractions(catalogue)");
        assertThat(catalogueWrongActor)
            .contains("service::vendorCatalogue","HttpStatus.FORBIDDEN","verifyNoInteractions(catalogue)");
        assertThat(vendorGrantDenied)
            .contains("viewService.create(","viewService.revise(","updateService.vendorDocument(",
                "updateService::vendorList","HttpStatus.FORBIDDEN","verifyNoInteractions(",
                "quotations","revisions","lines","audit","enquiries","catalogue","checkout","customers","vendorAudit");
        assertThat(vendorWrongActor)
            .contains("service.create(","service.revise(","service::vendorCatalogue",
                "service::vendorList","service.vendorDocument(","Set.of(\"LEAD_UPDATE\",\"LEAD_VIEW\")",
                "HttpStatus.FORBIDDEN","verifyNoInteractions(",
                "quotations","revisions","lines","audit","enquiries","catalogue","checkout","customers","vendorAudit");
        assertThat(customerDenied)
            .contains("service.customerList(","service.customerGet(","service.customerDocument(","service.decide(",
                "customers.resolve(","HttpStatus.FORBIDDEN","verifyNoInteractions(",
                "quotations","revisions","lines","audit","enquiries","catalogue","checkout","vendorAudit");

        List<String> vendorMethods = List.of(
            "create","revise","vendorCatalogue","vendorList","vendorDocument");
        List<String> customerMethods = List.of(
            "customerList","decide","customerDocument","customerGet");
        for (String method : vendorMethods) {
            boolean missingGrantInvocation =
                invocationOrReference(vendorGrantDenied,method)
                || invocationOrReference(catalogueGrantDenied,method);
            assertThat(missingGrantInvocation)
                .as("QuotationService#%s must be invoked by a missing-operation-grant 403 probe",method)
                .isTrue();
            boolean forgedActorInvocation =
                invocationOrReference(vendorWrongActor,method)
                || invocationOrReference(catalogueWrongActor,method);
            assertThat(forgedActorInvocation)
                .as("QuotationService#%s must be invoked by a forged CUSTOMER actor 403 probe",method)
                .isTrue();
        }
        for (String method : customerMethods) {
            assertThat(invocationOrReference(customerDenied,method))
                .as("QuotationService#%s must propagate the authenticated customer actor guard before collaborators",method)
                .isTrue();
        }

        String gateAnchor = "ServiceBoundaryMethodInventoryTest#quotationServiceMethodsPairAllNinePublicMethodsWithActorAndGrantDenials";
        List<String> matrixLines = Files.readAllLines(matrix);
        int start = matrixLines.indexOf("## 5. Method-level evidence crosswalk");
        int end = matrixLines.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String evidenceSet = matrixLines.stream()
            .filter(line -> line.startsWith("| `EVID-029` |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing QuotationService EVID-029 row"));
        assertThat(evidenceSet).contains(gateAnchor,
            "RuntimeAuthorizationPersistedRoleTest#persistedQuotationSelectorsRespectAssignedLeadAndCustomerOwnership");
        String persistedMatrixRow = matrixLines.stream()
            .filter(line -> line.startsWith("| 26 |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing persisted quotation selector row 26"));
        assertThat(persistedMatrixRow).contains("Tenant A","Tenant B");

        Set<String> expected = new LinkedHashSet<>();
        expected.addAll(vendorMethods);
        expected.addAll(customerMethods);
        Set<String> seen = new LinkedHashSet<>();
        for (String line : matrixLines.subList(start,end)) {
            if (!line.startsWith("| `QuotationService#")) continue;
            String[] cells = line.split("\\|",-1);
            assertThat(cells).hasSize(7);
            String methodKey = cells[1].trim().replace("`","");
            String method = methodKey.substring(methodKey.lastIndexOf('#')+1)
                .replaceFirst(" overload [0-9]+/[0-9]+$","");
            assertThat(expected).contains(method);
            assertThat(cells[4]).contains(gateAnchor);
            assertThat(cells[5].trim()).startsWith("`DIRECT DENIAL / DELEGATED GUARD");
            if (List.of("customerList","customerGet","decide").contains(method)) {
                assertThat(cells[4]).contains(
                    "RuntimeAuthorizationPersistedRoleTest#persistedQuotationSelectorsRespectAssignedLeadAndCustomerOwnership");
            }
            assertThat(seen.add(method)).as("QuotationService method appears once: %s",method).isTrue();
        }
        assertThat(seen).containsExactlyInAnyOrderElementsOf(expected);

        List<String> inventoryLines = Files.readAllLines(inventory);
        int inventoryStart = -1;
        int inventoryEnd = -1;
        for (int i=0;i<inventoryLines.size();i++) {
            String line = inventoryLines.get(i);
            if (inventoryStart<0 && line.startsWith("## 9. Complete public business-method inventory")) {
                inventoryStart=i;
            } else if (inventoryStart>=0 && line.startsWith("### 9.1")) {
                inventoryEnd=i;
                break;
            }
        }
        assertThat(inventoryStart).isGreaterThanOrEqualTo(0);
        assertThat(inventoryEnd).isGreaterThan(inventoryStart);
        String quotationRow = inventoryLines.subList(inventoryStart,inventoryEnd).stream()
            .filter(line -> line.startsWith("| QuotationService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing QuotationService §9 row"));
        assertThat(quotationRow).contains(gateAnchor,
            "RuntimeAuthorizationPersistedRoleTest#persistedQuotationSelectorsRespectAssignedLeadAndCustomerOwnership");
    }


    @Test
    void paymentCheckoutTenderMethodsRequireOperationGrantBeforeOrderAndTenderReads() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path serviceFile = repositoryRoot.resolve(
            "backend/src/main/java/com/saumya/pos/checkout/PaymentCheckoutService.java");
        Path unitFile = testRoot.resolve("com/saumya/pos/PaymentCheckoutServiceTest.java");
        Path runtimeFile = testRoot.resolve("com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        Path runtimeMatrix = repositoryRoot.resolve("backend/src/test/resources/runtime-authorization-matrix.json");
        assertThat(serviceFile).isRegularFile();
        assertThat(unitFile).isRegularFile();
        assertThat(runtimeFile).isRegularFile();
        assertThat(matrix).isRegularFile();
        assertThat(runtimeMatrix).isRegularFile();

        String service = Files.readString(serviceFile);
        String unitTest = referencedTestBody(Files.readString(unitFile),
            "posTenderMutationsRejectMissingOperationGrantBeforeOrderLookup");
        String independentGrantTest = referencedTestBody(Files.readString(unitFile),
            "tenderRequiresEveryPermissionIndependentlyBeforeOrderLookup");
        assertThat(unitTest).contains(
            "tenderService.tender(",
            "cashTenderService.tender(",
            "finalizeService.finalizeTenders(",
            "unknownService.unknown(",
            "reconcileService.reconcileProvider(",
            "POS_TENDER_EXTERNAL_RECORD",
            "POS_TENDER_CASH_RECORD",
            "assertDenied(",
            "verifyNoInteractions(");
        assertThat(independentGrantTest).contains(
            "POS_VIEW","POS_SALE_CREATE","POS_TENDER_EXTERNAL_RECORD","POS_TENDER_CASH_RECORD",
            "requiredPermissions=List.of(","effectiveGrants.remove(missingPermission)",
            "service.tender(","assertDenied(","verifyNoInteractions(orders,attempts)");
        assertThat(independentGrantTest).contains(
            "entry.getKey()","entry.getValue()","for (String missingPermission : requiredPermissions)");

        int tenderStart = service.indexOf("public TenderSummary tender(");
        int finalizeStart = service.indexOf("public TenderSummary finalizeTenders(", tenderStart);
        assertThat(tenderStart).isGreaterThanOrEqualTo(0);
        assertThat(finalizeStart).isGreaterThan(tenderStart);
        assertInSourceOrder(service.substring(tenderStart, finalizeStart),
            "PaymentCheckoutService#tender must require operation grants before order lookup",
            "retail.authorize(scope,username,\"POS_VIEW\",\"POS_SALE_CREATE\",",
            "var order=owned(username,id,false);");

        int finalizeEnd = service.indexOf("public record View(", finalizeStart);
        assertThat(finalizeEnd).isGreaterThan(finalizeStart);
        assertInSourceOrder(service.substring(finalizeStart, finalizeEnd),
            "PaymentCheckoutService#finalizeTenders must require operation grants before order lookup",
            "retail.authorize(scope,username,\"POS_VIEW\",\"POS_SALE_CREATE\")",
            "var order=owned(username,id,false);");

        int unknownStart = service.indexOf("public View unknown(", finalizeEnd);
        int reviewStart = service.indexOf("private DraftOrder supervisorOrder(", unknownStart);
        assertThat(unknownStart).isGreaterThan(finalizeEnd);
        assertThat(reviewStart).isGreaterThan(unknownStart);
        assertInSourceOrder(service.substring(unknownStart, reviewStart),
            "PaymentCheckoutService#unknown must require its external-tender grant before order lookup",
            "retail.authorize(scope, username, \"POS_VIEW\", \"POS_TENDER_EXTERNAL_RECORD\")",
            "var order = owned(username, id, false);");

        int reconcileStart = service.indexOf("public View reconcileProvider(", unknownStart);
        assertThat(reconcileStart).isGreaterThan(unknownStart);
        assertInSourceOrder(service.substring(reconcileStart, reviewStart),
            "PaymentCheckoutService#reconcileProvider must require its external-tender grant before order or tender lookup",
            "retail.authorize(scope, username, \"POS_VIEW\", \"POS_TENDER_EXTERNAL_RECORD\")",
            "var order = owned(username, id, false);",
            "var attempt = tenders(order)");

        String persistedTest = referencedTestBody(Files.readString(runtimeFile),
            "persistedRoleIsBoundToSameTenantBranchAndAssignedRegisterResources");
        assertThat(persistedTest).contains(
            "runtime-pos-tender-branch-a",
            "runtime-pos-tender-branch-b",
            "BRANCH-A-PRIVATE-MERCHANT",
            "BRANCH-B-PRIVATE-MERCHANT",
            "unassignedPeerToken",
            "status().isForbidden()",
            "status().isNotFound()");

        String runtimeMatrixText = Files.readString(runtimeMatrix);
        assertThat(runtimeMatrixText).contains(
            "GAP01-POS-TENDER-BRANCH-A-OWN",
            "GAP01-POS-TENDER-BRANCH-B-OWN",
            "GAP01-POS-TENDER-CROSS-BRANCH-A-TO-B",
            "GAP01-POS-TENDER-CROSS-BRANCH-B-TO-A",
            "GAP01-POS-TENDER-UNASSIGNED-REGISTER-DENIED");

        List<String> matrixLines = Files.readAllLines(matrix);
        for (String method : List.of("tender", "finalizeTenders", "unknown", "reconcileProvider")) {
            String row = matrixLines.stream()
                .filter(line -> line.startsWith("| `PaymentCheckoutService#" + method + "`"))
                .findFirst().orElseThrow(() -> new AssertionError("Missing PaymentCheckoutService#" + method));
            assertThat(row).contains(
                "PaymentCheckoutServiceTest#posTenderMutationsRejectMissingOperationGrantBeforeOrderLookup",
                "ServiceBoundaryMethodInventoryTest#paymentCheckoutTenderMethodsRequireOperationGrantBeforeOrderAndTenderReads",
                "DIRECT");
            if (method.equals("tender")) {
                assertThat(row).contains(
                    "PaymentCheckoutServiceTest#tenderRequiresEveryPermissionIndependentlyBeforeOrderLookup");
            }
        }
        String statusRow = matrixLines.stream()
            .filter(line -> line.startsWith("| `PaymentCheckoutService#tenderStatus`")).findFirst()
            .orElseThrow(() -> new AssertionError("Missing PaymentCheckoutService#tenderStatus"));
        assertThat(statusRow).contains(
            "RuntimeAuthorizationPersistedRoleTest#persistedRoleIsBoundToSameTenantBranchAndAssignedRegisterResources",
            "ServiceBoundaryMethodInventoryTest#paymentCheckoutTenderMethodsRequireOperationGrantBeforeOrderAndTenderReads");
        assertThat(matrixLines).anyMatch(line -> line.startsWith("| 36 |"));

        String inventoryText = Files.readString(inventory);
        assertThat(inventoryText).contains(
            "PaymentCheckoutServiceTest#posTenderMutationsRejectMissingOperationGrantBeforeOrderLookup",
            "PaymentCheckoutServiceTest#tenderRequiresEveryPermissionIndependentlyBeforeOrderLookup",
            "RuntimeAuthorizationPersistedRoleTest#persistedRoleIsBoundToSameTenantBranchAndAssignedRegisterResources",
            "ServiceBoundaryMethodInventoryTest#paymentCheckoutTenderMethodsRequireOperationGrantBeforeOrderAndTenderReads",
            "### 10.86");
    }

    @Test
    void productImageVendorSelectorsPairTenantFiltersWithPersistedActorEvidence() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path directFile = testRoot.resolve(
            "com/saumya/pos/catalog/ProductImageServiceAuthorizationBoundaryTest.java");
        Path runtimeFile = testRoot.resolve("com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        Path runtimeMatrix = repositoryRoot.resolve("backend/src/test/resources/runtime-authorization-matrix.json");
        assertThat(directFile).isRegularFile();
        assertThat(runtimeFile).isRegularFile();
        assertThat(matrix).isRegularFile();
        assertThat(runtimeMatrix).isRegularFile();

        String directSource = Files.readString(directFile);
        String deniedVendorMethods = referencedTestBody(directSource,
            "everyVendorImageOperationRequiresItsOwnPermissionBeforeRepositoryOrObjectStorageAccess");
        assertThat(deniedVendorMethods).contains(
            "assertForbidden(() -> service.listVendor(",
            "assertForbidden(() -> service.upload(",
            "assertForbidden(() -> service.deactivate(",
            "assertForbidden(() -> service.vendorImage(",
            "verifyNoInteractions(products, images, storage, events, catalog)");
        String forbiddenHelper = referencedTestBody(directSource, "assertForbidden");
        assertThat(forbiddenHelper).contains(
            "assertThatThrownBy(action)",
            "error.getStatusCode()",
            "HttpStatus.FORBIDDEN");

        String customerActorDenied = referencedTestBody(directSource,
            "customerActorCannotInvokeVendorImageOperationsEvenWithForgedProductPermissions");
        assertThat(customerActorDenied).contains(
            "PRODUCT_VIEW", "PRODUCT_UPDATE", "service.listVendor(", "service.upload(",
            "service.deactivate(", "service.vendorImage(",
            "verifyNoInteractions(products, images, storage, events, catalog)");
        String direct = referencedTestBody(directSource,
            "vendorImageRejectsForeignImageIdBeforeObjectStorageRead");
        assertThat(direct).contains(
            "service.vendorImage(",
            "findByTenantIdAndProductIdAndIdAndDeletedAtIsNull(",
            "verifyNoInteractions(storage, events, catalog)");

        String persisted = referencedTestBody(Files.readString(runtimeFile),
            "persistedVendorProductImageSelectorsStayInsideAuthenticatedTenant");
        assertThat(persisted).contains(
            "product_image_metadata",
            "runtime.product.image.foreign@example.test",
            "tenantAToken",
            "tenantBToken",
            "X-Tenant-ID",
            "Tenant A private product image",
            "Tenant B private product image",
            "status().isNotFound()");

        String runtimeMatrixText = Files.readString(runtimeMatrix);
        assertThat(runtimeMatrixText).contains(
            "GAP01-PRODUCT-IMAGES-TENANT-A-OWN",
            "GAP01-PRODUCT-IMAGES-TENANT-A-FORGED-TENANT",
            "GAP01-PRODUCT-IMAGES-TENANT-B-OWN",
            "GAP01-PRODUCT-IMAGES-CROSS-TENANT-PRODUCT-A",
            "GAP01-PRODUCT-IMAGES-CROSS-TENANT-PRODUCT-B",
            "GAP01-PRODUCT-IMAGES-CROSS-IMAGE-ID-A",
            "GAP01-PRODUCT-IMAGES-CROSS-IMAGE-ID-B");

        List<String> matrixLines = Files.readAllLines(matrix);
        for (String method : List.of("listVendor", "upload", "deactivate", "vendorImage")) {
            String row = matrixLines.stream()
                .filter(line -> line.startsWith("| `ProductImageService#" + method + "`"))
                .findFirst().orElseThrow(() -> new AssertionError("Missing ProductImageService#" + method));
            assertThat(row).contains(
                "ProductImageServiceAuthorizationBoundaryTest#everyVendorImageOperationRequiresItsOwnPermissionBeforeRepositoryOrObjectStorageAccess",
                "ProductImageServiceAuthorizationBoundaryTest#customerActorCannotInvokeVendorImageOperationsEvenWithForgedProductPermissions",
                "ServiceBoundaryMethodInventoryTest#productImageVendorSelectorsPairTenantFiltersWithPersistedActorEvidence");
            if (method.equals("listVendor") || method.equals("vendorImage")) {
                assertThat(row).contains(
                    "RuntimeAuthorizationPersistedRoleTest#persistedVendorProductImageSelectorsStayInsideAuthenticatedTenant");
            }
            if (method.equals("vendorImage")) {
                assertThat(row).contains(
                    "ProductImageServiceAuthorizationBoundaryTest#vendorImageRejectsForeignImageIdBeforeObjectStorageRead");
            }
        }
        assertThat(matrixLines).anyMatch(line -> line.startsWith("| 37 |"));

        String inventoryText = Files.readString(inventory);
        assertThat(inventoryText).contains(
            "ProductImageServiceAuthorizationBoundaryTest#vendorImageRejectsForeignImageIdBeforeObjectStorageRead",
            "RuntimeAuthorizationPersistedRoleTest#persistedVendorProductImageSelectorsStayInsideAuthenticatedTenant",
            "ServiceBoundaryMethodInventoryTest#productImageVendorSelectorsPairTenantFiltersWithPersistedActorEvidence",
            "### 10.87");
    }


    @Test
    void productImagePublicSelectorsPairSelectedSellerAndPublishedProductGuards() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path mainRoot = repositoryRoot.resolve("backend/src/main/java");
        Path directFile = testRoot.resolve("com/saumya/pos/catalog/ProductImageServiceAuthorizationBoundaryTest.java");
        Path serviceFile = mainRoot.resolve("com/saumya/pos/catalog/ProductImageService.java");
        Path controllerFile = mainRoot.resolve("com/saumya/pos/marketplace/ProductImageController.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(directFile).isRegularFile();
        assertThat(serviceFile).isRegularFile();
        assertThat(controllerFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String directSource = Files.readString(directFile);
        String unselected = referencedTestBody(directSource,
            "publicImageRoutesRejectAnUnselectedSellerBeforeImageRepositoryOrStorageAccess");
        assertThat(unselected).contains("service.publicList(", "service.publicImage(",
            "verify(catalog, times(2)).requireSelectedOnlineVendor",
            "verifyNoInteractions(products, images, storage, events)");
        String unpublished = referencedTestBody(directSource,
            "publicImageMethodsRequirePublishedProductBeforeImageMetadataOrStorage");
        assertThat(unpublished).contains("service.publicList(", "service.publicImage(",
            "catalog.published(7L, 101L)", "verify(catalog, times(2)).published(7L, 101L)",
            "verifyNoInteractions(products, images, storage, events)");
        String notFound = referencedTestBody(directSource, "assertNotFound");
        assertThat(notFound).contains("HttpStatus.NOT_FOUND", "error.getStatusCode()");

        String service = Files.readString(serviceFile);
        int listStart = service.indexOf("public List<ImageView> publicList(");
        int imageStart = service.indexOf("public ImageContent publicImage(");
        int serviceEnd = service.lastIndexOf("\n}");
        assertThat(listStart).isGreaterThanOrEqualTo(0);
        assertThat(imageStart).isGreaterThan(listStart);
        assertThat(serviceEnd).isGreaterThan(imageStart);
        assertInSourceOrder(service.substring(listStart,imageStart),
            "publicList must select seller and published product before image metadata lookup",
            "catalog.requireSelectedOnlineVendor(slug)",
            "catalog.published(vendor.id(),productId)",
            "images.findByTenantIdAndProductIdAndDeletedAtIsNullOrderByCreatedAtDesc(vendor.id(),productId)");
        assertInSourceOrder(service.substring(imageStart,serviceEnd),
            "publicImage must select seller and published product before image lookup/storage",
            "catalog.requireSelectedOnlineVendor(slug)",
            "catalog.published(vendor.id(),productId)",
            "images.findByTenantIdAndProductIdAndIdAndDeletedAtIsNull(vendor.id(),productId,imageId)",
            "storage.get(image.objectKey())");

        String controller = Files.readString(controllerFile);
        assertInSourceOrder(controller,"public image routes are public and delegate to guarded service methods",
            "@GetMapping(\"/api/v1/marketplace/vendors/{slug}/products/{productId}/images\")",
            "@PreAuthorize(\"permitAll()\")",
            "public List<ProductImageService.ImageView> listPublic(",
            "return service.publicList(slug,productId);",
            "@GetMapping(\"/api/v1/marketplace/vendors/{slug}/products/{productId}/images/{imageId}\")",
            "@PreAuthorize(\"permitAll()\")",
            "public ResponseEntity<byte[]> readPublic(",
            "return response(service.publicImage(slug,productId,imageId),CacheControl.noCache().cachePublic());");

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String gate = "ServiceBoundaryMethodInventoryTest#productImagePublicSelectorsPairSelectedSellerAndPublishedProductGuards";
        String backtick = String.valueOf((char) 96);
        List<String> publicRows = rows.subList(start,end).stream()
            .filter(line -> line.startsWith("| " + backtick + "ProductImageService#publicList" + backtick)
                || line.startsWith("| " + backtick + "ProductImageService#publicImage" + backtick)).toList();
        assertThat(publicRows).hasSize(2);
        for(String row:publicRows) {
            String[] cells = row.split("\\|",-1);
            assertThat(cells).hasSize(7);
            assertThat(cells[4]).contains(
                "ProductImageServiceAuthorizationBoundaryTest#publicImageRoutesRejectAnUnselectedSellerBeforeImageRepositoryOrStorageAccess",
                "ProductImageServiceAuthorizationBoundaryTest#publicImageMethodsRequirePublishedProductBeforeImageMetadataOrStorage",
                gate);
            assertThat(cells[5].trim()).contains("PUBLIC FILTERED READ");
        }
        String evidence = rows.stream().filter(line -> line.startsWith("| " + backtick + "EVID-013" + backtick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-013"));
        assertThat(evidence).contains(gate);
        String inventoryText = Files.readString(inventory);
        String component = Files.readAllLines(inventory).stream()
            .filter(line -> line.startsWith("| ProductImageService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing ProductImageService"));
        assertThat(component).contains(gate);
        assertThat(inventoryText).contains("### 10.120");
    }

    @Test
    void saleDiscountServiceRequiresVendorTenantAndGrantBeforePolicyRead() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path mainRoot = repositoryRoot.resolve("backend/src/main/java");
        Path serviceFile = mainRoot.resolve("com/saumya/pos/checkout/SaleDiscountService.java");
        Path checkoutFile = mainRoot.resolve("com/saumya/pos/checkout/CheckoutService.java");
        Path testFile = testRoot.resolve("com/saumya/pos/SaleDiscountServiceTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(serviceFile).isRegularFile();
        assertThat(checkoutFile).isRegularFile();
        assertThat(testFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String service = Files.readString(serviceFile);
        assertInSourceOrder(service,
            "SaleDiscountService#calculate must resolve the current actor, verify active vendor membership, require POS_DISCOUNT_APPLY and bind the caller-supplied tenant before policy reads",
            "var actor=authorization.current();",
            "actor.requireVendorMembership();",
            "actor.requirePermission(\"POS_DISCOUNT_APPLY\");",
            "actor.requireTenant(tenant);",
            "var maximum=policy.maximum(tenant);");

        String tests = Files.readString(testFile);
        String noDiscount = referencedTestBody(tests,"zeroDiscountNeedsNoOverridePermission");
        assertThat(noDiscount).contains("service.calculate(1,lines,null)","verifyNoInteractions(authorization)");
        String customerDenied = referencedTestBody(tests,
            "customerActorWithForgedDiscountGrantIsRejectedBeforeTenantPolicyRead");
        assertThat(customerDenied).contains("POS_DISCOUNT_APPLY","service.calculate(1,lines,request())","policyReads).isZero()");
        String tenantDenied = referencedTestBody(tests,"vendorTenantMismatchIsRejectedBeforeTenantPolicyRead");
        assertThat(tenantDenied).contains("service.calculate(8,lines,request())","policyReads).isZero()");
        String missingGrant = referencedTestBody(tests,"missingPermissionDeniesAppliedDiscountBeforeTenantPolicyRead");
        assertThat(missingGrant).contains("service.calculate(1,lines,request())","policyReads).isZero()");

        String checkout = Files.readString(checkoutFile);
        assertThat(checkout).contains(
            "retail.authorize(scope,username,\"POS_VIEW\",\"POS_SALE_CREATE\")",
            "retail.authorize(scope,username,\"POS_SALE_CREATE\",\"POS_TENDER_CASH_RECORD\",\"POS_RECEIPT_VIEW\")",
            "private Draft create(",
            "discounts.calculate(");
        assertInSourceOrder(checkout,
            "CheckoutService.pos must authorize its POS scope before reserving a draft and invoking the discount calculator",
            "public Draft pos(String username, String clientKey, PosDraft request)",
            "retail.authorize(scope,username,\"POS_VIEW\",\"POS_SALE_CREATE\")",
            "return reservePos(scope, clientKey, request,");
        assertInSourceOrder(checkout,
            "CheckoutService.cashSale must authorize sale/tender/receipt grants before reserving a draft and invoking the discount calculator",
            "public Map<String, Object> cashSale(String username, String clientKey, CashSale request)",
            "retail.authorize(scope,username,\"POS_SALE_CREATE\",\"POS_TENDER_CASH_RECORD\",\"POS_RECEIPT_VIEW\")",
            "var draft=reservePos(");
        List<Path> discountCallers = new ArrayList<>();
        try (var files = Files.walk(mainRoot)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                if (Files.readString(file).contains("discounts.calculate(")) discountCallers.add(file);
            }
        }
        assertThat(discountCallers).containsExactly(checkoutFile);

        List<String> matrixLines = Files.readAllLines(matrix);
        String methodRow = matrixLines.stream()
            .filter(line -> line.startsWith("| `SaleDiscountService#calculate`")).findFirst()
            .orElseThrow(() -> new AssertionError("Missing SaleDiscountService#calculate crosswalk row"));
        assertThat(methodRow).contains(
            "SaleDiscountServiceTest#customerActorWithForgedDiscountGrantIsRejectedBeforeTenantPolicyRead",
            "SaleDiscountServiceTest#vendorTenantMismatchIsRejectedBeforeTenantPolicyRead",
            "ServiceBoundaryMethodInventoryTest#saleDiscountServiceRequiresVendorTenantAndGrantBeforePolicyRead",
            "TRUSTED POS CHECKOUT PORT");
        String evidenceRow = matrixLines.stream().filter(line -> line.startsWith("| `EVID-046` |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-046"));
        assertThat(evidenceRow).contains(
            "SaleDiscountServiceTest#customerActorWithForgedDiscountGrantIsRejectedBeforeTenantPolicyRead",
            "SaleDiscountServiceTest#vendorTenantMismatchIsRejectedBeforeTenantPolicyRead",
            "ServiceBoundaryMethodInventoryTest#saleDiscountServiceRequiresVendorTenantAndGrantBeforePolicyRead");
        String inventoryText = Files.readString(inventory);
        assertThat(inventoryText).contains(
            "SaleDiscountServiceTest#customerActorWithForgedDiscountGrantIsRejectedBeforeTenantPolicyRead",
            "ServiceBoundaryMethodInventoryTest#saleDiscountServiceRequiresVendorTenantAndGrantBeforePolicyRead",
            "### 10.92");
    }

    @Test
    void serviceVisitServiceMethodEvidenceMatchesActorAndOwnershipDenials() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path testFile = testRoot.resolve(
            "com/saumya/pos/service/ServiceVisitServiceAuthorizationBoundaryTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(testFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String source = Files.readString(testFile);
        String viewOnly = referencedTestBody(source, "viewOnlyEmployeeCannotScheduleOrReassignVisits");
        String unrelatedGrant = referencedTestBody(source, "unrelatedVendorGrantCannotReadVisitQueue");
        String selectors = referencedTestBody(
            source, "assignmentAndDetailSelectorsRejectMissingServicePermissionsBeforeJdbc");
        String transition = referencedTestBody(
            source, "transitionSpecificPermissionIsRequiredBeforeVisitLockOrRead");
        String customerOwnership = referencedTestBody(
            source, "customerVisitLookupUsesOnlyAuthenticatedPaidOrderReferences");
        String customerMismatch = referencedTestBody(
            source, "mismatchedCustomerPrincipalIsRejectedBeforeOrderLookup");

        assertThat(viewOnly).contains("create(", "assign(", "HttpStatus.FORBIDDEN",
            "verifyNoInteractions(db,orders,outbox)");
        assertThat(unrelatedGrant).contains("service()::vendorList", "HttpStatus.FORBIDDEN",
            "verifyNoInteractions(db,orders,outbox)");
        assertThat(selectors).contains("service()::eligibleAssignees", "vendorGet(", "recordNote(",
            "HttpStatus.FORBIDDEN", "verifyNoInteractions(db,orders,outbox,serviceSla)");
        assertThat(transition).contains("updateStatus(", "HttpStatus.FORBIDDEN",
            "verifyNoInteractions(db,orders,outbox,serviceSla)");
        assertThat(customerMismatch).contains("customerList(", "customerGet(",
            "HttpStatus.FORBIDDEN", "verifyNoInteractions(db,orders,outbox)");
        assertThat(customerOwnership).contains("customerList(", "customerGet(",
            "customerPaidOnlineOrderReferences", "times(2)", "HttpStatus.NOT_FOUND",
            "verifyNoInteractions(db,outbox)");

        Map<String, String> denialByMethod = Map.ofEntries(
            Map.entry("eligibleAssignees", "assignmentAndDetailSelectorsRejectMissingServicePermissionsBeforeJdbc"),
            Map.entry("vendorList", "unrelatedVendorGrantCannotReadVisitQueue"),
            Map.entry("vendorGet", "assignmentAndDetailSelectorsRejectMissingServicePermissionsBeforeJdbc"),
            Map.entry("create", "viewOnlyEmployeeCannotScheduleOrReassignVisits"),
            Map.entry("assign", "viewOnlyEmployeeCannotScheduleOrReassignVisits"),
            Map.entry("updateStatus", "transitionSpecificPermissionIsRequiredBeforeVisitLockOrRead"),
            Map.entry("recordNote", "assignmentAndDetailSelectorsRejectMissingServicePermissionsBeforeJdbc"),
            Map.entry("customerList", "mismatchedCustomerPrincipalIsRejectedBeforeOrderLookup"),
            Map.entry("customerGet", "mismatchedCustomerPrincipalIsRejectedBeforeOrderLookup")
        );

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        Set<String> seen = new TreeSet<>();
        for (String line : rows.subList(start, end)) {
            if (!line.startsWith("| `ServiceVisitService#")) continue;
            String[] cells = line.split("\\|", -1);
            assertThat(cells).hasSize(7);
            String methodKey = cells[1].trim().replace("`", "");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#') + 1);
            String testMethod = denialByMethod.get(methodName);
            assertThat(testMethod).as("linked denial test for %s", methodKey).isNotNull();

            String denialBody = referencedTestBody(source, testMethod);
            assertThat(invocationOrReference(denialBody, methodName))
                .as("%s must be invoked by its linked actor/ownership denial test", methodKey)
                .isTrue();
            assertThat(cells[4]).contains(
                "ServiceVisitServiceAuthorizationBoundaryTest#" + testMethod,
                "ServiceBoundaryMethodInventoryTest#serviceVisitServiceMethodEvidenceMatchesActorAndOwnershipDenials");

            String classification = cells[5].trim().replace("`", "");
            if (Set.of("customerList", "customerGet").contains(methodName)) {
                assertThat(classification).startsWith("DELEGATED CUSTOMER GUARD");
                assertThat(denialBody).contains("HttpStatus.FORBIDDEN", "verifyNoInteractions(db,orders,outbox)");
                assertThat(customerOwnership).contains("customerPaidOnlineOrderReferences", "times(2)");
            } else {
                assertThat(classification).startsWith("DIRECT DENIAL");
                assertThat(denialBody).contains("HttpStatus.FORBIDDEN", "verifyNoInteractions");
            }
            seen.add(methodName);
        }
        assertThat(seen).containsExactlyInAnyOrderElementsOf(denialByMethod.keySet());
    }

    @Test
    void marketplaceCustomerSelectorsPairCrossVendorIdentityWithSurveyOwnership() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path runtimeFile = repositoryRoot.resolve(
            "backend/src/test/java/com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java");
        Path matrixFile = repositoryRoot.resolve("backend/src/test/resources/runtime-authorization-matrix.json");
        Path gapFile = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(runtimeFile).isRegularFile();
        assertThat(matrixFile).isRegularFile();
        assertThat(gapFile).isRegularFile();

        String source = Files.readString(runtimeFile);
        String persisted = referencedTestBody(
            source,"persistedCustomerMarketplaceRequestAndSurveySelectorsStayInsideOwnedRequests");
        assertThat(persisted).contains(
            "runtime.marketplace.vendor.b.",
            "relationshipASecondVendor",
            "enquiryASecondVendor",
            "surveyASecondVendor",
            "Customer A private Marketplace request - Vendor B",
            "X-Tenant-ID",
            "/api/v1/customer/requests",
            "/api/v1/customer/site-surveys/",
            "status().isNotFound()",
            "customer_confirmed_at");

        List<String> matrixRows = Files.readAllLines(gapFile);
        String persistedRow = matrixRows.stream()
            .filter(line -> line.startsWith("| 49 |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing cross-vendor Marketplace selector row"));
        assertThat(persistedRow).contains(
            "persistedCustomerMarketplaceRequestAndSurveySelectorsStayInsideOwnedRequests",
            "GAP01-CUSTOMER-MARKETPLACE-REQUESTS-CROSS-VENDOR-LIST-OWN",
            "GAP01-CUSTOMER-MARKETPLACE-SURVEY-CROSS-VENDOR-CONFIRM-PEER-DENIED");
        String evidenceRow = matrixRows.stream()
            .filter(line -> line.startsWith("| `EVID-009` |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing Marketplace EVID-009 row"));
        String gateAnchor = "ServiceBoundaryMethodInventoryTest#marketplaceCustomerSelectorsPairCrossVendorIdentityWithSurveyOwnership";
        assertThat(evidenceRow).contains(gateAnchor);
        String inventoryText = Files.readString(inventory);
        assertThat(inventoryText).contains(gateAnchor,
            "RuntimeAuthorizationPersistedRoleTest#persistedCustomerMarketplaceRequestAndSurveySelectorsStayInsideOwnedRequests");
        for (String method : List.of("customerRequests","confirmSurvey")) {
            String row = matrixRows.stream()
                .filter(line -> line.startsWith("| `MarketplaceEnquiryService#" + method + "`"))
                .findFirst().orElseThrow(() -> new AssertionError("Missing MarketplaceEnquiryService#" + method + " row"));
            assertThat(row).contains(gateAnchor);
        }
        String runtimeJson = Files.readString(matrixFile);
        assertThat(runtimeJson).contains(
            "GAP01-CUSTOMER-MARKETPLACE-REQUESTS-CROSS-VENDOR-LIST-OWN",
            "GAP01-CUSTOMER-MARKETPLACE-REQUESTS-CROSS-VENDOR-ID-OWN",
            "GAP01-CUSTOMER-MARKETPLACE-REQUESTS-CROSS-VENDOR-ID-PEER-EMPTY",
            "GAP01-CUSTOMER-MARKETPLACE-SURVEY-CROSS-VENDOR-CONFIRM-OWN",
            "GAP01-CUSTOMER-MARKETPLACE-SURVEY-CROSS-VENDOR-CONFIRM-PEER-DENIED");
    }



    @Test
    void marketplaceEnquiryServiceMethodsPairDenialsWithPersistedScopeEvidence() throws Exception {
        String gateRef = "ServiceBoundaryMethodInventoryTest#marketplaceEnquiryServiceMethodsPairDenialsWithPersistedScopeEvidence";
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path serviceTestFile = testRoot.resolve(
            "com/saumya/pos/MarketplaceEnquiryServiceAuthorizationBoundaryTest.java");
        Path runtimeTestFile = testRoot.resolve(
            "com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java");
        Path implementationFile = repositoryRoot.resolve(
            "backend/src/main/java/com/saumya/pos/marketplace/MarketplaceEnquiryService.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(serviceTestFile).isRegularFile();
        assertThat(runtimeTestFile).isRegularFile();
        assertThat(implementationFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String serviceTests = Files.readString(serviceTestFile);
        String runtimeTests = Files.readString(runtimeTestFile);
        String implementation = Files.readString(implementationFile);
        Map<String,List<String>> methodTests = Map.ofEntries(
            Map.entry("submit",List.of(
                "publicSubmissionRequiresExplicitSharingConsentBeforeTenantLookup",
                "linkedEnquiryUsesExactDelegatedConsentAndRestoresCustomerContext")),
            Map.entry("customerRequests",List.of(
                "customerHistoryAndSurveyConfirmationRejectVendorBeforeCustomerOwnedQueries")),
            Map.entry("confirmSurvey",List.of(
                "customerHistoryAndSurveyConfirmationRejectVendorBeforeCustomerOwnedQueries")),
            Map.entry("leads",List.of(
                "vendorInboxRejectsCustomerBeforeAnyPersistenceAccess",
                "vendorInboxRequiresDedicatedLeadPermissionBeforeQuerying",
                "vendorInboxUsesOnlyAuthenticatedTenantAndAuditsTheRead")),
            Map.entry("leadAssignees",List.of(
                "leadAssigneeAndMutationMethodsRejectMissingSpecificGrantsBeforeJdbcOrRepositoryAccess")),
            Map.entry("updateLeadStatus",List.of(
                "leadAssigneeAndMutationMethodsRejectMissingSpecificGrantsBeforeJdbcOrRepositoryAccess")),
            Map.entry("assignLead",List.of(
                "leadAssigneeAndMutationMethodsRejectMissingSpecificGrantsBeforeJdbcOrRepositoryAccess"))
        );
        Map<String,List<String>> persistedTests = Map.ofEntries(
            Map.entry("leads",List.of(
                "persistedLeadAndSiteSurveyAssignmentRestrictSameRolePeersOnSelectors")),
            Map.entry("customerRequests",List.of(
                "persistedCustomerMarketplaceRequestAndSurveySelectorsStayInsideOwnedRequests")),
            Map.entry("confirmSurvey",List.of(
                "persistedCustomerMarketplaceRequestAndSurveySelectorsStayInsideOwnedRequests"))
        );
        Map<String,String> classifications = Map.ofEntries(
            Map.entry("submit","PUBLIC CONSENT-GATED ENTRY"),
            Map.entry("customerRequests","DELEGATED CUSTOMER GUARD"),
            Map.entry("confirmSurvey","DELEGATED CUSTOMER GUARD"),
            Map.entry("leads","DIRECT DENIAL + TENANT FILTER"),
            Map.entry("leadAssignees","DIRECT DENIAL"),
            Map.entry("updateLeadStatus","DIRECT DENIAL"),
            Map.entry("assignLead","DIRECT DENIAL")
        );

        String submitConsent = referencedTestBody(
            serviceTests,"publicSubmissionRequiresExplicitSharingConsentBeforeTenantLookup");
        assertThat(submitConsent).contains(
            "service.submit(","HttpStatus.BAD_REQUEST",
            "verifyNoInteractions(catalogue,enquiries,customers,relationships,tenants)");
        String linkedEnquiry = referencedTestBody(
            serviceTests,"linkedEnquiryUsesExactDelegatedConsentAndRestoresCustomerContext");
        assertThat(linkedEnquiry).contains(
            "service.submit(","VendorCustomerService.APPROVAL_AUTHORITY",
            "SecurityContextHolder.getContext()).isSameAs(original)");
        String customerDenial = referencedTestBody(
            serviceTests,"customerHistoryAndSurveyConfirmationRejectVendorBeforeCustomerOwnedQueries");
        assertThat(customerDenial).contains(
            "customerRequests(","confirmSurvey(","HttpStatus.FORBIDDEN","verifyNoInteractions(enquiries)");
        String vendorInboxDenial = referencedTestBody(
            serviceTests,"vendorInboxRejectsCustomerBeforeAnyPersistenceAccess");
        assertThat(vendorInboxDenial).contains(
            "service::leads","service.leads(44L)","verifyNoInteractions(enquiries,audit)");
        String leadViewDenial = referencedTestBody(
            serviceTests,"vendorInboxRequiresDedicatedLeadPermissionBeforeQuerying");
        assertThat(leadViewDenial).contains(
            "CUSTOMER_RELATION_VIEW","service::leads","verifyNoInteractions(enquiries,audit)");
        String tenantBoundInbox = referencedTestBody(
            serviceTests,"vendorInboxUsesOnlyAuthenticatedTenantAndAuditsTheRead");
        assertThat(tenantBoundInbox).contains(
            "findAllByTenantIdOrderByCreatedAtDescIdDesc(71L",
            "verify(audit).recordLeadInboxRead()");
        String mutationDenials = referencedTestBody(
            serviceTests,"leadAssigneeAndMutationMethodsRejectMissingSpecificGrantsBeforeJdbcOrRepositoryAccess");
        assertThat(mutationDenials).contains(
            "service::leadAssignees","service.updateLeadStatus(","service.assignLead(",
            "verifyNoInteractions(enquiries,audit,jdbc)");
        for (String permission : List.of("LEAD_VIEW","LEAD_ASSIGN","LEAD_UPDATE")) {
            String guard = "actor.requirePermission(" + (char)34 + permission + (char)34 + ");";
            assertThat(implementation).contains(guard);
        }

        String persistedLeads = referencedTestBody(
            runtimeTests,"persistedLeadAndSiteSurveyAssignmentRestrictSameRolePeersOnSelectors");
        assertThat(persistedLeads).contains(
            "LEAD_VIEW","LEAD_ASSIGN","primaryInbox","peerInbox","unassignedLeadId",
            "/api/v1/vendor/leads","status().isOk()","isEmpty()");
        String persistedCustomerRequests = referencedTestBody(
            runtimeTests,"persistedCustomerMarketplaceRequestAndSurveySelectorsStayInsideOwnedRequests");
        assertThat(persistedCustomerRequests).contains(
            "relationshipASecondVendor","enquiryASecondVendor","surveyASecondVendor",
            "Customer A private Marketplace request - Vendor B","X-Tenant-ID",
            "status().isNotFound()","customer_confirmed_at");

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        String tick = String.valueOf((char)96);
        Set<String> observed = new TreeSet<>();
        int checkedRows = 0;
        for (String line : rows.subList(start,end)) {
            if (!line.startsWith("| " + tick + "MarketplaceEnquiryService#")) continue;
            String[] cells = line.split("\\|",-1);
            assertThat(cells).hasSize(7);
            String methodKey = cells[1].trim().replace(tick,"");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#')+1);
            if (methodName.startsWith("leads overload ")) methodName = "leads";

            List<String> requiredTests = methodTests.get(methodName);
            assertThat(requiredTests).as("method evidence definition for %s",methodKey).isNotNull();
            assertThat(cells[4]).contains(gateRef);
            assertThat(cells[5].trim().replace(tick,""))
                .startsWith(classifications.get(methodName));

            for (String testMethod : requiredTests) {
                String body = referencedTestBody(serviceTests,testMethod);
                assertThat(body).as("checked-in denial/positive body %s",testMethod).isNotNull();
                assertThat(invocationOrReference(body,methodName))
                    .as("%s must be exercised by %s",methodKey,testMethod).isTrue();
                assertThat(cells[4]).contains(
                    "MarketplaceEnquiryServiceAuthorizationBoundaryTest#"+testMethod);
            }
            for (String testMethod : persistedTests.getOrDefault(methodName,List.of())) {
                String body = referencedTestBody(runtimeTests,testMethod);
                assertThat(body).as("persisted scope evidence %s",testMethod).isNotNull();
                assertThat(cells[4]).contains(
                    "RuntimeAuthorizationPersistedRoleTest#"+testMethod);
            }
            if (Set.of("customerRequests","confirmSurvey").contains(methodName)) {
                assertThat(cells[4]).contains(
                    "ServiceBoundaryMethodInventoryTest#marketplaceCustomerSelectorsPairCrossVendorIdentityWithSurveyOwnership");
            }
            observed.add(methodKey);
            checkedRows++;
        }

        assertThat(checkedRows).isEqualTo(8);
        assertThat(observed).containsExactlyInAnyOrder(
            "MarketplaceEnquiryService#submit",
            "MarketplaceEnquiryService#customerRequests",
            "MarketplaceEnquiryService#confirmSurvey",
            "MarketplaceEnquiryService#leads overload 1/2",
            "MarketplaceEnquiryService#leads overload 2/2",
            "MarketplaceEnquiryService#leadAssignees",
            "MarketplaceEnquiryService#updateLeadStatus",
            "MarketplaceEnquiryService#assignLead");

        String evidenceRow = rows.stream()
            .filter(line -> line.startsWith("| " + tick + "EVID-009" + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing Marketplace EVID-009 row"));
        assertThat(evidenceRow).contains(gateRef,
            "RuntimeAuthorizationPersistedRoleTest#persistedLeadAndSiteSurveyAssignmentRestrictSameRolePeersOnSelectors",
            "RuntimeAuthorizationPersistedRoleTest#persistedCustomerMarketplaceRequestAndSurveySelectorsStayInsideOwnedRequests");
        String inventoryText = Files.readString(inventory);
        String serviceRow = inventoryText.lines()
            .filter(line -> line.startsWith("| MarketplaceEnquiryService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing MarketplaceEnquiryService inventory row"));
        assertThat(serviceRow).contains(gateRef,
            "RuntimeAuthorizationPersistedRoleTest#persistedLeadAndSiteSurveyAssignmentRestrictSameRolePeersOnSelectors");
    }


    @Test
    void solarPackageMethodsPairPermissionAndSelectedSellerEvidenceWithPersistedTenantScope() throws Exception {
        String gateRef = "ServiceBoundaryMethodInventoryTest#solarPackageMethodsPairPermissionAndSelectedSellerEvidenceWithPersistedTenantScope";
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path authorizationFile = testRoot.resolve(
            "com/saumya/pos/catalog/SolarPackageServiceAuthorizationBoundaryTest.java");
        Path trustedFile = testRoot.resolve(
            "com/saumya/pos/catalog/SolarPackageServiceTrustedCallerInventoryTest.java");
        Path runtimeFile = testRoot.resolve(
            "com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java");
        Path implementationFile = repositoryRoot.resolve(
            "backend/src/main/java/com/saumya/pos/catalog/SolarPackageService.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(authorizationFile).isRegularFile();
        assertThat(trustedFile).isRegularFile();
        assertThat(runtimeFile).isRegularFile();
        assertThat(implementationFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String authorizationTests = Files.readString(authorizationFile);
        String trustedTests = Files.readString(trustedFile);
        String runtimeTests = Files.readString(runtimeFile);
        String implementation = Files.readString(implementationFile);
        Map<String,List<String>> methodTests = Map.ofEntries(
            Map.entry("list",List.of(
                "vendorPackageListCreateAndUpdateRequireTheirOwnPermissionBeforePersistence")),
            Map.entry("publicList",List.of(
                "publicPackageReadsRejectAnUnselectedSellerBeforePackageOrComponentReads")),
            Map.entry("publicPackage",List.of(
                "publicPackageReadsRejectAnUnselectedSellerBeforePackageOrComponentReads")),
            Map.entry("publicPackageForCheckout",List.of(
                "publicPackageReadsRejectAnUnselectedSellerBeforePackageOrComponentReads")),
            Map.entry("publicPackageForPaymentValidation",List.of(
                "everyPaymentValidationPathLoadsTheOwningOrderBeforePackageRevalidation",
                "paymentValidationPortHasOnlyTheReviewedPaymentCheckoutCaller")),
            Map.entry("create",List.of(
                "vendorPackageListCreateAndUpdateRequireTheirOwnPermissionBeforePersistence")),
            Map.entry("update",List.of(
                "vendorPackageListCreateAndUpdateRequireTheirOwnPermissionBeforePersistence"))
        );
        Map<String,List<String>> persistedTests = Map.ofEntries(
            Map.entry("list",List.of(
                "persistedSolarPackageListAndForeignIdUpdateStayInsideAuthenticatedTenant")),
            Map.entry("update",List.of(
                "persistedSolarPackageListAndForeignIdUpdateStayInsideAuthenticatedTenant"))
        );
        Map<String,String> classifications = Map.ofEntries(
            Map.entry("list","DIRECT DENIAL"),
            Map.entry("publicList","PUBLIC SELECTED-SELLER READ"),
            Map.entry("publicPackage","PUBLIC SELECTED-SELLER READ"),
            Map.entry("publicPackageForCheckout","TRUSTED CHECKOUT PORT"),
            Map.entry("publicPackageForPaymentValidation","TRUSTED DELEGATED PORT"),
            Map.entry("create","DIRECT DENIAL"),
            Map.entry("update","DIRECT DENIAL")
        );

        String vendorDenials = referencedTestBody(
            authorizationTests,"vendorPackageListCreateAndUpdateRequireTheirOwnPermissionBeforePersistence");
        assertThat(vendorDenials).contains(
            "service.list(0, 20)","service.create(null)","service.update(101L, null)",
            "verifyNoInteractions(packages, items, products, sequences, events, catalog, images)");
        assertThat(authorizationTests).contains(
            "error.getStatusCode()", ".isEqualTo(HttpStatus.FORBIDDEN)");
        String publicDenials = referencedTestBody(
            authorizationTests,"publicPackageReadsRejectAnUnselectedSellerBeforePackageOrComponentReads");
        assertThat(publicDenials).contains(
            "service.publicList(\"former-seller\")",
            "service.publicPackage(\"former-seller\", 101L, 1)",
            "service.publicPackageForCheckout(\"former-seller\", 101L, 1)",
            "requireSelectedOnlineVendor(\"former-seller\")",
            "verifyNoInteractions(packages, items, products, sequences, events, authorization, images)");
        String paymentScope = referencedTestBody(
            trustedTests,"everyPaymentValidationPathLoadsTheOwningOrderBeforePackageRevalidation");
        assertThat(paymentScope).contains(
            "owned(username,id,false)","owned(username,id,true)",
            "supervisorOrder(scope,id,false)","payable(order");
        String paymentCallers = referencedTestBody(
            trustedTests,"paymentValidationPortHasOnlyTheReviewedPaymentCheckoutCaller");
        assertThat(paymentCallers).contains(
            "publicPackageForPaymentValidation","containsExactly(PAYMENT_CHECKOUT)");
        String persistedScope = referencedTestBody(
            runtimeTests,"persistedSolarPackageListAndForeignIdUpdateStayInsideAuthenticatedTenant");
        assertThat(persistedScope).contains(
            "/api/v1/vendor/packages","Tenant A solar package","TENANT-B-SECRET",
            "status().isNotFound()","SELECT version FROM solar_packages",
            "SELECT product_name_snapshot FROM solar_package_items");

        String tick = String.valueOf((char)96);
        Map<String,String> requiredGuards = Map.of(
            "PRODUCT_VIEW","public Page list(int page,int size)",
            "PRODUCT_CREATE","public View create(Input request)",
            "PRODUCT_UPDATE","public View update(long id,Input request)");
        for (Map.Entry<String,String> entry : requiredGuards.entrySet()) {
            String guard = "actor(" + (char)34 + entry.getKey() + (char)34 + ")";
            int method = implementation.indexOf(entry.getValue());
            assertThat(method).as("production method %s exists",entry.getValue()).isGreaterThanOrEqualTo(0);
            int bodyStart = implementation.indexOf('{',method);
            assertThat(bodyStart).isGreaterThan(method);
            int guardAt = implementation.indexOf(guard,bodyStart);
            int bodyEnd = implementation.indexOf("\n    }",bodyStart);
            assertThat(guardAt).as("%s guard must be present inside its method",entry.getKey())
                .isGreaterThan(bodyStart).isLessThan(bodyEnd);
        }
        assertThat(implementation).contains(
            "catalog.requireSelectedOnlineVendor(vendorSlug)",
            "var vendor=catalog.vendor(orderTenantId)",
            "packages.locked(orderTenantId,packageId)");

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        Set<String> observed = new TreeSet<>();
        int checkedRows = 0;
        for (String line : rows.subList(start,end)) {
            if (!line.startsWith("| " + tick + "SolarPackageService#")) continue;
            String[] cells = line.split("\\|",-1);
            assertThat(cells).hasSize(7);
            String methodKey = cells[1].trim().replace(tick,"");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#')+1);
            List<String> requiredTests = methodTests.get(methodName);
            assertThat(requiredTests).as("method evidence definition for %s",methodKey).isNotNull();
            assertThat(cells[4]).contains(gateRef);
            assertThat(cells[5].trim().replace(tick,""))
                .startsWith(classifications.get(methodName));
            for (String testMethod : requiredTests) {
                String source = testMethod.startsWith("everyPaymentValidationPath")
                    || testMethod.startsWith("paymentValidationPort")
                    ? trustedTests : authorizationTests;
                String body = referencedTestBody(source,testMethod);
                assertThat(body).as("checked-in evidence body %s",testMethod).isNotNull();
                if (!"publicPackageForPaymentValidation".equals(methodName)) {
                    assertThat(invocationOrReference(body,methodName))
                        .as("%s must be exercised by %s",methodKey,testMethod).isTrue();
                }
                String className = source == trustedTests
                    ? "SolarPackageServiceTrustedCallerInventoryTest"
                    : "SolarPackageServiceAuthorizationBoundaryTest";
                assertThat(cells[4]).contains(className+"#"+testMethod);
            }
            for (String testMethod : persistedTests.getOrDefault(methodName,List.of())) {
                String body = referencedTestBody(runtimeTests,testMethod);
                assertThat(body).isNotNull();
                assertThat(cells[4]).contains(
                    "RuntimeAuthorizationPersistedRoleTest#"+testMethod);
            }
            observed.add(methodKey);
            checkedRows++;
        }
        assertThat(checkedRows).isEqualTo(7);
        assertThat(observed).containsExactlyInAnyOrder(
            "SolarPackageService#list",
            "SolarPackageService#publicList",
            "SolarPackageService#publicPackage",
            "SolarPackageService#publicPackageForCheckout",
            "SolarPackageService#publicPackageForPaymentValidation",
            "SolarPackageService#create",
            "SolarPackageService#update");

        String evidenceRow = rows.stream()
            .filter(line -> line.startsWith("| " + tick + "EVID-012" + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing SolarPackageService EVID-012 row"));
        assertThat(evidenceRow).contains(gateRef,
            "RuntimeAuthorizationPersistedRoleTest#persistedSolarPackageListAndForeignIdUpdateStayInsideAuthenticatedTenant");
        String inventoryText = Files.readString(inventory);
        String serviceRow = inventoryText.lines()
            .filter(line -> line.startsWith("| SolarPackageService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing SolarPackageService inventory row"));
        assertThat(serviceRow).contains(gateRef,
            "RuntimeAuthorizationPersistedRoleTest#persistedSolarPackageListAndForeignIdUpdateStayInsideAuthenticatedTenant");
    }



    @Test
    void vendorSiteSurveyServiceMethodsPairAssignmentDenialsWithPersistedSelectorEvidence() throws Exception {
        String gateRef = "ServiceBoundaryMethodInventoryTest#vendorSiteSurveyServiceMethodsPairAssignmentDenialsWithPersistedSelectorEvidence";
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path serviceTestFile = testRoot.resolve(
            "com/saumya/pos/marketplace/VendorSiteSurveyServiceAuthorizationBoundaryTest.java");
        Path runtimeTestFile = testRoot.resolve(
            "com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java");
        Path implementationFile = repositoryRoot.resolve(
            "backend/src/main/java/com/saumya/pos/marketplace/VendorSiteSurveyService.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(serviceTestFile).isRegularFile();
        assertThat(runtimeTestFile).isRegularFile();
        assertThat(implementationFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String serviceTests = Files.readString(serviceTestFile);
        String runtimeTests = Files.readString(runtimeTestFile);
        String implementation = Files.readString(implementationFile);
        Map<String,List<String>> methodTests = Map.of(
            "list",List.of(
                "customerCannotReadVendorSurveysBeforeAnyTenantQuery",
                "surveyReadRequiresDedicatedPermissionBeforeQuerying",
                "employeeListUsesOnlyAuthenticatedTenantAndOwnAssignment"),
            "create",List.of(
                "employeeCannotScheduleSurveyAgainstAnotherEmployeesLead",
                "managerCanScheduleSurveyOnlyForLeadInItsAuthenticatedTenant",
                "createRequiresLeadUpdateEvenWhenLeadAssignIsGrantedBeforeAnyLeadOrSurveyRead",
                "employeeWithLeadUpdateCanScheduleOwnAssignedLeadWithoutLeadAssign",
                "createAndUpdateRequireLeadUpdateBeforeAnyRepositoryOrAuditAccess"),
            "update",List.of(
                "employeeCannotUpdateAnotherEmployeesSurvey",
                "createAndUpdateRequireLeadUpdateBeforeAnyRepositoryOrAuditAccess"));
        Map<String,List<String>> persistedTests = Map.of(
            "list",List.of("persistedLeadAndSiteSurveyAssignmentRestrictSameRolePeersOnSelectors"));
        Map<String,String> classifications = Map.of(
            "list","DIRECT DENIAL + ASSIGNMENT FILTER",
            "create","DIRECT DENIAL + CONDITIONAL LEAD OWNERSHIP",
            "update","DIRECT DENIAL + ASSIGNMENT FILTER");

        String customerListDenial = referencedTestBody(
            serviceTests,"customerCannotReadVendorSurveysBeforeAnyTenantQuery");
        assertThat(customerListDenial).contains(
            ".list()","HttpStatus.FORBIDDEN","verifyNoInteractions(surveys,enquiries,audit)");
        String permissionListDenial = referencedTestBody(
            serviceTests,"surveyReadRequiresDedicatedPermissionBeforeQuerying");
        assertThat(permissionListDenial).contains(
            ".list()","CRM_NOTE_VIEW","HttpStatus.FORBIDDEN",
            "verifyNoInteractions(surveys,enquiries,audit)");
        String assignedList = referencedTestBody(
            serviceTests,"employeeListUsesOnlyAuthenticatedTenantAndOwnAssignment");
        assertThat(assignedList).contains(
            ".list()","findTop100ByTenantIdAndAssignedToOrderByScheduledAtDescIdDesc(71L",
            "verify(audit).recordSiteSurveyRead()");
        String foreignLead = referencedTestBody(
            serviceTests,"employeeCannotScheduleSurveyAgainstAnotherEmployeesLead");
        assertThat(foreignLead).contains(
            ".create(44L,request)","HttpStatus.NOT_FOUND","verifyNoInteractions(surveys,audit)");
        String managerCreate = referencedTestBody(
            serviceTests,"managerCanScheduleSurveyOnlyForLeadInItsAuthenticatedTenant");
        assertThat(managerCreate).contains(
            ".create(44L,request)","LEAD_ASSIGN","recordSiteSurveyMutation(9L,\"SITE_SURVEY_CREATED\"");
        String missingCreateGrantWithAssignment = referencedTestBody(
            serviceTests,"createRequiresLeadUpdateEvenWhenLeadAssignIsGrantedBeforeAnyLeadOrSurveyRead");
        assertThat(missingCreateGrantWithAssignment).contains(
            "LEAD_VIEW","LEAD_ASSIGN",".create(44L,request)",
            "HttpStatus.FORBIDDEN","verifyNoInteractions(surveys,enquiries,audit)");
        String ownLeadCreate = referencedTestBody(
            serviceTests,"employeeWithLeadUpdateCanScheduleOwnAssignedLeadWithoutLeadAssign");
        assertThat(ownLeadCreate).contains(
            "Set.of(\"LEAD_UPDATE\")","assignedTo()).thenReturn(\"sales@vendor.test\")",
            ".create(44L,request)","recordSiteSurveyMutation(10L,\"SITE_SURVEY_CREATED\"");
        assertThat(ownLeadCreate).doesNotContain("LEAD_ASSIGN");
        String employeeUpdate = referencedTestBody(
            serviceTests,"employeeCannotUpdateAnotherEmployeesSurvey");
        assertThat(employeeUpdate).contains(
            ".update(9L,request)","HttpStatus.NOT_FOUND","verifyNoInteractions(audit)");
        String missingUpdateGrant = referencedTestBody(
            serviceTests,"createAndUpdateRequireLeadUpdateBeforeAnyRepositoryOrAuditAccess");
        assertThat(missingUpdateGrant).contains(
            "service.create(44L,null)","service.update(9L,null)",
            "HttpStatus.FORBIDDEN","verifyNoInteractions(surveys,enquiries,audit)");

        int listStart = implementation.indexOf("public List<View> list()");
        int createStart = implementation.indexOf("public View create(long enquiryId,Create request)");
        int updateStart = implementation.indexOf("public View update(long id,Update request)");
        int helperStart = implementation.indexOf("private void requireFutureAppointment");
        assertThat(listStart).isGreaterThanOrEqualTo(0);
        assertThat(createStart).isGreaterThan(listStart);
        assertThat(updateStart).isGreaterThan(createStart);
        assertThat(helperStart).isGreaterThan(updateStart);
        String listBody = implementation.substring(listStart,createStart);
        String createBody = implementation.substring(createStart,updateStart);
        String updateBody = implementation.substring(updateStart,helperStart);
        String membershipGuard = "actor.requireVendorMembership();";
        String leadViewGuard = "actor.requirePermission(" + (char)34 + "LEAD_VIEW" + (char)34 + ");";
        String leadUpdateGuard = "actor.requirePermission(" + (char)34 + "LEAD_UPDATE" + (char)34 + ");";
        assertThat(listBody).contains(membershipGuard,leadViewGuard,
            "findTop100ByTenantIdOrderByScheduledAtDescIdDesc(actor.tenantId())",
            "findTop100ByTenantIdAndAssignedToOrderByScheduledAtDescIdDesc(");
        assertThat(listBody.indexOf(leadViewGuard)).isLessThan(
            listBody.indexOf("surveys.findTop100ByTenantId"));
        assertThat(createBody).contains(membershipGuard,leadUpdateGuard,
            "findByTenantIdAndIdForUpdate(actor.tenantId(),enquiryId)",
            "requireLeadScope(actor,lead)");
        int leadScopeGuard = implementation.indexOf(
            "if(!actor.hasPermission(\"LEAD_ASSIGN\")&&!Objects.equals(lead.assignedTo(),actor.username()))");
        assertThat(leadScopeGuard).isGreaterThanOrEqualTo(0);
        assertThat(createBody.indexOf(leadUpdateGuard)).isLessThan(
            createBody.indexOf("enquiries.findByTenantIdAndIdForUpdate"));
        assertThat(updateBody).contains(membershipGuard,leadUpdateGuard,
            "findByTenantIdAndIdForUpdate(actor.tenantId(),id)",
            "requireSurveyScope(actor,survey)");
        assertThat(updateBody.indexOf(leadUpdateGuard)).isLessThan(
            updateBody.indexOf("surveys.findByTenantIdAndIdForUpdate"));
        assertThat(implementation).contains(
            "!actor.hasPermission(" + (char)34 + "LEAD_ASSIGN" + (char)34 + ")",
            "Objects.equals(lead.assignedTo(),actor.username())",
            "actor.username().equals(survey.assignedTo())");

        String persistedScope = referencedTestBody(
            runtimeTests,"persistedLeadAndSiteSurveyAssignmentRestrictSameRolePeersOnSelectors");
        assertThat(persistedScope).contains(
            "LEAD_VIEW","LEAD_ASSIGN","insertSurvey",
            "get(\"/api/v1/vendor/site-surveys\")",
            "primarySurveys","peerSurveys","primarySurveyId","peerSurveyId");

        String tick = String.valueOf((char)96);
        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        Set<String> observed = new TreeSet<>();
        int checkedRows = 0;
        for (String line : rows.subList(start,end)) {
            if (!line.startsWith("| " + tick + "VendorSiteSurveyService#")) continue;
            String[] cells = line.split("\\|",-1);
            assertThat(cells).hasSize(7);
            String methodKey = cells[1].trim().replace(tick,"");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#')+1);
            List<String> required = methodTests.get(methodName);
            assertThat(required).as("method evidence definition for %s",methodKey).isNotNull();
            assertThat(cells[4]).contains(gateRef);
            assertThat(cells[5].trim().replace(tick,""))
                .startsWith(classifications.get(methodName));
            for (String testMethod : required) {
                String body = referencedTestBody(serviceTests,testMethod);
                assertThat(body).as("checked-in boundary test %s",testMethod).isNotNull();
                assertThat(invocationOrReference(body,methodName))
                    .as("%s must be exercised by %s",methodKey,testMethod).isTrue();
                assertThat(cells[4]).contains(
                    "VendorSiteSurveyServiceAuthorizationBoundaryTest#"+testMethod);
            }
            for (String testMethod : persistedTests.getOrDefault(methodName,List.of())) {
                String body = referencedTestBody(runtimeTests,testMethod);
                assertThat(body).as("persisted selector evidence %s",testMethod).isNotNull();
                assertThat(cells[4]).contains(
                    "RuntimeAuthorizationPersistedRoleTest#"+testMethod);
            }
            observed.add(methodKey);
            checkedRows++;
        }
        assertThat(checkedRows).isEqualTo(3);
        assertThat(observed).containsExactlyInAnyOrder(
            "VendorSiteSurveyService#list",
            "VendorSiteSurveyService#create",
            "VendorSiteSurveyService#update");

        String evidenceRow = rows.stream()
            .filter(line -> line.startsWith("| " + tick + "EVID-010" + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing VendorSiteSurveyService EVID-010 row"));
        assertThat(evidenceRow).contains(gateRef,
            "RuntimeAuthorizationPersistedRoleTest#persistedLeadAndSiteSurveyAssignmentRestrictSameRolePeersOnSelectors");
        String inventoryText = Files.readString(inventory);
        String serviceRow = inventoryText.lines()
            .filter(line -> line.startsWith("| VendorSiteSurveyService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing VendorSiteSurveyService inventory row"));
        assertThat(serviceRow).contains(gateRef,
            "RuntimeAuthorizationPersistedRoleTest#persistedLeadAndSiteSurveyAssignmentRestrictSameRolePeersOnSelectors");
    }



    @Test
    void catalogServiceMethodsPairDistinctTrustedAndPublicCallerEvidence() throws Exception {
        String gateRef = "ServiceBoundaryMethodInventoryTest#catalogServiceMethodsPairDistinctTrustedAndPublicCallerEvidence";
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path implementationFile = repositoryRoot.resolve(
            "backend/src/main/java/com/saumya/pos/catalog/CatalogService.java");
        Path authFile = testRoot.resolve("com/saumya/pos/CatalogServiceAuthorizationBoundaryTest.java");
        Path paymentFile = testRoot.resolve("com/saumya/pos/CatalogServicePaymentReviewAuthorizationTest.java");
        Path trustedFile = testRoot.resolve("com/saumya/pos/catalog/CatalogServiceTrustedCallerInventoryTest.java");
        Path publicFile = testRoot.resolve("com/saumya/pos/PublicCatalogProjectionCallerInventoryTest.java");
        Path detailFile = testRoot.resolve("com/saumya/pos/ProductDetailServiceTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        for (Path requiredFile : List.of(
                implementationFile,authFile,paymentFile,trustedFile,publicFile,detailFile,matrix)) {
            assertThat(requiredFile).as("required CatalogService evidence file").isRegularFile();
        }

        String implementation = Files.readString(implementationFile);
        String authTests = Files.readString(authFile);
        String paymentTests = Files.readString(paymentFile);
        String trustedTests = Files.readString(trustedFile);
        String publicTests = Files.readString(publicFile);
        String detailTests = Files.readString(detailFile);
        Map<String,String> sources = Map.of(
            "CatalogServiceAuthorizationBoundaryTest",authTests,
            "CatalogServicePaymentReviewAuthorizationTest",paymentTests,
            "CatalogServiceTrustedCallerInventoryTest",trustedTests,
            "PublicCatalogProjectionCallerInventoryTest",publicTests,
            "ProductDetailServiceTest",detailTests);

        Map<String,List<String>> methodEvidence = Map.ofEntries(
            Map.entry("categories",List.of(
                "CatalogServiceTrustedCallerInventoryTest#selectedSellerAndPublicCatalogueProjectionsRemainBehindReviewedAdapters",
                "PublicCatalogProjectionCallerInventoryTest#catalogueSearchRemainsExclusiveToItsSelectedSellerPublicController")),
            Map.entry("publishedCategories",List.of(
                "CatalogServiceTrustedCallerInventoryTest#tenantBearingCataloguePortsHaveOnlyReviewedApplicationCallers")),
            Map.entry("selectedOnlineVendor",List.of(
                "CatalogServiceTrustedCallerInventoryTest#selectedSellerAndPublicCatalogueProjectionsRemainBehindReviewedAdapters")),
            Map.entry("activeVendor",List.of(
                "PublicCatalogProjectionCallerInventoryTest#productDetailRemainsExclusiveToItsSelectedSellerPublicController",
                "ProductDetailServiceTest#detailUsesActiveVendorPublicationAndSharedPerLineRounding",
                "ProductDetailServiceTest#invalidReferenceStopsBeforeCatalogueLookup",
                "ProductDetailServiceTest#inactiveVendorCannotReachProductLookup")),
            Map.entry("allowsOnline",List.of(
                "CatalogServiceTrustedCallerInventoryTest#tenantBearingCataloguePortsHaveOnlyReviewedApplicationCallers",
                "PublicCatalogProjectionCallerInventoryTest#inventoryAvailabilityProjectionsRemainBehindSelectedSellerCatalogFacade")),
            Map.entry("vendor",List.of(
                "CatalogServiceTrustedCallerInventoryTest#tenantBearingCataloguePortsHaveOnlyReviewedApplicationCallers")),
            Map.entry("onlineBranch",List.of(
                "CatalogServiceTrustedCallerInventoryTest#tenantBearingCataloguePortsHaveOnlyReviewedApplicationCallers")),
            Map.entry("onlineAvailableAtLeast",List.of(
                "PublicCatalogProjectionCallerInventoryTest#inventoryAvailabilityProjectionsRemainBehindSelectedSellerCatalogFacade")),
            Map.entry("onlineInStock",List.of(
                "PublicCatalogProjectionCallerInventoryTest#productDetailRemainsExclusiveToItsSelectedSellerPublicController",
                "ProductDetailServiceTest#detailUsesActiveVendorPublicationAndSharedPerLineRounding")),
            Map.entry("products",List.of(
                "CatalogServiceTrustedCallerInventoryTest#selectedSellerAndPublicCatalogueProjectionsRemainBehindReviewedAdapters",
                "PublicCatalogProjectionCallerInventoryTest#catalogueSearchRemainsExclusiveToItsSelectedSellerPublicController")),
            Map.entry("product",List.of(
                "CatalogServiceTrustedCallerInventoryTest#tenantBearingCataloguePortsHaveOnlyReviewedApplicationCallers",
                "CatalogServiceTrustedCallerInventoryTest#stockReceivingProductLookupRemainsBehindInventoryAndRetailScopeGuards")),
            Map.entry("published",List.of(
                "PublicCatalogProjectionCallerInventoryTest#productDetailRemainsExclusiveToItsSelectedSellerPublicController",
                "ProductDetailServiceTest#detailUsesActiveVendorPublicationAndSharedPerLineRounding",
                "ProductDetailServiceTest#invalidReferenceStopsBeforeCatalogueLookup",
                "ProductDetailServiceTest#inactiveVendorCannotReachProductLookup")),
            Map.entry("quotationCatalogue",List.of(
                "CatalogServiceAuthorizationBoundaryTest#quotationAndSaleLocksRequireTheirOwnGrantBeforeProductOrPricingReads",
                "CatalogServiceTrustedCallerInventoryTest#saleAndQuotationLocksRemainInsideTheirOwnerServices")),
            Map.entry("requirePosStockLocation",List.of(
                "CatalogServiceAuthorizationBoundaryTest#posCatalogueOperationsRequirePosViewAndExactTenantBranchBeforeStockOrProductReads",
                "CatalogServicePaymentReviewAuthorizationTest#saleLockRequiresSaleGrantAndRejectsForgedTenantBeforeProductOrStockAccess",
                "CatalogServiceTrustedCallerInventoryTest#posStockAndCataloguePortsRemainInsidePosService")),
            Map.entry("requirePosStockScope",List.of(
                "CatalogServiceAuthorizationBoundaryTest#posCatalogueOperationsRequirePosViewAndExactTenantBranchBeforeStockOrProductReads",
                "CatalogServiceTrustedCallerInventoryTest#posStockAndCataloguePortsRemainInsidePosService")),
            Map.entry("lockForSale",List.of(
                "CatalogServiceAuthorizationBoundaryTest#quotationAndSaleLocksRequireTheirOwnGrantBeforeProductOrPricingReads",
                "CatalogServicePaymentReviewAuthorizationTest#saleLockRequiresSaleGrantAndRejectsForgedTenantBeforeProductOrStockAccess",
                "CatalogServiceTrustedCallerInventoryTest#saleAndQuotationLocksRemainInsideTheirOwnerServices")),
            Map.entry("lockForSaleForPaymentReview",List.of(
                "CatalogServiceAuthorizationBoundaryTest#quotationAndSaleLocksRequireTheirOwnGrantBeforeProductOrPricingReads",
                "CatalogServicePaymentReviewAuthorizationTest#paymentReviewProductLockRequiresManualVerifyBeforeRepositoryLookup",
                "CatalogServiceTrustedCallerInventoryTest#saleAndQuotationLocksRemainInsideTheirOwnerServices")),
            Map.entry("lockForQuotation",List.of(
                "CatalogServiceAuthorizationBoundaryTest#quotationAndSaleLocksRequireTheirOwnGrantBeforeProductOrPricingReads",
                "CatalogServiceTrustedCallerInventoryTest#saleAndQuotationLocksRemainInsideTheirOwnerServices")),
            Map.entry("posProducts",List.of(
                "CatalogServiceAuthorizationBoundaryTest#posCatalogueOperationsRequirePosViewAndExactTenantBranchBeforeStockOrProductReads",
                "CatalogServiceTrustedCallerInventoryTest#posStockAndCataloguePortsRemainInsidePosService"))
        );
        Map<String,String> classifications = Map.ofEntries(
            Map.entry("categories","DIRECT + PUBLIC FILTER"),
            Map.entry("publishedCategories","INTERNAL POS FACADE PORT"),
            Map.entry("selectedOnlineVendor","PUBLIC SELECTED-SELLER PROJECTION"),
            Map.entry("activeVendor","PUBLIC FILTERED READ"),
            Map.entry("allowsOnline","INTERNAL SELECTED-SELLER PREDICATE"),
            Map.entry("vendor","INTERNAL TENANT LOOKUP"),
            Map.entry("onlineBranch","INTERNAL TENANT BRANCH LOOKUP"),
            Map.entry("onlineAvailableAtLeast","PUBLIC STOCK PROJECTION"),
            Map.entry("onlineInStock","PUBLIC STOCK PROJECTION"),
            Map.entry("products","PUBLIC CATALOGUE FILTER"),
            Map.entry("product","INTERNAL TENANT PRODUCT LOOKUP"),
            Map.entry("published","PUBLIC PUBLISHED PRODUCT DETAIL"),
            Map.entry("quotationCatalogue","DIRECT DENIAL + TRUSTED CALLER"),
            Map.entry("requirePosStockLocation","DIRECT TENANT/BRANCH GUARD"),
            Map.entry("requirePosStockScope","DIRECT DENIAL + NO CALLER"),
            Map.entry("lockForSale","DIRECT DENIAL + TRUSTED CHECKOUT"),
            Map.entry("lockForSaleForPaymentReview","DIRECT DENIAL + TRUSTED REVIEW"),
            Map.entry("lockForQuotation","DIRECT DENIAL + TRUSTED QUOTATION"),
            Map.entry("posProducts","DIRECT POS DENIAL + TRUSTED CALLER")
        );

        String selectedSeller = referencedTestBody(
            trustedTests,"selectedSellerAndPublicCatalogueProjectionsRemainBehindReviewedAdapters");
        assertThat(selectedSeller).contains(
            "assertCallSites(\"selectedOnlineVendor\"",
            "assertCallSites(\"products\"",
            "assertCallSites(\"categories\"");
        String saleQuotationCallers = referencedTestBody(
            trustedTests,"saleAndQuotationLocksRemainInsideTheirOwnerServices");
        assertThat(saleQuotationCallers).contains(
            "assertCallSites(\"lockForSale\"",
            "assertCallSites(\"lockForSaleForPaymentReview\"",
            "assertCallSites(\"lockForQuotation\"",
            "assertCallSites(\"quotationCatalogue\"");
        String posCallers = referencedTestBody(
            trustedTests,"posStockAndCataloguePortsRemainInsidePosService");
        assertThat(posCallers).contains(
            "assertCallSites(\"requirePosStockLocation\"",
            "assertCallSites(\"posProducts\"",
            "assertCallSites(\"requirePosStockScope\"");
        String tenantCallers = referencedTestBody(
            trustedTests,"tenantBearingCataloguePortsHaveOnlyReviewedApplicationCallers");
        assertThat(tenantCallers).contains(
            "assertTypedCatalogCallSites(\"vendor\"",
            "assertTypedCatalogCallSites(\"onlineBranch\"",
            "assertTypedCatalogCallSites(\"publishedCategories\"",
            "assertTypedCatalogCallSites(\"product\"",
            "assertTypedCatalogCallSites(\"allowsOnline\"");
        String stockReceiving = referencedTestBody(
            trustedTests,"stockReceivingProductLookupRemainsBehindInventoryAndRetailScopeGuards");
        assertThat(stockReceiving).contains(
            "retail.scope()","retail.lockInventoryOutlet(scope)",
            "catalog.product(scope.tenant(), input.productId())");
        String availability = referencedTestBody(
            publicTests,"inventoryAvailabilityProjectionsRemainBehindSelectedSellerCatalogFacade");
        assertThat(availability).contains(
            "publicAvailableAtLeast","onlineAvailableAtLeast",
            "requireCustomer(cart.customerId())");
        String publicDetail = referencedTestBody(
            publicTests,"productDetailRemainsExclusiveToItsSelectedSellerPublicController");
        assertThat(publicDetail).contains(
            "ProductDetailService.class","ProductDetailController.class","assertPublicReadEndpoint");
        String detailPositive = referencedTestBody(
            detailTests,"detailUsesActiveVendorPublicationAndSharedPerLineRounding");
        assertThat(detailPositive).contains(
            "activeVendor(","published(","onlineInStock(","requireSelectedOnlineVendor(");
        String detailInvalid = referencedTestBody(
            detailTests,"invalidReferenceStopsBeforeCatalogueLookup");
        assertThat(detailInvalid).contains("Must not look up an invalid ID","detail(\"solar\",0)");
        String detailInactive = referencedTestBody(
            detailTests,"inactiveVendorCannotReachProductLookup");
        assertThat(detailInactive).contains("Product must stay private","detail(\"closed\",9)");

        String quotationDenial = referencedTestBody(
            authTests,"quotationAndSaleLocksRequireTheirOwnGrantBeforeProductOrPricingReads");
        assertThat(quotationDenial).contains(
            "lockForQuotation","quotationCatalogue","lockForSale",
            "lockForSaleForPaymentReview","verifyNoInteractions(f.products(), f.stock(), f.categories(), f.promotions())");
        String posDenial = referencedTestBody(
            authTests,"posCatalogueOperationsRequirePosViewAndExactTenantBranchBeforeStockOrProductReads");
        assertThat(posDenial).contains(
            "requirePosStockScope","posProducts","requirePosStockLocation",
            "verifyNoInteractions(f.products(), f.stock(), f.categories(), f.promotions())");
        String paymentReviewDenial = referencedTestBody(
            paymentTests,"paymentReviewProductLockRequiresManualVerifyBeforeRepositoryLookup");
        assertThat(paymentReviewDenial).contains(
            "lockForSaleForPaymentReview","POS_VIEW","verifyNoInteractions(products)");
        String saleDenial = referencedTestBody(
            paymentTests,"saleLockRequiresSaleGrantAndRejectsForgedTenantBeforeProductOrStockAccess");
        assertThat(saleDenial).contains(
            "lockForSale","requirePosStockLocation","POS_VIEW","verifyNoInteractions(products,stock)");
        String posPermissionDenial = referencedTestBody(
            paymentTests,"posCatalogueAndStockScopeRequirePosViewBeforeAnyProductOrInventoryRead");
        assertThat(posPermissionDenial).contains(
            "requirePosStockScope","posProducts","PRODUCT_VIEW","verifyNoInteractions(products,stock)");

        String tick = String.valueOf((char)96);
        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        Set<String> observed = new TreeSet<>();
        int checkedRows = 0;
        for (String line : rows.subList(start,end)) {
            if (!line.startsWith("| " + tick + "CatalogService#")) continue;
            String[] cells = line.split("\\|",-1);
            assertThat(cells).hasSize(7);
            String methodKey = cells[1].trim().replace(tick,"");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#')+1);
            List<String> required = methodEvidence.get(methodName);
            assertThat(required).as("method evidence definition for %s",methodKey).isNotNull();
            assertThat(cells[4]).contains(gateRef);
            assertThat(cells[5].trim().replace(tick,""))
                .startsWith(classifications.get(methodName));
            for (String reference : required) {
                String className = reference.substring(0,reference.indexOf('#'));
                String testName = reference.substring(reference.indexOf('#')+1);
                String source = sources.get(className);
                assertThat(source).as("source file for %s",reference).isNotNull();
                String body = referencedTestBody(source,testName);
                assertThat(body).as("checked-in source/caller body %s",reference).isNotNull();
                assertThat(cells[4]).contains(reference);
            }
            observed.add(methodKey);
            checkedRows++;
        }
        assertThat(checkedRows).isEqualTo(19);
        assertThat(observed).containsExactlyInAnyOrder(
            "CatalogService#categories","CatalogService#publishedCategories",
            "CatalogService#selectedOnlineVendor","CatalogService#activeVendor",
            "CatalogService#allowsOnline","CatalogService#vendor","CatalogService#onlineBranch",
            "CatalogService#onlineAvailableAtLeast","CatalogService#onlineInStock",
            "CatalogService#products","CatalogService#product","CatalogService#published",
            "CatalogService#quotationCatalogue","CatalogService#requirePosStockLocation",
            "CatalogService#requirePosStockScope","CatalogService#lockForSale",
            "CatalogService#lockForSaleForPaymentReview","CatalogService#lockForQuotation",
            "CatalogService#posProducts");

        String evidenceRow = rows.stream()
            .filter(line -> line.startsWith("| " + tick + "EVID-011" + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing CatalogService EVID-011 row"));
        assertThat(evidenceRow).contains(gateRef,
            "CatalogServiceTrustedCallerInventoryTest#tenantBearingCataloguePortsHaveOnlyReviewedApplicationCallers",
            "PublicCatalogProjectionCallerInventoryTest#productDetailRemainsExclusiveToItsSelectedSellerPublicController");
        String inventoryText = Files.readString(inventory);
        String serviceRow = inventoryText.lines()
            .filter(line -> line.startsWith("| CatalogService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing CatalogService inventory row"));
        assertThat(serviceRow).contains(gateRef,
            "CatalogServiceTrustedCallerInventoryTest#tenantBearingCataloguePortsHaveOnlyReviewedApplicationCallers",
            "CatalogServiceTrustedCallerInventoryTest#stockReceivingProductLookupRemainsBehindInventoryAndRetailScopeGuards");
    }


    @Test
    void everyPersistedRuntimeScenarioHasAnExplicitActorProfile() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path runtimeMatrix = repositoryRoot.resolve("backend/src/test/resources/runtime-authorization-matrix.json");
        assertThat(runtimeMatrix).isRegularFile();

        var root = new com.fasterxml.jackson.databind.ObjectMapper().readTree(Files.readString(runtimeMatrix));
        var profiles = root.path("actorProfiles");
        var scenarios = root.path("runtimeScenarios");
        assertThat(profiles.isObject()).isTrue();
        assertThat(scenarios.isArray()).isTrue();
        assertThat(scenarios.size()).isPositive();

        Set<String> actorProfiles = new TreeSet<>();
        profiles.fieldNames().forEachRemaining(actorProfiles::add);
        Set<String> scenarioActors = new TreeSet<>();
        for (var scenario : scenarios) {
            String actor = scenario.path("actor").asText();
            assertThat(actor).as("every runtime scenario must name an actor profile").isNotBlank();
            scenarioActors.add(actor);
        }
        assertThat(actorProfiles).containsAll(scenarioActors);
        for (String actor : scenarioActors) {
            assertThat(profiles.path(actor).asText())
                .as("actor profile description for %s", actor).isNotBlank();
        }
    }


    @Test
    void warrantyServiceMethodsPairOperationDenialsAndCustomerOwnershipEvidence() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path testFile = testRoot.resolve(
            "com/saumya/pos/warranty/WarrantyServiceAuthorizationBoundaryTest.java");
        Path matrixFile = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(testFile).isRegularFile();
        assertThat(matrixFile).isRegularFile();

        String source = Files.readString(testFile);
        String vendorViewDenied = referencedTestBody(source, "serviceOnlyGrantCannotReadOrRegisterWarranty");
        String vendorCreateDenied = referencedTestBody(
            source, "viewOnlyServiceGrantCannotDiscoverRegistrationOrdersOrItems");
        String customerIdentityDenied = referencedTestBody(
            source, "customerListAndDetailPropagateIdentityDenialBeforeWarrantyDatabaseAccess");
        String customerListOwned = referencedTestBody(
            source, "customerListOnlyQueriesTenantOrderReferencesFromItsOwnPaidHistory");
        String customerForeignId = referencedTestBody(
            source, "customerCannotReadWarrantyForAnOrderTheyDoNotOwn");
        String positiveRegistration = referencedTestBody(
            source, "vendorRegistersPaidOrderItemWithImmutableAuditAndOutboxInTenantScope");

        assertThat(vendorViewDenied).contains("service()::vendorList", "register(",
            "HttpStatus.FORBIDDEN", "verifyNoInteractions(db,outbox,orders)");
        assertThat(vendorCreateDenied).contains("service()::eligibleOrders", "eligibleItems(",
            "HttpStatus.FORBIDDEN", "verifyNoInteractions(db,outbox,orders)");
        assertThat(customerIdentityDenied).contains("customerList(", "customerGet(",
            "HttpStatus.FORBIDDEN", "verifyNoInteractions(db,outbox)");
        assertThat(customerListOwned).contains("customerList(", "customerPaidOnlineOrderReferences",
            "own-order", "verify(db).queryForList");
        assertThat(customerForeignId).contains("customerGet(", "HttpStatus.NOT_FOUND",
            "customerPaidOnlineOrderReferences", "verify(db).queryForList");
        Path runtimeFile = testRoot.resolve("com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java");
        assertThat(runtimeFile).isRegularFile();
        String persistedRuntime = Files.readString(runtimeFile);
        String persistedWarranty = referencedTestBody(
            persistedRuntime,"persistedCustomerWarrantySelectorsStayInsideOwnedOrders");
        assertThat(persistedWarranty).contains(
            "orderASecondVendor","warrantyASecondVendor","91001L","91002L",
            "warrantiesA","warrantiesB","doesNotContain(orderB","hasSize(2)");
        assertThat(positiveRegistration).contains("SERVICE_CREATE", "INSERT INTO warranty_records",
            "INSERT INTO warranty_events", "outbox).append");

        Map<String, String> denialByMethod = Map.of(
            "vendorList", "serviceOnlyGrantCannotReadOrRegisterWarranty",
            "eligibleOrders", "viewOnlyServiceGrantCannotDiscoverRegistrationOrdersOrItems",
            "eligibleItems", "viewOnlyServiceGrantCannotDiscoverRegistrationOrdersOrItems",
            "register", "serviceOnlyGrantCannotReadOrRegisterWarranty",
            "customerList", "customerListAndDetailPropagateIdentityDenialBeforeWarrantyDatabaseAccess",
            "customerGet", "customerListAndDetailPropagateIdentityDenialBeforeWarrantyDatabaseAccess"
        );

        List<String> rows = Files.readAllLines(matrixFile);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        Set<String> seen = new TreeSet<>();
        for (String line : rows.subList(start, end)) {
            if (!line.startsWith("| `WarrantyService#")) continue;
            String[] cells = line.split("\\|", -1);
            assertThat(cells).hasSize(7);
            String methodKey = cells[1].trim().replace("`", "");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#') + 1);
            String denialMethod = denialByMethod.get(methodName);
            assertThat(denialMethod).as("operation-specific test for %s", methodKey).isNotNull();

            String denialBody = referencedTestBody(source, denialMethod);
            assertThat(invocationOrReference(denialBody, methodName))
                .as("%s must be invoked by the referenced denial/ownership test", methodKey)
                .isTrue();
            assertThat(cells[4]).contains(
                "WarrantyServiceAuthorizationBoundaryTest#" + denialMethod,
                "ServiceBoundaryMethodInventoryTest#warrantyServiceMethodsPairOperationDenialsAndCustomerOwnershipEvidence");

            String classification = cells[5].trim().replace("`", "");
            if (methodName.equals("customerList") || methodName.equals("customerGet")) {
                assertThat(classification).startsWith("DELEGATED CUSTOMER GUARD");
                assertThat(cells[4]).contains(
                    "WarrantyServiceAuthorizationBoundaryTest#customerListOnlyQueriesTenantOrderReferencesFromItsOwnPaidHistory",
                    "RuntimeAuthorizationPersistedRoleTest#persistedCustomerWarrantySelectorsStayInsideOwnedOrders");
                assertThat(denialBody).contains("HttpStatus.FORBIDDEN", "verifyNoInteractions(db,outbox)");
            } else {
                assertThat(classification).startsWith("DIRECT DENIAL");
                assertThat(denialBody).contains("HttpStatus.FORBIDDEN", "verifyNoInteractions(db,outbox,orders)");
            }
            seen.add(methodName);
        }
        assertThat(seen).containsExactlyInAnyOrderElementsOf(denialByMethod.keySet());
    }


    @Test
    void orderHistoryServiceMethodsPairActorRegisterAndOwnershipDenials() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path unitTest = testRoot.resolve("com/saumya/pos/OrderHistoryServiceTest.java");
        Path matrixFile = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(unitTest).isRegularFile();
        assertThat(matrixFile).isRegularFile();

        String source = Files.readString(unitTest);
        String customerDenied = referencedTestBody(
            source, "customerAuthorizationDenialStopsBeforeIdentityResolutionAndOrderReads");
        String employeeDenied = referencedTestBody(source, "unavailableEmployeeStopsBeforeOrderAccess");
        String registerDenied = referencedTestBody(
            source, "missingAssignedRegisterDeniesPosHistoryAndDetailBeforeAnyRepositoryAccess");
        String missingOrder = referencedTestBody(source, "missingScopedOrderReturnsGeneric404WithoutReadingLines");
        String customerPositive = referencedTestBody(
            source, "customerPageUsesBoundedStableSortingAndResolvesVendorOnce");

        assertThat(customerDenied).contains("service.customer(", "service.customerPaidOnlineOrderReferences(",
            "service.customerOrderTenant(", "service.customerDetail(", "403",
            "reads).isZero()", "lineReads).isZero()", "paymentReads).isZero()", "vendorReads).isZero()");
        assertThat(employeeDenied).contains("service.pos(", "service.posDetail(", "403",
            "reads).isZero()", "lineReads).isZero()", "paymentReads).isZero()");
        assertThat(registerDenied).contains("service.pos(", "service.posDetail(", "403",
            "assignedRegisterChecks).isEqualTo(2)", "reads).isZero()", "lineReads).isZero()",
            "paymentReads).isZero()", "vendorReads).isZero()");
        assertThat(missingOrder).contains("service.posDetail(", "404", "reads).isEqualTo(1)",
            "lineReads).isZero()");
        assertThat(customerPositive).contains("service.customer(", "resolved).isEqualTo(\"buyer\")");

        Map<String, String> denialByMethod = Map.of(
            "customer", "customerAuthorizationDenialStopsBeforeIdentityResolutionAndOrderReads",
            "pos", "unavailableEmployeeStopsBeforeOrderAccess",
            "customerOrderTenant", "customerAuthorizationDenialStopsBeforeIdentityResolutionAndOrderReads",
            "customerDetail", "customerAuthorizationDenialStopsBeforeIdentityResolutionAndOrderReads",
            "posDetail", "unavailableEmployeeStopsBeforeOrderAccess",
            "customerPaidOnlineOrderReferences", "customerAuthorizationDenialStopsBeforeIdentityResolutionAndOrderReads"
        );

        List<String> rows = Files.readAllLines(matrixFile);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        Set<String> seen = new TreeSet<>();
        for (String line : rows.subList(start, end)) {
            if (!line.startsWith("| `OrderHistoryService#")) continue;
            String[] cells = line.split("\\|", -1);
            assertThat(cells).hasSize(7);
            String methodKey = cells[1].trim().replace("`", "");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#') + 1);
            String denialMethod = denialByMethod.get(methodName);
            assertThat(denialMethod).as("operation-specific denial for %s", methodKey).isNotNull();

            String denialBody = referencedTestBody(source, denialMethod);
            assertThat(invocationOrReference(denialBody, methodName))
                .as("%s must be invoked by its referenced denial test", methodKey)
                .isTrue();
            assertThat(cells[4]).contains(
                "OrderHistoryServiceTest#" + denialMethod,
                "ServiceBoundaryMethodInventoryTest#orderHistoryServiceMethodsPairActorRegisterAndOwnershipDenials");

            String classification = cells[5].trim().replace("`", "");
            assertThat(classification).startsWith("DIRECT DENIAL");
            assertThat(denialBody).contains("403");
            if (methodName.equals("customer") || methodName.equals("customerPaidOnlineOrderReferences")
                || methodName.equals("customerOrderTenant") || methodName.equals("customerDetail")) {
                assertThat(denialBody).contains("reads).isZero()", "paymentReads).isZero()");
            } else {
                assertThat(denialBody).contains("lineReads).isZero()", "paymentReads).isZero()");
            }
            if (methodName.equals("customerPaidOnlineOrderReferences")) {
                assertThat(cells[4]).contains(
                    "RuntimeAuthorizationPersistedRoleTest#persistedCustomerOnlineReturnWorkspaceAndCreateSelectorsStayInsideOwnedOrders");
            }
            if (methodName.equals("posDetail")) {
                assertThat(cells[4]).contains("OrderHistoryServiceTest#missingScopedOrderReturnsGeneric404WithoutReadingLines");
                assertThat(missingOrder).contains("service.posDetail(", "lineReads).isZero()");
            }
            seen.add(methodName);
        }
        assertThat(seen).containsExactlyInAnyOrderElementsOf(denialByMethod.keySet());
    }


    @Test
    void vendorAccessAuditServiceMethodsPairVendorGrantAndActorDomainDenials() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testFile = repositoryRoot.resolve(
            "backend/src/test/java/com/saumya/pos/customer/VendorAccessAuditServiceAuthorizationBoundaryTest.java");
        Path matrixFile = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(testFile).isRegularFile();
        assertThat(matrixFile).isRegularFile();

        String source = Files.readString(testFile);
        String missingGrant = referencedTestBody(source,
            "everyDirectAuditEntryPointRequiresVendorMembershipAndOperationGrantBeforePersistence");
        String wrongActor = referencedTestBody(source,
            "nonVendorActorCannotWriteVendorAuditEvenWithLeadGrant");
        assertThat(missingGrant).contains("Set.of()", "verify(authorization, times(6)).current()",
            "verifyNoInteractions(repository)");
        assertThat(wrongActor).contains("LEAD_UPDATE", "LEAD_ASSIGN", "LEAD_VIEW",
            "verify(authorization, times(6)).current()", "verifyNoInteractions(repository)");

        Map<String, String> denialByMethod = Map.of(
            "recordLeadInboxRead", "everyDirectAuditEntryPointRequiresVendorMembershipAndOperationGrantBeforePersistence",
            "recordLeadAssigneesRead", "everyDirectAuditEntryPointRequiresVendorMembershipAndOperationGrantBeforePersistence",
            "recordLeadMutation", "everyDirectAuditEntryPointRequiresVendorMembershipAndOperationGrantBeforePersistence",
            "recordSiteSurveyRead", "everyDirectAuditEntryPointRequiresVendorMembershipAndOperationGrantBeforePersistence",
            "recordSiteSurveyMutation", "everyDirectAuditEntryPointRequiresVendorMembershipAndOperationGrantBeforePersistence",
            "recordQuotationMutation", "everyDirectAuditEntryPointRequiresVendorMembershipAndOperationGrantBeforePersistence"
        );

        List<String> rows = Files.readAllLines(matrixFile);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        Set<String> seen = new TreeSet<>();
        for (String line : rows.subList(start, end)) {
            if (!line.startsWith("| `VendorAccessAuditService#")) continue;
            String[] cells = line.split("\\|", -1);
            assertThat(cells).hasSize(7);
            String methodKey = cells[1].trim().replace("`", "");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#') + 1);
            String denialMethod = denialByMethod.get(methodName);
            assertThat(denialMethod).as("operation-specific test for %s", methodKey).isNotNull();

            assertThat(invocationOrReference(missingGrant, methodName))
                .as("%s must be invoked for the vendor missing-grant actor", methodKey)
                .isTrue();
            assertThat(invocationOrReference(wrongActor, methodName))
                .as("%s must be invoked for the forged Customer actor", methodKey)
                .isTrue();
            assertThat(cells[4]).contains(
                "VendorAccessAuditServiceAuthorizationBoundaryTest#" + denialMethod,
                "VendorAccessAuditServiceAuthorizationBoundaryTest#nonVendorActorCannotWriteVendorAuditEvenWithLeadGrant",
                "ServiceBoundaryMethodInventoryTest#vendorAccessAuditServiceMethodsPairVendorGrantAndActorDomainDenials");
            assertThat(cells[5].trim()).startsWith("`DIRECT DENIAL");
            seen.add(methodName);
        }
        assertThat(seen).containsExactlyInAnyOrderElementsOf(denialByMethod.keySet());
    }


    @Test
    void branchPolicyServiceMethodsPairBranchAndOperationDenials() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testFile = repositoryRoot.resolve(
            "backend/src/test/java/com/saumya/pos/BranchPolicyServiceAuthorizationBoundaryTest.java");
        Path matrixFile = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(testFile).isRegularFile();
        assertThat(matrixFile).isRegularFile();

        String source = Files.readString(testFile);
        String denial = referencedTestBody(source,
            "allBranchPolicyEntryPointsDenyBeforeRepositoryEventOrSequenceAccess");
        String helper = referencedTestBody(source, "denied");
        assertThat(denial).contains(
            "denied(()->service.find(7,12))",
            "denied(()->service.lock(7,12))",
            "denied(()->service.current(\"cashier\"))",
            "denied(()->service.update(\"cashier\",settings))",
            "denied(()->service.createRegister(\"cashier\",\"Approved register creation\"))",
            "verifyNoInteractions(branches,events,sequences)");
        assertThat(helper).contains("HttpStatus.FORBIDDEN");

        Map<String, String> denialByMethod = Map.of(
            "find", "allBranchPolicyEntryPointsDenyBeforeRepositoryEventOrSequenceAccess",
            "lock", "allBranchPolicyEntryPointsDenyBeforeRepositoryEventOrSequenceAccess",
            "current", "allBranchPolicyEntryPointsDenyBeforeRepositoryEventOrSequenceAccess",
            "update", "allBranchPolicyEntryPointsDenyBeforeRepositoryEventOrSequenceAccess",
            "createRegister", "allBranchPolicyEntryPointsDenyBeforeRepositoryEventOrSequenceAccess"
        );

        List<String> rows = Files.readAllLines(matrixFile);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        Set<String> seen = new TreeSet<>();
        for (String line : rows.subList(start, end)) {
            if (!line.startsWith("| `BranchPolicyService#")) continue;
            String[] cells = line.split("\\|", -1);
            assertThat(cells).hasSize(7);
            String methodKey = cells[1].trim().replace("`", "");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#') + 1);
            String denialMethod = denialByMethod.get(methodName);
            assertThat(denialMethod).as("operation-specific test for %s", methodKey).isNotNull();
            assertThat(invocationOrReference(denial, methodName))
                .as("%s must be invoked by the direct-denial test", methodKey)
                .isTrue();
            assertThat(cells[4]).contains(
                "BranchPolicyServiceAuthorizationBoundaryTest#" + denialMethod,
                "RuntimeAuthorizationPersistedRoleTest#persistedBranchSettingsManagerStaysInsideAssignedBranchAndOperationGrant",
                "ServiceBoundaryMethodInventoryTest#branchPolicyServiceMethodsPairBranchAndOperationDenials");
            assertThat(cells[5].trim()).startsWith("`DIRECT DENIAL");
            seen.add(methodName);
        }
        assertThat(seen).containsExactlyInAnyOrderElementsOf(denialByMethod.keySet());
    }


    @Test
    void vendorCustomerCrmServiceMethodsPairActorAndTenantOwnershipDenials() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testFile = repositoryRoot.resolve(
            "backend/src/test/java/com/saumya/pos/VendorCustomerCrmServiceAuthorizationBoundaryTest.java");
        Path matrixFile = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(testFile).isRegularFile();
        assertThat(matrixFile).isRegularFile();

        String source = Files.readString(testFile);
        String wrongActor = referencedTestBody(source, "customerActorIsRejectedBeforePersistenceAccess");
        String missingGrant = referencedTestBody(
            source, "eachOperationRequiresItsOwnVendorPermissionBeforePersistenceAccess");
        String foreignRelationship = referencedTestBody(
            source, "customerRelationshipMustBelongToActiveVendorTenant");
        String missingReportGrant = referencedTestBody(
            source, "purchaseHistoryOwnerRequiresBothViewPermissionsBeforeRelationshipLookup");
        String missingRelationshipGrant = referencedTestBody(
            source, "purchaseHistoryOwnerRequiresRelationshipViewWhenReportingViewIsPresentBeforeLookup");
        String positiveOwner = referencedTestBody(
            source, "purchaseHistoryOwnerReturnsOnlyAuthenticatedTenantsLinkedCustomer");

        assertThat(wrongActor).contains("CUSTOMER_RELATION_VIEW", "CRM_NOTE_VIEW",
            "CRM_NOTE_CREATE", "CRM_NOTE_UPDATE", "POS_REPORT_VIEW",
            "verifyNoInteractions(relationships,notes,audit)");
        assertThat(missingGrant).contains("service::customers", "service.notes(",
            "service.createNote(", "service.updateNote(",
            "verifyNoInteractions(relationships,notes,audit)");
        assertThat(foreignRelationship).contains("service.notes(", "HttpStatus.NOT_FOUND",
            "existsByTenantAndId(7L,\"foreign-relationship\")", "verifyNoInteractions(notes,audit)");
        assertThat(missingReportGrant).contains("CUSTOMER_RELATION_VIEW",
            "service.purchaseHistoryOwner(", "verifyNoInteractions(relationships,notes,audit)");
        assertThat(missingRelationshipGrant).contains("POS_REPORT_VIEW",
            "service.purchaseHistoryOwner(", "verifyNoInteractions(relationships,notes,audit)");
        assertThat(positiveOwner).contains("service.purchaseHistoryOwner(",
            "PurchaseHistoryOwner(7L,91L)");

        Map<String, String> denialByMethod = Map.of(
            "customers", "eachOperationRequiresItsOwnVendorPermissionBeforePersistenceAccess",
            "notes", "eachOperationRequiresItsOwnVendorPermissionBeforePersistenceAccess",
            "createNote", "eachOperationRequiresItsOwnVendorPermissionBeforePersistenceAccess",
            "updateNote", "eachOperationRequiresItsOwnVendorPermissionBeforePersistenceAccess",
            "purchaseHistoryOwner", "purchaseHistoryOwnerRequiresBothViewPermissionsBeforeRelationshipLookup"
        );
        List<String> rows = Files.readAllLines(matrixFile);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        Set<String> seen = new TreeSet<>();
        for (String line : rows.subList(start, end)) {
            if (!line.startsWith("| `VendorCustomerCrmService#")) continue;
            String[] cells = line.split("\\|", -1);
            assertThat(cells).hasSize(7);
            String methodKey = cells[1].trim().replace("`", "");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#') + 1);
            String denialMethod = denialByMethod.get(methodName);
            assertThat(denialMethod).as("direct denial for %s", methodKey).isNotNull();

            assertThat(invocationOrReference(wrongActor, methodName))
                .as("%s must reject a Customer actor carrying forged Vendor grants", methodKey)
                .isTrue();
            assertThat(invocationOrReference(referencedTestBody(source, denialMethod), methodName))
                .as("%s must be invoked in its operation-permission denial test", methodKey)
                .isTrue();
            assertThat(cells[4]).contains(
                "VendorCustomerCrmServiceAuthorizationBoundaryTest#customerActorIsRejectedBeforePersistenceAccess",
                "VendorCustomerCrmServiceAuthorizationBoundaryTest#" + denialMethod,
                "ServiceBoundaryMethodInventoryTest#vendorCustomerCrmServiceMethodsPairActorAndTenantOwnershipDenials");
            assertThat(cells[5].trim()).startsWith("`DIRECT DENIAL");
            if (methodName.equals("purchaseHistoryOwner")) {
                assertThat(cells[4]).contains(
                    "VendorCustomerCrmServiceAuthorizationBoundaryTest#purchaseHistoryOwnerRequiresRelationshipViewWhenReportingViewIsPresentBeforeLookup",
                    "VendorCustomerCrmServiceAuthorizationBoundaryTest#purchaseHistoryOwnerReturnsOnlyAuthenticatedTenantsLinkedCustomer");
            }
            seen.add(methodName);
        }
        assertThat(seen).containsExactlyInAnyOrderElementsOf(denialByMethod.keySet());
    }


    @Test
    void tenantSubscriptionServiceMethodsPairPlatformPermissionDenialsAndTenantScopedReads() throws Exception {
        String gateRef = "ServiceBoundaryMethodInventoryTest#tenantSubscriptionServiceMethodsPairPlatformPermissionDenialsAndTenantScopedReads";
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path serviceTest = testRoot.resolve(
            "com/saumya/pos/subscription/TenantSubscriptionServiceAuthorizationTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(serviceTest).isRegularFile();
        assertThat(matrix).isRegularFile();

        String source = Files.readString(serviceTest);
        String deniedHelper = referencedTestBody(source,"denied");
        assertThat(deniedHelper).contains("HttpStatus.FORBIDDEN");

        Map<String,List<String>> evidenceByMethod = Map.ofEntries(
            Map.entry("create",List.of(
                "subscriptionWritesAndReadsRejectVendorBeforeAnyPersistenceOrTenantLookup",
                "platformActorWithoutSubscriptionAdjustCannotCreateOrTransitionBeforeAnyAccess")),
            Map.entry("transition",List.of(
                "subscriptionWritesAndReadsRejectVendorBeforeAnyPersistenceOrTenantLookup",
                "platformActorWithoutSubscriptionAdjustCannotCreateOrTransitionBeforeAnyAccess",
                "staleSubscriptionVersionCannotChangeStatusOrWriteHistory")),
            Map.entry("forTenant",List.of(
                "subscriptionWritesAndReadsRejectVendorBeforeAnyPersistenceOrTenantLookup",
                "platformActorWithoutSubscriptionViewCannotReadSubscriptionDetailsBeforeAnyAccess")),
            Map.entry("all",List.of(
                "subscriptionWritesAndReadsRejectVendorBeforeAnyPersistenceOrTenantLookup",
                "platformActorWithoutSubscriptionViewCannotReadSubscriptionDetailsBeforeAnyAccess")),
            Map.entry("statusCounts",List.of(
                "subscriptionMetricsRequirePlatformAnalyticsBeforeReadingAggregateCounts")),
            Map.entry("events",List.of(
                "subscriptionWritesAndReadsRejectVendorBeforeAnyPersistenceOrTenantLookup",
                "platformActorWithoutSubscriptionViewCannotReadSubscriptionDetailsBeforeAnyAccess")),
            Map.entry("billingHistory",List.of(
                "subscriptionWritesAndReadsRejectVendorBeforeAnyPersistenceOrTenantLookup",
                "platformActorWithoutSubscriptionViewCannotReadSubscriptionDetailsBeforeAnyAccess")),
            Map.entry("mockInvoice",List.of(
                "subscriptionWritesAndReadsRejectVendorBeforeAnyPersistenceOrTenantLookup",
                "platformActorWithoutSubscriptionViewCannotReadSubscriptionDetailsBeforeAnyAccess",
                "mockInvoiceUsesTheResolvedTenantAndReturnsNotFoundForAnUnrelatedInvoice"))
        );

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        Set<String> observed = new TreeSet<>();
        int checkedRows = 0;
        for (String line : rows.subList(start,end)) {
            if (!line.startsWith("| `TenantSubscriptionServiceImpl#")) continue;
            String[] cells = line.split("\\|",-1);
            assertThat(cells).hasSize(7);
            String methodKey = cells[1].trim().replace(String.valueOf((char)96),"");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#')+1);
            List<String> requiredTests = evidenceByMethod.get(methodName);
            assertThat(requiredTests).as("method evidence definition for %s",methodKey).isNotNull();
            assertThat(cells[4]).contains(gateRef);
            assertThat(cells[5].trim()).startsWith("`DIRECT");

            for (String testMethod : requiredTests) {
                String body = referencedTestBody(source,testMethod);
                assertThat(body).as("exact checked-in test body for %s",testMethod).isNotNull();
                assertThat(invocationOrReference(body,methodName))
                    .as("%s must be invoked by %s",methodKey,testMethod).isTrue();
                if (testMethod.equals("staleSubscriptionVersionCannotChangeStatusOrWriteHistory")) {
                    assertThat(body).contains("HttpStatus.CONFLICT","verifyNoInteractions(events)");
                } else if (testMethod.equals("mockInvoiceUsesTheResolvedTenantAndReturnsNotFoundForAnUnrelatedInvoice")) {
                    assertThat(body).contains(
                        "subscription.tenantId()",
                        "findByIdAndSubscriptionIdAndTenantId",
                        "HttpStatus.NOT_FOUND");
                } else {
                    assertThat(body).contains("denied(","verifyNoInteractions(");
                }
                assertThat(cells[4]).contains(
                    "TenantSubscriptionServiceAuthorizationTest#"+testMethod);
            }
            observed.add(methodKey);
            checkedRows++;
        }

        assertThat(checkedRows).isEqualTo(8);
        assertThat(observed).containsExactlyInAnyOrder(
            "TenantSubscriptionServiceImpl#create",
            "TenantSubscriptionServiceImpl#transition",
            "TenantSubscriptionServiceImpl#forTenant",
            "TenantSubscriptionServiceImpl#all",
            "TenantSubscriptionServiceImpl#statusCounts",
            "TenantSubscriptionServiceImpl#events",
            "TenantSubscriptionServiceImpl#billingHistory",
            "TenantSubscriptionServiceImpl#mockInvoice");
    }



    @Test
    void tenantServiceMethodsPairPlatformDenialsAndReviewedCallerClassifications() throws Exception {
        String gateRef = "ServiceBoundaryMethodInventoryTest#tenantServiceMethodsPairPlatformDenialsAndReviewedCallerClassifications";
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");

        Map<String,String> testSources = Map.of(
            "TenantServiceDirectoryValidationTest",
            Files.readString(testRoot.resolve("com/saumya/pos/tenant/TenantServiceDirectoryValidationTest.java")),
            "TenantLifecycleTrustedCallerInventoryTest",
            Files.readString(testRoot.resolve("com/saumya/pos/tenant/TenantLifecycleTrustedCallerInventoryTest.java")),
            "ServiceSlaTrustedCallerInventoryTest",
            Files.readString(testRoot.resolve("com/saumya/pos/service/ServiceSlaTrustedCallerInventoryTest.java"))
        );

        Map<String,List<String>> evidenceByMethod = Map.ofEntries(
            Map.entry("create",List.of("TenantServiceDirectoryValidationTest#directTenantCreationRequiresPlatformGrantBeforeSequenceOrRepositoryAccess")),
            Map.entry("updateProfile",List.of("TenantServiceDirectoryValidationTest#everyPlatformTenantMutationAndAdministrativeReadRejectVendorBeforeRepositoryOrSequence")),
            Map.entry("transition",List.of("TenantServiceDirectoryValidationTest#everyPlatformTenantMutationAndAdministrativeReadRejectVendorBeforeRepositoryOrSequence")),
            Map.entry("assignOnlineBranch",List.of("TenantServiceDirectoryValidationTest#everyPlatformTenantMutationAndAdministrativeReadRejectVendorBeforeRepositoryOrSequence")),
            Map.entry("get",List.of("TenantLifecycleTrustedCallerInventoryTest#tenantSummaryReadsRemainInsideReviewedIdentityPlatformAndDomainAdapters")),
            Map.entry("findBySlug",List.of("TenantLifecycleTrustedCallerInventoryTest#platformMarketplaceSlugLookupRemainsBehindConfigurationWritePermission")),
            Map.entry("selectedOnlineVendor",List.of(
                "TenantLifecycleTrustedCallerInventoryTest#publicSellerAndOnlineBranchProjectionsRemainBehindCatalogService",
                "TenantServiceDirectoryValidationTest#onlyThePlatformSelectedActiveTenantIsAvailableToPublicShopping",
                "TenantServiceDirectoryValidationTest#publicShoppingIsUnavailableWhenNoSellerIsSelectedOrTheSelectedTenantIsInactive")),
            Map.entry("activeVendor",List.of(
                "TenantLifecycleTrustedCallerInventoryTest#publicSellerAndOnlineBranchProjectionsRemainBehindCatalogService",
                "TenantServiceDirectoryValidationTest#onlyThePlatformSelectedActiveTenantIsAvailableToPublicShopping")),
            Map.entry("activeVendors",List.of(
                "TenantServiceDirectoryValidationTest#activeVendorEnumerationUsesOnlyActiveNonblankTenantRowsForScheduledWorkers",
                "ServiceSlaTrustedCallerInventoryTest#activeTenantEnumerationRemainsExclusiveToTheScheduledSlaWorker")),
            Map.entry("isActive",List.of("TenantLifecycleTrustedCallerInventoryTest#membershipStateRevalidationRemainsInsideMembershipService")),
            Map.entry("lockActive",List.of("TenantLifecycleTrustedCallerInventoryTest#tenantLifecycleRowLockRemainsInsideReviewedMarketplacePlatformAndScheduledCallers")),
            Map.entry("onlineBranch",List.of("TenantLifecycleTrustedCallerInventoryTest#publicSellerAndOnlineBranchProjectionsRemainBehindCatalogService")),
            Map.entry("statusCounts",List.of(
                "TenantLifecycleTrustedCallerInventoryTest#platformTenantDirectoryAndStatusCountsRemainBehindDistinctReadPermissions",
                "TenantServiceDirectoryValidationTest#everyPlatformTenantMutationAndAdministrativeReadRejectVendorBeforeRepositoryOrSequence")),
            Map.entry("search",List.of(
                "TenantLifecycleTrustedCallerInventoryTest#platformTenantDirectoryAndStatusCountsRemainBehindDistinctReadPermissions",
                "TenantServiceDirectoryValidationTest#everyPlatformTenantMutationAndAdministrativeReadRejectVendorBeforeRepositoryOrSequence")),
            Map.entry("allowsOnline",List.of(
                "TenantLifecycleTrustedCallerInventoryTest#publicSellerAndOnlineBranchProjectionsRemainBehindCatalogService",
                "TenantServiceDirectoryValidationTest#onlyThePlatformSelectedActiveTenantIsAvailableToPublicShopping",
                "TenantServiceDirectoryValidationTest#publicShoppingIsUnavailableWhenNoSellerIsSelectedOrTheSelectedTenantIsInactive"))
        );

        Map<String,String> classifications = Map.ofEntries(
            Map.entry("create","DIRECT DENIAL"),
            Map.entry("updateProfile","DIRECT DENIAL"),
            Map.entry("transition","DIRECT DENIAL"),
            Map.entry("assignOnlineBranch","DIRECT DENIAL"),
            Map.entry("get","TRUSTED DELEGATED READ"),
            Map.entry("findBySlug","TRUSTED DELEGATED LOOKUP"),
            Map.entry("selectedOnlineVendor","PUBLIC SELECTED-SELLER PROJECTION"),
            Map.entry("activeVendor","PUBLIC SELECTED-SELLER PROJECTION"),
            Map.entry("activeVendors","TRUSTED WORKER ENUMERATION"),
            Map.entry("isActive","TRUSTED IDENTITY/INGRESS CHECK"),
            Map.entry("lockActive","TRUSTED TRANSACTIONAL LOCK"),
            Map.entry("onlineBranch","PUBLIC SELECTED-SELLER PROJECTION"),
            Map.entry("statusCounts","DELEGATED PLATFORM ANALYTICS"),
            Map.entry("search","DELEGATED PLATFORM DIRECTORY"),
            Map.entry("allowsOnline","PUBLIC SELECTED-SELLER PROJECTION")
        );

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        Set<String> observed = new TreeSet<>();
        int checkedRows = 0;
        for (String line : rows.subList(start,end)) {
            if (!line.startsWith("| `TenantService#")) continue;
            String[] cells = line.split("\\|",-1);
            assertThat(cells).hasSize(7);
            String methodKey = cells[1].trim().replace(String.valueOf((char)96),"");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#')+1);
            List<String> requiredTests = evidenceByMethod.get(methodName);
            assertThat(requiredTests).as("method evidence definition for %s",methodKey).isNotNull();
            assertThat(cells[4]).contains(gateRef);
            assertThat(cells[5].trim()).startsWith("`"+classifications.get(methodName));

            for (String testReference : requiredTests) {
                String[] referenceParts = testReference.split("#",2);
                assertThat(referenceParts).hasSize(2);
                String source = testSources.get(referenceParts[0]);
                assertThat(source).as("checked-in test source %s",referenceParts[0]).isNotNull();
                String body = referencedTestBody(source,referenceParts[1]);
                assertThat(body).as("checked-in evidence body %s",testReference).isNotNull();
                assertThat(body).contains(methodName);
                assertThat(cells[4]).contains("`"+testReference+"`");

                if (referenceParts[0].equals("TenantServiceDirectoryValidationTest")
                        && (referenceParts[1].equals("directTenantCreationRequiresPlatformGrantBeforeSequenceOrRepositoryAccess")
                            || referenceParts[1].equals("everyPlatformTenantMutationAndAdministrativeReadRejectVendorBeforeRepositoryOrSequence"))) {
                    assertThat(body).contains("assertThatThrownBy(","HttpStatus.FORBIDDEN",
                        "AuthorizationContext.ACTOR_CONTEXT_VENDOR");
                    if (referenceParts[1].equals("directTenantCreationRequiresPlatformGrantBeforeSequenceOrRepositoryAccess")) {
                        assertThat(body).contains("verifyNoInteractions(repository)");
                    } else {
                        assertThat(body).contains("verifyNoInteractions(repository,sequences)");
                    }
                } else if (referenceParts[0].equals("TenantServiceDirectoryValidationTest")) {
                    if (referenceParts[1].equals("onlyThePlatformSelectedActiveTenantIsAvailableToPublicShopping")) {
                        assertThat(body).contains("service.selectedOnlineVendor()",
                            "service.allowsOnline(", "service.activeVendor(",
                            "HttpStatus.NOT_FOUND");
                    } else if (referenceParts[1].equals("publicShoppingIsUnavailableWhenNoSellerIsSelectedOrTheSelectedTenantIsInactive")) {
                        assertThat(body).contains("service.selectedOnlineVendor()",
                            "service.allowsOnline(", "Optional.empty()");
                    } else if (referenceParts[1].equals("activeVendorEnumerationUsesOnlyActiveNonblankTenantRowsForScheduledWorkers")) {
                        assertThat(body).contains("service.activeVendors()",
                            "findByLifecycleStatusAndSlugIsNotNullOrderByNameAscIdAsc",
                            "TenantStatus.ACTIVE");
                    }
                } else {
                    assertThat(body).contains("assertCallSites","Pattern.compile");
                }
            }

            if (methodName.equals("findBySlug")) {
                String body = referencedTestBody(
                    testSources.get("TenantLifecycleTrustedCallerInventoryTest"),
                    "platformMarketplaceSlugLookupRemainsBehindConfigurationWritePermission");
                assertThat(body).contains("PlatformConfigurationServiceImpl.java","requireActor(actor);","tenants.findBySlug(");
            }
            if (methodName.equals("search") || methodName.equals("statusCounts")) {
                String body = referencedTestBody(
                    testSources.get("TenantLifecycleTrustedCallerInventoryTest"),
                    "platformTenantDirectoryAndStatusCountsRemainBehindDistinctReadPermissions");
                assertThat(body).contains("PlatformAdminService.java", "assertInvocationFollowsGuard");
                if (methodName.equals("search")) {
                    assertThat(body).contains("PLATFORM_TENANT_VIEW", "tenants.search(");
                } else {
                    assertThat(body).contains("PLATFORM_ANALYTICS_VIEW", "tenants.statusCounts(");
                }
            }
            if (methodName.equals("activeVendors")) {
                String body = referencedTestBody(
                    testSources.get("ServiceSlaTrustedCallerInventoryTest"),
                    "activeTenantEnumerationRemainsExclusiveToTheScheduledSlaWorker");
                assertThat(body).contains("ServiceSlaEscalationWorker.java","activeVendors");
            }
            observed.add(methodKey);
            checkedRows++;
        }

        assertThat(checkedRows).isEqualTo(15);
        assertThat(observed).containsExactlyInAnyOrder(
            "TenantService#create",
            "TenantService#updateProfile",
            "TenantService#transition",
            "TenantService#assignOnlineBranch",
            "TenantService#get",
            "TenantService#findBySlug",
            "TenantService#selectedOnlineVendor",
            "TenantService#activeVendor",
            "TenantService#activeVendors",
            "TenantService#isActive",
            "TenantService#lockActive",
            "TenantService#onlineBranch",
            "TenantService#statusCounts",
            "TenantService#search",
            "TenantService#allowsOnline");
    }



    @Test
    void membershipServiceMethodsPairTrustedCallerAndProvisioningDenialEvidence() throws Exception {
        String gateRef = "ServiceBoundaryMethodInventoryTest#membershipServiceMethodsPairTrustedCallerAndProvisioningDenialEvidence";
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        Path trustedTest = testRoot.resolve(
            "com/saumya/pos/membership/MembershipServiceTrustedCallerInventoryTest.java");
        assertThat(trustedTest).isRegularFile();
        String source = Files.readString(trustedTest);

        Map<String,String> classifications = Map.of(
            "resolve","TRUSTED IDENTITY PORT",
            "access","TRUSTED MEMBERSHIP PORT",
            "hasMembership","TRUSTED IDENTITY PORT",
            "require","NO PRODUCTION CALLER",
            "provisionInitialVendorAdmin","DIRECT DENIAL"
        );
        Map<String,List<String>> expectedConsumers = Map.of(
            "resolve",List.of("AuthenticationService.java","AuthorizationContext.java"),
            "access",List.of("VendorRoleService.java","LocalCustomerRequestMail.java"),
            "hasMembership",List.of("AuthenticationService.java","PlatformMfaService.java"),
            "require",List.of(),
            "provisionInitialVendorAdmin",List.of("PlatformAdminService.java")
        );

        String callerBody = referencedTestBody(source,"eachMembershipMethodRetainsItsReviewedProductionCallSites");
        assertThat(callerBody).isNotNull();
        String provisionBody = referencedTestBody(source,
            "initialVendorAdminProvisioningRejectsVendorBeforeMembershipTenantOrJdbcAccess");
        assertThat(provisionBody).contains("getStatusCode().value()).isEqualTo(403)",
            "verifyNoInteractions(membershipRepository, tenants, jdbc, entitlements)");

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);

        Set<String> observed = new TreeSet<>();
        int checkedRows = 0;
        for (String line : rows.subList(start,end)) {
            if (!line.startsWith("| `MembershipService#")) continue;
            String[] cells = line.split("\\|",-1);
            assertThat(cells).hasSize(7);
            String methodKey = cells[1].trim().replace(String.valueOf((char)96),"");
            String methodName = methodKey.substring(methodKey.lastIndexOf('#')+1);
            assertThat(classifications).containsKey(methodName);
            assertThat(cells[4]).contains(gateRef,
                "MembershipServiceTrustedCallerInventoryTest#eachMembershipMethodRetainsItsReviewedProductionCallSites");
            assertThat(cells[5].trim()).startsWith("`"+classifications.get(methodName));
            assertThat(callerBody).contains("Pattern.compile","memberships",methodName);

            for (String consumer : expectedConsumers.get(methodName)) {
                assertThat(callerBody).contains(consumer);
            }
            if (methodName.equals("require")) {
                assertThat(callerBody).contains("assertCallSites(Pattern.compile","memberships","require");
            }
            if (methodName.equals("provisionInitialVendorAdmin")) {
                assertThat(cells[4]).contains(
                    "MembershipServiceTrustedCallerInventoryTest#initialVendorAdminProvisioningRejectsVendorBeforeMembershipTenantOrJdbcAccess");
                assertThat(provisionBody).contains("provisionInitialVendorAdmin",
                    "AuthorizationContext.ACTOR_CONTEXT_VENDOR");
            }
            observed.add(methodKey);
            checkedRows++;
        }

        assertThat(checkedRows).isEqualTo(5);
        assertThat(observed).containsExactlyInAnyOrder(
            "MembershipService#resolve",
            "MembershipService#access",
            "MembershipService#hasMembership",
            "MembershipService#require",
            "MembershipService#provisionInitialVendorAdmin");
    }



    @Test
    void paymentCheckoutServiceMethodsPairEveryDirectDenialWithExactStatusNoSideEffectsAndReviewedControllerCallers() throws Exception {
        String gateRef = "ServiceBoundaryMethodInventoryTest#paymentCheckoutServiceMethodsPairEveryDirectDenialWithExactStatusNoSideEffectsAndReviewedControllerCallers";
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path productionRoot = repositoryRoot.resolve("backend/src/main/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        Path unitFile = testRoot.resolve("com/saumya/pos/PaymentCheckoutServiceTest.java");
        Path controllerFile = productionRoot.resolve("com/saumya/pos/checkout/PaymentCheckoutController.java");
        Path reviewFile = productionRoot.resolve("com/saumya/pos/checkout/TenderReviewService.java");
        assertThat(unitFile).isRegularFile();
        assertThat(controllerFile).isRegularFile();
        assertThat(reviewFile).isRegularFile();
        assertThat(productionRoot).isDirectory();
        assertThat(matrix).isRegularFile();

        String unitSource = Files.readString(unitFile);
        String denialBody = referencedTestBody(unitSource,
            "everyPublicPaymentEntryPointRejectsMissingActorBeforePersistenceOrProviderAccess");
        String denialHelper = referencedTestBody(unitSource, "assertDenied");
        assertThat(denialBody).isNotNull();
        assertThat(denialHelper).isNotNull();
        List<String> methods = List.of("tenderStatus", "tender", "finalizeTenders", "status", "start", "confirm", "unknown", "reconcileProvider", "reviewStatus", "awaitingReview", "finalizeVerified", "verifyEvidence");
        for (String method : methods) {
            assertThat(denialBody)
                .as("PaymentCheckoutService#%s is directly invoked by the missing-actor sweep", method)
                .contains("service." + method + "(");
        }
        assertThat(denialBody).contains(
            "assertDenied(",
            "verifyNoInteractions(orders,lines,attempts,customers,catalogue,stock,adapter)");
        assertThat(denialHelper).contains(
            "ResponseStatusException.class",
            "HttpStatus.FORBIDDEN");

        String controller = Files.readString(controllerFile);
        String review = Files.readString(reviewFile);
        assertThat(controller).contains(
            "@GetMapping(\"/api/v1/customer/checkout/drafts/{id}/payment\")",
            "@PreAuthorize(\"hasAuthority('CUSTOMER')\")",
            "payments.status(p.getName(),id)",
            "@PostMapping(\"/api/v1/customer/checkout/drafts/{id}/payment\")",
            "payments.start(p.getName(),id,r.method())",
            "@PostMapping(\"/api/v1/customer/checkout/drafts/{id}/payment/confirm\")",
            "payments.confirm(p.getName(),id,r.attemptId())",
            "@GetMapping(\"/api/v1/vendor/pos/sales/{id}/tenders\")",
            "@PreAuthorize(\"hasAuthority('POS_VIEW')\")",
            "payments.tenderStatus(p.getName(),id)",
            "@PreAuthorize(\"hasAuthority('POS_SALE_CREATE') and (#r.method() == 'CASH' ? hasAuthority('POS_TENDER_CASH_RECORD') : hasAuthority('POS_TENDER_EXTERNAL_RECORD'))\")",
            "payments.tender(p.getName(),id,key,r)",
            "@PostMapping(\"/api/v1/vendor/pos/sales/{id}/finalize\")",
            "@PreAuthorize(\"hasAuthority('POS_SALE_CREATE')\")",
            "payments.finalizeTenders(p.getName(),id)",
            "@PostMapping(\"/api/v1/vendor/pos/sales/{id}/tenders/{attemptId}/unknown\")",
"@PreAuthorize(\"hasAuthority('POS_TENDER_EXTERNAL_RECORD')\")",
            "payments.unknown(p.getName(), id, attemptId)",
            "@PostMapping(\"/api/v1/vendor/pos/sales/{id}/tenders/{attemptId}/reconcile\")",
            "@PreAuthorize(\"hasAuthority('POS_TENDER_EXTERNAL_RECORD')\")",
            "payments.reconcileProvider(p.getName(), id, attemptId)",
            "@GetMapping(\"/api/v1/vendor/pos/payments/awaiting-review\")",
"@PreAuthorize(\"hasAuthority('POS_TENDER_MANUAL_VERIFY')\")",
            "payments.awaitingReview(p.getName())",
            "@GetMapping(\"/api/v1/vendor/pos/payments/review/{id}\")",
"@PostMapping(\"/api/v1/vendor/pos/payments/review/{id}\")",
            "payments.reviewStatus(p.getName(), id, attemptId)",
            "reviews.review(p.getName(),id,r)");
        assertInSourceOrder(review,
            "TenderReviewService must persist/verify evidence before finalization",
            "payments.verifyEvidence(username,order,request)",
            "if(!\"CONFIRMED\".equals(evidence.state()))return evidence;",
            "payments.finalizeVerified(username,order,request.attemptId())");

        Map<String,String> expectedCallers = Map.ofEntries(
            Map.entry("tenderStatus","backend/src/main/java/com/saumya/pos/checkout/PaymentCheckoutController.java"),
            Map.entry("tender","backend/src/main/java/com/saumya/pos/checkout/PaymentCheckoutController.java"),
            Map.entry("finalizeTenders","backend/src/main/java/com/saumya/pos/checkout/PaymentCheckoutController.java"),
            Map.entry("status","backend/src/main/java/com/saumya/pos/checkout/PaymentCheckoutController.java"),
            Map.entry("start","backend/src/main/java/com/saumya/pos/checkout/PaymentCheckoutController.java"),
            Map.entry("confirm","backend/src/main/java/com/saumya/pos/checkout/PaymentCheckoutController.java"),
            Map.entry("unknown","backend/src/main/java/com/saumya/pos/checkout/PaymentCheckoutController.java"),
            Map.entry("reconcileProvider","backend/src/main/java/com/saumya/pos/checkout/PaymentCheckoutController.java"),
            Map.entry("reviewStatus","backend/src/main/java/com/saumya/pos/checkout/PaymentCheckoutController.java"),
            Map.entry("awaitingReview","backend/src/main/java/com/saumya/pos/checkout/PaymentCheckoutController.java"),
            Map.entry("finalizeVerified","backend/src/main/java/com/saumya/pos/checkout/TenderReviewService.java"),
            Map.entry("verifyEvidence","backend/src/main/java/com/saumya/pos/checkout/TenderReviewService.java")
        );
        Map<String,Set<String>> actualCallers = new TreeMap<>();
        for (String method : expectedCallers.keySet()) {
            actualCallers.put(method, new TreeSet<>());
        }
        try (var sources = Files.walk(productionRoot)) {
            for (Path source : sources.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".java")).toList()) {
                String sourceText = Files.readString(source);
                String relative = repositoryRoot.relativize(source).toString().replace((char)92, '/');
                for (String method : expectedCallers.keySet()) {
                    var call = java.util.regex.Pattern.compile(
                        "\\bpayments\\s*\\.\\s*" + java.util.regex.Pattern.quote(method) + "\\s*\\(");
                    if (call.matcher(sourceText).find()) {
                        actualCallers.get(method).add(relative);
                    }
                }
            }
        }
        for (String method : methods) {
            assertThat(actualCallers.get(method))
                .as("production call sites for PaymentCheckoutService#%s remain reviewed and bounded", method)
                .containsExactly(expectedCallers.get(method));
        }

        List<String> matrixLines = Files.readAllLines(matrix);
        int crosswalkStart = matrixLines.indexOf("## 5. Method-level evidence crosswalk");
        int crosswalkEnd = matrixLines.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(crosswalkStart).isGreaterThanOrEqualTo(0);
        assertThat(crosswalkEnd).isGreaterThan(crosswalkStart);
        List<String> methodRows = matrixLines.subList(crosswalkStart,crosswalkEnd).stream()
            .filter(line -> line.startsWith("| `PaymentCheckoutService#"))
            .toList();
        assertThat(methodRows).hasSize(12);
        Set<String> observed = new TreeSet<>();
        int directCount = 0;
        int delegatedCount = 0;
        for (String row : methodRows) {
            String[] cells = row.split("\\|",-1);
            assertThat(cells).hasSize(7);
            String methodKey = cells[1].trim().replace(String.valueOf((char)96),"");
            String method = methodKey.substring(methodKey.indexOf('#')+1);
            observed.add(method);
            assertThat(cells[4]).contains(
                "PaymentCheckoutServiceTest#everyPublicPaymentEntryPointRejectsMissingActorBeforePersistenceOrProviderAccess",
                gateRef);
            String classification = cells[5].trim();
            if (classification.startsWith("`DIRECT")) directCount++;
            if (classification.startsWith("`DELEGATED AUTHORIZATION GUARD")) delegatedCount++;
        }
        assertThat(observed).containsExactlyInAnyOrderElementsOf(new TreeSet<>(List.of("tenderStatus", "tender", "finalizeTenders", "status", "start", "confirm", "unknown", "reconcileProvider", "reviewStatus", "awaitingReview", "finalizeVerified", "verifyEvidence")));
        assertThat(directCount).isEqualTo(11);
        assertThat(delegatedCount).isEqualTo(1);

        String inventoryText = Files.readString(inventory);
        String inventoryRow = Files.readAllLines(inventory).stream()
            .filter(line -> line.startsWith("| PaymentCheckoutService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing PaymentCheckoutService §9 inventory row"));
        assertThat(inventoryRow).contains(gateRef,
            "PaymentCheckoutServiceTest#everyPublicPaymentEntryPointRejectsMissingActorBeforePersistenceOrProviderAccess");
        String evidenceRow = matrixLines.stream()
            .filter(line -> line.startsWith("| `EVID-045` |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-045"));
        assertThat(evidenceRow).contains(gateRef);
        assertThat(inventoryText).contains(gateRef);
    }




    @Test
    void checkoutServiceMethodsPairDirectDenialAndTrustedCallerEvidence() throws Exception {
        String gateRef = "ServiceBoundaryMethodInventoryTest#checkoutServiceMethodsPairDirectDenialAndTrustedCallerEvidence";
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path productionRoot = repositoryRoot.resolve("backend/src/main/java");
        Path directFile = testRoot.resolve("com/saumya/pos/CheckoutServiceAuthorizationBoundaryTest.java");
        Path expiryFile = testRoot.resolve("com/saumya/pos/DraftExpiryAuthorizationTest.java");
        Path checkoutTrustedFile = testRoot.resolve("com/saumya/pos/checkout/CheckoutServiceTrustedCallerInventoryTest.java");
        Path expiryTrustedFile = testRoot.resolve("com/saumya/pos/checkout/DraftExpiryTrustedCallerInventoryTest.java");
        Path controllerFile = productionRoot.resolve("com/saumya/pos/checkout/CheckoutController.java");
        Path quotationFile = productionRoot.resolve("com/saumya/pos/marketplace/QuotationService.java");
        Path workerFile = productionRoot.resolve("com/saumya/pos/checkout/DraftExpiryJob.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        for (Path required : List.of(directFile, expiryFile, checkoutTrustedFile, expiryTrustedFile,
                controllerFile, quotationFile, workerFile, matrix)) {
            assertThat(required).as("CheckoutService authorization evidence source").isRegularFile();
        }
        assertThat(productionRoot).isDirectory();

        String directSource = Files.readString(directFile);
        String vendorDenied = referencedTestBody(directSource,
            "viewOnlyVendorCannotInvokeAnyCheckoutMutationDirectly");
        String customerDenied = referencedTestBody(directSource,
            "customerCheckoutCommandsRejectVendorActorBeforeCustomerOrOrderAccess");
        String actorDomainDenied = referencedTestBody(directSource,
            "platformAndCustomerActorsCannotEnterVendorCheckoutBoundaries");
        String anonymousDenied = referencedTestBody(directSource,
            "anonymousDirectCheckoutCallsFailBeforeAnyCollaborator");
        String quoteMismatchDenied = referencedTestBody(directSource,
            "acceptedQuotationConversionRejectsMismatchedAuthenticatedCustomerBeforeCheckoutPersistence");
        assertThat(vendorDenied).contains(
            "f.service().pos(", "f.service().cashSale(", "f.service().cancelPos(",
            "f.service().finalizeCash(", "verifyNoInteractions(",
            "f.orders()", "f.lines()", "f.carts()", "f.customers()", "f.catalogue()",
            "f.stock()", "f.pricing()", "f.events()");
        assertThat(customerDenied).contains(
            "f.service().online(", "f.service().onlineList(", "f.service().cancelOnline(",
            "verifyNoInteractions(", "f.orders()", "f.lines()", "f.carts()",
            "f.customers()", "f.catalogue()", "f.stock()", "f.pricing()", "f.events()");
        assertThat(actorDomainDenied).contains(
            "customer.service().pos(", "customer.service().cashSale(", "customer.service().posList(",
            "platform.service().pos(", "platform.service().cashSale(", "platform.service().posList(",
            "verifyNoInteractions(");
        assertThat(anonymousDenied).contains(
            "f.service().pos(", "f.service().online(", "unauthorized(",
            "verifyNoInteractions(", "f.orders()", "f.lines()", "f.carts()");
        assertThat(quoteMismatchDenied).contains(
            "fromAcceptedQuotation(", "customers().resolve(", "HttpStatus.FORBIDDEN",
            "verifyNoMoreInteractions(f.customers())", "verifyNoInteractions(",
            "f.orders()", "f.lines()", "f.carts()", "f.catalogue()", "f.stock()", "f.pricing()", "f.events()");

        String forbiddenHelper = referencedTestBody(directSource, "forbidden");
        String unauthorizedHelper = referencedTestBody(directSource, "unauthorized");
        assertThat(forbiddenHelper).contains(
            "ResponseStatusException.class", "error.getStatusCode()", "HttpStatus.FORBIDDEN");
        assertThat(unauthorizedHelper).contains(
            "ResponseStatusException.class", "error.getStatusCode()", "HttpStatus.UNAUTHORIZED");

        String expirySource = Files.readString(expiryFile);
        String spoofedExpiry = referencedTestBody(expirySource,
            "checkoutExpiryRejectsSpoofedSystemGrantBeforeDraftRepositoryAccess");
        String suspendedExpiry = referencedTestBody(expirySource,
            "expiryRejectsTenantSuspendedAfterSchedulingBeforeOrderLookup");
        assertThat(spoofedExpiry).contains(
            "service.expire(", "HttpStatus.FORBIDDEN", "verifyNoInteractions(orders)");
        assertThat(suspendedExpiry).contains(
            "service.expire(", "tenants.lockActive(7L)", "HttpStatus.FORBIDDEN",
            "verifyNoInteractions(orders)");

        String checkoutTrustedSource = Files.readString(checkoutTrustedFile);
        String quoteCallerInventory = referencedTestBody(checkoutTrustedSource,
            "acceptedQuotationConversionPortRemainsInsideQuotationService");
        String quoteGuard = referencedTestBody(checkoutTrustedSource,
            "acceptedQuotationPortRevalidatesAuthenticatedCustomerBeforeTenantAndOrderAccess");
        assertThat(quoteCallerInventory).contains(
            "assertCallSites", "fromAcceptedQuotation", "QuotationService.java");
        assertThat(quoteGuard).contains(
            "authentication==null||!authentication.isAuthenticated()",
            "customers.resolve(authentication.getName())",
            "resolved!=customer", "customers.lock(customer)",
            "orders.findByTenantIdAndKey(tenant,orderKey)", "checkout.fromAcceptedQuotation(");

        String expiryTrustedSource = Files.readString(expiryTrustedFile);
        String workerInventory = referencedTestBody(expiryTrustedSource,
            "workerRemainsTheOnlyScheduledComponentWithTwoReviewedPublicEntryPoints");
        String workerCallers = referencedTestBody(expiryTrustedSource,
            "dueRowSelectionBatchEntryAndCheckoutElevationRemainExclusiveToWorker");
        String workerGuard = referencedTestBody(expiryTrustedSource,
            "checkoutExpiryChecksWorkerIdentityAndActiveTenantBeforeLockingTheDraft");
        assertThat(workerInventory).contains(
            "getAnnotation(Component.class)", "getAnnotation(Scheduled.class)",
            "DraftExpiryJob.java", "ReservationCleanup.java");
        assertThat(workerCallers).contains(
            "assertCallSites", "Pattern.compile", "expire", "DraftExpiryJob.java",
            "asSystem", "findTop100ByStatusAndExpiresAtLessThanEqualOrderByExpiresAtAsc");
        assertThat(workerGuard).contains(
            "SYSTEM_DRAFT_EXPIRY", "system:draft-expiry",
            "tenantLifecycle.lockActive(tenant)", "orders.lock(tenant,id)");

        String controller = Files.readString(controllerFile);
        assertThat(controller).contains(
            "@PostMapping(\"/api/v1/vendor/pos/sales\")",
            "hasAuthority('POS_SALE_CREATE')", "hasAuthority('POS_TENDER_CASH_RECORD')",
            "hasAuthority('POS_RECEIPT_VIEW')", "checkout.cashSale(",
            "@PostMapping(\"/api/v1/customer/checkout/drafts\")",
            "@PreAuthorize(\"hasAuthority('CUSTOMER')\")", "checkout.online(",
            "@GetMapping(\"/api/v1/customer/checkout/drafts\")", "checkout.onlineList(",
            "@PostMapping(\"/api/v1/customer/checkout/drafts/{id}/cancel\")", "checkout.cancelOnline(",
            "@PostMapping(\"/api/v1/vendor/pos/drafts\")", "hasAuthority('POS_VIEW')",
            "checkout.pos(", "@GetMapping(\"/api/v1/vendor/pos/drafts\")", "checkout.posList(",
            "@PostMapping(\"/api/v1/vendor/pos/drafts/{id}/cancel\")",
            "hasAuthority('POS_SALE_CANCEL')", "checkout.cancelPos(",
            "@PostMapping(\"/api/v1/vendor/pos/drafts/{id}/finalize-cash\")",
            "checkout.finalizeCash(");
        assertThat(controller).doesNotContain("checkout.fromAcceptedQuotation(", "checkout.expire(");

        String quotation = Files.readString(quotationFile);
        assertThat(quotation).contains(
            "checkout.fromAcceptedQuotation(", "customers.resolve(username)",
            "customers.lock(customer)", "quotations.lockByCustomerIdAndId(customer,quotationId)");
        String worker = Files.readString(workerFile);
        assertThat(worker).contains(
            "@Scheduled", "asSystem(() -> checkout.expire(order.tenant(), order.id()))",
            "findTop100ByStatusAndExpiresAtLessThanEqualOrderByExpiresAtAsc");

        List<String> matrixLines = Files.readAllLines(matrix);
        int crosswalkStart = matrixLines.indexOf("## 5. Method-level evidence crosswalk");
        int crosswalkEnd = matrixLines.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(crosswalkStart).isGreaterThanOrEqualTo(0);
        assertThat(crosswalkEnd).isGreaterThan(crosswalkStart);
        List<String> methodRows = matrixLines.subList(crosswalkStart, crosswalkEnd).stream()
            .filter(line -> line.startsWith("| `CheckoutService#"))
            .toList();
        assertThat(methodRows).hasSize(10);
        Set<String> observed = new TreeSet<>();
        for (String row : methodRows) {
            String[] cells = row.split("\\|", -1);
            assertThat(cells).hasSize(7);
            String key = cells[1].trim().replace(String.valueOf((char) 96), "");
            String method = key.substring(key.lastIndexOf('#') + 1);
            observed.add(method);
            assertThat(cells[2]).contains("SVC-023");
            assertThat(cells[3]).contains("EVID-023");
            assertThat(cells[4]).contains(gateRef);
            if (method.equals("fromAcceptedQuotation")) {
                assertThat(cells[4]).contains(
                    "CheckoutServiceAuthorizationBoundaryTest#acceptedQuotationConversionRejectsMismatchedAuthenticatedCustomerBeforeCheckoutPersistence",
                    "CheckoutServiceTrustedCallerInventoryTest#acceptedQuotationConversionPortRemainsInsideQuotationService",
                    "CheckoutServiceTrustedCallerInventoryTest#acceptedQuotationPortRevalidatesAuthenticatedCustomerBeforeTenantAndOrderAccess");
                assertThat(cells[5]).contains("TRUSTED DELEGATED PORT");
            } else if (method.equals("expire")) {
                assertThat(cells[4]).contains(
                    "DraftExpiryAuthorizationTest#checkoutExpiryRejectsSpoofedSystemGrantBeforeDraftRepositoryAccess",
                    "DraftExpiryAuthorizationTest#expiryRejectsTenantSuspendedAfterSchedulingBeforeOrderLookup",
                    "DraftExpiryTrustedCallerInventoryTest#dueRowSelectionBatchEntryAndCheckoutElevationRemainExclusiveToWorker",
                    "DraftExpiryTrustedCallerInventoryTest#checkoutExpiryChecksWorkerIdentityAndActiveTenantBeforeLockingTheDraft");
                assertThat(cells[5]).contains("TRUSTED WORKER PORT");
            } else {
                assertThat(cells[4]).contains("CheckoutServiceAuthorizationBoundaryTest#");
                assertThat(cells[5]).contains("DIRECT");
            }
        }
        assertThat(observed).containsExactlyInAnyOrderElementsOf(new TreeSet<>(List.of(
            "online", "fromAcceptedQuotation", "pos", "cashSale", "onlineList",
            "posList", "cancelOnline", "cancelPos", "finalizeCash", "expire")));

        String inventoryText = Files.readString(inventory);
        List<String> checkoutInventoryRows = Files.readAllLines(inventory).stream()
            .filter(line -> line.startsWith("| CheckoutService |"))
            .toList();
        assertThat(checkoutInventoryRows).hasSize(2);
        for (String row : checkoutInventoryRows) {
            assertThat(row).contains(
                gateRef,
                "CheckoutServiceAuthorizationBoundaryTest#acceptedQuotationConversionRejectsMismatchedAuthenticatedCustomerBeforeCheckoutPersistence",
                "DraftExpiryAuthorizationTest#checkoutExpiryRejectsSpoofedSystemGrantBeforeDraftRepositoryAccess",
                "DraftExpiryAuthorizationTest#expiryRejectsTenantSuspendedAfterSchedulingBeforeOrderLookup");
        }
        String evidenceRow = matrixLines.stream()
            .filter(line -> line.startsWith("| `EVID-023` |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-023"));
        assertThat(evidenceRow).contains(gateRef,
            "CheckoutServiceAuthorizationBoundaryTest#acceptedQuotationConversionRejectsMismatchedAuthenticatedCustomerBeforeCheckoutPersistence",
            "DraftExpiryAuthorizationTest#checkoutExpiryRejectsSpoofedSystemGrantBeforeDraftRepositoryAccess",
            "DraftExpiryAuthorizationTest#expiryRejectsTenantSuspendedAfterSchedulingBeforeOrderLookup");
        assertThat(inventoryText).contains(gateRef);
    }



    @Test
    void platformMfaMethodsPairExactDenialAndControllerTrustedCallerEvidence() throws Exception {
        String gateRef = "ServiceBoundaryMethodInventoryTest#platformMfaMethodsPairExactDenialAndControllerTrustedCallerEvidence";
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path productionRoot = repositoryRoot.resolve("backend/src/main/java");
        Path directFile = testRoot.resolve("com/saumya/pos/PlatformMfaTest.java");
        Path serviceFile = productionRoot.resolve("com/saumya/pos/identity/PlatformMfaService.java");
        Path identityControllerFile = productionRoot.resolve("com/saumya/pos/identity/PlatformIdentityController.java");
        Path mfaControllerFile = productionRoot.resolve("com/saumya/pos/identity/PlatformMfaController.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        for (Path required : List.of(directFile, serviceFile, identityControllerFile, mfaControllerFile, matrix)) {
            assertThat(required).as("Platform MFA method evidence source").isRegularFile();
        }

        String directSource = Files.readString(directFile);
        String actorDenied = referencedTestBody(directSource,
            "platformMfaServiceRejectsVendorDirectCallsBeforeAnyRepositoryOrAuditAccess");
        String malformedTokenDenied = referencedTestBody(directSource,
            "platformMfaTokenEntryPointsRejectMalformedTokensBeforeAnyPersistenceOrCryptoAdapter");
        assertThat(actorDenied).contains(
            "service.issueEnrollment(", "service.status(", "platformWithoutManage",
            "platformWithoutAudit", "HttpStatus.FORBIDDEN",
            "verifyNoInteractions(users,grants,tokens,sessions,customers,memberships,crypto,totp,audit)");
        assertThat(malformedTokenDenied).contains(
            "service.start(", "service.complete(", "HttpStatus.GONE",
            "verifyNoInteractions(users,grants,tokens,sessions,customers,memberships,crypto,totp,audit)");

        String service = Files.readString(serviceFile);
        assertThat(service).contains(
            "if(!actor.isPlatformUser())throw new ResponseStatusException(FORBIDDEN,\"Platform identity required\")",
            "actor.requirePermission(\"PLATFORM_IDENTITY_MANAGE\")",
            "String hash=hashToken(token)",
            "if(!row.usableAt(clock.instant()))throw expired()",
            "if(!row.usableAt(clock.instant())||!row.pendingAt(clock.instant()))throw expired()",
            "actor.requirePermission(\"PLATFORM_AUDIT_VIEW\")",
            "private ResponseStatusException expired(){return new ResponseStatusException(GONE,");
        String hashGuard = service.substring(service.indexOf("private String hashToken"), service.indexOf("private ResponseStatusException expired"));
        assertThat(hashGuard).contains("token==null", "[A-Za-z0-9_-]{43}", "throw expired()");

        String identityController = Files.readString(identityControllerFile);
        assertThat(identityController).contains(
            "@PreAuthorize(\"hasAuthority('PLATFORM_IDENTITY_MANAGE')\")",
            "@PostMapping(\"/{username}/mfa-enrollment\")",
            "context.requirePermission(\"PLATFORM_IDENTITY_MANAGE\")",
            "mfa.issueEnrollment(");
        String mfaController = Files.readString(mfaControllerFile);
        assertThat(mfaController).contains(
            "@PostMapping(\"/start\") @PreAuthorize(\"permitAll()\")", "service.start(",
            "@PostMapping(\"/complete\") @PreAuthorize(\"permitAll()\")", "service.complete(",
            "@GetMapping(\"/status\") @PreAuthorize(\"hasAuthority('PLATFORM_AUDIT_VIEW')\")",
            "service.status(actor.getName())");

        List<String> productionCallers = new ArrayList<>();
        try (var javaFiles = Files.walk(productionRoot)) {
            for (Path file : javaFiles.filter(path -> path.toString().endsWith(".java")).toList()) {
                String source = Files.readString(file);
                if (source.contains("PlatformMfaService")
                    && (source.contains("mfa.issueEnrollment(") || source.contains("service.start(")
                        || source.contains("service.complete(") || source.contains("service.status("))) {
                    productionCallers.add(productionRoot.relativize(file).toString().replace('\\', '/'));
                }
            }
        }
        assertThat(productionCallers).containsExactlyInAnyOrder(
            "com/saumya/pos/identity/PlatformIdentityController.java",
            "com/saumya/pos/identity/PlatformMfaController.java");
        assertThat(identityController.split(java.util.regex.Pattern.quote("mfa.issueEnrollment("), -1)).hasSize(2);
        assertThat(mfaController.split(java.util.regex.Pattern.quote("service.start("), -1)).hasSize(2);
        assertThat(mfaController.split(java.util.regex.Pattern.quote("service.complete("), -1)).hasSize(2);
        assertThat(mfaController.split(java.util.regex.Pattern.quote("service.status("), -1)).hasSize(2);

        List<String> matrixLines = Files.readAllLines(matrix);
        int crosswalkStart = matrixLines.indexOf("## 5. Method-level evidence crosswalk");
        int crosswalkEnd = matrixLines.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(crosswalkStart).isGreaterThanOrEqualTo(0);
        assertThat(crosswalkEnd).isGreaterThan(crosswalkStart);
        List<String> methodRows = matrixLines.subList(crosswalkStart, crosswalkEnd).stream()
            .filter(line -> line.startsWith("| `PlatformMfaService#"))
            .toList();
        assertThat(methodRows).hasSize(4);
        Set<String> observed = new TreeSet<>();
        for (String row : methodRows) {
            String[] cells = row.split("\\|", -1);
            assertThat(cells).hasSize(7);
            String method = cells[1].trim().replace(String.valueOf((char) 96), "");
            method = method.substring(method.lastIndexOf('#') + 1);
            observed.add(method);
            assertThat(cells[2]).contains("SVC-058");
            assertThat(cells[3]).contains("EVID-058");
            assertThat(cells[4]).contains(gateRef);
            switch (method) {
                case "issueEnrollment" -> {
                    assertThat(cells[4]).contains("PlatformMfaTest#platformMfaServiceRejectsVendorDirectCallsBeforeAnyRepositoryOrAuditAccess");
                    assertThat(cells[5]).contains("PLATFORM_IDENTITY_MANAGE");
                }
                case "start" -> {
                    assertThat(cells[4]).contains("PlatformMfaTest#platformMfaTokenEntryPointsRejectMalformedTokensBeforeAnyPersistenceOrCryptoAdapter");
                    assertThat(cells[5]).contains("permitAll", "ONE-TIME TOKEN");
                }
                case "complete" -> {
                    assertThat(cells[4]).contains("PlatformMfaTest#platformMfaTokenEntryPointsRejectMalformedTokensBeforeAnyPersistenceOrCryptoAdapter");
                    assertThat(cells[5]).contains("permitAll", "ONE-TIME TOKEN");
                }
                case "status" -> {
                    assertThat(cells[4]).contains("PlatformMfaTest#platformMfaServiceRejectsVendorDirectCallsBeforeAnyRepositoryOrAuditAccess");
                    assertThat(cells[5]).contains("PLATFORM_AUDIT_VIEW");
                }
                default -> throw new AssertionError("Unexpected PlatformMfaService method " + method);
            }
        }
        assertThat(observed).containsExactlyInAnyOrder("issueEnrollment", "start", "complete", "status");
        String evidenceRow = matrixLines.stream()
            .filter(line -> line.startsWith("| `EVID-058` |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-058"));
        assertThat(evidenceRow).contains(gateRef);
        List<String> inventoryRows = Files.readAllLines(inventory).stream()
            .filter(line -> line.startsWith("| PlatformMfaService |")).toList();
        assertThat(inventoryRows).hasSize(1);
        assertThat(inventoryRows.get(0)).contains(gateRef,
            "PLATFORM_IDENTITY_MANAGE", "PLATFORM_AUDIT_VIEW", "permitAll");
    }


    @Test
    void readOnlyPosServiceMethodsPairExact403NoInteractionsAndTrustedCallerPolicies() throws Exception {
        String gateRef = "ServiceBoundaryMethodInventoryTest#readOnlyPosServiceMethodsPairExact403NoInteractionsAndTrustedCallerPolicies";
        String persistedSelectorName = "RuntimeAuthorizationPersistedRoleTest#persistedSalesExportContainsOnlyTheAuthenticatedBranchAndWritesScopedAudit";
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path productionRoot = repositoryRoot.resolve("backend/src/main/java");
        Path testFile = testRoot.resolve("com/saumya/pos/ReadOnlyServiceAuthorizationBoundaryTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(testFile).isRegularFile();
        assertThat(matrix).isRegularFile();
        assertThat(productionRoot).isDirectory();

        String source = Files.readString(testFile);
        Path operationGrantFile = testRoot.resolve(
            "com/saumya/pos/checkout/CashierAndSalesReportServiceAuthorizationBoundaryTest.java");
        assertThat(operationGrantFile).isRegularFile();
        String operationGrantSource = Files.readString(operationGrantFile);
        String salesIndependentGrantBody = referencedTestBody(operationGrantSource,
            "salesReportRequiresEachOperationGrantIndependentlyBeforeAggregateReads");
        String cashierIndependentGrantBody = referencedTestBody(operationGrantSource,
            "cashierReportRequiresEachOperationGrantIndependentlyBeforeAggregateReads");
        assertThat(salesIndependentGrantBody).contains(
            "List.of(\"POS_VIEW\", \"POS_REPORT_VIEW\")",
            "availablePermissions.remove(missingPermission)",
            "service.report(ACTOR, null, null, \"ALL\")",
            "verifyNoInteractions(reports)",
            "assignmentChecks[0]");
        assertThat(cashierIndependentGrantBody).contains(
            "List.of(\"POS_VIEW\", \"POS_REPORT_VIEW\", \"POS_CASHIER_REPORT_VIEW\")",
            "availablePermissions.remove(missingPermission)",
            "service.report(ACTOR, null, null, 0, 20)",
            "verifyNoInteractions(reports)",
            "assignmentChecks[0]");
        String persistedSource = Files.readString(testRoot.resolve(
            "com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java"));
        String persistedReportSelectors = referencedTestBody(persistedSource,
            "persistedSalesExportContainsOnlyTheAuthenticatedBranchAndWritesScopedAudit");
        assertThat(persistedReportSelectors).isNotNull().contains(
            "/api/v1/vendor/pos/reports/sales",
            "/api/v1/vendor/pos/reports/cashier-sales",
            "X-Tenant-ID", "X-Branch-ID",
            "branchASalesReport", "branchBSalesReport",
            "branchACashierReport", "branchBCashierReport",
            "isForbidden()", "POS_CASHIER_REPORT_VIEW",
            "employee_role_assignments", "employee_register_assignments",
            "POS_REPORT_VIEW", "POS_CASHIER_REPORT_VIEW");

        String deniedHelper = referencedTestBody(source, "denied");
        assertThat(deniedHelper)
            .contains("ResponseStatusException.class",
                ".hasFieldOrPropertyWithValue(\"status\",HttpStatus.FORBIDDEN)");

        Map<String, String> testMethods = Map.ofEntries(
            Map.entry("CashierSalesService#report", "salesReportsAndCashierSalesDenyBeforeAggregateRepositories"),
            Map.entry("SalesReportService#report", "salesReportsAndCashierSalesDenyBeforeAggregateRepositories"),
            Map.entry("RefundReportService#report", "refundReportsDenyBeforeAggregateRepositoryReads"),
            Map.entry("ReturnQueueService#queue", "returnQueueAndAuditHistoryDenyBeforeReturnOrEventRepositoryReads"),
            Map.entry("ReturnAuditService#history", "returnQueueAndAuditHistoryDenyBeforeReturnOrEventRepositoryReads"),
            Map.entry("RegisterDirectoryService#directory", "registerAndShiftHistoryDenyBeforeDirectoryOrHistoryQueries"),
            Map.entry("ShiftHistoryService#history", "registerAndShiftHistoryDenyBeforeDirectoryOrHistoryQueries"),
            Map.entry("CheckoutReceiptService#receipt", "receiptAndReprintDenyBeforeOrderLineInvoiceTenderOrBuyerReads"),
            Map.entry("CheckoutReceiptService#reprint", "receiptAndReprintDenyBeforeOrderLineInvoiceTenderOrBuyerReads")
        );
        Map<String, String> invocations = Map.ofEntries(
            Map.entry("CashierSalesService#report", "denied(()->cashier.report("),
            Map.entry("SalesReportService#report", "denied(()->sales.report("),
            Map.entry("RefundReportService#report", "denied(()->service.report("),
            Map.entry("ReturnQueueService#queue", "denied(()->queue.queue("),
            Map.entry("ReturnAuditService#history", "denied(()->audit.history("),
            Map.entry("RegisterDirectoryService#directory", "denied(()->directory.directory("),
            Map.entry("ShiftHistoryService#history", "denied(()->history.history("),
            Map.entry("CheckoutReceiptService#receipt", "denied(()->service.receipt("),
            Map.entry("CheckoutReceiptService#reprint", "denied(()->service.reprint(")
        );
        Map<String, String> noInteractions = Map.ofEntries(
            Map.entry("CashierSalesService#report", "verifyNoInteractions(salesRows,cashierRows)"),
            Map.entry("SalesReportService#report", "verifyNoInteractions(salesRows,cashierRows)"),
            Map.entry("RefundReportService#report", "verifyNoInteractions(rows)"),
            Map.entry("ReturnQueueService#queue", "verifyNoInteractions(returns,events)"),
            Map.entry("ReturnAuditService#history", "verifyNoInteractions(returns,events)"),
            Map.entry("RegisterDirectoryService#directory", "verifyNoInteractions(registers,shifts)"),
            Map.entry("ShiftHistoryService#history", "verifyNoInteractions(registers,shifts)"),
            Map.entry("CheckoutReceiptService#receipt", "verifyNoInteractions(orders,lines,invoices,tenders,buyers)"),
            Map.entry("CheckoutReceiptService#reprint", "verifyNoInteractions(orders,lines,invoices,tenders,buyers)")
        );

        List<String> matrixLines = Files.readAllLines(matrix);
        int crosswalkStart = matrixLines.indexOf("## 5. Method-level evidence crosswalk");
        int crosswalkEnd = matrixLines.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(crosswalkStart).isGreaterThanOrEqualTo(0);
        assertThat(crosswalkEnd).isGreaterThan(crosswalkStart);
        String tick = String.valueOf((char)96);
        List<String> methodRows = matrixLines.subList(crosswalkStart, crosswalkEnd).stream()
            .filter(line -> testMethods.keySet().stream().anyMatch(key -> line.startsWith("| " + tick + key + tick)))
            .toList();
        assertThat(methodRows).hasSize(9);

        Set<String> observed = new TreeSet<>();
        for (String row : methodRows) {
            String[] cells = row.split("\\|", -1);
            assertThat(cells).hasSize(7);
            String methodKey = cells[1].trim().replace(tick, "");
            observed.add(methodKey);
            String testMethod = testMethods.get(methodKey);
            assertThat(testMethod).as("direct-denial test mapping for %s", methodKey).isNotNull();
            String body = referencedTestBody(source, testMethod);
            assertThat(body).as("referenced direct-denial body for %s", methodKey).isNotNull();
            assertThat(body).contains(invocations.get(methodKey), "denied(", noInteractions.get(methodKey));
            assertThat(cells[4]).contains(
                "ReadOnlyServiceAuthorizationBoundaryTest#" + testMethod,
                gateRef);
            if (methodKey.equals("CashierSalesService#report")
                    || methodKey.equals("SalesReportService#report")) {
                assertThat(cells[4]).contains(persistedSelectorName);
                assertThat(cells[5]).contains("PERSISTED BRANCH/REGISTER SELECTOR");
            }
            if (methodKey.equals("CashierSalesService#report")) {
                assertThat(cells[4]).contains("CashierAndSalesReportServiceAuthorizationBoundaryTest#cashierReportRequiresEachOperationGrantIndependentlyBeforeAggregateReads");
            }
            if (methodKey.equals("SalesReportService#report")) {
                assertThat(cells[4]).contains("CashierAndSalesReportServiceAuthorizationBoundaryTest#salesReportRequiresEachOperationGrantIndependentlyBeforeAggregateReads");
            }
            assertThat(cells[5].trim())
                .as("%s is a direct service denial, not a shared-reference substitute", methodKey)
                .startsWith(tick + "DIRECT");
        }
        assertThat(observed).containsExactlyInAnyOrderElementsOf(testMethods.keySet());

        Map<String, String> evidenceByComponent = Map.ofEntries(
            Map.entry("CashierSalesService", "EVID-021"),
            Map.entry("CheckoutReceiptService", "EVID-022"),
            Map.entry("SalesReportService", "EVID-047"),
            Map.entry("RegisterDirectoryService", "EVID-075"),
            Map.entry("ShiftHistoryService", "EVID-076"),
            Map.entry("RefundReportService", "EVID-079"),
            Map.entry("ReturnAuditService", "EVID-080"),
            Map.entry("ReturnQueueService", "EVID-081")
        );
        List<String> inventoryLines = Files.readAllLines(inventory);
        int inventoryStart = -1;
        for (int i = 0; i < inventoryLines.size(); i++) {
            if (inventoryLines.get(i).startsWith("## 9. Complete public business-method inventory")) {
                inventoryStart = i;
                break;
            }
        }
        int inventoryEnd = -1;
        for (int i = inventoryStart + 1; i < inventoryLines.size(); i++) {
            if (inventoryLines.get(i).startsWith("### 9.1")) {
                inventoryEnd = i;
                break;
            }
        }
        // The inventory is currently a single §9 section; support an optional
        // future §9.1 subsection without making its absence a test failure.
        if (inventoryEnd < 0) inventoryEnd = inventoryLines.size();
        assertThat(inventoryStart).isGreaterThanOrEqualTo(0);
        assertThat(inventoryEnd).isGreaterThan(inventoryStart);

        for (var entry : evidenceByComponent.entrySet()) {
            String component = entry.getKey();
            String evidenceId = entry.getValue();
            String componentRow = inventoryLines.subList(inventoryStart, inventoryEnd).stream()
                .filter(line -> line.startsWith("| " + component + " |"))
                .findFirst().orElseThrow(() -> new AssertionError("Missing inventory component " + component));
            assertThat(componentRow).contains("ReadOnlyServiceAuthorizationBoundaryTest#", gateRef);
            String evidenceRow = matrixLines.stream()
                .filter(line -> line.startsWith("| " + tick + evidenceId + tick + " |"))
                .findFirst().orElseThrow(() -> new AssertionError("Missing " + evidenceId));
            assertThat(evidenceRow).contains(gateRef, "ReadOnlyServiceAuthorizationBoundaryTest#");
            if (component.equals("CashierSalesService")) {
                assertThat(componentRow).contains(persistedSelectorName, "CashierAndSalesReportServiceAuthorizationBoundaryTest#cashierReportRequiresEachOperationGrantIndependentlyBeforeAggregateReads");
                assertThat(evidenceRow).contains(persistedSelectorName, "CashierAndSalesReportServiceAuthorizationBoundaryTest#cashierReportRequiresEachOperationGrantIndependentlyBeforeAggregateReads");
            }
            if (component.equals("SalesReportService")) {
                assertThat(componentRow).contains(persistedSelectorName, "CashierAndSalesReportServiceAuthorizationBoundaryTest#salesReportRequiresEachOperationGrantIndependentlyBeforeAggregateReads");
                assertThat(evidenceRow).contains(persistedSelectorName, "CashierAndSalesReportServiceAuthorizationBoundaryTest#salesReportRequiresEachOperationGrantIndependentlyBeforeAggregateReads");
            }
        }

        String cashierController = Files.readString(productionRoot.resolve(
            "com/saumya/pos/checkout/CashierSalesController.java"));
        String salesController = Files.readString(productionRoot.resolve(
            "com/saumya/pos/checkout/SalesReportController.java"));
        String cashierReportService = Files.readString(productionRoot.resolve(
            "com/saumya/pos/checkout/CashierSalesService.java"));
        String salesReportService = Files.readString(productionRoot.resolve(
            "com/saumya/pos/checkout/SalesReportService.java"));
        String cashierReportRepository = Files.readString(productionRoot.resolve(
            "com/saumya/pos/checkout/internal/CashierSalesRepository.java"));
        String salesReportRepository = Files.readString(productionRoot.resolve(
            "com/saumya/pos/checkout/internal/SalesReportRepository.java"));
        int cashierAssignmentGuard = cashierReportService.indexOf(
            "retail.requireAssignedRegisterScope(scope,\"POS_CASHIER_REPORT_VIEW\")");
        assertThat(cashierAssignmentGuard).isGreaterThanOrEqualTo(0);
        assertThat(cashierAssignmentGuard).isLessThan(cashierReportService.indexOf("reports.headers("));
        int salesAssignmentGuard = salesReportService.indexOf(
            "retail.requireAssignedRegisterScope(scope,\"POS_REPORT_VIEW\")");
        assertThat(salesAssignmentGuard).isGreaterThanOrEqualTo(0);
        assertThat(salesAssignmentGuard).isLessThan(salesReportService.indexOf("reports.orders("));
        assertThat(cashierReportService).contains("reports.headers(scope.tenant(), scope.branch()");
        assertThat(salesReportService).contains(
            "@PreAuthorize(\"hasAuthority('POS_VIEW') and hasAuthority('POS_REPORT_VIEW')\")",
            "retail.authorize(scope,username,\"POS_VIEW\",\"POS_REPORT_VIEW\")",
            "reports.orders(scope.tenant(),scope.branch(),channel");
        assertThat(cashierReportService).contains(
            "@PreAuthorize(\"hasAuthority('POS_VIEW') and hasAuthority('POS_REPORT_VIEW') and hasAuthority('POS_CASHIER_REPORT_VIEW')\")",
            "retail.authorize(scope,username,\"POS_VIEW\",\"POS_REPORT_VIEW\",\"POS_CASHIER_REPORT_VIEW\")");
        assertThat(cashierReportRepository).contains("o.tenantId=:tenant", "o.branchId=:branch");
        assertThat(salesReportRepository).contains("o.tenantId=:tenant", "o.branchId=:branch");

        String refundController = Files.readString(productionRoot.resolve(
            "com/saumya/pos/returns/RefundReportController.java"));
        String auditController = Files.readString(productionRoot.resolve(
            "com/saumya/pos/returns/ReturnAuditController.java"));
        String queueController = Files.readString(productionRoot.resolve(
            "com/saumya/pos/returns/ReturnQueueController.java"));
        String registerController = Files.readString(productionRoot.resolve(
            "com/saumya/pos/retail/RegisterDirectoryController.java"));
        String shiftController = Files.readString(productionRoot.resolve(
            "com/saumya/pos/retail/ShiftHistoryController.java"));
        String receiptController = Files.readString(productionRoot.resolve(
            "com/saumya/pos/documents/SaleReceiptController.java"));
        String receiptDocumentService = Files.readString(productionRoot.resolve(
            "com/saumya/pos/documents/ReceiptDocumentService.java"));
        String checkoutReceiptService = Files.readString(productionRoot.resolve(
            "com/saumya/pos/checkout/CheckoutReceiptService.java"));

        assertThat(cashierController).contains(
            "@GetMapping(\"/api/v1/vendor/pos/reports/cashier-sales\")",
            "hasAuthority('POS_VIEW') and hasAuthority('POS_REPORT_VIEW') and hasAuthority('POS_CASHIER_REPORT_VIEW')",
            "service.report(");
        assertThat(salesController).contains(
            "@GetMapping(\"/api/v1/vendor/pos/reports/sales\")",
            "hasAuthority('POS_VIEW') and hasAuthority('POS_REPORT_VIEW')",
            "reports.report(");
        assertThat(refundController).contains(
            "@GetMapping(\"/api/v1/vendor/pos/reports/cash-refunds\")",
            "hasAuthority('POS_VIEW') and hasAuthority('POS_REPORT_VIEW') and hasAuthority('POS_REFUND_VIEW')",
            "service.report(");
        assertThat(auditController).contains(
            "@GetMapping(\"/api/v1/vendor/pos/returns/{id}/events\")",
            "hasAuthority('POS_VIEW') and hasAuthority('POS_RETURN_VIEW') and hasAuthority('POS_RETURN_AUDIT_VIEW')",
            "service.history(");
        assertThat(queueController).contains(
            "@GetMapping(\"/api/v1/vendor/pos/returns/queue\")",
            "hasAuthority('POS_VIEW') and hasAuthority('POS_RETURN_VIEW')",
            "service.queue(");
        assertThat(registerController).contains(
            "@GetMapping(\"/api/v1/vendor/pos/registers\")",
            "hasAuthority('POS_VIEW') and hasAuthority('POS_SESSION_OPEN')",
            "registers.directory(");
        assertThat(shiftController).contains(
            "@GetMapping(\"/api/v1/vendor/pos/sessions/history\")",
            "@PreAuthorize(\"hasAuthority('POS_VIEW')\")",
            "service.history(");
        assertThat(receiptController).contains(
            "@GetMapping(\"/{id}\")",
            "@PreAuthorize(\"hasAuthority('POS_RECEIPT_VIEW')\")",
            "receipts.receipt(scope, id)",
            "@PostMapping(\"/{id}/reprint\")",
            "@PreAuthorize(\"hasAuthority('POS_RECEIPT_REPRINT')\")",
            "receipts.reprint(scope, id, request.reason())");
        assertThat(receiptDocumentService).contains(
            "@PreAuthorize(\"hasAuthority('POS_VIEW') and hasAuthority('POS_RECEIPT_VIEW') and hasAuthority('POS_RECEIPT_REPRINT')\")",
            "retail.authorize(scope,username,\"POS_VIEW\",\"POS_RECEIPT_VIEW\",\"POS_RECEIPT_REPRINT\")",
            "receipts.receipt(scope, order)");
        assertThat(checkoutReceiptService).contains(
            "@Service @Transactional",
            "@PreAuthorize(\"hasAuthority('POS_RECEIPT_VIEW')\")",
            "@PreAuthorize(\"hasAuthority('POS_RECEIPT_VIEW') and hasAuthority('POS_RECEIPT_REPRINT')\")",
            "retail.authorize(scope,scope.cashier(),\"POS_RECEIPT_VIEW\")",
            "retail.requireAssignedRegisterScope(scope,\"POS_RECEIPT_VIEW\")",
            "retail.requireAssignedResourceSession(scope,order.cashier(),order.session(),\"POS_RECEIPT_VIEW\")",
            "retail.authorize(current,current.cashier(),\"POS_RECEIPT_VIEW\",\"POS_RECEIPT_REPRINT\")");
    }

    @Test
    void posCatalogServiceMethodsPairDirectDenialPersistedSelectorsAndTrustedControllerCaller() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path productionRoot = repositoryRoot.resolve("backend/src/main/java");
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");

        String directTests = Files.readString(testRoot.resolve(
            "com/saumya/pos/PosCatalogServiceAuthorizationBoundaryTest.java"));
        String persistedTests = Files.readString(testRoot.resolve(
            "com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java"));
        String service = Files.readString(productionRoot.resolve(
            "com/saumya/pos/catalog/PosCatalogService.java"));
        String controller = Files.readString(productionRoot.resolve(
            "com/saumya/pos/retail/PosCatalogController.java"));
        String stockService = Files.readString(productionRoot.resolve(
            "com/saumya/pos/inventory/InventoryService.java"));

        assertThat(directTests).contains(
            "searchAndExactScanRejectMissingPosViewBeforeAnyCatalogueOrStockRead",
            "searchAndExactScanRejectForeignTenantOrBranchBeforeAnyCatalogueOrStockRead",
            "assignedPosStockScopeIsRevalidatedBeforeRepositoryAccess",
            "customerActorWithForgedPosViewCannotInvokeSearchOrScanBeforeAnyDataAccess",
            "service.search(", "service.scan(",
            "HttpStatus.FORBIDDEN", "HttpStatus.NOT_FOUND",
            "verifyNoInteractions(products, catalogue, stock)");

        assertThat(persistedTests).contains(
            "persistedRoleIsBoundToSameTenantBranchAndAssignedRegisterResources",
            "persistedStockReceiptListSelectorsStayInsideAuthenticatedTenantBranchAndProductScope",
            "RUNTIME-BRANCH-RECEIPT", "path(\"quantity\").asLong()).isEqualTo(7L)",
            "path(\"quantity\").asLong()).isEqualTo(2L)",
            "runtime-assigned-session", "runtime-pos-catalogue-tenant-a",
            "runtime-pos-catalogue-tenant-b", "skuA", "skuB",
            "runtime-branch-a-register-lifecycle", "runtime-branch-b-register-lifecycle",
            "revokedBranchARegister", "branchBCatalogueWhileBranchARegisterRevoked",
            "branchACatalogueAfterRegisterRestore",
            "containsExactly(\"INVENTORY_VIEW\", \"POS_VIEW\")");

        int lifecycleSessionCleanup = persistedTests.indexOf(
            "DELETE FROM pos_sessions WHERE id IN ('runtime-pos-catalogue-tenant-a','runtime-pos-catalogue-tenant-b','runtime-branch-a-register-lifecycle','runtime-branch-b-register-lifecycle')");
        int lifecycleRegisterCleanup = persistedTests.indexOf(
            "DELETE FROM registers WHERE id IN (910910014,910910015)");
        assertThat(lifecycleSessionCleanup).isGreaterThanOrEqualTo(0);
        assertThat(lifecycleRegisterCleanup).isGreaterThan(lifecycleSessionCleanup);

        String runtimeMatrix = Files.readString(repositoryRoot.resolve(
            "backend/src/test/resources/runtime-authorization-matrix.json"));
        assertThat(runtimeMatrix).contains(
            "GAP01-POS-CATALOGUE-BRANCH-A-REGISTER-REVOKED-DENIED",
            "GAP01-POS-CATALOGUE-BRANCH-B-REGISTER-REMAINS-AUTHORIZED",
            "GAP01-POS-CATALOGUE-BRANCH-A-REGISTER-RESTORED");

        assertThat(service).contains(
            "context.requireVendorMembership()",
            "context.requirePermission(\"POS_VIEW\")",
            "stock.requirePosStockScope(tenant,branch)",
            "products.search(tenant,branch");
        assertThat(controller).contains(
            "@RequestMapping(\"/api/v1/vendor/pos/catalogue\")",
            "@PreAuthorize(\"hasAuthority('POS_VIEW')\")",
            "var scope = retail.scope();",
            "catalogue.search(scope.tenant(), scope.branch()",
            "catalogue.scan(scope.tenant(), scope.branch()");
        assertThat(stockService).contains(
            "public void requirePosStockScope(long tenant,long branch)",
            "designatedLocation(tenant,branch);requireAssignedRegister(context,tenant,branch);requireCurrentOpenSession(context,tenant,branch);");

        List<String> matrixLines = Files.readAllLines(matrix);
        int crosswalkStart = matrixLines.indexOf("## 5. Method-level evidence crosswalk");
        int crosswalkEnd = matrixLines.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(crosswalkStart).isGreaterThanOrEqualTo(0);
        assertThat(crosswalkEnd).isGreaterThan(crosswalkStart);

        String gate = "ServiceBoundaryMethodInventoryTest#posCatalogServiceMethodsPairDirectDenialPersistedSelectorsAndTrustedControllerCaller";
        String branchSelector = "RuntimeAuthorizationPersistedRoleTest#persistedRoleIsBoundToSameTenantBranchAndAssignedRegisterResources";
        String tenantSelector = "RuntimeAuthorizationPersistedRoleTest#persistedStockReceiptListSelectorsStayInsideAuthenticatedTenantBranchAndProductScope";
        for (String method : List.of("PosCatalogService#search", "PosCatalogService#scan")) {
            String row = matrixLines.subList(crosswalkStart, crosswalkEnd).stream()
                .filter(line -> line.startsWith("| " + String.valueOf((char)96) + method + String.valueOf((char)96) + " |"))
                .findFirst().orElseThrow(() -> new AssertionError("Missing method crosswalk row " + method));
            assertThat(row).contains(
                "PosCatalogServiceAuthorizationBoundaryTest#customerActorWithForgedPosViewCannotInvokeSearchOrScanBeforeAnyDataAccess",
                gate, branchSelector, tenantSelector);
            assertThat(row).contains("DIRECT DENIAL", "PERSISTED REGISTER LIFECYCLE");
        }

        String evidenceRow = matrixLines.stream()
            .filter(line -> line.startsWith("| `EVID-016` |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-016"));
        assertThat(evidenceRow).contains(gate, branchSelector, tenantSelector);

        List<String> inventoryLines = Files.readAllLines(inventory);
        String componentRow = inventoryLines.stream()
            .filter(line -> line.startsWith("| PosCatalogService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing PosCatalogService inventory row"));
        assertThat(componentRow).contains(gate, branchSelector, tenantSelector);
    }
    @Test
    void productAndCategoryAdminMethodsPairDirectPermissionDenialWithPersistedTenantSelectors() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path productionRoot = repositoryRoot.resolve("backend/src/main/java");
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");

        String productTests = Files.readString(testRoot.resolve(
            "com/saumya/pos/catalog/ProductAdminServiceAuthorizationBoundaryTest.java"));
        String categoryTests = Files.readString(testRoot.resolve(
            "com/saumya/pos/catalog/CategoryAdminServiceAuthorizationBoundaryTest.java"));
        String persistedTests = Files.readString(testRoot.resolve(
            "com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java"));
        String productService = Files.readString(productionRoot.resolve(
            "com/saumya/pos/catalog/ProductAdminService.java"));
        String categoryService = Files.readString(productionRoot.resolve(
            "com/saumya/pos/catalog/CategoryAdminService.java"));
        String productController = Files.readString(productionRoot.resolve(
            "com/saumya/pos/marketplace/ProductAdminController.java"));
        String categoryController = Files.readString(productionRoot.resolve(
            "com/saumya/pos/marketplace/CategoryAdminController.java"));

        assertThat(productTests).contains(
            "listSearchCreateAndUpdateRequireTheirOwnProductPermissionsBeforePersistence",
            "productMethodsRejectAClientSelectedForeignTenantBeforeRepositoryReads",
            "service.list(", "service.search(", "service.create(", "service.update(",
            "assertForbidden(", "HttpStatus.FORBIDDEN",
            "verifyNoInteractions(products, categories, assignments, sequences, events)");
        assertThat(categoryTests).contains(
            "listCreateAndUpdateRequireProductPermissionsBeforeCategoryOrAssignmentAccess",
            "categoryMethodsRejectForeignTenantBeforeRepositoryReads",
            "service.list(", "service.create(", "service.update(",
            "assertForbidden(", "HttpStatus.FORBIDDEN",
            "verifyNoInteractions(categories, assignments, sequence, events)");
        assertThat(persistedTests).contains(
            "persistedProductListSearchAndIdSelectorStayInsideAuthenticatedTenant",
            "persistedCategoryListAndIdSelectorStayInsideAuthenticatedTenant",
            "TENANT-B-SECRET solar panel", "TENANT-B-SECRET category");

        assertThat(productService).contains(
            "context.requireVendorMembership();context.requireTenant(tenant);",
            "authorize(tenant,null,\"PRODUCT_VIEW\")",
            "authorize(tenant,actor,\"PRODUCT_CREATE\")",
            "authorize(tenant,actor,\"PRODUCT_UPDATE\")",
            "products.findByTenantIdOrderByNameAscIdAsc(tenant",
            "products.search(tenant,term,published,categoryId");
        assertThat(categoryService).contains(
            "context.requireVendorMembership();context.requireTenant(tenant);",
            "authorize(tenant,null,\"PRODUCT_VIEW\")",
            "authorize(tenant,actor,\"PRODUCT_CREATE\")",
            "authorize(tenant,actor,\"PRODUCT_UPDATE\")",
            "categories.findByTenantIdOrderByNameAscIdAsc(tenant",
            "categories.locked(tenant,id)");
        assertThat(productController).contains(
            "@RequestMapping(\"/api/v1/vendor/products\")",
            "ctx.requireVendorMembership()",
            "products.list(ctx.tenantId(), page, size)",
            "products.search(ctx.tenantId(), page, size, query, published, categoryId, brand)",
            "products.create(ctx.tenantId(), ctx.username(), request)",
            "products.update(ctx.tenantId(), ctx.username(), id, request)");
        assertThat(categoryController).contains(
            "@RequestMapping(\"/api/v1/vendor/categories\")",
            "ctx.requireVendorMembership()",
            "categories.list(ctx.tenantId(), page, size)",
            "categories.create(ctx.tenantId(), ctx.username(), request)",
            "categories.update(ctx.tenantId(), ctx.username(), id, request)");

        List<String> matrixLines = Files.readAllLines(matrix);
        int start = matrixLines.indexOf("## 5. Method-level evidence crosswalk");
        int end = matrixLines.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String gate = "ServiceBoundaryMethodInventoryTest#productAndCategoryAdminMethodsPairDirectPermissionDenialWithPersistedTenantSelectors";
        List<String> expectedMethods = List.of(
            "CategoryAdminService#list", "CategoryAdminService#create", "CategoryAdminService#update",
            "ProductAdminService#list", "ProductAdminService#search",
            "ProductAdminService#create", "ProductAdminService#update");
        for (String method : expectedMethods) {
            String row = matrixLines.subList(start, end).stream()
                .filter(line -> line.startsWith("| " + String.valueOf((char)96) + method + String.valueOf((char)96) + " |"))
                .findFirst().orElseThrow(() -> new AssertionError("Missing method crosswalk row " + method));
            assertThat(row).contains(gate, "DIRECT DENIAL");
        }
        for (String evidenceId : List.of("EVID-014", "EVID-017")) {
            String row = matrixLines.stream()
                .filter(line -> line.startsWith("| " + String.valueOf((char)96) + evidenceId + String.valueOf((char)96) + " |"))
                .findFirst().orElseThrow(() -> new AssertionError("Missing evidence set " + evidenceId));
            assertThat(row).contains(gate);
        }

        List<String> inventoryLines = Files.readAllLines(inventory);
        for (String component : List.of("CategoryAdminService", "ProductAdminService")) {
            String row = inventoryLines.stream()
                .filter(line -> line.startsWith("| " + component + " |"))
                .findFirst().orElseThrow(() -> new AssertionError("Missing service inventory row " + component));
            assertThat(row).contains(gate);
        }
    }


    @Test
    void authenticationServiceMethodsPairExactStatusDelegationAndTrustedControllerEvidence() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path productionRoot = repositoryRoot.resolve("backend/src/main/java");
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");

        String directTests = Files.readString(testRoot.resolve(
            "com/saumya/pos/AuthenticationServiceMethodBoundaryTest.java"));
        String persistedTests = Files.readString(testRoot.resolve(
            "com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java"));
        String service = Files.readString(productionRoot.resolve(
            "com/saumya/pos/identity/AuthenticationService.java"));
        String controller = Files.readString(productionRoot.resolve(
            "com/saumya/pos/identity/AuthenticationController.java"));
        String security = Files.readString(productionRoot.resolve("com/saumya/pos/Security.java"));

        assertThat(directTests).contains(
            "loginWithoutOptionalActorContextRejectsUnknownUserBeforeSessionWrite",
            "loginWithTotpOverloadRejectsUnknownUserBeforeSessionWrite",
            "loginWithExplicitActorOverloadRejectsUnknownUserBeforeSessionWrite",
            "expectStatus(HttpStatus.UNAUTHORIZED,",
            "expectStatus(HttpStatus.BAD_REQUEST,",
            "expectStatus(HttpStatus.FORBIDDEN,",
            "registerRejectsInvalidInputBeforeSequenceOrIdentityAccess",
            "refreshRejectsMalformedTokenBeforeSessionLookup",
            "logoutIgnoresMalformedTokenWithoutSessionLookup",
            "authenticateRejectsMissingSessionFamilyBeforeSessionLookup",
            "switchContextRequiresAuthenticatedPrincipalBeforeSessionLookup",
            "revokeOtherSessionsRejectsVendorActorDespiteForgedCustomerGrant",
            "meRejectsAnonymousCallerBeforeIdentityLookup",
            "verifyCustomerEmailDelegatesOpaqueTokenToVerificationService",
            "resendCustomerVerificationDelegatesAddressToEnumerationSafeService",
            "identitySecurityAuditSearchRejectsVendorBeforeRepositoryRead",
            "identitySecurityAuditSearchRejectsPlatformWithoutAuditGrantBeforeRepositoryRead",
            "identitySecurityAuditSearchUsesBoundedPlatformDirectoryAndNormalizesSubjectFilter",
            "verifyNoInteractions(sequence, users, customers, emailVerification)",
            "verifyNoInteractions(customers, users, sessions, securityEvents)",
            "verifyNoInteractions(users, sessions)",
            "verify(emailVerification).verify(\"opaque-token\")",
            "verify(emailVerification).resend(\"buyer@example.test\")");

        assertThat(service).contains(
            "private ResponseStatusException denied(){return new ResponseStatusException(UNAUTHORIZED",
            "public Session login(String username,String password)",
            "public Session login(String username,String password,String totpCode)",
            "public RegistrationResult register(String username,String password)",
            "public Session refresh(String token)",
            "public void logout(String token)",
                        "public int revokeOtherSessions(String username)",
            "@org.springframework.security.access.prepost.PreAuthorize(\"hasAuthority('CUSTOMER')\")",
            "public Account me(String username)",
            "public void verifyCustomerEmail(String token){emailVerification.verify(token);}",
            "public void resendCustomerVerification(String email){emailVerification.resend(email);}",
            "public Session changePassword(String username,String currentPassword,String newPassword)",
            "public IdentitySecurityEventPage searchIdentitySecurityEvents(String username,int page,int size)",
            "public org.springframework.security.authentication.AbstractAuthenticationToken authenticate(");

        assertThat(controller).contains(
            "@PostMapping(\"/login\")", "service.login(credentials.username()",
            "@PostMapping(\"/register\")", "service.register(credentials.username()",
            "@PostMapping(\"/email-verification/verify\")", "service.verifyCustomerEmail(request.token())",
            "@PostMapping(\"/email-verification/resend\")", "service.resendCustomerVerification(request.email())",
            "@PostMapping(\"/refresh\")", "service.refresh(token)",
            "@PostMapping(\"/context\")", "service.switchContext(actor.getName()",
            "@PostMapping(\"/logout\")", "service.logout(token)",
            "@PostMapping(\"/sessions/revoke-others\")", "service.revokeOtherSessions(actor.getName())",
            "@GetMapping(\"/me\")", "service.me(actor.getName())",
            "@PostMapping(\"/password/change\")", "service.changePassword(actor.getName(),request.currentPassword(),request.newPassword())");
        assertThat(security).contains(".jwtAuthenticationConverter(identities::authenticate)");

        assertThat(persistedTests).contains(
            "sameBearerLosesAndRegainsVendorScopeWhenUserIsDisabledAndReenabled",
            "sameBearerLosesAndRegainsVendorScopeWhenEmployeeMembershipIsDisabledAndReenabled");

        List<String> matrixLines = Files.readAllLines(matrix);
        int start = matrixLines.indexOf("## 5. Method-level evidence crosswalk");
        int end = matrixLines.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String gate = "ServiceBoundaryMethodInventoryTest#authenticationServiceMethodsPairExactStatusDelegationAndTrustedControllerEvidence";
        List<String> authenticationRows = matrixLines.subList(start, end).stream()
            .filter(line -> line.startsWith("| " + String.valueOf((char)96) + "AuthenticationService#"))
            .toList();
        assertThat(authenticationRows).hasSize(14);
        for (String row : authenticationRows) assertThat(row).contains(gate);
        String evidenceRow = matrixLines.stream()
            .filter(line -> line.startsWith("| " + String.valueOf((char)96) + "EVID-054" + String.valueOf((char)96) + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-054"));
        assertThat(evidenceRow).contains(gate,
            "AuthenticationPasswordChangeTest#passwordChangeRequiresCurrentPasswordRevokesOldFamiliesAndIssuesReplacementSession",
            "AuthenticationServiceMethodBoundaryTest#identitySecurityAuditSearchRejectsVendorBeforeRepositoryRead",
            "AuthenticationServiceMethodBoundaryTest#identitySecurityAuditSearchUsesBoundedPlatformDirectoryAndNormalizesSubjectFilter");

        List<String> inventoryLines = Files.readAllLines(inventory);
        String componentRow = inventoryLines.stream()
            .filter(line -> line.startsWith("| AuthenticationService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing AuthenticationService inventory row"));
        assertThat(componentRow).contains(gate);
    }
    @Test
    void platformAdminMethodsPairExact403WithPlatformActorAndControllerCallerEvidence() throws Exception {
        Path inventory=locateInventory();
        Path repositoryRoot=inventory.getParent().getParent().getParent();
        Path productionRoot=repositoryRoot.resolve("backend/src/main/java");
        Path testRoot=repositoryRoot.resolve("backend/src/test/java");
        Path matrix=inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");

        String directTests=Files.readString(testRoot.resolve(
            "com/saumya/pos/platform/PlatformAdminServiceAuthorizationTest.java"));
        String service=Files.readString(productionRoot.resolve(
            "com/saumya/pos/platform/PlatformAdminService.java"));
        String controller=Files.readString(productionRoot.resolve(
            "com/saumya/pos/platform/PlatformAdminController.java"));
        String authorization=Files.readString(productionRoot.resolve(
            "com/saumya/pos/security/PlatformAuthorization.java"));

        assertThat(directTests).contains(
            "everyPlatformAdminMethodRejectsVendorActorWithExact403BeforeCollaboratorAccess",
            "tenantUpdateRequiresTenantUpdatePermissionBeforeTenantReadsOrWrites",
            "tenantTransitionRequiresTheSpecificLifecyclePermissionBeforeTenantReadsOrWrites",
            "tenantDirectoryRequiresTenantViewPermissionBeforeSearch",
            "dashboardRequiresAnalyticsPermissionAtApplicationService",
            "assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN)",
            "verifyNoInteractions(f.tenants(),f.branches(),f.memberships(),f.identities(),",
            "private static void denied(");
        assertThat(service).contains(
            "require(actor,\"PLATFORM_TENANT_CREATE\")",
            "require(actor,\"PLATFORM_TENANT_UPDATE\")",
            "require(actor,permission)",
            "require(\"PLATFORM_TENANT_VIEW\")",
            "require(\"PLATFORM_ANALYTICS_VIEW\")",
            "PlatformAuthorization.require(permission,actor)");
        assertThat(controller).contains(
            "@RequestMapping(\"/api/v1/platform\")",
            "@GetMapping(\"/dashboard\")", "admin.dashboard()",
            "@GetMapping(\"/tenants\")", "admin.tenants(q,status,page,size)",
            "@PostMapping(\"/tenants\")", "admin.onboard(",
            "@PatchMapping(\"/tenants/{id}\")", "admin.update(",
            "@PostMapping(\"/tenants/{id}/lifecycle\")", "admin.transition(");
        assertThat(authorization).contains(
            "ACTOR_CONTEXT_PLATFORM","auth.getName()",
            "authorities.contains(permission)",
            "HttpStatus.FORBIDDEN");

        List<String> rows=Files.readAllLines(matrix);
        int start=rows.indexOf("## 5. Method-level evidence crosswalk");
        int end=rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String gate="ServiceBoundaryMethodInventoryTest#platformAdminMethodsPairExact403WithPlatformActorAndControllerCallerEvidence";
        List<String> methods=List.of(
            "PlatformAdminService#onboard","PlatformAdminService#update",
            "PlatformAdminService#transition","PlatformAdminService#tenants",
            "PlatformAdminService#dashboard");
        for(String method:methods){
            String row=rows.subList(start,end).stream()
                .filter(line->line.startsWith("| "+String.valueOf((char)96)+method+String.valueOf((char)96)+" |"))
                .findFirst().orElseThrow(()->new AssertionError("Missing method crosswalk row "+method));
            assertThat(row).contains(gate,"DIRECT DENIAL");
        }
        String evidence=rows.stream().filter(line->line.startsWith("| "+String.valueOf((char)96)+"EVID-066"+String.valueOf((char)96)+" |"))
            .findFirst().orElseThrow(()->new AssertionError("Missing EVID-066"));
        assertThat(evidence).contains(gate);

        String component=Files.readAllLines(inventory).stream()
            .filter(line->line.startsWith("| PlatformAdminService |"))
            .findFirst().orElseThrow(()->new AssertionError("Missing PlatformAdminService inventory row"));
        assertThat(component).contains(gate);
    }


    @Test
    void identityProvisioningMethodsPairExactStatusWithPlatformVendorAndPublicTokenCallers() throws Exception {
        Path inventory=locateInventory();
        Path repositoryRoot=inventory.getParent().getParent().getParent();
        Path productionRoot=repositoryRoot.resolve("backend/src/main/java");
        Path testRoot=repositoryRoot.resolve("backend/src/test/java");
        Path matrix=inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");

        String directTests=Files.readString(testRoot.resolve(
            "com/saumya/pos/IdentityProvisioningServiceTest.java"));
        String source=Files.readString(productionRoot.resolve(
            "com/saumya/pos/identity/IdentityProvisioningServiceImpl.java"));
        String platformCaller=Files.readString(productionRoot.resolve(
            "com/saumya/pos/platform/PlatformAdminService.java"));
        String vendorCaller=Files.readString(productionRoot.resolve(
            "com/saumya/pos/membership/VendorRoleService.java"));
        String publicController=Files.readString(productionRoot.resolve(
            "com/saumya/pos/identity/IdentityInvitationController.java"));

        assertThat(directTests).contains(
            "directInvitationWithoutTrustedPlatformOrVendorActorIsDeniedBeforePersistence",
            "ensureVendorEligibilityRequiresPlatformTenantCreateBeforeIdentityLookup",
            "platformInvitationRequiresTenantCreateBeforeAnyIdentityLookupOrSequenceAllocation",
            "vendorInvitationRequiresUserCreateBeforeEligibilityOrPersistenceLookup",
            "vendorInvitationStoresOnlyHashAndCanBeConsumedOnce",
            "acceptInvitationRejectsMalformedTokenBeforeAnyIdentityOrInvitationReads",
            "invitationStatusDistinguishesPendingExpiredAndActiveAccounts",
            "platformIdentityCannotBeReusedAsVendorAdmin",
            "expectStatus(HttpStatus.UNAUTHORIZED",
            "expectStatus(HttpStatus.FORBIDDEN",
            "expectStatus(HttpStatus.BAD_REQUEST",
            "expectStatus(HttpStatus.GONE",
            "expectStatus(HttpStatus.CONFLICT",
            "verifyNoInteractions(users,sequences,invitations,platform,customers)",
            "verify(invitations,times(2)).locked(anyString())");
        assertThat(source).contains(
            "public void ensureVendorEligible(String requested)",
            "public Invitation issueInvitation(String requested)",
            "public IdentityInvitationPort.InvitationStatus invitationStatus(String requested)",
            "public void acceptInvitation(String rawToken,String newPassword)",
            "context.requirePermission(\"PLATFORM_TENANT_CREATE\")",
            "context.requirePermission(\"USER_CREATE\")",
            "invitations.locked(hash(rawToken))",
            "invitation.usableAt(clock.instant())",
            "invitation.consume(clock.instant())",
            "BAD_REQUEST","GONE","CONFLICT");
        assertThat(platformCaller).contains(
            "require(actor,\"PLATFORM_TENANT_CREATE\")",
            "identities.ensureVendorEligible(tenant.initialVendorAdminUsername())",
            "identities.issueInvitation(tenant.initialVendorAdminUsername())");
        assertThat(vendorCaller).contains(
            "var c=require(\"USER_VIEW\");String subject=subject(c,username)",
            "employeeRow(c,subject)",
            "return invitations.invitationStatus(subject)",
            "var c=require(\"USER_CREATE\");c.requirePermission(\"ROLE_ASSIGN\")",
            "invitations.issueInvitation(normalized)",
            "invitations.issueInvitation(subject)");
        assertThat(publicController).contains(
            "@RequestMapping(\"/api/v1/auth/invitations\")",
            "@PostMapping(\"/accept\") @PreAuthorize(\"permitAll()\")",
            "invitations.acceptInvitation(request.token(),request.password())");

        List<String> rows=Files.readAllLines(matrix);
        int start=rows.indexOf("## 5. Method-level evidence crosswalk");
        int end=rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String gate="ServiceBoundaryMethodInventoryTest#identityProvisioningMethodsPairExactStatusWithPlatformVendorAndPublicTokenCallers";
        List<String> methods=List.of(
            "IdentityProvisioningServiceImpl#ensureVendorEligible",
            "IdentityProvisioningServiceImpl#issueInvitation",
            "IdentityProvisioningServiceImpl#invitationStatus",
            "IdentityProvisioningServiceImpl#acceptInvitation");
        for(String method:methods){
            String row=rows.subList(start,end).stream()
                .filter(line->line.startsWith("| "+String.valueOf((char)96)+method+String.valueOf((char)96)+" |"))
                .findFirst().orElseThrow(()->new AssertionError("Missing method crosswalk row "+method));
            assertThat(row).contains(gate);
        }
        String evidence=rows.stream().filter(line->line.startsWith("| "+String.valueOf((char)96)+"EVID-056"+String.valueOf((char)96)+" |"))
            .findFirst().orElseThrow(()->new AssertionError("Missing EVID-056"));
        assertThat(evidence).contains(gate);

        String component=Files.readAllLines(inventory).stream()
            .filter(line->line.startsWith("| IdentityProvisioningServiceImpl |"))
            .findFirst().orElseThrow(()->new AssertionError("Missing IdentityProvisioningServiceImpl inventory row"));
        assertThat(component).contains(gate);
    }


    @Test
    void customerEmailVerificationMethodsPairEnumerationSafeFlowsWithReviewedTrustedCallerEvidence() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path productionRoot = repositoryRoot.resolve("backend/src/main/java");
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");

        String trustedTest = Files.readString(testRoot.resolve(
            "com/saumya/pos/identity/CustomerEmailVerificationServiceTrustedCallerInventoryTest.java"));
        String behaviorTests = Files.readString(testRoot.resolve(
            "com/saumya/pos/identity/CustomerEmailVerificationServiceTest.java"));
        String gate = "CustomerEmailVerificationServiceTrustedCallerInventoryTest#onlyAuthenticationServiceCanInvokeCustomerEmailVerificationMethods";
        assertThat(trustedTest).contains(
            "onlyAuthenticationServiceCanInvokeCustomerEmailVerificationMethods",
            "assertConsumers(CustomerEmailVerificationService.class, AuthenticationService.class)",
            "assertCallSites(",
            "AuthenticationController.java");
        assertThat(behaviorTests).contains(
            "storesOnlyTokenHashAndVerificationIsIdempotent",
            "resendDoesNotRevealWhetherAnAddressHasAnAccount",
            "expiredTokensAreRejected",
            "sendInitialRejectsUnavailableCustomerBeforeTokenOrMailSideEffects",
            "malformedTokenIsRejectedBeforeAnyPersistenceLookup",
            "resendSkipsDisabledVerifiedAndNonCustomerAccountsWithoutSendingMail");

        String authentication = Files.readString(productionRoot.resolve(
            "com/saumya/pos/identity/AuthenticationService.java"));
        String controller = Files.readString(productionRoot.resolve(
            "com/saumya/pos/identity/AuthenticationController.java"));
        assertThat(authentication).contains(
            "emailVerification.sendInitial(user)",
            "emailVerification.verify(token)",
            "emailVerification.resend(email)");
        assertThat(controller).contains(
            "service.register(credentials.username(),credentials.password())",
            "service.verifyCustomerEmail(request.token())",
            "service.resendCustomerVerification(request.email())");

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String tick = String.valueOf((char) 96);
        for (String method : List.of(
                "CustomerEmailVerificationService#sendInitial",
                "CustomerEmailVerificationService#resend",
                "CustomerEmailVerificationService#verify")) {
            String row = rows.subList(start, end).stream()
                .filter(line -> line.startsWith("| " + tick + method + tick + " |"))
                .findFirst().orElseThrow(() -> new AssertionError("Missing method crosswalk row " + method));
            String[] cells = row.split("\\|", -1);
            assertThat(cells).hasSize(7);
            assertThat(cells[4]).contains(gate, "CustomerEmailVerificationServiceTest#");
            assertThat(cells[5]).doesNotContain(gate);
        }
        String evidence = rows.stream()
            .filter(line -> line.startsWith("| " + tick + "EVID-055" + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-055"));
        assertThat(evidence).contains(gate);
        String component = Files.readAllLines(inventory).stream()
            .filter(line -> line.startsWith("| CustomerEmailVerificationService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing CustomerEmailVerificationService inventory row"));
        assertThat(component).contains(gate);
    }

    @Test
    void jwtServiceMethodsPairTrustedInfrastructureCallersWithActorBoundSessionIssuance() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path productionRoot = repositoryRoot.resolve("backend/src/main/java");
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");

        String callerTest = Files.readString(testRoot.resolve(
            "com/saumya/pos/identity/JwtServiceTrustedCallerInventoryTest.java"));
        String behaviorTests = Files.readString(testRoot.resolve("com/saumya/pos/JwtServiceTest.java"));
        String evidenceGate = "JwtServiceTrustedCallerInventoryTest#decoderIsConsumedOnlyBySecurityFilterAndIssueOnlyByAuthenticatedSessionFactory";
        assertThat(callerTest).contains(
            "decoderIsConsumedOnlyBySecurityFilterAndIssueOnlyByAuthenticatedSessionFactory",
            "com/saumya/pos/Security.java",
            "com/saumya/pos/identity/AuthenticationService.java");
        assertThat(behaviorTests).contains(
            "vendorTokenBindsActorTenantAndMembershipAndRejectsTampering",
            "customerAndPlatformTokensHaveNoTenantOrMembershipClaims",
            "actorScopeCannotBeOmittedOrContradictTheActorType",
            "productionCannotUseEphemeralOrWeakSigningMaterial");

        String security = Files.readString(productionRoot.resolve("com/saumya/pos/Security.java"));
        String authentication = Files.readString(productionRoot.resolve(
            "com/saumya/pos/identity/AuthenticationService.java"));
        assertThat(security).contains(".decoder(jwt.decoder())", "jwtAuthenticationConverter(identities::authenticate)");
        assertThat(authentication).contains(
            "new Session(jwt.issue(account.username(),family,account.actorType(),account.tenantId(),account.membershipId()),300,account,refresh)");

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String tick = String.valueOf((char) 96);
        String structuralGate = "ServiceBoundaryMethodInventoryTest#jwtServiceMethodsPairTrustedInfrastructureCallersWithActorBoundSessionIssuance";
        for (String method : List.of("JwtService#decoder", "JwtService#issue")) {
            String row = rows.subList(start, end).stream()
                .filter(line -> line.startsWith("| " + tick + method + tick + " |"))
                .findFirst().orElseThrow(() -> new AssertionError("Missing method crosswalk row " + method));
            String[] cells = row.split("\\|", -1);
            assertThat(cells).hasSize(7);
            assertThat(cells[4]).contains(evidenceGate, structuralGate, "JwtServiceTest#");
            assertThat(cells[5]).doesNotContain(evidenceGate, structuralGate);
        }
        String evidence = rows.stream()
            .filter(line -> line.startsWith("| " + tick + "EVID-057" + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-057"));
        assertThat(evidence).contains(evidenceGate, structuralGate);

        String component = Files.readAllLines(inventory).stream()
            .filter(line -> line.startsWith("| JwtService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing JwtService inventory row"));
        assertThat(component).contains(evidenceGate, structuralGate);
    }
    @Test
    void customerAssociationMethodsPairDirectDenialsWithControllerCallerAndPersistedLifecycleEvidence() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path productionRoot = repositoryRoot.resolve("backend/src/main/java");
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");

        String callerTest = Files.readString(testRoot.resolve(
            "com/saumya/pos/checkout/CustomerAssociationServiceTrustedCallerInventoryTest.java"));
        String behaviorTests = Files.readString(testRoot.resolve(
            "com/saumya/pos/CustomerAssociationServiceTest.java"));
        String gate = "CustomerAssociationServiceTrustedCallerInventoryTest#customerAssociationCommandsRemainExclusiveToTheirAuthenticatedController";
        assertThat(callerTest).contains(
            "customerAssociationCommandsRemainExclusiveToTheirAuthenticatedController",
            "assertConsumers(CustomerAssociationService.class, CustomerAssociationController.class)",
            "CustomerAssociationController.java");
        assertThat(behaviorTests).contains(
            "vendorActorsCannotInvokeCustomerChallengeBoundariesBeforeAnyRepository",
            "mismatchedAuthenticatedCustomerCannotPreviewOrApproveAnotherUsernameBeforeAnyRepository",
            "unusedLinkCannotPreviewCancelledExpiredOrAlreadyLinkedSale",
            "customerRequestAndConsentAreRequiredBeforePersistence",
            "assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN)",
            "verifyNoInteractions(challenges,orders,customers,relationships,catalog)");

        String service = Files.readString(productionRoot.resolve(
            "com/saumya/pos/checkout/CustomerAssociationService.java"));
        String controller = Files.readString(productionRoot.resolve(
            "com/saumya/pos/checkout/CustomerAssociationController.java"));
        assertThat(service).contains(
            "retail.authorize(scope,username,\"POS_SALE_CREATE\")",
            "retail.authorizeCustomer(username)",
            "customers.resolve(username)",
            "retail.requireOpenForCustomer(order.tenant(),order.branch(),customer,order.id(),order.cashier(),order.session())",
            "associateWithVerifiedConsent(order.tenant(),customer,clock.instant())");
        assertThat(controller).contains(
            "associations.create(actor.getName(),id,request.customerRequested())",
            "associations.preview(actor.getName(),request.token())",
            "associations.approve(actor.getName(),request.token(),request.consent())");

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String tick = String.valueOf((char) 96);
        String structuralGate = "ServiceBoundaryMethodInventoryTest#customerAssociationMethodsPairDirectDenialsWithControllerCallerAndPersistedLifecycleEvidence";
        for (String method : List.of(
                "CustomerAssociationService#create",
                "CustomerAssociationService#preview",
                "CustomerAssociationService#approve")) {
            String row = rows.subList(start, end).stream()
                .filter(line -> line.startsWith("| " + tick + method + tick + " |"))
                .findFirst().orElseThrow(() -> new AssertionError("Missing method crosswalk row " + method));
            String[] cells = row.split("\\|", -1);
            assertThat(cells).hasSize(7);
            assertThat(cells[4]).contains(gate, "CustomerAssociationServiceTest#");
            assertThat(cells[5]).doesNotContain(gate, structuralGate);
        }
        String evidence = rows.stream()
            .filter(line -> line.startsWith("| " + tick + "EVID-039" + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-039"));
        assertThat(evidence).contains(gate, structuralGate);
        String component = Files.readAllLines(inventory).stream()
            .filter(line -> line.startsWith("| CustomerAssociationService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing CustomerAssociationService inventory row"));
        assertThat(component).contains(gate, structuralGate);
    }

    @Test
    void tenderReviewOrchestratorPairsIndependentRouteWithDeniedEvidenceNoFinalization() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path productionRoot = repositoryRoot.resolve("backend/src/main/java");
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");

        String callerTest = Files.readString(testRoot.resolve(
            "com/saumya/pos/checkout/TenderReviewServiceTrustedCallerInventoryTest.java"));
        String boundaryTest = Files.readString(testRoot.resolve(
            "com/saumya/pos/checkout/TenderReviewServiceAuthorizationBoundaryTest.java"));
        String behaviorTest = Files.readString(testRoot.resolve("com/saumya/pos/TenderReviewServiceTest.java"));
        String gate = "TenderReviewServiceTrustedCallerInventoryTest#independentTenderReviewRouteIsTheOnlyProductionConsumer";
        assertThat(callerTest).contains(
            "independentTenderReviewRouteIsTheOnlyProductionConsumer",
            "assertConsumers(TenderReviewService.class, PaymentCheckoutController.class)",
            "PaymentCheckoutController.java");
        assertThat(boundaryTest).contains(
            "rejectedEvidenceAuthorizationNeverReachesVerifiedFinalization",
            "verify(payments, never()).finalizeVerified(anyString(), anyString(), anyString())",
            "verifyNoMoreInteractions(payments)");
        assertThat(behaviorTest).contains(
            "finalizationFailureDoesNotDiscardCommittedEvidence",
            "authorizationFailureBeforeEvidenceIsNotSuppressed");

        String service = Files.readString(productionRoot.resolve(
            "com/saumya/pos/checkout/TenderReviewService.java"));
        String controller = Files.readString(productionRoot.resolve(
            "com/saumya/pos/checkout/PaymentCheckoutController.java"));
        assertThat(service).contains(
            "payments.verifyEvidence(username,order,request)",
            "if(!\"CONFIRMED\".equals(evidence.state()))return evidence;",
            "payments.finalizeVerified(username,order,request.attemptId())");
        assertThat(controller).contains(
            "@GetMapping(\"/api/v1/vendor/pos/payments/awaiting-review\")",
            "@PreAuthorize(\"hasAuthority('POS_TENDER_MANUAL_VERIFY')\")",
            "@GetMapping(\"/api/v1/vendor/pos/payments/review/{id}\")",
            "@PreAuthorize(\"hasAuthority('POS_TENDER_MANUAL_VERIFY')\")",
            "@PostMapping(\"/api/v1/vendor/pos/payments/review/{id}\") @PreAuthorize(\"hasAuthority('POS_TENDER_MANUAL_VERIFY')\")",
            "reviews.review(p.getName(),id,r)");

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String tick = String.valueOf((char) 96);
        String structuralGate = "ServiceBoundaryMethodInventoryTest#tenderReviewOrchestratorPairsIndependentRouteWithDeniedEvidenceNoFinalization";
        String row = rows.subList(start, end).stream()
            .filter(line -> line.startsWith("| " + tick + "TenderReviewService#review" + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing TenderReviewService#review row"));
        String[] cells = row.split("\\|", -1);
        assertThat(cells).hasSize(7);
        assertThat(cells[4]).contains(gate, "TenderReviewServiceAuthorizationBoundaryTest#");
        assertThat(cells[5]).doesNotContain(gate, structuralGate);
        String evidence = rows.stream()
            .filter(line -> line.startsWith("| " + tick + "EVID-051" + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-051"));
        assertThat(evidence).contains(gate, structuralGate);
        String component = Files.readAllLines(inventory).stream()
            .filter(line -> line.startsWith("| TenderReviewService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing TenderReviewService inventory row"));
        assertThat(component).contains(gate, structuralGate);
    }

    @Test
    void vendorPurchaseHistoryMethodPairsDirectDenialsWithItsPermissionGatedControllerCaller() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path productionRoot = repositoryRoot.resolve("backend/src/main/java");
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");

        String callerTest = Files.readString(testRoot.resolve(
            "com/saumya/pos/checkout/VendorCustomerPurchaseHistoryServiceTrustedCallerInventoryTest.java"));
        String behaviorTests = Files.readString(testRoot.resolve(
            "com/saumya/pos/VendorCustomerPurchaseHistoryServiceAuthorizationBoundaryTest.java"));
        String gate = "VendorCustomerPurchaseHistoryServiceTrustedCallerInventoryTest#purchaseHistoryPortHasOnlyThePermissionGatedVendorControllerCaller";
        assertThat(callerTest).contains(
            "purchaseHistoryPortHasOnlyThePermissionGatedVendorControllerCaller",
            "assertConsumers(VendorCustomerPurchaseHistoryService.class,",
            "VendorCustomerPurchaseHistoryController.class");
        assertThat(behaviorTests).contains(
            "customerActorIsRejectedBeforeAnyRepositoryRead",
            "vendorNeedsBothRelationshipAndReportingPermissionsBeforeReads",
            "missingOrForeignRelationshipStopsBeforeOrderAndPaymentQueries",
            "historyUsesActiveTenantAndLinkedCustomerAndReturnsPaymentFacts",
            "malformedRelationshipIdIsRejectedBeforeAnyCollaboratorRead",
            "verifyNoInteractions(crm,orders,attempts,invoices)");

        String service = Files.readString(productionRoot.resolve(
            "com/saumya/pos/checkout/VendorCustomerPurchaseHistoryService.java"));
        String crm = Files.readString(productionRoot.resolve(
            "com/saumya/pos/customer/VendorCustomerCrmService.java"));
        String controller = Files.readString(productionRoot.resolve(
            "com/saumya/pos/checkout/VendorCustomerPurchaseHistoryController.java"));
        assertThat(service).contains(
            "customerCrm.purchaseHistoryOwner(relationshipId)",
            "builder.equal(root.get(\"tenantId\"), tenant)",
            "builder.equal(root.get(\"customerId\"), customer)",
            "PageRequest.of(0, MAX_PURCHASES");
        assertThat(crm).contains(
            "context.requireVendorMembership()",
            "context.requirePermissions(\"CUSTOMER_RELATION_VIEW\", \"POS_REPORT_VIEW\")",
            "relationships.findCustomerIdForTenantAndId(context.tenantId(), relationshipId)");
        assertThat(controller).contains(
            "@PreAuthorize(\"hasAuthority('CUSTOMER_RELATION_VIEW') and hasAuthority('POS_REPORT_VIEW')\")",
            "history.forRelationship(relationshipId)");

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String tick = String.valueOf((char) 96);
        String structuralGate = "ServiceBoundaryMethodInventoryTest#vendorPurchaseHistoryMethodPairsDirectDenialsWithItsPermissionGatedControllerCaller";
        String row = rows.subList(start, end).stream()
            .filter(line -> line.startsWith("| " + tick + "VendorCustomerPurchaseHistoryService#forRelationship" + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing purchase-history method row"));
        String[] cells = row.split("\\|", -1);
        assertThat(cells).hasSize(7);
        assertThat(cells[4]).contains(gate, "VendorCustomerPurchaseHistoryServiceAuthorizationBoundaryTest#");
        assertThat(cells[5]).doesNotContain(gate, structuralGate);
        String evidence = rows.stream()
            .filter(line -> line.startsWith("| " + tick + "EVID-027" + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-027"));
        assertThat(evidence).contains(gate, structuralGate);
        String component = Files.readAllLines(inventory).stream()
            .filter(line -> line.startsWith("| VendorCustomerPurchaseHistoryService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing purchase-history inventory row"));
        assertThat(component).contains(gate, structuralGate);
    }

    @Test
    void draftRecoveryAndOnlineReceiptMethodsPairDirectDenialsWithActorScopedControllerCallers() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path productionRoot = repositoryRoot.resolve("backend/src/main/java");
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");

        String callerTest = Files.readString(testRoot.resolve(
            "com/saumya/pos/checkout/DraftAndOnlineReceiptTrustedCallerInventoryTest.java"));
        String recoveryTests = Files.readString(testRoot.resolve("com/saumya/pos/DraftRecoveryServiceTest.java"));
        String receiptBoundary = Files.readString(testRoot.resolve(
            "com/saumya/pos/OnlineReceiptServiceAuthorizationBoundaryTest.java"));
        String receiptTests = Files.readString(testRoot.resolve("com/saumya/pos/OnlineReceiptServiceTest.java"));
        String callerGate = "DraftAndOnlineReceiptTrustedCallerInventoryTest#draftRecoveryMethodsRemainExclusiveToVendorAndCustomerRecoveryController";
        String receiptCallerGate = "DraftAndOnlineReceiptTrustedCallerInventoryTest#onlineReceiptMethodsRemainBehindAuthenticatedCustomerReceiptFacades";
        String structuralGate = "ServiceBoundaryMethodInventoryTest#draftRecoveryAndOnlineReceiptMethodsPairDirectDenialsWithActorScopedControllerCallers";

        assertThat(callerTest).contains(
            "draftRecoveryMethodsRemainExclusiveToVendorAndCustomerRecoveryController",
            "onlineReceiptMethodsRemainBehindAuthenticatedCustomerReceiptFacades",
            "assertConsumers(DraftRecoveryService.class, DraftRecoveryController.class)",
            "assertConsumers(OnlineReceiptService.class,",
            "OnlineReceiptController.class, CustomerReceiptDocumentService.class)",
            "com/saumya/pos/documents/CustomerReceiptDocumentService.java");
        assertThat(recoveryTests).contains(
            "posAuthorizationDenialStopsBeforeRegisterOrDraftRepositoryRead",
            "missingActiveRegisterAssignmentStopsBeforeSessionReferenceLookup",
            "missingExactSessionAssignmentStopsBeforeFullDraftRead",
            "customerAuthorizationDenialStopsBeforeIdentityResolutionOrDraftRead",
            "malformedReferencesStopBeforePersistence");
        assertThat(receiptBoundary).contains(
            "readAndCopyRejectVendorActorBeforeCustomerOrderOrReceiptDataAccess",
            "mismatchedCustomerPrincipalCannotReadOrCopyAnotherUsernameBeforeReceiptDataAccess",
            "verifyNoInteractions(customers, orders, lines, invoices)");
        assertThat(receiptTests).contains(
            "invalidReferencesStopBeforeIdentityOrPersistence",
            "missingOrUnpaidOrderCannotReadLinesOrInvoices",
            "readsSavedAmountsAndOnlyCopiesWriteCustomerScopedAudit");

        String recoveryService = Files.readString(productionRoot.resolve(
            "com/saumya/pos/checkout/DraftRecoveryService.java"));
        String recoveryController = Files.readString(productionRoot.resolve(
            "com/saumya/pos/checkout/DraftRecoveryController.java"));
        String receiptService = Files.readString(productionRoot.resolve(
            "com/saumya/pos/checkout/OnlineReceiptService.java"));
        String receiptController = Files.readString(productionRoot.resolve(
            "com/saumya/pos/checkout/OnlineReceiptController.java"));
        String receiptDocumentService = Files.readString(productionRoot.resolve(
            "com/saumya/pos/documents/CustomerReceiptDocumentService.java"));
        String receiptDocumentController = Files.readString(productionRoot.resolve(
            "com/saumya/pos/documents/CustomerReceiptDocumentController.java"));
        assertThat(recoveryService).contains(
            "retail.authorize(scope,username,\"POS_VIEW\")",
            "retail.requireAssignedRegisterScope(scope,\"POS_VIEW\")",
            "retail.requireAssignedSession(scope,session)",
            "retail.authorizeCustomer(username)",
            "customers.resolve(username)");
        assertThat(recoveryController).contains(
            "recovery.pos(p.getName(),id)",
            "recovery.customer(p.getName(),id)");
        assertThat(receiptService).contains(
            "retail.authorizeCustomer(username)",
            "customers.resolve(username)",
            "orders.lockLinkedCustomer(customer,id)",
            "retail.customerDraftAudit(order.tenant(),order.stockBranch(),order.customer(),\"CUSTOMER_RECEIPT_COPY\",id)");
        assertThat(receiptController).contains(
            "receipts.read(p.getName(),id)",
            "receipts.copy(p.getName(),id)");
        assertThat(receiptDocumentService).contains("receipts.copy(username, orderId)");
        assertThat(receiptDocumentController).contains(
            "@RequestMapping(\"/api/v1/customer/orders/{id}\")",
            "@PreAuthorize(\"hasAuthority('CUSTOMER')\")",
            "@PostMapping(\"/receipt-document\")",
            "documents.generate(principal.getName(), id)");

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String tick = String.valueOf((char) 96);
        for (String method : List.of(
                "DraftRecoveryService#pos",
                "DraftRecoveryService#customer",
                "OnlineReceiptService#read",
                "OnlineReceiptService#copy")) {
            String row = rows.subList(start, end).stream()
                .filter(line -> line.startsWith("| " + tick + method + tick + " |"))
                .findFirst().orElseThrow(() -> new AssertionError("Missing method row " + method));
            String[] cells = row.split("\\|", -1);
            assertThat(cells).hasSize(7);
            if (method.startsWith("DraftRecoveryService#")) {
                assertThat(cells[4]).contains("DraftRecoveryServiceTest#", callerGate);
            } else {
                assertThat(cells[4]).contains(
                    "OnlineReceiptServiceAuthorizationBoundaryTest#",
                    "OnlineReceiptServiceTest#invalidReferencesStopBeforeIdentityOrPersistence",
                    "OnlineReceiptServiceTest#missingOrUnpaidOrderCannotReadLinesOrInvoices",
                    "OnlineReceiptServiceTest#readsSavedAmountsAndOnlyCopiesWriteCustomerScopedAudit",
                    receiptCallerGate);
            }
            assertThat(cells[5]).doesNotContain(structuralGate);
        }
        for (String evidenceId : List.of("EVID-040", "EVID-041")) {
            String evidence = rows.stream()
                .filter(line -> line.startsWith("| " + tick + evidenceId + tick + " |"))
                .findFirst().orElseThrow(() -> new AssertionError("Missing " + evidenceId));
            assertThat(evidence).contains(structuralGate);
        }
        String inventoryText = Files.readString(inventory);
        for (String serviceName : List.of("DraftRecoveryService", "OnlineReceiptService")) {
            String component = inventoryText.lines()
                .filter(line -> line.startsWith("| " + serviceName + " |"))
                .findFirst().orElseThrow(() -> new AssertionError("Missing " + serviceName + " component row"));
            assertThat(component).contains(structuralGate);
        }
    }



    @Test
    void customerReceiptDocumentGeneratePairsDirectDenialsWithCustomerOnlyCaller() throws Exception {
        String gateName = "ServiceBoundaryMethodInventoryTest#customerReceiptDocumentGeneratePairsDirectDenialsWithCustomerOnlyCaller";
        String directVendor = "CustomerReceiptDocumentServiceAuthorizationBoundaryTest#vendorActorCannotGenerateAnotherCustomersReceiptBeforeLookupOrRendering";
        String directCustomer = "CustomerReceiptDocumentServiceAuthorizationBoundaryTest#customerCannotGenerateReceiptForAnotherAuthenticatedUsername";
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path productionRoot = repositoryRoot.resolve("backend/src/main/java");
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");

        String callerSource = Files.readString(testRoot.resolve(
            "com/saumya/pos/checkout/DraftAndOnlineReceiptTrustedCallerInventoryTest.java"));
        String callerGate = referencedTestBody(callerSource,
            "onlineReceiptMethodsRemainBehindAuthenticatedCustomerReceiptFacades");
        String directSource = Files.readString(testRoot.resolve(
            "com/saumya/pos/CustomerReceiptDocumentServiceAuthorizationBoundaryTest.java"));
        String vendorDenial = referencedTestBody(directSource,
            "vendorActorCannotGenerateAnotherCustomersReceiptBeforeLookupOrRendering");
        String customerDenial = referencedTestBody(directSource,
            "customerCannotGenerateReceiptForAnotherAuthenticatedUsername");
        String denialHelper = referencedTestBody(directSource, "assertRejectedBeforeReceiptAccess");

        assertThat(callerGate).isNotNull().contains(
            "assertConsumers(CustomerReceiptDocumentService.class, CustomerReceiptDocumentController.class)",
            "CustomerReceiptDocumentController.java",
            "documents.generate(principal.getName(), id)");
        assertThat(vendorDenial).isNotNull().contains(
            "assertRejectedBeforeReceiptAccess(", "vendor-a");
        assertThat(customerDenial).isNotNull().contains(
            "assertRejectedBeforeReceiptAccess(", "customer-a", "customer-b");
        assertThat(denialHelper).isNotNull().contains(
            "documents.generate(requestedUsername, orderId)",
            "isEqualTo(403)",
            "verifyNoInteractions(orders, lines, invoices, customers, renderer)");

        String documentService = Files.readString(productionRoot.resolve(
            "com/saumya/pos/documents/CustomerReceiptDocumentService.java"));
        String documentController = Files.readString(productionRoot.resolve(
            "com/saumya/pos/documents/CustomerReceiptDocumentController.java"));
        String copyDelegation = "receipts.copy(username, orderId)";
        String renderCall = "renderer.renderCustomerCopy(saved, reference, clock.instant())";
        assertThat(documentService).contains(
            "public Download generate(String username, String orderId)",
            copyDelegation, renderCall);
        assertThat(documentService.indexOf(renderCall))
            .as("customer ownership/paid-order delegation must precede PDF rendering")
            .isGreaterThan(documentService.indexOf(copyDelegation));
        assertThat(documentController).contains(
            "@RequestMapping(\"/api/v1/customer/orders/{id}\")",
            "@PreAuthorize(\"hasAuthority('CUSTOMER')\")",
            "@PostMapping(\"/receipt-document\")",
            "documents.generate(principal.getName(), id)");

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String tick = String.valueOf((char) 96);
        String method = "CustomerReceiptDocumentService#generate";
        String row = rows.subList(start, end).stream()
            .filter(line -> line.startsWith("| " + tick + method + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing method row " + method));
        String[] cells = row.split("\\|", -1);
        assertThat(cells).hasSize(7);
        assertThat(cells[4]).contains(directVendor, directCustomer, gateName);
        assertThat(cells[5]).contains("DELEGATED GUARD + METHOD-SPECIFIC CALLER/NO-SIDE-EFFECT GATE");

        String evidence = rows.stream()
            .filter(line -> line.startsWith("| " + tick + "EVID-042" + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-042"));
        assertThat(evidence).contains(gateName);
        String inventoryText = Files.readString(inventory);
        String component = inventoryText.lines()
            .filter(line -> line.startsWith("| CustomerReceiptDocumentService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing CustomerReceiptDocumentService"));
        assertThat(component).contains(gateName, directVendor, directCustomer);
    }


    @Test
    void quotationDocumentMethodsPairDelegatedDenialsWithActorScopedController() throws Exception {
        String gateName = "ServiceBoundaryMethodInventoryTest#quotationDocumentMethodsPairDelegatedDenialsWithActorScopedController";
        String callerGateName = "QuotationDocumentTrustedCallerInventoryTest#quotationDocumentMethodsRemainExclusiveToActorScopedQuotationController";
        String vendorWrapperName = "QuotationDocumentServiceTest#vendorAuthorizationDenialPropagatesBeforePdfRendering";
        String customerWrapperName = "QuotationDocumentServiceTest#customerOwnershipDenialPropagatesBeforePdfRendering";
        String vendorDelegateName = "QuotationServiceAuthorizationBoundaryTest#everyVendorQuotationEntryPointRejectsMissingMethodPermissionBeforeRepositories";
        String customerDelegateName = "QuotationServiceAuthorizationBoundaryTest#customerQuotationEntryPointsRejectVendorIdentityBeforeQuotationPersistence";
        String persistedSelectorName = "RuntimeAuthorizationPersistedRoleTest#persistedQuotationSelectorsRespectAssignedLeadAndCustomerOwnership";

        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path productionRoot = repositoryRoot.resolve("backend/src/main/java");
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");

        String callerSource = Files.readString(testRoot.resolve(
            "com/saumya/pos/marketplace/QuotationDocumentTrustedCallerInventoryTest.java"));
        String callerBody = referencedTestBody(callerSource,
            "quotationDocumentMethodsRemainExclusiveToActorScopedQuotationController");
        assertThat(callerBody).isNotNull().contains(
            "documents\\\\s*",
            "assertConsumers(QuotationDocumentService.class, QuotationController.class)",
            "QuotationController.java",
            "documents.vendor(id,revision)",
            "documents.customer(principal.getName(),id,revision)");

        String wrapperSource = Files.readString(testRoot.resolve(
            "com/saumya/pos/marketplace/QuotationDocumentServiceTest.java"));
        String vendorWrapper = referencedTestBody(wrapperSource,
            "vendorAuthorizationDenialPropagatesBeforePdfRendering");
        String customerWrapper = referencedTestBody(wrapperSource,
            "customerOwnershipDenialPropagatesBeforePdfRendering");
        assertThat(vendorWrapper).isNotNull().contains(
            "service.vendor(42,3)", "isSameAs(denied)", "verifyNoInteractions(renderer)");
        assertThat(customerWrapper).isNotNull().contains(
            "service.customer(\"other@example.test\",42,3)",
            "isSameAs(denied)", "verifyNoInteractions(renderer)");

        String delegateSource = Files.readString(testRoot.resolve(
            "com/saumya/pos/marketplace/QuotationServiceAuthorizationBoundaryTest.java"));
        String vendorDelegate = referencedTestBody(delegateSource,
            "everyVendorQuotationEntryPointRejectsMissingMethodPermissionBeforeRepositories");
        String customerDelegate = referencedTestBody(delegateSource,
            "customerQuotationEntryPointsRejectVendorIdentityBeforeQuotationPersistence");
        assertThat(vendorDelegate).isNotNull().contains(
            "updateService.vendorDocument(1L,1)",
            "isEqualTo(HttpStatus.FORBIDDEN)",
            "verifyNoInteractions(quotations,revisions,lines,audit,enquiries,catalogue,checkout,customers,vendorAudit)");
        assertThat(customerDelegate).isNotNull().contains(
            "service.customerDocument(\"vendor@vendor.test\",1L,1)",
            "isEqualTo(HttpStatus.FORBIDDEN)",
            "verifyNoInteractions(quotations,revisions,lines,audit,enquiries,catalogue,checkout,vendorAudit)");

        String documentService = Files.readString(productionRoot.resolve(
            "com/saumya/pos/marketplace/QuotationDocumentService.java"));
        String controller = Files.readString(productionRoot.resolve(
            "com/saumya/pos/marketplace/QuotationController.java"));
        String vendorDelegateCall = "quotations.vendorDocument(quotationId,revisionNumber)";
        String customerDelegateCall = "quotations.customerDocument(username,quotationId,revisionNumber)";
        String renderCall = "renderer.render(data,reference,clock.instant())";
        assertThat(documentService).contains(
            "public Download vendor(long quotationId,int revisionNumber)",
            "public Download customer(String username,long quotationId,int revisionNumber)",
            vendorDelegateCall, customerDelegateCall, renderCall);
        assertThat(documentService.indexOf(renderCall))
            .as("vendor authorization delegation must precede document rendering")
            .isGreaterThan(documentService.indexOf(vendorDelegateCall));
        assertThat(documentService.indexOf(renderCall))
            .as("customer ownership delegation must precede document rendering")
            .isGreaterThan(documentService.indexOf(customerDelegateCall));
        assertThat(controller).contains(
            "@GetMapping(\"/api/v1/vendor/quotations/{id}/revisions/{revision}/document\")",
            "@PreAuthorize(\"hasAuthority('LEAD_VIEW')\")",
            "documents.vendor(id,revision)",
            "@GetMapping(\"/api/v1/customer/quotations/{id}/revisions/{revision}/document\")",
            "@PreAuthorize(\"hasAuthority('CUSTOMER')\")",
            "documents.customer(principal.getName(),id,revision)");

        String persistedSource = Files.readString(testRoot.resolve(
            "com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java"));
        String persistedSelectors = referencedTestBody(persistedSource,
            "persistedQuotationSelectorsRespectAssignedLeadAndCustomerOwnership");
        assertThat(persistedSelectors).isNotNull().contains(
            "/api/v1/vendor/quotations/", "/api/v1/customer/quotations/",
            "/revisions/1/document", "/revisions/2/document",
            "status().isConflict()", "status().isNotFound()",
            "quotationASecondVendor", "auditBefore", "DRAFT");

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String tick = String.valueOf((char) 96);
        for (String method : List.of("QuotationDocumentService#vendor", "QuotationDocumentService#customer")) {
            String row = rows.subList(start, end).stream()
                .filter(line -> line.startsWith("| " + tick + method + tick + " |"))
                .findFirst().orElseThrow(() -> new AssertionError("Missing method row " + method));
            String[] cells = row.split("\\|", -1);
            assertThat(cells).hasSize(7);
            String wrapperName = method.endsWith("#vendor") ? vendorWrapperName : customerWrapperName;
            String delegateName = method.endsWith("#vendor") ? vendorDelegateName : customerDelegateName;
            assertThat(cells[4]).contains(wrapperName, delegateName, callerGateName, gateName, persistedSelectorName);
            assertThat(cells[5]).contains("DELEGATED GUARD + METHOD-SPECIFIC CALLER/NO-SIDE-EFFECT GATE");
        }

        String evidence = rows.stream()
            .filter(line -> line.startsWith("| " + tick + "EVID-030" + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-030"));
        assertThat(evidence).contains(
            vendorWrapperName, customerWrapperName, vendorDelegateName, customerDelegateName,
            callerGateName, gateName);
        String inventoryText = Files.readString(inventory);
        String component = inventoryText.lines()
            .filter(line -> line.startsWith("| QuotationDocumentService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing QuotationDocumentService"));
        assertThat(component).contains(
            vendorWrapperName, customerWrapperName, vendorDelegateName, customerDelegateName,
            callerGateName, gateName, persistedSelectorName);
    }


    @Test
    void customerReturnHistoryMethodPairsDelegatedDenialsWithCustomerOnlyCaller() throws Exception {
        String gateName = "ServiceBoundaryMethodInventoryTest#customerReturnHistoryMethodPairsDelegatedDenialsWithCustomerOnlyCaller";
        String callerGateName = "CustomerReturnHistoryTrustedCallerInventoryTest#customerReturnHistoryRemainsExclusiveToAuthenticatedCustomerController";
        String mismatchName = "CustomerReturnHistoryServiceTest#mismatchedCustomerIdentityStopsBeforeReturnRepositoryAccess";
        String foreignName = "CustomerReturnHistoryServiceTest#foreignOrderRejectionStopsBeforeReturnRepositories";
        String invalidName = "CustomerReturnHistoryServiceTest#invalidOrderReferenceStopsBeforeOwnershipOrPersistenceLookup";
        String persistedName = "RuntimeAuthorizationPersistedRoleTest#persistedCashRefundSelectorsAndHistoryStayInsideAssignedBranch";

        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path productionRoot = repositoryRoot.resolve("backend/src/main/java");
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");

        String callerSource = Files.readString(testRoot.resolve(
            "com/saumya/pos/returns/CustomerReturnHistoryTrustedCallerInventoryTest.java"));
        String callerBody = referencedTestBody(callerSource,
            "customerReturnHistoryRemainsExclusiveToAuthenticatedCustomerController");
        assertThat(callerBody).isNotNull().contains(
            "assertCallSites(Pattern.compile",
            "CustomerReturnController.java",
            "assertConsumers(CustomerReturnHistoryService.class, CustomerReturnController.class)",
            "history.history(actor.getName(), orderId)");

        String directSource = Files.readString(testRoot.resolve(
            "com/saumya/pos/returns/CustomerReturnHistoryServiceTest.java"));
        String mismatch = referencedTestBody(directSource,
            "mismatchedCustomerIdentityStopsBeforeReturnRepositoryAccess");
        String foreign = referencedTestBody(directSource,
            "foreignOrderRejectionStopsBeforeReturnRepositories");
        String invalid = referencedTestBody(directSource,
            "invalidOrderReferenceStopsBeforeOwnershipOrPersistenceLookup");
        assertThat(mismatch).isNotNull().contains(
            "service.history(\"other@example.test\", \"owned-order\")",
            "isEqualTo(403)",
            "verifyNoInteractions(returns, items, refunds)");
        assertThat(foreign).isNotNull().contains(
            "service.history(\"buyer@example.test\", \"foreign-order\")",
            "isEqualTo(404)",
            "verifyNoInteractions(returns, items, refunds)");
        assertThat(invalid).isNotNull().contains(
            "service.history(\"buyer@example.test\", \"../foreign\")",
            "isEqualTo(404)",
            "verifyNoInteractions(orders, returns, items, refunds)");
        String persistedSource = Files.readString(testRoot.resolve(
            "com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java"));
        String persistedSelectors = referencedTestBody(persistedSource,
            "persistedCashRefundSelectorsAndHistoryStayInsideAssignedBranch");
        assertThat(persistedSelectors).isNotNull().contains(
            "/api/v1/customer/orders/", "/returns", "customerTokenA", "customerTokenB",
            "status().isNotFound()", "cashRefundStatus", "cashRefundAmount",
            "X-Tenant-ID", "returnRowsBeforeCustomerReads");

        String service = Files.readString(productionRoot.resolve(
            "com/saumya/pos/returns/CustomerReturnHistoryService.java"));
        String controller = Files.readString(productionRoot.resolve(
            "com/saumya/pos/returns/CustomerReturnController.java"));
        assertThat(service).contains(
            "@PreAuthorize(\"hasAuthority('CUSTOMER')\")",
            "public History history(String username, String orderId)",
            "orders.customerDetail(username, orderId)",
            "orders.customerOrderTenant(username, orderId)");
        assertThat(controller).contains(
            "@RequestMapping(\"/api/v1/customer/orders/{orderId}/returns\")",
            "@PreAuthorize(\"hasAuthority('CUSTOMER')\")",
            "history.history(actor.getName(), orderId)");

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String tick = String.valueOf((char) 96);
        String method = "CustomerReturnHistoryService#history";
        String row = rows.subList(start, end).stream()
            .filter(line -> line.startsWith("| " + tick + method + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing method row " + method));
        String[] cells = row.split("\\|", -1);
        assertThat(cells).hasSize(7);
        assertThat(cells[4]).contains(mismatchName, foreignName, invalidName, callerGateName, persistedName, gateName);
        assertThat(cells[5]).contains("DELEGATED GUARD + METHOD-SPECIFIC CALLER/NO-SIDE-EFFECT GATE");

        String evidence = rows.stream()
            .filter(line -> line.startsWith("| " + tick + "EVID-044" + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-044"));
        assertThat(evidence).contains(mismatchName, foreignName, invalidName, callerGateName, persistedName, gateName);
        String inventoryText = Files.readString(inventory);
        String component = inventoryText.lines()
            .filter(line -> line.startsWith("| CustomerReturnHistoryService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing CustomerReturnHistoryService"));
        assertThat(component).contains(mismatchName, foreignName, invalidName, callerGateName, persistedName, gateName);
    }


    @Test
    void platformSupportRecentPairsDirectDenialWithPlatformOnlyCaller() throws Exception {
        String gateName = "ServiceBoundaryMethodInventoryTest#platformSupportRecentPairsDirectDenialWithPlatformOnlyCaller";
        String callerName = "PlatformSupportTrustedCallerInventoryTest#recentRemainsExclusiveToPlatformSupportController";
        String denialName = "PlatformSupportServiceTest#recentDeniesVendorBeforeRepositoryRead";

        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path productionRoot = repositoryRoot.resolve("backend/src/main/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");

        String directSource = Files.readString(testRoot.resolve(
            "com/saumya/pos/platform/PlatformSupportServiceTest.java"));
        String denial = referencedTestBody(directSource, "recentDeniesVendorBeforeRepositoryRead");
        assertThat(denial).isNotNull().contains(
            "service::recent",
            "isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN)",
            "verifyNoInteractions(repository,tenants,audit)");

        String callerSource = Files.readString(testRoot.resolve(
            "com/saumya/pos/platform/PlatformSupportTrustedCallerInventoryTest.java"));
        String callerBody = referencedTestBody(callerSource,
            "recentRemainsExclusiveToPlatformSupportController");
        assertThat(callerBody).isNotNull().contains(
            "Pattern.compile",
            "PlatformAdminController.java",
            "assertConsumers(PlatformSupportService.class, PlatformAdminController.class)",
            "@GetMapping(\\\"/support-access\\\")",
            "@PreAuthorize(\\\"hasAuthority('PLATFORM_SUPPORT_ACCESS')\\\")",
            "require(\\\"PLATFORM_SUPPORT_ACCESS\\\")",
            "support.recent()",
            "PlatformAuthorization.require(\\\"PLATFORM_SUPPORT_ACCESS\\\",null)",
            "findTop100ByOrderByGrantedAtDesc");

        String service = Files.readString(productionRoot.resolve(
            "com/saumya/pos/platform/PlatformSupportServiceImpl.java"));
        String controller = Files.readString(productionRoot.resolve(
            "com/saumya/pos/platform/PlatformAdminController.java"));
        String permissionGuard = "PlatformAuthorization.require(\"PLATFORM_SUPPORT_ACCESS\",null)";
        String repositoryRead = "repository.findTop100ByOrderByGrantedAtDesc()";
        assertThat(service.indexOf(permissionGuard)).isGreaterThanOrEqualTo(0);
        assertThat(service.indexOf(permissionGuard)).isLessThan(service.indexOf(repositoryRead));
        assertThat(controller).contains(
            "@GetMapping(\"/support-access\")",
            "@PreAuthorize(\"hasAuthority('PLATFORM_SUPPORT_ACCESS')\")",
            "require(\"PLATFORM_SUPPORT_ACCESS\")",
            "support.recent()");
        assertThat(controller.indexOf("require(\"PLATFORM_SUPPORT_ACCESS\")"))
            .isLessThan(controller.indexOf("support.recent()"));

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String tick = String.valueOf((char) 96);
        String method = "PlatformSupportServiceImpl#recent";
        String row = rows.subList(start, end).stream()
            .filter(line -> line.startsWith("| " + tick + method + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing method row " + method));
        String[] cells = row.split("\\|", -1);
        assertThat(cells).hasSize(7);
        assertThat(cells[4]).contains(denialName, callerName, gateName);
        assertThat(cells[5]).contains("DIRECT DENIAL + METHOD-SPECIFIC CALLER GATE");

        String evidence = rows.stream()
            .filter(line -> line.startsWith("| " + tick + "EVID-069" + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-069"));
        assertThat(evidence).contains(denialName, callerName, gateName);
        String inventoryText = Files.readString(inventory);
        String component = inventoryText.lines()
            .filter(line -> line.startsWith("| PlatformSupportServiceImpl |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing PlatformSupportServiceImpl"));
        assertThat(component).contains(denialName, callerName, gateName);
    }


    @Test
    void platformSupportGrantAndRevokePairExactDenialsWithPlatformOnlyCaller() throws Exception {
        String gateName = "ServiceBoundaryMethodInventoryTest#platformSupportGrantAndRevokePairExactDenialsWithPlatformOnlyCaller";
        String callerName = "PlatformSupportTrustedCallerInventoryTest#grantAndRevokeRemainExclusiveToPlatformSupportController";
        String denialName = "PlatformSupportServiceTest#supportGrantRevokeAndReadRequirePlatformAuthorityBeforePersistenceOrTenantLookup";

        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path productionRoot = repositoryRoot.resolve("backend/src/main/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");

        String directSource = Files.readString(testRoot.resolve(
            "com/saumya/pos/platform/PlatformSupportServiceTest.java"));
        String denial = referencedTestBody(directSource,
            "supportGrantRevokeAndReadRequirePlatformAuthorityBeforePersistenceOrTenantLookup");
        assertThat(denial).isNotNull().contains(
            "service.grant(10,\"vendor\"",
            "service.revoke(1,\"vendor\"",
            "service::recent",
            "org.springframework.http.HttpStatus.FORBIDDEN",
            "verifyNoInteractions(repository,tenants,audit)");
        assertThat(denial.split("org.springframework.http.HttpStatus.FORBIDDEN", -1)).hasSize(4);

        String callerSource = Files.readString(testRoot.resolve(
            "com/saumya/pos/platform/PlatformSupportTrustedCallerInventoryTest.java"));
        String callerBody = referencedTestBody(callerSource,
            "grantAndRevokeRemainExclusiveToPlatformSupportController");
        assertThat(callerBody).isNotNull().contains(
            "support\\\\s*",
            "PlatformAdminController.java",
            "assertConsumers(PlatformSupportService.class, PlatformAdminController.class)",
            "@PostMapping(\\\"/support-access\\\")",
            "@PostMapping(\\\"/support-access/{id}/revoke\\\")",
            "require(\\\"PLATFORM_SUPPORT_ACCESS\\\")",
            "support.grant(",
            "support.revoke(",
            "PlatformSupportServiceImpl.java",
            "requirePlatform(actor,\\\"PLATFORM_SUPPORT_ACCESS\\\")",
            "repository.saveAndFlush",
            "repository.findById(id)");

        String service = Files.readString(productionRoot.resolve(
            "com/saumya/pos/platform/PlatformSupportServiceImpl.java"));
        String controller = Files.readString(productionRoot.resolve(
            "com/saumya/pos/platform/PlatformAdminController.java"));
        String guard = "requirePlatform(actor,\"PLATFORM_SUPPORT_ACCESS\")";
        int grantStart = service.indexOf("@Override public SupportAccess grant(");
        int revokeStart = service.indexOf("@Override public SupportAccess revoke(");
        int recentStart = service.indexOf("@Override @Transactional(readOnly=true) public List<SupportAccess> recent()");
        assertThat(grantStart).isGreaterThanOrEqualTo(0);
        assertThat(revokeStart).isGreaterThan(grantStart);
        assertThat(recentStart).isGreaterThan(revokeStart);
        String grantBody = service.substring(grantStart, revokeStart);
        String revokeBody = service.substring(revokeStart, recentStart);
        assertThat(grantBody).contains(guard, "tenants.get(tenantId)", "repository.saveAndFlush");
        assertThat(grantBody.indexOf(guard)).isLessThan(grantBody.indexOf("tenants.get(tenantId)"));
        assertThat(grantBody.indexOf(guard)).isLessThan(grantBody.indexOf("repository.saveAndFlush"));
        assertThat(revokeBody).contains(guard, "repository.findById(id)", "audit.record");
        assertThat(revokeBody.indexOf(guard)).isLessThan(revokeBody.indexOf("repository.findById(id)"));

        assertThat(controller).contains(
            "@PostMapping(\"/support-access\")",
            "@PreAuthorize(\"hasAuthority('PLATFORM_SUPPORT_ACCESS')\")",
            "var actor=require(\"PLATFORM_SUPPORT_ACCESS\")",
            "support.grant(body.tenantId(),actor.username(),body.purpose(),body.ticketReference(),body.expiresAt(),correlation(correlation))",
            "@PostMapping(\"/support-access/{id}/revoke\")",
            "support.revoke(id,actor.username(),body.reason(),correlation(correlation))");
        int grantRoute = controller.indexOf("@PostMapping(\"/support-access\")");
        int revokeRoute = controller.indexOf("@PostMapping(\"/support-access/{id}/revoke\")");
        int grantCheck = controller.indexOf("var actor=require(\"PLATFORM_SUPPORT_ACCESS\")", grantRoute);
        int revokeCheck = controller.indexOf("var actor=require(\"PLATFORM_SUPPORT_ACCESS\")", revokeRoute);
        assertThat(grantCheck).isGreaterThan(grantRoute);
        assertThat(grantCheck).isLessThan(controller.indexOf("support.grant(", grantRoute));
        assertThat(revokeCheck).isGreaterThan(revokeRoute);
        assertThat(revokeCheck).isLessThan(controller.indexOf("support.revoke(", revokeRoute));

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String tick = String.valueOf((char) 96);
        for (String method : List.of("PlatformSupportServiceImpl#grant", "PlatformSupportServiceImpl#revoke")) {
            String row = rows.subList(start, end).stream()
                .filter(line -> line.startsWith("| " + tick + method + tick + " |"))
                .findFirst().orElseThrow(() -> new AssertionError("Missing method row " + method));
            String[] cells = row.split("\\|", -1);
            assertThat(cells).hasSize(7);
            assertThat(cells[4]).contains(denialName, callerName, gateName);
            assertThat(cells[5]).contains("DIRECT DENIAL + METHOD-SPECIFIC CALLER GATE");
        }

        String evidence = rows.stream()
            .filter(line -> line.startsWith("| " + tick + "EVID-069" + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-069"));
        assertThat(evidence).contains(denialName, callerName, gateName);
        String inventoryText = Files.readString(inventory);
        String component = inventoryText.lines()
            .filter(line -> line.startsWith("| PlatformSupportServiceImpl |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing PlatformSupportServiceImpl"));
        assertThat(component).contains(denialName, callerName, gateName);
    }


    @Test
    void discountPolicyMethodsPairDirectDenialsWithTenantWideControllerCaller() throws Exception {
        String gateName = "ServiceBoundaryMethodInventoryTest#discountPolicyMethodsPairDirectDenialsWithTenantWideControllerCaller";
        String callerName = "DiscountPolicyTrustedCallerInventoryTest#discountPolicyMethodsRemainExclusiveToAuthenticatedPosController";
        String persistedName = "RuntimeAuthorizationPersistedRoleTest#persistedDiscountPolicySelectorsStayTenantWideAcrossBranchesAndTenants";

        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path productionRoot = repositoryRoot.resolve("backend/src/main/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");

        String directSource = Files.readString(testRoot.resolve(
            "com/saumya/pos/catalog/DiscountPolicyServiceAuthorizationBoundaryTest.java"));
        String maximumDenial = referencedTestBody(directSource,
            "maximumRequiresPosViewBeforeReadingPolicy");
        String configureDenial = referencedTestBody(directSource,
            "configureRequiresDiscountOverrideBeforePricingOrPersistence");
        String saleDiscountTestSource = Files.readString(testRoot.resolve(
            "com/saumya/pos/SaleDiscountServiceTest.java"));
        String missingApplyGrant = referencedTestBody(saleDiscountTestSource,
            "missingPermissionDeniesAppliedDiscountBeforeTenantPolicyRead");
        String mismatchedVendor = referencedTestBody(saleDiscountTestSource,
            "vendorTenantMismatchIsRejectedBeforeTenantPolicyRead");
        String customerActor = referencedTestBody(saleDiscountTestSource,
            "customerActorWithForgedDiscountGrantIsRejectedBeforeTenantPolicyRead");
        assertThat(missingApplyGrant).isNotNull().contains("service.calculate(", "policyReads).isZero()");
        assertThat(mismatchedVendor).isNotNull().contains("service.calculate(", "policyReads).isZero()");
        assertThat(customerActor).isNotNull().contains("service.calculate(", "policyReads).isZero()");

        String tenantDenial = referencedTestBody(directSource,
            "bothEntryPointsRejectTenantSubstitutionBeforeRepositoryOrPricingAccess");
        assertThat(maximumDenial).isNotNull().contains(
            "service.maximum(7L)", "assertForbidden(", "verifyNoInteractions(policies, pricing)");
        assertThat(configureDenial).isNotNull().contains(
            "service.configure(7L", "assertForbidden(", "verifyNoInteractions(policies, pricing)");
        assertThat(tenantDenial).isNotNull().contains(
            "service.maximum(8L)", "service.configure(8L", "assertForbidden(",
            "verifyNoInteractions(policies, pricing)");

        String callerSource = Files.readString(testRoot.resolve(
            "com/saumya/pos/catalog/DiscountPolicyTrustedCallerInventoryTest.java"));
        String callerBody = referencedTestBody(callerSource,
            "discountPolicyMethodsRemainExclusiveToAuthenticatedPosController");
        assertThat(callerBody).isNotNull().contains(
            "policies\\\\s*", "DiscountPolicyController.java", "SaleDiscountService.java", "policy.maximum(tenant)", "POS_DISCOUNT_APPLY",
            "assertConsumers(DiscountPolicyService.class, DiscountPolicyController.class, SaleDiscountService.class)",
            "@RequestMapping(\\\"/api/v1/vendor/pos/discount-policy\\\")",
            "@PreAuthorize(\\\"hasAuthority('POS_VIEW')\\\")",
            "@PreAuthorize(\\\"hasAuthority('POS_DISCOUNT_OVERRIDE')\\\")",
            "policies.maximum(retail.scope().tenant())",
            "policies.configure(scope.tenant(), request.maximumPercent())",
            "retail.draftAudit(",
            "pricing.percent(maximum)",
            "policies.saveAndFlush");

        String service = Files.readString(productionRoot.resolve(
            "com/saumya/pos/catalog/DiscountPolicyService.java"));
        String controller = Files.readString(productionRoot.resolve(
            "com/saumya/pos/marketplace/DiscountPolicyController.java"));
        int maximumStart = service.indexOf("public BigDecimal maximum(");
        int configureStart = service.indexOf("public void configure(");
        assertThat(maximumStart).isGreaterThanOrEqualTo(0);
        assertThat(configureStart).isGreaterThan(maximumStart);
        String maximumBody = service.substring(maximumStart, configureStart);
        String configureBody = service.substring(configureStart);
        assertThat(maximumBody.indexOf("c.requirePermission(\"POS_VIEW\")"))
            .isLessThan(maximumBody.indexOf("policies.findById(tenant)"));
        assertThat(maximumBody.indexOf("if(c.tenantId()!=tenant)"))
            .isLessThan(maximumBody.indexOf("policies.findById(tenant)"));
        assertThat(configureBody.indexOf("c.requirePermission(\"POS_DISCOUNT_OVERRIDE\")"))
            .isLessThan(configureBody.indexOf("pricing.percent(maximum)"));
        assertThat(configureBody.indexOf("if(c.tenantId()!=tenant)"))
            .isLessThan(configureBody.indexOf("policies.saveAndFlush"));

        assertThat(controller).contains(
            "@RequestMapping(\"/api/v1/vendor/pos/discount-policy\")",
            "@PreAuthorize(\"hasAuthority('POS_VIEW')\")",
            "policies.maximum(retail.scope().tenant())",
            "@PreAuthorize(\"hasAuthority('POS_DISCOUNT_OVERRIDE')\")",
            "policies.configure(scope.tenant(), request.maximumPercent())");
        assertThat(controller.indexOf("policies.configure("))
            .isLessThan(controller.indexOf("retail.draftAudit("));

        String persistedSource = Files.readString(testRoot.resolve(
            "com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java"));
        String persistedSelectors = referencedTestBody(persistedSource,
            "persistedDiscountPolicySelectorsStayTenantWideAcrossBranchesAndTenants");
        assertThat(persistedSelectors).isNotNull().contains(
            "/api/v1/vendor/pos/discount-policy",
            "X-Tenant-ID", "X-Branch-ID",
            "maximumPercent",
            "91001", "91002", "91003",
            "isEqualByComparingTo(\"12.31\")",
            "isEqualByComparingTo(\"27.64\")",
            "status().isForbidden()",
            "catalog_discount_policy",
            "pos_audit");

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String tick = String.valueOf((char)96);
        for (String method : List.of("DiscountPolicyService#maximum", "DiscountPolicyService#configure")) {
            String row = rows.subList(start, end).stream()
                .filter(line -> line.startsWith("| " + tick + method + tick + " |"))
                .findFirst().orElseThrow(() -> new AssertionError("Missing method row " + method));
            String[] cells = row.split("\\|", -1);
            assertThat(cells).hasSize(7);
            assertThat(cells[4]).contains(callerName, gateName);
            if (method.endsWith("#maximum")) assertThat(cells[4]).contains(persistedName);
            if (method.endsWith("#maximum")) {
                assertThat(cells[5]).contains("DIRECT DENIAL + DELEGATED SALE-READ CALLER GATE");
            } else {
                assertThat(cells[5]).contains("DIRECT DENIAL + CONTROLLER-ONLY CALLER GATE");
            }
        }

        String evidence = rows.stream()
            .filter(line -> line.startsWith("| " + tick + "EVID-015" + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-015"));
        assertThat(evidence).contains(callerName, gateName, persistedName);
        String inventoryText = Files.readString(inventory);
        String component = inventoryText.lines()
            .filter(line -> line.startsWith("| DiscountPolicyService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing DiscountPolicyService"));
        assertThat(component).contains(callerName, gateName, persistedName);
    }


    @Test
    void vendorWorkspaceDisplayMethodHasOnlyAuthenticatedAccountProjectionCaller() throws Exception {
        String gateName = "ServiceBoundaryMethodInventoryTest#vendorWorkspaceDisplayMethodHasOnlyAuthenticatedAccountProjectionCaller";
        String callerName = "VendorWorkspaceDisplayServiceTest#displayPortHasOnlyTheAuthenticatedAccountPresentationConsumer";
        String customerDenialName = "VendorWorkspaceDisplayServiceTest#deniesCustomerActorBeforeBranchOrTenantDisplayLookups";
        String positiveName = "VendorWorkspaceDisplayServiceTest#resolvesDisplayNamesThroughOwningModuleBoundaries";
        String missingBranchName = "VendorWorkspaceDisplayServiceTest#returnsNoDisplayWhenTheBranchDoesNotBelongToTheAuthenticatedTenant";

        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path productionRoot = repositoryRoot.resolve("backend/src/main/java");
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");

        String directSource = Files.readString(testRoot.resolve(
            "com/saumya/pos/retail/VendorWorkspaceDisplayServiceTest.java"));
        String callerBody = referencedTestBody(directSource,
            "displayPortHasOnlyTheAuthenticatedAccountPresentationConsumer");
        String deniedBody = referencedTestBody(directSource,
            "deniesCustomerActorBeforeBranchOrTenantDisplayLookups");
        String positiveBody = referencedTestBody(directSource,
            "resolvesDisplayNamesThroughOwningModuleBoundaries");
        String missingBranchBody = referencedTestBody(directSource,
            "returnsNoDisplayWhenTheBranchDoesNotBelongToTheAuthenticatedTenant");

        assertThat(callerBody).isNotNull().contains(
            "assertThat(consumers).containsExactly(AuthenticationService.class.getName())",
            "Pattern.compile",
            "workspaceDisplay",
            "com/saumya/pos/identity/AuthenticationService.java");
        assertThat(deniedBody).isNotNull().contains(
            "service::display",
            "isEqualTo(403)",
            "verifyNoInteractions(branches, tenants)");
        assertThat(positiveBody).isNotNull().contains(
            "service.display()",
            "findByTenantAndId(31L, 41L)",
            "tenants).get(31L)",
            "verifyNoMoreInteractions(authorization, branches, tenants, branch)");
        assertThat(missingBranchBody).isNotNull().contains(
            "service.display()",
            "findByTenantAndId(31L, 99L)",
            "verifyNoInteractions(tenants)");

        String displayService = Files.readString(productionRoot.resolve(
            "com/saumya/pos/retail/VendorWorkspaceDisplayService.java"));
        String authenticationService = Files.readString(productionRoot.resolve(
            "com/saumya/pos/identity/AuthenticationService.java"));
        assertThat(displayService).contains(
            "@Service",
            "ctx.requireVendorMembership();",
            "branches.findByTenantAndId(tenant, branchId)",
            "tenants.get(tenant).name()");
        int membershipGuard = displayService.indexOf("ctx.requireVendorMembership();");
        int branchRead = displayService.indexOf("branches.findByTenantAndId(tenant, branchId)");
        int tenantRead = displayService.indexOf("tenants.get(tenant).name()");
        assertThat(membershipGuard).isGreaterThanOrEqualTo(0);
        assertThat(branchRead).isGreaterThan(membershipGuard);
        assertThat(tenantRead).isGreaterThan(branchRead);

        int meStart = authenticationService.indexOf("public Account me(String username)");
        int accountResolve = authenticationService.indexOf(
            "Account current=account(username,true,ActorType.valueOf(details.actorType()),details.tenantId())",
            meStart);
        int membershipRevalidation = authenticationService.indexOf(
            "if(!Objects.equals(current.membershipId(),details.membershipId()))", meStart);
        int displayCall = authenticationService.indexOf("return workspaceDisplay.display()", meStart);
        assertThat(meStart).isGreaterThanOrEqualTo(0);
        assertThat(accountResolve).isGreaterThan(meStart);
        assertThat(membershipRevalidation).isGreaterThan(accountResolve);
        assertThat(displayCall).isGreaterThan(membershipRevalidation);
        assertThat(authenticationService.substring(membershipRevalidation, displayCall))
            .contains("current.actorType()!=ActorType.VENDOR", "current.tenantId()==null", "current.branchId()==null");

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String tick = String.valueOf((char) 96);
        String method = "VendorWorkspaceDisplayService#display";
        String row = rows.subList(start, end).stream()
            .filter(line -> line.startsWith("| " + tick + method + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing method row " + method));
        String[] cells = row.split("\\|", -1);
        assertThat(cells).hasSize(7);
        assertThat(cells[4]).contains(
            callerName, customerDenialName, positiveName, missingBranchName, gateName);
        assertThat(cells[5]).contains(
            "TRUSTED PRESENTATION ADAPTER + METHOD-SPECIFIC CALLER/DENIAL GATE");

        String evidence = rows.stream()
            .filter(line -> line.startsWith("| " + tick + "EVID-072" + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-072"));
        assertThat(evidence).contains(
            callerName, customerDenialName, positiveName, missingBranchName, gateName);

        String inventoryText = Files.readString(inventory);
        String component = inventoryText.lines()
            .filter(line -> line.startsWith("| VendorWorkspaceDisplayService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing VendorWorkspaceDisplayService"));
        assertThat(component).contains(
            callerName, customerDenialName, positiveName, missingBranchName, gateName);
    }


    @Test
    void posTerminalPaymentVerifierRemainsBehindAuthorizedPaymentReconciliation() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path productionRoot = repositoryRoot.resolve("backend/src/main/java");
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        Path checkoutFile = productionRoot.resolve(
            "com/saumya/pos/checkout/PaymentCheckoutService.java");
        Path verifierFile = productionRoot.resolve(
            "com/saumya/pos/checkout/PosTerminalPaymentVerifier.java");
        Path verifierTestFile = testRoot.resolve(
            "com/saumya/pos/checkout/PosTerminalPaymentVerifierTest.java");
        assertThat(checkoutFile).isRegularFile();
        assertThat(verifierFile).isRegularFile();
        assertThat(verifierTestFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        Set<String> callers = new TreeSet<>();
        var call = java.util.regex.Pattern.compile("\\bterminalVerifier\\s*\\.\\s*verify\\s*\\(");
        try (var sources = Files.walk(productionRoot)) {
            for (Path source : sources.filter(Files::isRegularFile)
                    .filter(file -> file.toString().endsWith(".java")).toList()) {
                if (call.matcher(Files.readString(source)).find()) {
                    callers.add(repositoryRoot.relativize(source).toString().replace((char)92, '/'));
                }
            }
        }
        assertThat(callers).containsExactly(
            "backend/src/main/java/com/saumya/pos/checkout/PaymentCheckoutService.java");

        String checkout = Files.readString(checkoutFile);
        int reconcileStart = checkout.indexOf("public View reconcileProvider(");
        int reconcileEnd = checkout.indexOf("private DraftOrder supervisorOrder(", reconcileStart);
        assertThat(reconcileStart).isGreaterThanOrEqualTo(0);
        assertThat(reconcileEnd).isGreaterThan(reconcileStart);
        assertInSourceOrder(checkout.substring(reconcileStart, reconcileEnd),
            "The terminal verifier can be reached only after the POS tender operation grant and exact order scope",
            "retail.authorize(scope, username, \"POS_VIEW\", \"POS_TENDER_EXTERNAL_RECORD\")",
            "var order = owned(username, id, false);",
            "var attempt = tenders(order)",
            "terminalVerifier.verify(attempt, id)");

        String verifier = Files.readString(verifierFile);
        assertThat(verifier).contains(
            "@Service",
            "public PosTerminalPaymentGateway.Status verify(PaymentAttempt attempt, String orderId)",
            "String reference = attempt.reference();",
            "reference == null || reference.isBlank()",
            "gateway.query(new PosTerminalPaymentGateway.StatusRequest(",
            "String providerKey = gateway.providerKey();",
            "providerKey == null || providerKey.isBlank()",
            "providerKey.equals(status.providerKey())",
            "orderId.equals(status.orderId())",
            "attempt.id().equals(status.attemptId())",
            "attempt.amount().compareTo(status.amount()) != 0",
            "status.evidenceReference() == null || status.evidenceReference().isBlank()");
        assertInSourceOrder(verifier,
            "if (attempt == null || !attempt.terminal() || !attempt.unresolved())",
            "String reference = attempt.reference();",
            "if (reference == null || reference.isBlank())",
            "var gateway = gateways.orderedStream().findFirst().orElseThrow",
            "String providerKey = gateway.providerKey();",
            "providerKey == null || providerKey.isBlank()",
            "gateway.query(new PosTerminalPaymentGateway.StatusRequest("
        );
        String verifierTests = Files.readString(verifierTestFile);
        assertThat(verifierTests).contains(
            "matchingProviderStatusMustBindMerchantOrderAttemptAmountCurrencyReferenceAndEvidence",
            "mismatchedProviderStatusIsRejectedWithoutReturningConfirmation",
            "nonTerminalOrResolvedAttemptIsRejectedBeforeProviderLookup",
            "missingProviderAndMissingReferenceFailClosed");

        List<String> rows = Files.readAllLines(matrix);
        String tick = String.valueOf((char)96);
        String method = "PosTerminalPaymentVerifier#verify";
        String row = rows.stream().filter(line -> line.startsWith("| " + tick + method + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing " + method + " crosswalk row"));
        String[] cells = row.split("\\|", -1);
        assertThat(cells).hasSize(7);
        assertThat(cells[4]).contains(
            "PosTerminalPaymentVerifierTest#matchingProviderStatusMustBindMerchantOrderAttemptAmountCurrencyReferenceAndEvidence",
            "PosTerminalPaymentVerifierTest#mismatchedProviderStatusIsRejectedWithoutReturningConfirmation",
            "ServiceBoundaryMethodInventoryTest#posTerminalPaymentVerifierRemainsBehindAuthorizedPaymentReconciliation");
        assertThat(cells[5]).contains("TRUSTED INTERNAL PORT");
    }

    @Test
    void refundHistoryAndReturnQueueMethodsProveEachPermissionIndependently() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        Path refundFile = testRoot.resolve("com/saumya/pos/RefundHistoryServiceTest.java");
        Path queueFile = testRoot.resolve("com/saumya/pos/ReturnQueueServiceTest.java");
        assertThat(refundFile).isRegularFile();
        assertThat(queueFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String refundSource = Files.readString(refundFile);
        String queueSource = Files.readString(queueFile);
        String refundDenial = referencedTestBody(refundSource,
            "eachRequiredRefundHistoryPermissionIsIndependentlyMandatoryBeforeRepositoryRead");
        String queueDenial = referencedTestBody(queueSource,
            "eachRequiredReturnQueuePermissionIsIndependentlyMandatoryBeforeRepositoryRead");

        assertThat(refundDenial).contains(
            "List.of(\"POS_VIEW\",\"POS_REFUND_VIEW\")",
            "service.history(", "missingPermissions=Set.of(missing)",
            "e.getStatusCode().value()).isEqualTo(403)",
            "reads).isZero()", "assignedScopeChecks).isZero()");
        assertThat(queueDenial).contains(
            "List.of(\"POS_VIEW\",\"POS_RETURN_VIEW\")",
            "service.queue(", "missingPermissions=Set.of(missing)",
            "e.getStatusCode().value()).isEqualTo(403)",
            "reads).isZero()", "assignedScopeChecks).isZero()");

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String tick = String.valueOf((char) 96);
        String refundRow = rows.subList(start, end).stream()
            .filter(line -> line.startsWith("| " + tick + "RefundHistoryService#history" + tick))
            .findFirst().orElseThrow(() -> new AssertionError("Missing RefundHistoryService#history row"));
        String queueRow = rows.subList(start, end).stream()
            .filter(line -> line.startsWith("| " + tick + "ReturnQueueService#queue" + tick))
            .findFirst().orElseThrow(() -> new AssertionError("Missing ReturnQueueService#queue row"));
        assertThat(refundRow).contains(
            "RefundHistoryServiceTest#eachRequiredRefundHistoryPermissionIsIndependentlyMandatoryBeforeRepositoryRead");
        assertThat(queueRow).contains(
            "ReturnQueueServiceTest#eachRequiredReturnQueuePermissionIsIndependentlyMandatoryBeforeRepositoryRead");

        List<String> inventoryLines = Files.readAllLines(inventory);
        String refundComponent = inventoryLines.stream()
            .filter(line -> line.startsWith("| RefundHistoryService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing RefundHistoryService inventory row"));
        String queueComponent = inventoryLines.stream()
            .filter(line -> line.startsWith("| ReturnQueueService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing ReturnQueueService inventory row"));
        assertThat(refundComponent).contains(
            "RefundHistoryServiceTest#eachRequiredRefundHistoryPermissionIsIndependentlyMandatoryBeforeRepositoryRead");
        assertThat(queueComponent).contains(
            "ReturnQueueServiceTest#eachRequiredReturnQueuePermissionIsIndependentlyMandatoryBeforeRepositoryRead");
        assertThat(rows).anyMatch(line -> line.startsWith("| " + tick + "EVID-078" + tick)
            && line.contains("RefundHistoryServiceTest#eachRequiredRefundHistoryPermissionIsIndependentlyMandatoryBeforeRepositoryRead"));
        assertThat(rows).anyMatch(line -> line.startsWith("| " + tick + "EVID-081" + tick)
            && line.contains("ReturnQueueServiceTest#eachRequiredReturnQueuePermissionIsIndependentlyMandatoryBeforeRepositoryRead"));
    }



    @Test
    void returnAuditAndRefundReportMethodsProveEachPermissionIndependently() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        Path auditFile = testRoot.resolve("com/saumya/pos/ReturnAuditServiceTest.java");
        Path reportFile = testRoot.resolve("com/saumya/pos/RefundReportServiceTest.java");
        assertThat(auditFile).isRegularFile();
        assertThat(reportFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String auditSource = Files.readString(auditFile);
        String reportSource = Files.readString(reportFile);
        String auditDenial = referencedTestBody(auditSource,
            "eachRequiredReturnAuditPermissionIsIndependentlyMandatoryBeforeCaseOrEventRead");
        String reportDenial = referencedTestBody(reportSource,
            "eachRequiredRefundReportPermissionIsIndependentlyMandatoryBeforeAggregateReads");

        assertThat(auditDenial).contains(
            "List.of(\"POS_VIEW\",\"POS_RETURN_VIEW\",\"POS_RETURN_AUDIT_VIEW\")",
            "service.history(", "missingPermissions=Set.of(missing)",
            "e.getStatusCode().value()).isEqualTo(403)",
            "caseReads).isZero()", "eventReads).isZero()", "assignedScopeChecks).isZero()");
        assertThat(reportDenial).contains(
            "List.of(\"POS_VIEW\",\"POS_REPORT_VIEW\",\"POS_REFUND_VIEW\")",
            "service.report(", "missingPermissions=Set.of(missing)",
            "e.getStatusCode().value()).isEqualTo(403)",
            "reads).isZero()", "assignedScopeChecks).isZero()");

        List<String> rows = Files.readAllLines(matrix);
        int start = rows.indexOf("## 5. Method-level evidence crosswalk");
        int end = rows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String tick = String.valueOf((char) 96);
        String auditRow = rows.subList(start, end).stream()
            .filter(line -> line.startsWith("| " + tick + "ReturnAuditService#history" + tick))
            .findFirst().orElseThrow(() -> new AssertionError("Missing ReturnAuditService#history row"));
        String reportRow = rows.subList(start, end).stream()
            .filter(line -> line.startsWith("| " + tick + "RefundReportService#report" + tick))
            .findFirst().orElseThrow(() -> new AssertionError("Missing RefundReportService#report row"));
        assertThat(auditRow).contains(
            "ReturnAuditServiceTest#eachRequiredReturnAuditPermissionIsIndependentlyMandatoryBeforeCaseOrEventRead");
        assertThat(reportRow).contains(
            "RefundReportServiceTest#eachRequiredRefundReportPermissionIsIndependentlyMandatoryBeforeAggregateReads");

        List<String> inventoryLines = Files.readAllLines(inventory);
        String auditComponent = inventoryLines.stream()
            .filter(line -> line.startsWith("| ReturnAuditService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing ReturnAuditService inventory row"));
        String reportComponent = inventoryLines.stream()
            .filter(line -> line.startsWith("| RefundReportService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing RefundReportService inventory row"));
        assertThat(auditComponent).contains(
            "ReturnAuditServiceTest#eachRequiredReturnAuditPermissionIsIndependentlyMandatoryBeforeCaseOrEventRead");
        assertThat(reportComponent).contains(
            "RefundReportServiceTest#eachRequiredRefundReportPermissionIsIndependentlyMandatoryBeforeAggregateReads");
        assertThat(rows).anyMatch(line -> line.startsWith("| " + tick + "EVID-080" + tick)
            && line.contains("ReturnAuditServiceTest#eachRequiredReturnAuditPermissionIsIndependentlyMandatoryBeforeCaseOrEventRead"));
        assertThat(rows).anyMatch(line -> line.startsWith("| " + tick + "EVID-079" + tick)
            && line.contains("RefundReportServiceTest#eachRequiredRefundReportPermissionIsIndependentlyMandatoryBeforeAggregateReads"));
    }



    @Test
    void promotionHistoryMethodPairsIndependentGrantsWithActorDenialAndNoReads() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path boundaryFile = testRoot.resolve(
            "com/saumya/pos/catalog/PromotionHistoryServiceAuthorizationBoundaryTest.java");
        Path serviceFile = repositoryRoot.resolve(
            "backend/src/main/java/com/saumya/pos/catalog/PromotionHistoryService.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(boundaryFile).isRegularFile();
        assertThat(serviceFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String boundary = Files.readString(boundaryFile);
        String independent = referencedTestBody(boundary,
            "everyRequiredPromotionHistoryPermissionIsIndependentlyMandatoryBeforeProductOrAuditQueries");
        String customer = referencedTestBody(boundary,
            "customerActorWithForgedPromotionReadGrantsIsDeniedBeforeProductOrAuditQueries");
        assertThat(independent).contains(
            "List<String> requiredPermissions = List.of(",
            "\"POS_VIEW\", \"CATALOG_PROMOTION_MANAGE\", \"POS_DISCOUNT_APPROVE\"",
            "grants.remove(missingPermission)",
            "service.history(7L, 101L, 0, 20)",
            "verifyNoInteractions(products, audit)");
        assertThat(customer).contains(
            "customer@example.test",
            "POS_VIEW", "CATALOG_PROMOTION_MANAGE", "POS_DISCOUNT_APPROVE",
            "service.history(7L, 101L, 0, 20)",
            "verifyNoInteractions(products, audit)");

        String implementation = Files.readString(serviceFile);
        int method = implementation.indexOf("public History history(");
        int guard = implementation.indexOf("context.requirePermissions(", method);
        int productRead = implementation.indexOf("products.findByTenantIdAndId(tenant,product)", method);
        int auditRead = implementation.indexOf("audit.history(tenant,product,PageRequest.of(tenant,product", method);
        if (auditRead < 0) auditRead = implementation.indexOf("audit.history(tenant,product,PageRequest.of(page,size))", method);
        assertThat(method).isGreaterThanOrEqualTo(0);
        assertThat(guard).isGreaterThan(method);
        assertThat(productRead).isGreaterThan(guard);
        assertThat(auditRead).isGreaterThan(productRead);
        assertThat(implementation).contains(
            "@PreAuthorize(\"hasAuthority('POS_VIEW') and hasAuthority('CATALOG_PROMOTION_MANAGE') and hasAuthority('POS_DISCOUNT_APPROVE')\")");

        List<String> matrixRows = Files.readAllLines(matrix);
        int start = matrixRows.indexOf("## 5. Method-level evidence crosswalk");
        int end = matrixRows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String tick = String.valueOf((char) 96);
        String methodRow = matrixRows.subList(start, end).stream()
            .filter(line -> line.startsWith("| " + tick + "PromotionHistoryService#history" + tick))
            .findFirst().orElseThrow(() -> new AssertionError("Missing PromotionHistoryService#history row"));
        String gateAnchor = "ServiceBoundaryMethodInventoryTest#promotionHistoryMethodPairsIndependentGrantsWithActorDenialAndNoReads";
        assertThat(methodRow).contains(
            "PromotionHistoryServiceAuthorizationBoundaryTest#everyRequiredPromotionHistoryPermissionIsIndependentlyMandatoryBeforeProductOrAuditQueries",
            "PromotionHistoryServiceAuthorizationBoundaryTest#customerActorWithForgedPromotionReadGrantsIsDeniedBeforeProductOrAuditQueries",
            gateAnchor,
            "INDEPENDENT GRANT");
        String evidenceRow = matrixRows.stream()
            .filter(line -> line.startsWith("| " + tick + "EVID-019" + tick))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-019 evidence row"));
        assertThat(evidenceRow).contains(
            "PromotionHistoryServiceAuthorizationBoundaryTest#everyRequiredPromotionHistoryPermissionIsIndependentlyMandatoryBeforeProductOrAuditQueries",
            "PromotionHistoryServiceAuthorizationBoundaryTest#customerActorWithForgedPromotionReadGrantsIsDeniedBeforeProductOrAuditQueries",
            gateAnchor);

        String inventoryRow = Files.readAllLines(inventory).stream()
            .filter(line -> line.startsWith("| PromotionHistoryService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing PromotionHistoryService inventory row"));
        assertThat(inventoryRow).contains(
            "PromotionHistoryServiceAuthorizationBoundaryTest#everyRequiredPromotionHistoryPermissionIsIndependentlyMandatoryBeforeProductOrAuditQueries",
            "PromotionHistoryServiceAuthorizationBoundaryTest#customerActorWithForgedPromotionReadGrantsIsDeniedBeforeProductOrAuditQueries",
            gateAnchor);
    }


    @Test
    void checkoutReceiptReprintRequiresEachOperationGrantBeforeReadsAndAudit() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path boundaryFile = testRoot.resolve(
            "com/saumya/pos/checkout/CheckoutReceiptServiceAuthorizationBoundaryTest.java");
        Path serviceFile = repositoryRoot.resolve(
            "backend/src/main/java/com/saumya/pos/checkout/CheckoutReceiptService.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(boundaryFile).isRegularFile();
        assertThat(serviceFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String boundary = Files.readString(boundaryFile);
        String independent = referencedTestBody(boundary,
            "reprintRequiresEachReceiptGrantIndependentlyBeforeAnyReceiptReadOrAuditWrite");
        assertThat(independent).contains(
            "java.util.List.of(",
            "\"POS_RECEIPT_VIEW\", \"POS_RECEIPT_REPRINT\"",
            "effectiveGrants.remove(missingPermission)",
            "fixture.service().reprint(SCOPE, \"receipt-001\", \"Requested copy\")",
            "verifyNoReceiptCollaboratorInteractions(fixture)",
            "requireAssignedRegisterScope",
            "draftAudit");

        String implementation = Files.readString(serviceFile);
        int method = implementation.indexOf("public Map<String,Object> reprint(");
        int authorize = implementation.indexOf(
            "retail.authorize(current,current.cashier(),\"POS_RECEIPT_VIEW\",\"POS_RECEIPT_REPRINT\")", method);
        int register = implementation.indexOf(
            "retail.requireAssignedRegisterScope(current,\"POS_RECEIPT_REPRINT\")", method);
        int receiptRead = implementation.indexOf("var receipt=receipt(current,id)", method);
        int auditWrite = implementation.indexOf(
            "retail.draftAudit(current,\"RECEIPT_REPRINT\",id,new PosService.DraftAuditEvidence(reason))", method);
        assertThat(method).isGreaterThanOrEqualTo(0);
        assertThat(authorize).isGreaterThan(method);
        assertThat(register).isGreaterThan(authorize);
        assertThat(receiptRead).isGreaterThan(register);
        assertThat(auditWrite).isGreaterThan(receiptRead);
        assertThat(implementation).contains(
            "@PreAuthorize(\"hasAuthority('POS_RECEIPT_VIEW') and hasAuthority('POS_RECEIPT_REPRINT')\")");

        List<String> matrixRows = Files.readAllLines(matrix);
        int start = matrixRows.indexOf("## 5. Method-level evidence crosswalk");
        int end = matrixRows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String tick = String.valueOf((char) 96);
        String methodRow = matrixRows.subList(start, end).stream()
            .filter(line -> line.startsWith("| " + tick + "CheckoutReceiptService#reprint" + tick))
            .findFirst().orElseThrow(() -> new AssertionError("Missing CheckoutReceiptService#reprint row"));
        String grantTest =
            "CheckoutReceiptServiceAuthorizationBoundaryTest#reprintRequiresEachReceiptGrantIndependentlyBeforeAnyReceiptReadOrAuditWrite";
        String gateAnchor =
            "ServiceBoundaryMethodInventoryTest#checkoutReceiptReprintRequiresEachOperationGrantBeforeReadsAndAudit";
        assertThat(methodRow).contains(grantTest, gateAnchor, "INDEPENDENT GRANT");
        String evidenceRow = matrixRows.stream()
            .filter(line -> line.startsWith("| " + tick + "EVID-022" + tick))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-022 evidence row"));
        assertThat(evidenceRow).contains(grantTest, gateAnchor);
        String inventoryRow = Files.readAllLines(inventory).stream()
            .filter(line -> line.startsWith("| CheckoutReceiptService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing CheckoutReceiptService inventory row"));
        assertThat(inventoryRow).contains(grantTest, gateAnchor);
    }


    @Test
    void persistedProcurementReceiptActorsProveBothRequiredGrantsIndependently() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path persistedFile = testRoot.resolve(
            "com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java");
        Path runtimeMatrix = repositoryRoot.resolve(
            "backend/src/test/resources/runtime-authorization-matrix.json");
        Path gapMatrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(persistedFile).isRegularFile();
        assertThat(runtimeMatrix).isRegularFile();
        assertThat(gapMatrix).isRegularFile();

        String source = Files.readString(persistedFile);
        String body = referencedTestBody(source,
            "persistedSupplierAndPurchaseOrderSelectorsRespectTenantBranchAndRoleOperations");
        assertThat(body).contains(
            "new java.util.HashSet<>(inventoryManagerGrants)",
            "withoutPurchaseOrderReceive.remove(\"PURCHASE_ORDER_RECEIVE\")",
            "withoutInventoryReceive.remove(\"INVENTORY_RECEIVE\")",
            "procurementWithoutPoReceive",
            "procurementWithoutInventoryReceive",
            "X-Tenant-ID", "X-Branch-ID",
            "status().isForbidden()",
            "purchase_order_receipt_allocations",
            "purchase_order_audit_events",
            "Missing one half of procurement receive grant pair");

        String scenarios = Files.readString(runtimeMatrix);
        assertThat(scenarios).contains(
            "PROCUREMENT_WITHOUT_PO_RECEIVE",
            "PROCUREMENT_WITHOUT_INVENTORY_RECEIVE",
            "GAP01-PROC-PO-RECEIVE-MISSING-PO-RECEIVE-GRANT",
            "GAP01-PROC-PO-RECEIVE-MISSING-INVENTORY-RECEIVE-GRANT");

        List<String> rows = Files.readAllLines(gapMatrix);
        String tick = String.valueOf((char)96);
        String evidenceRow = rows.stream()
            .filter(line -> line.startsWith("| " + tick + "EVID-092" + tick))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-092"));
        String firstScenario = "GAP01-PROC-PO-RECEIVE-MISSING-PO-RECEIVE-GRANT";
        String secondScenario = "GAP01-PROC-PO-RECEIVE-MISSING-INVENTORY-RECEIVE-GRANT";
        String persistedTest =
            "RuntimeAuthorizationPersistedRoleTest#persistedSupplierAndPurchaseOrderSelectorsRespectTenantBranchAndRoleOperations";
        assertThat(evidenceRow).contains(persistedTest);
        assertThat(rows).anyMatch(line -> line.startsWith("| 72 |") && line.contains(firstScenario));
        assertThat(rows).anyMatch(line -> line.startsWith("| 73 |") && line.contains(secondScenario));

        String inventoryRow = Files.readAllLines(inventory).stream()
            .filter(line -> line.startsWith("| ProcurementService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing ProcurementService inventory row"));
        assertThat(inventoryRow).contains(persistedTest);
    }


    @Test
    void procurementServicePackageMethodsPairExactDenialAndPermissionConjunctionEvidence() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path boundaryFile = testRoot.resolve(
            "com/saumya/pos/procurement/ProcurementServiceAuthorizationBoundaryTest.java");
        Path serviceFile = repositoryRoot.resolve(
            "backend/src/main/java/com/saumya/pos/procurement/ProcurementService.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(boundaryFile).isRegularFile();
        assertThat(serviceFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        List<String> operations = List.of(
            "suppliers", "supplier", "createSupplier", "updateSupplier", "setSupplierStatus",
            "supplierProducts", "mapSupplierProduct", "supplierAuditHistory",
            "purchaseOrders", "purchaseOrder", "createPurchaseOrder", "updatePurchaseOrder",
            "submitPurchaseOrder", "approvePurchaseOrder", "markPurchaseOrderOrdered",
            "cancelPurchaseOrder", "receivePurchaseOrder");
        String implementation = Files.readString(serviceFile);
        assertThat(implementation).contains("@Service", "class ProcurementService");
        assertThat(java.util.regex.Pattern.compile("(?m)^\\s{4}public\\s+")
            .matcher(implementation).find())
            .as("ProcurementService remains package-private; its operations are not public API")
            .isFalse();
        for (String operation : operations) {
            var declaration = java.util.regex.Pattern.compile(
                "(?m)^ {4}(?!(?:private|public|protected)\\s)[A-Za-z_$][\\w.$<>?,\\[\\] ]*\\s+"
                    + java.util.regex.Pattern.quote(operation) + "\\s*\\(").matcher(implementation);
            assertThat(declaration.find())
                .as("package-private ProcurementService operation %s remains inventoried", operation)
                .isTrue();
        }

        String boundary = Files.readString(boundaryFile);
        String allOperations = referencedTestBody(boundary,
            "everySupplierAndPurchaseOrderServiceOperationRejectsMissingPersistedGrantBeforeAnyDataPlaneAccess");
        for (String operation : operations) {
            assertThat(allOperations).contains("service." + operation + "(");
        }
        assertThat(allOperations).contains(
            "assertDenied(",
            "verifyNoInteractions(fixture.jdbc(),fixture.catalog(),fixture.receiving(),fixture.pos())");

        String exact403 = referencedTestBody(boundary, "assertDenied");
        assertThat(exact403).contains(
            "ResponseStatusException.class",
            "HttpStatus.FORBIDDEN");
        String noSideEffects = referencedTestBody(boundary, "assertDeniedBeforeCollaborators");
        assertThat(noSideEffects).contains(
            "assertDenied(call)",
            "verifyNoInteractions(fixture.jdbc(),fixture.catalog(),fixture.receiving(),fixture.pos())");

        String independent = referencedTestBody(boundary,
            "supplierAndPurchaseOrderCommandsRequireEveryPersistedPermissionBeforeDataPlaneAccess");
        assertThat(independent).contains(
            "SUPPLIER_VIEW", "SUPPLIER_MANAGE", "PRODUCT_VIEW",
            "PURCHASE_ORDER_CREATE", "PURCHASE_ORDER_UPDATE",
            "PURCHASE_ORDER_RECEIVE", "INVENTORY_RECEIVE",
            "assertDeniedBeforeCollaborators(",
            "supplierProducts(", "mapSupplierProduct(", "createPurchaseOrder(",
            "updatePurchaseOrder(", "receivePurchaseOrder(");

        List<String> rows = Files.readAllLines(matrix);
        String tick = String.valueOf((char) 96);
        String inventoryRow = Files.readAllLines(inventory).stream()
            .filter(line -> line.startsWith("| ProcurementService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing ProcurementService inventory row"));
        String evidenceRow = rows.stream()
            .filter(line -> line.startsWith("| " + tick + "EVID-092" + tick))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-092 evidence row"));
        String gateAnchor =
            "ServiceBoundaryMethodInventoryTest#procurementServicePackageMethodsPairExactDenialAndPermissionConjunctionEvidence";
        assertThat(inventoryRow).contains(gateAnchor);
        assertThat(evidenceRow).contains(
            "ProcurementServiceAuthorizationBoundaryTest#everySupplierAndPurchaseOrderServiceOperationRejectsMissingPersistedGrantBeforeAnyDataPlaneAccess",
            "ProcurementServiceAuthorizationBoundaryTest#supplierAndPurchaseOrderCommandsRequireEveryPersistedPermissionBeforeDataPlaneAccess",
            gateAnchor);
        assertThat(rows).anyMatch(line ->
            line.startsWith("| " + tick + "SVC-092" + tick)
                && line.contains("ProcurementService")
                && line.contains("| 0 | " + tick + "EVID-092" + tick));
    }


    @Test
    void customerAccessResolveAndLockPairActorIdentityAndPersistedOwnerGuards() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path boundaryFile = testRoot.resolve(
            "com/saumya/pos/CustomerAccessAuthorizationBoundaryTest.java");
        Path serviceFile = repositoryRoot.resolve(
            "backend/src/main/java/com/saumya/pos/identity/CustomerAccess.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(boundaryFile).isRegularFile();
        assertThat(serviceFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String boundary = Files.readString(boundaryFile);
        String vendorPlatform = referencedTestBody(boundary,
            "vendorAndPlatformActorsCannotUseCustomerIdentityResolver");
        String dualActor = referencedTestBody(boundary,
            "dualCustomerAndVendorContextCannotCrossActorBoundary");
        String usernameMismatch = referencedTestBody(boundary,
            "customerCannotResolveAnotherUsername");
        String ownerMismatch = referencedTestBody(boundary,
            "customerCannotLockAnotherCustomersProfile");
        String positiveOwner = referencedTestBody(boundary,
            "customerCanResolveAndLockOnlyTheirOwnProfile");
        String missingContext = referencedTestBody(boundary,
            "missingAuthorizationContextRejectsResolveAndLockBeforeCustomerRepositoryAccess");
        String missingProfile = referencedTestBody(boundary,
            "customerWithoutPersistedProfileCannotResolveOrLockBeforeProfileLock");

        assertThat(vendorPlatform).contains(
            "service().resolve(\"buyer\")",
            "service().lock(100L)",
            "verifyNoInteractions");
        assertThat(dualActor).contains(
            "service().resolve(\"dual-actor\")",
            "service().lock(100L)",
            "verifyNoInteractions");
        assertThat(usernameMismatch).contains(
            "service().resolve(\"buyer-b\")",
            "verifyNoInteractions");
        assertThat(ownerMismatch).contains(
            "service().lock(100L)",
            "f.customers()).resolve(\"buyer-b\")",
            "never()).lock(anyLong())");
        assertThat(positiveOwner).contains(
            "service().resolve(\"buyer-a\")",
            "service().lock(100L)",
            "customers()).lock(100L)");
        assertThat(missingContext).contains(
            "new CustomerAccess(customers, (AuthorizationContext) null)",
            "service.resolve(\"buyer-a\")",
            "service.lock(100L)",
            "verifyNoInteractions(customers)");
        assertThat(missingProfile).contains(
            "customers().resolve(\"buyer-a\")",
            "Optional.empty()",
            "service().resolve(\"buyer-a\")",
            "service().lock(100L)",
            "verify(f.customers(), never()).lock(anyLong())");

        String implementation = Files.readString(serviceFile);
        int resolveMethod = implementation.indexOf("public long resolve(String username)");
        int resolveActorGuard = implementation.indexOf("requireCustomer(username)", resolveMethod);
        int resolveLookup = implementation.indexOf("customers.resolve(username)", resolveMethod);
        int lockMethod = implementation.indexOf("public void lock(long id)");
        int lockActorGuard = implementation.indexOf("authorization.current()", lockMethod);
        int lockOwnerLookup = implementation.indexOf("customers.resolve(actor.username())", lockMethod);
        int ownerComparison = implementation.indexOf("if(owner!=id)", lockMethod);
        int rowLock = implementation.indexOf("customers.lock(id)", lockMethod);
        assertThat(resolveMethod).isGreaterThanOrEqualTo(0);
        assertThat(resolveActorGuard).isGreaterThan(resolveMethod);
        assertThat(resolveLookup).isGreaterThan(resolveActorGuard);
        assertThat(lockMethod).isGreaterThan(resolveLookup);
        assertThat(lockActorGuard).isGreaterThan(lockMethod);
        assertThat(lockOwnerLookup).isGreaterThan(lockActorGuard);
        assertThat(ownerComparison).isGreaterThan(lockOwnerLookup);
        assertThat(rowLock).isGreaterThan(ownerComparison);
        assertThat(implementation).contains(
            "@Transactional(readOnly=true)",
            "@Transactional(propagation=Propagation.MANDATORY)",
            "if(!actor.isCustomer()||actor.isVendorEmployee()||actor.isPlatformUser()",
            "!Objects.equals(actor.username(),username)");

        List<String> matrixRows = Files.readAllLines(matrix);
        int start = matrixRows.indexOf("## 5. Method-level evidence crosswalk");
        int end = matrixRows.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String tick = String.valueOf((char)96);
        String gateAnchor =
            "ServiceBoundaryMethodInventoryTest#customerAccessResolveAndLockPairActorIdentityAndPersistedOwnerGuards";
        String missingContextAnchor =
            "CustomerAccessAuthorizationBoundaryTest#missingAuthorizationContextRejectsResolveAndLockBeforeCustomerRepositoryAccess";
        String missingProfileAnchor =
            "CustomerAccessAuthorizationBoundaryTest#customerWithoutPersistedProfileCannotResolveOrLockBeforeProfileLock";
        for (String methodName : List.of("resolve","lock")) {
            String key = "CustomerAccess#" + methodName;
            String methodRow = matrixRows.subList(start,end).stream()
                .filter(line -> line.startsWith("| " + tick + key + tick))
                .findFirst().orElseThrow(() -> new AssertionError("Missing " + key + " crosswalk row"));
            assertThat(methodRow).contains(missingContextAnchor,missingProfileAnchor,gateAnchor,
                "DIRECT DENIAL + PERSISTED CUSTOMER IDENTITY");
        }
        String evidenceRow = matrixRows.stream()
            .filter(line -> line.startsWith("| " + tick + "EVID-025" + tick))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-025 evidence row"));
        assertThat(evidenceRow).contains(missingContextAnchor,missingProfileAnchor,gateAnchor);
        String inventoryRow = Files.readAllLines(inventory).stream()
            .filter(line -> line.startsWith("| CustomerAccess |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing CustomerAccess inventory row"));
        assertThat(inventoryRow).contains(missingContextAnchor,missingProfileAnchor,gateAnchor);
    }


    @Test
    void reportExportMethodsPairIndependentGrantsWithPersistedBranchEvidence() throws Exception {
        String gate = "ServiceBoundaryMethodInventoryTest#reportExportMethodsPairIndependentGrantsWithPersistedBranchEvidence";

        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path testRoot = repositoryRoot.resolve("backend/src/test/java");
        Path boundaryFile = testRoot.resolve(
            "com/saumya/pos/reporting/ReportExportServiceAuthorizationBoundaryTest.java");
        Path persistedFile = testRoot.resolve("com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java");
        Path serviceFile = repositoryRoot.resolve(
            "backend/src/main/java/com/saumya/pos/reporting/ReportExportService.java");
        Path controllerFile = repositoryRoot.resolve(
            "backend/src/main/java/com/saumya/pos/reporting/ReportExportController.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        assertThat(boundaryFile).isRegularFile();
        assertThat(persistedFile).isRegularFile();
        assertThat(serviceFile).isRegularFile();
        assertThat(controllerFile).isRegularFile();
        assertThat(matrix).isRegularFile();

        String boundary = Files.readString(boundaryFile);
        String controller = Files.readString(controllerFile);
        String salesDenial = referencedTestBody(boundary,
            "everySalesExportGrantIsRequiredBeforeReportOrAuditAccess");
        String refundDenial = referencedTestBody(boundary,
            "everyCashRefundExportGrantIsRequiredBeforeRefundReportOrAuditAccess");
        String actorDenial = referencedTestBody(boundary,
            "customerActorWithForgedExportGrantsCannotInvokeEitherExport");
        String cashierDenial = referencedTestBody(boundary,
            "anotherVendorIdentityCannotSubstituteTheRequestedCashier");
        assertThat(salesDenial).contains(
            "SALES_GRANTS", "grants.remove(missing)",
            "f.service().sales(",
            "verifyNoInteractions(f.sales(), f.refunds(), f.audits())");
        assertThat(refundDenial).contains(
            "REFUND_GRANTS", "grants.remove(missing)",
            "f.service().refunds(",
            "verifyNoInteractions(f.sales(), f.refunds(), f.audits())");
        assertThat(actorDenial).contains(
            "false, true, false",
            "f.service().sales(", "f.service().refunds(",
            "verifyNoInteractions(f.sales(), f.refunds(), f.audits())");
        assertThat(cashierDenial).contains(
            "actual-cashier@example.test", "forged@example.test",
            "f.service().sales(", "f.service().refunds(",
            "verifyNoInteractions(f.sales(), f.refunds(), f.audits())");
        assertThat(boundary).contains(
            "Set.of(\"POS_VIEW\", \"POS_REPORT_VIEW\", \"POS_REPORT_EXPORT\")",
            "\"POS_REFUND_VIEW\"",
            "assertThat(error.getStatusCode().value()).isEqualTo(403)");

        String implementation = Files.readString(serviceFile);
        int salesMethod = implementation.indexOf("public Export sales(");
        int salesReason = implementation.indexOf("String reason = reason(requestedReason)", salesMethod);
        int salesScope = implementation.indexOf("var s = retail.scope()", salesMethod);
        int salesAuthorize = implementation.indexOf(
            "retail.authorize(s,username,\"POS_VIEW\",\"POS_REPORT_VIEW\",\"POS_REPORT_EXPORT\")",
            salesMethod);
        int salesReport = implementation.indexOf("sales.report(username, from, to, channel)", salesMethod);
        int salesBranchScope = implementation.indexOf("scope(s, r.branchId())", salesMethod);
        int salesSave = implementation.indexOf("return save(s, \"SALES\"", salesMethod);
        assertThat(salesMethod).isGreaterThanOrEqualTo(0);
        assertThat(salesReason).isGreaterThan(salesMethod);
        assertThat(salesScope).isGreaterThan(salesReason);
        assertThat(salesAuthorize).isGreaterThan(salesScope);
        assertThat(salesReport).isGreaterThan(salesAuthorize);
        assertThat(salesBranchScope).isGreaterThan(salesReport);
        assertThat(salesSave).isGreaterThan(salesBranchScope);

        int refundMethod = implementation.indexOf("public Export refunds(");
        int refundReason = implementation.indexOf("String reason = reason(requestedReason)", refundMethod);
        int refundScope = implementation.indexOf("var s = retail.scope()", refundMethod);
        int refundAuthorize = implementation.indexOf(
            "retail.authorize(s,username,\"POS_VIEW\",\"POS_REPORT_VIEW\",\"POS_REPORT_EXPORT\",\"POS_REFUND_VIEW\")",
            refundMethod);
        int refundReport = implementation.indexOf("refunds.report(from, to)", refundMethod);
        int refundBranchScope = implementation.indexOf("scope(s, r.branchId())", refundMethod);
        int refundSave = implementation.indexOf("return save(s,\"CASH_REFUNDS\"", refundMethod);
        assertThat(refundMethod).isGreaterThanOrEqualTo(0);
        assertThat(refundReason).isGreaterThan(refundMethod);
        assertThat(refundScope).isGreaterThan(refundReason);
        assertThat(refundAuthorize).isGreaterThan(refundScope);
        assertThat(refundReport).isGreaterThan(refundAuthorize);
        assertThat(refundBranchScope).isGreaterThan(refundReport);
        assertThat(refundSave).isGreaterThan(refundBranchScope);

        int saveMethod = implementation.indexOf("private Export save(");
        int auditWrite = implementation.indexOf("audits.saveAndFlush", saveMethod);
        assertThat(saveMethod).isGreaterThan(refundSave);
        assertThat(auditWrite).isGreaterThan(saveMethod);
        assertThat(controller).contains(
            "@PostMapping(\"/sales/export\") @PreAuthorize(\"hasAuthority('POS_VIEW') and hasAuthority('POS_REPORT_VIEW') and hasAuthority('POS_REPORT_EXPORT')\")",
            "@PostMapping(\"/cash-refunds/export\") @PreAuthorize(\"hasAuthority('POS_VIEW') and hasAuthority('POS_REPORT_VIEW') and hasAuthority('POS_REPORT_EXPORT') and hasAuthority('POS_REFUND_VIEW')\")");

        String persistedSource = Files.readString(persistedFile);
        String persistedBranch = referencedTestBody(persistedSource,
            "persistedSalesExportContainsOnlyTheAuthenticatedBranchAndWritesScopedAudit");
        assertThat(persistedBranch).contains(
            "post(\"/api/v1/vendor/pos/reports/sales/export\")",
            "X-Tenant-ID", "X-Branch-ID",
            "response.getHeader(\"X-Export-Reference\")",
            "doesNotContain(\"975.00\", \"91003\", orderB)",
            "FROM report_export_audit",
            "branch_id=91001 AND actor=?",
            "branch_id=91003");

        String persistedRefundBranch = referencedTestBody(persistedSource,
            "persistedCashRefundSelectorsAndHistoryStayInsideAssignedBranch");
        assertThat(persistedRefundBranch).contains(
            "DELETE FROM employee_register_assignments",
            "removedBranchARegisterAssignment",
            "branchBWhileBranchARegisterRevoked",
            "permission='POS_REFUND_VIEW'",
            "branchBExportResponse",
            "branchBExportId",
            "report_export_audit",
            "andExpect(status().isForbidden())");

        List<String> matrixLines = Files.readAllLines(matrix);
        int start = matrixLines.indexOf("## 5. Method-level evidence crosswalk");
        int end = matrixLines.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(start).isGreaterThanOrEqualTo(0);
        assertThat(end).isGreaterThan(start);
        String persistedSalesAnchor =
            "RuntimeAuthorizationPersistedRoleTest#persistedSalesExportContainsOnlyTheAuthenticatedBranchAndWritesScopedAudit";
        String persistedRefundAnchor =
            "RuntimeAuthorizationPersistedRoleTest#persistedCashRefundSelectorsAndHistoryStayInsideAssignedBranch";
        for (String methodName : List.of("sales", "refunds")) {
            String key = "ReportExportService#" + methodName;
            String row = matrixLines.subList(start, end).stream()
                .filter(line -> line.startsWith("| " + String.valueOf((char)96) + key))
                .findFirst().orElseThrow(() -> new AssertionError("Missing " + key + " crosswalk row"));
            assertThat(row).contains(
                "ReportExportServiceAuthorizationBoundaryTest#everySalesExportGrantIsRequiredBeforeReportOrAuditAccess",
                "ReportExportServiceAuthorizationBoundaryTest#everyCashRefundExportGrantIsRequiredBeforeRefundReportOrAuditAccess",
                "ReportExportServiceAuthorizationBoundaryTest#customerActorWithForgedExportGrantsCannotInvokeEitherExport",
                "ReportExportServiceAuthorizationBoundaryTest#anotherVendorIdentityCannotSubstituteTheRequestedCashier",
                gate);
            if ("sales".equals(methodName)) {
                assertThat(row).contains(persistedSalesAnchor);
            } else {
                assertThat(row).contains(persistedRefundAnchor);
            }
        }
        String evidenceRow = matrixLines.stream()
            .filter(line -> line.startsWith("| " + String.valueOf((char)96) + "EVID-070" + String.valueOf((char)96) + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-070 row"));
        assertThat(evidenceRow).contains(gate, persistedSalesAnchor, persistedRefundAnchor);
        String inventoryRow = Files.readAllLines(inventory).stream()
            .filter(line -> line.startsWith("| ReportExportService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing ReportExportService inventory row"));
        assertThat(inventoryRow).contains(gate, persistedSalesAnchor, persistedRefundAnchor);
    }


    @Test
    void vendorPaymentAccountListPairsActorGrantAndPersistedRoleLifecycleEvidence() throws Exception {
        Path inventory = locateInventory();
        Path repositoryRoot = inventory.getParent().getParent().getParent();
        Path productionRoot = repositoryRoot.resolve("backend/src/main/java/com/saumya/pos/checkout");
        Path testRoot = repositoryRoot.resolve("backend/src/test/java/com/saumya/pos/checkout");
        Path persistedFile = repositoryRoot.resolve(
            "backend/src/test/java/com/saumya/pos/RuntimeAuthorizationPersistedRoleTest.java");
        Path matrix = inventory.getParent().resolve("GAP-01_AUTHORIZATION_MATRIX.md");
        Path runtimeMatrixFile = repositoryRoot.resolve("backend/src/test/resources/runtime-authorization-matrix.json");
        Path serviceFile = productionRoot.resolve("VendorPaymentAccountService.java");
        Path controllerFile = productionRoot.resolve("VendorPaymentAccountController.java");
        Path boundaryFile = testRoot.resolve("VendorPaymentAccountServiceAuthorizationBoundaryTest.java");
        Path positiveFile = testRoot.resolve("VendorPaymentAccountServiceTest.java");
        assertThat(serviceFile).isRegularFile();
        assertThat(controllerFile).isRegularFile();
        assertThat(boundaryFile).isRegularFile();
        assertThat(positiveFile).isRegularFile();
        assertThat(persistedFile).isRegularFile();
        assertThat(matrix).isRegularFile();
        assertThat(runtimeMatrixFile).isRegularFile();

        String quote = String.valueOf((char)34);
        String boundary = Files.readString(boundaryFile);
        String wrongActor = referencedTestBody(boundary,
            "customerActorCannotListEvenWithForgedProfileViewPermission");
        String missingGrant = referencedTestBody(boundary,
            "listRequiresTenantProfileViewBeforeReadingAccountRecords");
        assertThat(wrongActor).contains(
            "Set.of(" + quote + "CUSTOMER" + quote + ", " + quote + "TENANT_PROFILE_VIEW" + quote + ")",
            "assertForbidden(service::list)",
            "verifyNoInteractions(accounts, events)");
        assertThat(missingGrant).contains(
            "Set.of(" + quote + "TENANT_PROFILE_UPDATE" + quote + ")",
            "assertForbidden(service::list)",
            "verifyNoInteractions(accounts, events)");
        assertThat(boundary).contains(
            "error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN)",
            "verify(authorization).current()");

        String positive = referencedTestBody(Files.readString(positiveFile),
            "listUsesOnlyTheAuthenticatedMembershipTenantAndMasksProviderReference");
        assertThat(positive).contains(
            "findTop10ByTenantIdOrderByUpdatedAtDesc",
            "maskedMerchantAccountReference",
            "••••7890");

        String persisted = referencedTestBody(Files.readString(persistedFile),
            "persistedVendorPaymentAccountListIsTenantScopedAndViewOnlyCannotSubmit");
        assertThat(persisted).contains(
            "String paymentPeer",
            "runtime.payment.peer@example.test",
            "runtime-payment-account-viewer",
            "TENANT_PROFILE_VIEW",
            "DELETE FROM employee_role_assignments",
            "removedPrimaryAssignment",
            "primaryToken",
            "andExpect(status().isForbidden())",
            "sameRolePeerDuringRevocation",
            "tenantBDuringRevocation",
            "finally",
            "restoredPrimaryAccounts",
            "grantsAfterRestoration",
            "X-Tenant-ID");

        String runtimeEvidence = Files.readString(runtimeMatrixFile);
        assertThat(runtimeEvidence).contains(
            quote + "SAME_ROLE_VENDOR_PAYMENT_ACCOUNT_PEER" + quote,
            quote + "VENDOR_PAYMENT_ACCOUNT_TENANT_B_VIEW_ONLY" + quote,
            "GAP01-PAYMENT-ACCOUNT-TENANT-A-ROLE-REVOKED-SAME-BEARER",
            "GAP01-PAYMENT-ACCOUNT-SAME-ROLE-PEER-CONTINUES",
            "GAP01-PAYMENT-ACCOUNT-TENANT-B-OWN-ONLY",
            "GAP01-PAYMENT-ACCOUNT-TENANT-A-ROLE-RESTORED-SAME-BEARER");

        String implementation = Files.readString(serviceFile);
        int listMethod = implementation.indexOf("public List<View> list()");
        int listGuard = implementation.indexOf("var actor=actor(" + quote + "TENANT_PROFILE_VIEW" + quote + ")", listMethod);
        int scopedQuery = implementation.indexOf(
            "accounts.findTop10ByTenantIdOrderByUpdatedAtDesc(actor.tenantId())", listMethod);
        int actorHelper = implementation.indexOf("private AuthorizationContext.Context actor(String permission)");
        int membershipGuard = implementation.indexOf("actor.requireVendorMembership()", actorHelper);
        int permissionGuard = implementation.indexOf("actor.requirePermission(permission)", actorHelper);
        assertThat(listMethod).isGreaterThanOrEqualTo(0);
        assertThat(listGuard).isGreaterThan(listMethod);
        assertThat(scopedQuery).isGreaterThan(listGuard);
        assertThat(membershipGuard).isGreaterThan(actorHelper);
        assertThat(permissionGuard).isGreaterThan(membershipGuard);

        String controller = Files.readString(controllerFile);
        assertThat(controller).contains(
            "@RequestMapping(" + quote + "/api/v1/vendor/payment-accounts" + quote + ")",
            "@GetMapping",
            "@PreAuthorize(" + quote + "hasAuthority('TENANT_PROFILE_VIEW')" + quote + ")",
            "Object list(){return accounts.list();}");

        List<String> matrixLines = Files.readAllLines(matrix);
        int matrixStart = matrixLines.indexOf("## 5. Method-level evidence crosswalk");
        int matrixEnd = matrixLines.indexOf("## 6. INV-SVC-008 method-level acceptance rules");
        assertThat(matrixStart).isGreaterThanOrEqualTo(0);
        assertThat(matrixEnd).isGreaterThan(matrixStart);
        int selectorStart = -1;
        int selectorRow = -1;
        int selectorDisclaimer = -1;
        for (int i = 0; i < matrixLines.size(); i++) {
            String line = matrixLines.get(i);
            if (selectorStart < 0 && line.contains("Persisted selector evidence matrix")) selectorStart = i;
            if (selectorRow < 0 && line.startsWith("| 87 |")) selectorRow = i;
            if (selectorDisclaimer < 0 && line.startsWith("**What these tests do not prove:**")) selectorDisclaimer = i;
        }
        assertThat(selectorStart).isGreaterThanOrEqualTo(0);
        assertThat(selectorRow).isGreaterThan(selectorStart);
        assertThat(selectorDisclaimer).isGreaterThan(selectorRow);
        String persistedSelectorRow = matrixLines.get(selectorRow);
        assertThat(persistedSelectorRow).contains(
            "GAP01-PAYMENT-ACCOUNT-TENANT-A-ROLE-REVOKED-SAME-BEARER",
            "GAP01-PAYMENT-ACCOUNT-SAME-ROLE-PEER-CONTINUES",
            "GAP01-PAYMENT-ACCOUNT-TENANT-B-OWN-ONLY",
            "GAP01-PAYMENT-ACCOUNT-TENANT-A-ROLE-RESTORED-SAME-BEARER");
        String tick = String.valueOf((char)96);
        String gate = "ServiceBoundaryMethodInventoryTest#vendorPaymentAccountListPairsActorGrantAndPersistedRoleLifecycleEvidence";
        String row = matrixLines.subList(matrixStart,matrixEnd).stream()
            .filter(line -> line.startsWith("| " + tick + "VendorPaymentAccountService#list" + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing VendorPaymentAccountService#list row"));
        assertThat(row).contains(
            "VendorPaymentAccountServiceAuthorizationBoundaryTest#customerActorCannotListEvenWithForgedProfileViewPermission",
            "RuntimeAuthorizationPersistedRoleTest#persistedVendorPaymentAccountListIsTenantScopedAndViewOnlyCannotSubmit",
            gate,
            "DIRECT DENIAL");
        String evidence = matrixLines.stream()
            .filter(line -> line.startsWith("| " + tick + "EVID-024" + tick + " |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing EVID-024"));
        assertThat(evidence).contains(
            "VendorPaymentAccountServiceAuthorizationBoundaryTest#customerActorCannotListEvenWithForgedProfileViewPermission",
            "RuntimeAuthorizationPersistedRoleTest#persistedVendorPaymentAccountListIsTenantScopedAndViewOnlyCannotSubmit",
            gate);
        String component = Files.readAllLines(inventory).stream()
            .filter(line -> line.startsWith("| VendorPaymentAccountService |"))
            .findFirst().orElseThrow(() -> new AssertionError("Missing VendorPaymentAccountService inventory row"));
        assertThat(component).contains(gate);
    }

}
