package com.saumya.pos;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.HttpMethod;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.method.HandlerMethod;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Resolves the live Spring MVC route table and checks that every controller
 * represented by a mapped endpoint has tenant/actor/assignment metadata in
 * the runtime matrix seed. This deliberately complements (and does not
 * replace) AuthorizationPolicyMatrixTest: it verifies actual registered
 * routes, not just annotation declarations.
 *
 * Persisted-principal execution is a separate acceptance gate; this class
 * must never be reported as proof of runtime authorization by itself.
 */
@SpringBootTest(properties = {
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:runtime-authorization-inventory;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}",
    "spring.datasource.password=${TEST_DB_PASSWORD:}"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RuntimeAuthorizationEndpointInventoryTest {
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping requestMappings;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    MockMvc mvc;

    record Endpoint(String method, String route, String controller, String operation)
        implements Comparable<Endpoint> {
        @Override public int compareTo(Endpoint other) {
            int routeOrder = route.compareTo(other.route);
            if (routeOrder != 0) return routeOrder;
            int methodOrder = method.compareTo(other.method);
            if (methodOrder != 0) return methodOrder;
            int controllerOrder = controller.compareTo(other.controller);
            return controllerOrder != 0 ? controllerOrder : operation.compareTo(other.operation);
        }
    }

    @Test
    void everyRuntimeMatrixTestReferenceResolvesToAnExistingTestClassAndMethod() throws Exception {
        JsonNode matrix;
        try (InputStream stream = getClass().getResourceAsStream("/runtime-authorization-matrix.json")) {
            assertThat(stream).as("runtime-authorization-matrix.json is present").isNotNull();
            matrix = objectMapper.readTree(stream);
        }

        Path testRoot = repositoryRoot().resolve("backend/src/test/java");
        List<String> references = new ArrayList<>();
        matrix.path("operationPolicies").fields().forEachRemaining(entry ->
            references.addAll(splitTestReferences(entry.getValue().path("runtimeTest").asText())));
        matrix.path("runtimeScenarios").forEach(scenario ->
            references.addAll(splitTestReferences(scenario.path("test").asText())));
        matrix.path("actorContextAcceptance").forEach(scenario ->
            references.addAll(splitTestReferences(scenario.path("test").asText())));

        assertThat(references).as("runtime matrix contains source-backed test references").isNotEmpty();
        for (String reference : references) {
            String[] parts = reference.split("#", 2);
            String className = parts[0].trim();
            assertThat(className).as("test class reference is nonblank").isNotBlank();
            List<Path> candidates;
            try (var paths = Files.walk(testRoot)) {
                candidates = paths.filter(Files::isRegularFile)
                    .filter(candidate -> candidate.getFileName().toString().equals(className + ".java"))
                    .toList();
            }
            assertThat(candidates)
                .as("runtime matrix test class %s must exist in backend test sources", className)
                .hasSize(1);
            if (parts.length == 2) {
                String methodName = parts[1].trim();
                String source = Files.readString(candidates.get(0));
                assertThat(source)
                    .as("runtime matrix test method %s#%s must exist", className, methodName)
                    .containsPattern("\\bvoid\\s+" + java.util.regex.Pattern.quote(methodName) + "\\s*\\(");
            }
        }
    }

    private static List<String> splitTestReferences(String value) {
        if (value == null || value.isBlank()) return List.of();
        return java.util.Arrays.stream(value.split(";"))
            .map(String::trim).filter(reference -> !reference.isBlank()).toList();
    }

    private static Path repositoryRoot() {
        for (Path cursor = Path.of("").toAbsolutePath(); cursor != null; cursor = cursor.getParent()) {
            if (Files.isDirectory(cursor.resolve("backend/src/test/java"))
                && Files.isDirectory(cursor.resolve("backend/src/test/resources"))) return cursor;
        }
        throw new AssertionError("Could not locate repository root from test working directory");
    }

    @Test
    void everyLiveControllerEndpointHasCanonicalActorScopeAndAssignmentMetadata() throws Exception {
        JsonNode matrix;
        try (InputStream stream = getClass().getResourceAsStream("/runtime-authorization-matrix.json")) {
            assertThat(stream).as("runtime-authorization-matrix.json is present").isNotNull();
            matrix = objectMapper.readTree(stream);
        }
        JsonNode policies = matrix.path("operationPolicies");
        assertThat(policies.isObject()).as("controllerPolicies object exists").isTrue();

        Set<Endpoint> endpoints = new TreeSet<>();
        Set<String> liveControllers = new TreeSet<>();
        Set<String> liveOperations = new TreeSet<>();
        for (var entry : requestMappings.getHandlerMethods().entrySet()) {
            HandlerMethod handler = entry.getValue();
            Class<?> controllerType = handler.getBeanType();
            if (!controllerType.getName().startsWith("com.saumya.pos.")
                || !AnnotatedElementUtils.hasAnnotation(controllerType, RestController.class)) {
                continue;
            }

            String controller = controllerType.getSimpleName();
            liveControllers.add(controller);
            String operation = controller + "#" + handler.getMethod().getName();
            liveOperations.add(operation);
            JsonNode operationPolicy = policies.path(operation);
            assertThat(operationPolicy.isObject())
                .as("independent operation policy for live handler %s", operation).isTrue();
            for (String field : List.of("actor", "scope", "assignment", "runtimeTest")) {
                assertThat(operationPolicy.path(field).asText())
                    .as("%s operation metadata field %s", operation, field).isNotBlank();
            }

            RequestMappingInfo mapping = entry.getKey();
            Set<String> routes = mapping.getPatternValues();
            Set<RequestMethod> methods = mapping.getMethodsCondition().getMethods();
            List<String> methodNames = methods.isEmpty()
                ? List.of("ANY")
                : methods.stream().map(Enum::name).sorted().toList();
            for (String route : routes) {
                for (String method : methodNames) {
                    endpoints.add(new Endpoint(method, route, controller, handler.getMethod().getName()));
                }
            }
        }

        assertThat(liveControllers).isNotEmpty();
        assertThat(endpoints).as("live endpoint inventory is non-empty").hasSizeGreaterThan(50);
        Set<String> policyOperations = new TreeSet<>();
        policies.fieldNames().forEachRemaining(policyOperations::add);
        assertThat(liveOperations).as("every live mapped handler has an explicit operation policy")
            .containsExactlyInAnyOrderElementsOf(policyOperations);

        // Execute every mapped protected route anonymously through the real
        // Spring Security filter chain. Method arguments are deliberately absent:
        // authentication must reject the request before controller binding or mutation.
        int protectedAnonymousChecks = 0;
        for (var entry : requestMappings.getHandlerMethods().entrySet()) {
            HandlerMethod handler = entry.getValue();
            Class<?> controllerType = handler.getBeanType();
            if (!controllerType.getName().startsWith("com.saumya.pos.")
                || !AnnotatedElementUtils.hasAnnotation(controllerType, RestController.class)) continue;
            var methodPolicy = AnnotatedElementUtils.findMergedAnnotation(handler.getMethod(),
                org.springframework.security.access.prepost.PreAuthorize.class);
            var classPolicy = AnnotatedElementUtils.findMergedAnnotation(controllerType,
                org.springframework.security.access.prepost.PreAuthorize.class);
            var policy = methodPolicy != null ? methodPolicy : classPolicy;
            assertThat(policy).as("runtime security policy for %s#%s",
                controllerType.getSimpleName(), handler.getMethod().getName()).isNotNull();
            if (policy.value().contains("permitAll()")) continue;

            Set<RequestMethod> methods = entry.getKey().getMethodsCondition().getMethods();
            List<RequestMethod> exercised = methods.isEmpty()
                ? List.of(RequestMethod.GET)
                : methods.stream().sorted().toList();
            for (String route : entry.getKey().getPatternValues()) {
                String concretePath = route.replaceAll("\\{[^/]+\\}", "1");
                for (RequestMethod method : exercised) {
                    mvc.perform(request(HttpMethod.valueOf(method.name()), concretePath).with(anonymous()).with(csrf()))
                        .andExpect(status().isUnauthorized());
                    System.out.println("RUNTIME_AUTHORIZATION_CASE|"
                        + method.name() + "|" + route + "|" + controllerType.getSimpleName()
                        + "#" + handler.getMethod().getName() + "|"
                        + policy.value().replace("|", "/") + "|401|PASS");
                    protectedAnonymousChecks++;
                }
            }
        }
        assertThat(protectedAnonymousChecks)
            .as("every mapped protected method/route rejects anonymous requests")
            .isGreaterThan(50);

        // Stable report payload makes the exact live route inventory available
        // in CI failure output without maintaining a second handwritten route list.
        List<String> report = new ArrayList<>();
        endpoints.forEach(endpoint -> report.add(
            endpoint.method() + " " + endpoint.route() + " -> "
                + endpoint.controller() + "#" + endpoint.operation()));
        report.sort(Comparator.naturalOrder());
        System.out.println("RUNTIME_AUTHORIZATION_ENDPOINT_INVENTORY count="
            + report.size() + " controllers=" + liveControllers.size()
            + " protectedAnonymousCases=" + protectedAnonymousChecks);
        report.forEach(System.out::println);
    }
}
