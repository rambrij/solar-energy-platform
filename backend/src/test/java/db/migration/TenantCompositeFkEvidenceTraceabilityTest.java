package db.migration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Keeps manifest-level FK proof claims tied to the exact executable DML probes.
 * Every accepted edge must retain complete, uniquely referenced, executable DML evidence.
 */
class TenantCompositeFkEvidenceTraceabilityTest {

    private static final String MANIFEST =
        "backend/src/test/resources/tenant-composite-fk-reconciliation.json";

    @Test
    void everyProvenEdgeDmlClaimResolvesToAnExecutableTestMethodMarker() throws Exception {
        Path root = repositoryRoot();
        JsonNode manifest = new ObjectMapper().readTree(Files.readString(root.resolve(MANIFEST)));
        JsonNode edges = manifest.path("edges");

        assertThat(edges.isArray()).isTrue();
        assertThat(edges.size()).isEqualTo(manifest.path("expectedEdgeCount").asInt());

        int provenClaims = 0;
        int edgesWithProof = 0;
        java.util.Set<String> childTables = new java.util.HashSet<>();
        java.util.Set<String> globallyUsedProofMarkers = new java.util.HashSet<>();
        for (JsonNode edge : edges) {
            String edgeId = edge.path("id").asText();
            String childTable = edge.path("childTable").asText();
            childTables.add(childTable);
            assertThat(edge.path("acceptanceStatus").asText())
                .as("FK evidence must not be accepted without the full release gate: %s", edgeId)
                .isEqualTo("ACCEPTED");

            JsonNode evidence = edge.path("evidence");
            JsonNode proofs = edge.path("dmlEvidence");
            JsonNode nonApplicable = edge.path("nonApplicableEvidence");
            assertProvenOrJustified(edgeId, "sameTenantPositiveInsert", evidence, proofs, nonApplicable);
            for (String claim : new String[] {
                "foreignParentInsertRejected",
                "foreignParentUpdateRejected",
                "tenantSubstitutionUpdateRejected"
            }) {
                assertProvenOrJustified(edgeId, claim, evidence, proofs, nonApplicable);
            }
            boolean immutableChild = edge.path("immutableChildTable").asBoolean();
            if (immutableChild) {
                assertProvenOrJustified(edgeId, "immutableAuditOrEventUpdateDeleteRejected",
                    evidence, proofs, nonApplicable);
                assertThat(evidence.path("immutableAuditOrEventUpdateDeleteRejected").asText())
                    .as("append-only child tables require trigger-level immutable DML proof: %s", edgeId)
                    .isEqualTo("PROVEN");
            } else {
                assertThat(evidence.path("immutableAuditOrEventUpdateDeleteRejected").asText())
                    .as("mutable child tables must not claim append-only trigger proof: %s", edgeId)
                    .isEqualTo("NOT_APPLICABLE");
            }
            if (edge.path("nullableChildColumns").isArray()
                && edge.path("nullableChildColumns").isEmpty()) {
                assertThat(evidence.path("nullableReferenceAccepted").asText())
                    .as("non-nullable FK edges cannot claim nullable-reference acceptance: %s", edgeId)
                    .isEqualTo("NOT_APPLICABLE");
            } else {
                assertProvenOrJustified(edgeId, "nullableReferenceAccepted", evidence, proofs, nonApplicable);
            }
            if (!proofs.isObject()) {
                for (String claim : new String[] {
                    "sameTenantPositiveInsert",
                    "foreignParentInsertRejected",
                    "foreignParentUpdateRejected",
                    "tenantSubstitutionUpdateRejected"
                }) {
                    assertThat(evidence.path(claim).asText())
                        .as("unreferenced claim %s on %s", claim, edge.path("id").asText())
                        .isNotEqualTo("PROVEN");
                }
                continue;
            }

            edgesWithProof++;
            Iterator<Map.Entry<String, JsonNode>> claims = proofs.fields();
            while (claims.hasNext()) {
                Map.Entry<String, JsonNode> claim = claims.next();
                String key = claim.getKey();
                JsonNode proof = claim.getValue();

                assertThat(evidence.path(key).asText())
                    .as("manifest status for %s on %s", key, edge.path("id").asText())
                    .isEqualTo("PROVEN");

                String file = proof.path("testFile").asText();
                String method = proof.path("method").asText();
                String marker = proof.path("marker").asText();
                assertThat(file).as("proof test file").startsWith("backend/src/test/java/");
                assertThat(method).as("proof method").matches("[A-Za-z_$][A-Za-z0-9_$]*");
                assertThat(marker).as("proof marker").startsWith("FK-PROOF: ");
                String markerIdentity = file + "#" + method + "#" + marker;
                assertThat(globallyUsedProofMarkers.add(markerIdentity))
                    .as("one source marker must not be reused for different FK evidence claims: %s / %s",
                        edgeId, key)
                    .isTrue();

                Path relative = Path.of(file).normalize();
                assertThat(relative.isAbsolute()).isFalse();
                assertThat(relative.startsWith(Path.of("backend/src/test/java"))).isTrue();
                Path sourcePath = root.resolve(relative).normalize();
                assertThat(sourcePath.startsWith(root.resolve("backend/src/test/java"))).isTrue();
                assertThat(Files.isRegularFile(sourcePath))
                    .as("evidence source exists for %s", edge.path("id").asText())
                    .isTrue();

                String source = Files.readString(sourcePath);
                String methodBody = methodBody(source, method);
                assertThat(countOccurrences(methodBody, marker))
                    .as("exactly one executable DML marker for %s / %s", edge.path("id").asText(), key)
                    .isEqualTo(1);
                provenClaims++;
            }
        }

        assertThat(manifest.path("expectedEdgeCount").asInt())
            .as("the accepted schema-derived manifest edge count")
            .isEqualTo(225);
        assertThat(manifest.path("edgeCount").asInt())
            .as("the accepted manifest edge count must match the schema census")
            .isEqualTo(225);
        assertThat(childTables)
            .as("the complete schema-derived child-table census must remain stable")
            .hasSize(97);
        assertThat(edgesWithProof)
            .as("every composite-FK edge must have independently linked DML evidence")
            .isEqualTo(225);
        assertThat(provenClaims)
            .as("the accepted evidence ledger must retain every source-backed DML/optional/immutable claim")
            .isEqualTo(850);
        assertThat(globallyUsedProofMarkers)
            .as("each accepted claim must use a unique source marker")
            .hasSize(850);
    }

