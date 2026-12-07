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
 * A status cannot be promoted to PROVEN without a marker inside the referenced test method.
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
        for (JsonNode edge : edges) {
            JsonNode evidence = edge.path("evidence");
            JsonNode proofs = edge.path("dmlEvidence");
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

        assertThat(edgesWithProof)
            .as("edge-specific evidence must be attached to the manifest, not inferred from table-name matches")
            .isGreaterThan(0);
        assertThat(provenClaims)
            .as("each promoted DML claim must have a source-backed test pointer")
            .isGreaterThanOrEqualTo(14);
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