    private static void assertProvenOrJustified(
        String edgeId, String claim, JsonNode evidence, JsonNode proofs, JsonNode nonApplicable) {
        String status = evidence.path(claim).asText();
        if ("PROVEN".equals(status)) {
            JsonNode proof = proofs.path(claim);
            assertThat(proof.isObject())
                .as("PROVEN claim %s on %s must have a source-linked DML marker", claim, edgeId)
                .isTrue();
            assertThat(proof.path("marker").asText())
                .as("PROVEN claim %s on %s must identify its exact executable marker", claim, edgeId)
                .startsWith("FK-PROOF: ");
        } else if ("NOT_APPLICABLE".equals(status)) {
            assertThat(nonApplicable.path(claim).asText())
                .as("NOT_APPLICABLE claim %s on %s must explain the structural reason", claim, edgeId)
                .isNotBlank();
            assertThat(proofs.has(claim))
                .as("NOT_APPLICABLE claim %s on %s must not retain a misleading PROVEN pointer", claim, edgeId)
                .isFalse();
        } else {
            assertThat(status)
                .as("every FK evidence dimension must be PROVEN or explicitly NOT_APPLICABLE: %s / %s", edgeId, claim)
                .isIn("PROVEN", "NOT_APPLICABLE");
        }
    }

    private static String methodBody(String source, String methodName) {
        String signature = "void " + methodName + "(";
        int signatureStart = source.indexOf(signature);
        assertThat(signatureStart)
            .as("test method %s is present in its referenced source", methodName)
            .isGreaterThanOrEqualTo(0);
        int openingBrace = source.indexOf('{', signatureStart);
        assertThat(openingBrace).as("method body for %s", methodName).isGreaterThan(signatureStart);

        int depth = 0;
        for (int i = openingBrace; i < source.length(); i++) {
            char current = source.charAt(i);
            if (current == '{') depth++;
            else if (current == '}' && --depth == 0) return source.substring(openingBrace, i + 1);
        }
        throw new AssertionError("Unclosed test method body: " + methodName);
    }

    private static int countOccurrences(String source, String value) {
        int count = 0;
        int cursor = 0;
        while ((cursor = source.indexOf(value, cursor)) >= 0) {
            count++;
            cursor += value.length();
        }
        return count;
    }

    private static Path repositoryRoot() {
        for (Path cursor = Path.of("").toAbsolutePath(); cursor != null; cursor = cursor.getParent()) {
            if (Files.isRegularFile(cursor.resolve(MANIFEST))
                && Files.isRegularFile(cursor.resolve("backend/pom.xml"))) {
                return cursor;
            }
        }
        throw new AssertionError("Could not locate repository root containing " + MANIFEST);
    }
}
