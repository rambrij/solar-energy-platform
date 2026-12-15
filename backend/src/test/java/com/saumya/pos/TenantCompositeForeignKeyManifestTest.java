package com.saumya.pos;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Guards the schema-derived GAP-02 reconciliation ledger against omissions,
 * renames and composite-column drift in the canonical Flyway baseline.
 *
 * This test validates the 225-edge inventory only. DML acceptance remains
 * separately gated by the evidence statuses recorded for each edge.
 */
class TenantCompositeForeignKeyManifestTest {
    private static final Pattern TABLE_CONTEXT =
        Pattern.compile("(?:CREATE TABLE|ALTER TABLE)\\s+`?([A-Za-z0-9_]+)`?", Pattern.CASE_INSENSITIVE);
    private static final Pattern FOREIGN_KEY = Pattern.compile(
        "CONSTRAINT\\s+`?([^`\\s]+)`?\\s+FOREIGN KEY\\s*\\(([^)]+)\\)\\s*REFERENCES\\s+`?([^`\\s(]+)`?\\s*\\(([^)]+)\\)",
        Pattern.CASE_INSENSITIVE);

    @Test
    void manifestMatchesEveryTenantOwnedCompositeForeignKeyInCanonicalSchema() throws Exception {
        JsonNode manifest = read("/tenant-composite-fk-reconciliation.json");
        String schema = readText("/db/migration/V1__base_schema.sql");

        Map<String, Edge> actual = parseTenantCompositeEdges(schema);
        Map<String, Edge> recorded = new LinkedHashMap<>();
        for (JsonNode node : manifest.path("edges")) {
            String id = node.path("id").asText();
            Edge edge = new Edge(
                node.path("childTable").asText(),
                stringList(node.path("childColumns")),
                node.path("parentTable").asText(),
                stringList(node.path("parentColumns")));
            assertThat(recorded.put(id, edge))
                .as("duplicate FK edge in reconciliation manifest: %s", id)
                .isNull();
        }

        assertThat(manifest.path("expectedEdgeCount").asInt()).isEqualTo(225);
        assertThat(manifest.path("edgeCount").asInt()).isEqualTo(225);
        assertThat(actual).hasSize(225);
        assertThat(recorded).hasSize(225);
        assertThat(recorded).containsExactlyInAnyOrderEntriesOf(actual);
    }

    @Test
    void everyEdgeCarriesIndependentEvidenceSlotsAndAccurateNullableClassification() throws Exception {
        JsonNode manifest = read("/tenant-composite-fk-reconciliation.json");
        String schema = readText("/db/migration/V1__base_schema.sql");
        Map<String, Edge> actual = parseTenantCompositeEdges(schema);

        Set<String> immutableTables = strings(manifest.path("immutableTables"));
        assertThat(manifest.path("edges").size()).isEqualTo(225);

        for (JsonNode node : manifest.path("edges")) {
            String id = node.path("id").asText();
            Edge edge = actual.get(id);
            assertThat(edge).as("schema FK %s must exist", id).isNotNull();
            assertThat(node.path("childColumns").isArray()).isTrue();
            assertThat(node.path("parentColumns").isArray()).isTrue();
            for (String claim : List.of("sameTenantPositiveInsert", "foreignParentInsertRejected",
                    "foreignParentUpdateRejected", "tenantSubstitutionUpdateRejected")) {
                String status = node.path("evidence").path(claim).asText();
                if ("NOT_APPLICABLE".equals(status)) {
                    assertThat(node.path("nonApplicableEvidence").path(claim).asText())
                        .as("edge-specific structural N/A rationale for %s on %s", claim, id)
                        .isNotBlank();
                } else {
                    assertThat(status)
                        .as("independent evidence state for %s on %s", claim, id)
                        .isIn("PENDING", "PROVEN", "PASS");
                }
            }
            assertThat(node.path("nullableChildColumns").isArray()).isTrue();

            Set<String> recordedNullable = strings(node.path("nullableChildColumns"));
            Set<String> actualNullable = nullableChildColumns(schema, edge.childTable(), edge.childColumns());
            assertThat(recordedNullable)
                .as("nullable child FK columns for %s", id)
                .isEqualTo(actualNullable);

            boolean immutable = immutableTables.contains(edge.childTable());
            assertThat(node.path("immutableChildTable").asBoolean()).isEqualTo(immutable);
            String nullableEvidence = node.path("evidence").path("nullableReferenceAccepted").asText();
            if (recordedNullable.isEmpty()) {
                assertThat(nullableEvidence)
                    .as("nullable-reference evidence for non-nullable FK %s", id)
                    .isEqualTo("NOT_APPLICABLE");
            } else {
                assertThat(nullableEvidence)
                    .as("nullable-reference evidence for %s", id)
                    .isIn("PENDING", "PROVEN", "PASS");
            }

            String immutableEvidence = node.path("evidence")
                .path("immutableAuditOrEventUpdateDeleteRejected").asText();
            if (immutable) {
                assertThat(immutableEvidence)
                    .as("immutable-row evidence for %s", id)
                    .isIn("PENDING", "PROVEN", "PASS");
            } else {
                assertThat(immutableEvidence)
                    .as("mutable-row FK evidence for %s", id)
                    .isEqualTo("NOT_APPLICABLE");
            }
        }
    }

    private static Map<String, Edge> parseTenantCompositeEdges(String schema) {
        List<Map.Entry<Integer, String>> tables = new ArrayList<>();
        Matcher create = TABLE_CONTEXT.matcher(schema);
        while (create.find()) tables.add(Map.entry(create.start(), create.group(1)));

        Map<String, Edge> edges = new LinkedHashMap<>();
        Matcher fk = FOREIGN_KEY.matcher(schema);
        while (fk.find()) {
            String childTable = null;
            for (Map.Entry<Integer, String> table : tables) {
                if (table.getKey() > fk.start()) break;
                childTable = table.getValue();
            }
            List<String> childColumns = splitColumns(fk.group(2));
            List<String> parentColumns = splitColumns(fk.group(4));
            if (childTable == null || childColumns.size() < 2
                || (!childColumns.contains("tenant_id") && !parentColumns.contains("tenant_id"))
                || "fk_vendor_online_branch".equals(fk.group(1))) {
                continue;
            }

            Edge edge = new Edge(childTable, childColumns, fk.group(3), parentColumns);
            assertThat(edges.put(fk.group(1), edge))
                .as("duplicate FK constraint name %s", fk.group(1))
                .isNull();
        }
        return edges;
    }

    private static Set<String> nullableChildColumns(String schema, String table, List<String> columns) {
        Pattern createTable = Pattern.compile("CREATE TABLE\\s+`?" + Pattern.quote(table) + "`?\\s*\\(",
            Pattern.CASE_INSENSITIVE);
        Matcher create = createTable.matcher(schema);
        int start = -1;
        if (create.find()) start = create.start();
        assertThat(start).as("CREATE TABLE %s exists", table).isGreaterThanOrEqualTo(0);
        int end = schema.indexOf("\n);", start);
        assertThat(end).as("CREATE TABLE %s terminates", table).isGreaterThan(start);
        String ddl = schema.substring(start, end);
        Set<String> nullable = new LinkedHashSet<>();
        for (String column : columns) {
            String declaration = null;
            Pattern baseColumn = Pattern.compile("(?m)^\\s*`?" + Pattern.quote(column)
                + "`?\\s+([^,\\n]+)", Pattern.CASE_INSENSITIVE);
            Matcher base = baseColumn.matcher(ddl);
            if (base.find()) declaration = base.group(1);
            if (declaration == null) {
                Pattern addedColumn = Pattern.compile("ALTER TABLE\\s+`?" + Pattern.quote(table)
                    + "`?\\s+ADD COLUMN\\s+`?" + Pattern.quote(column)
                    + "`?\\s+([^;]+);", Pattern.CASE_INSENSITIVE);
                Matcher added = addedColumn.matcher(schema);
                while (added.find()) declaration = added.group(1);
            }
            if (declaration == null) continue;
            String normalized = declaration.toUpperCase(Locale.ROOT);
            if (normalized.matches(".*\\bNULL\\b.*")
                && !normalized.matches(".*\\bNOT\\s+NULL\\b.*")) {
                nullable.add(column);
            }
        }
        return nullable;
    }
    private static List<String> splitColumns(String value) {
        return Arrays.stream(value.replace("`", "").split(","))
            .map(String::trim).toList();
    }

    private static List<String> stringList(JsonNode node) {
        List<String> values = new ArrayList<>();
        if (node.isArray()) node.forEach(value -> values.add(value.asText()));
        return values;
    }

    private static Set<String> strings(JsonNode node) {
        Set<String> values = new LinkedHashSet<>();
        if (node.isArray()) node.forEach(value -> values.add(value.asText()));
        return values;
    }

    private static JsonNode read(String resource) throws Exception {
        try (InputStream stream = TenantCompositeForeignKeyManifestTest.class.getResourceAsStream(resource)) {
            assertThat(stream).as("classpath resource %s", resource).isNotNull();
            return new ObjectMapper().readTree(stream);
        }
    }

    private static String readText(String resource) throws Exception {
        try (InputStream stream = TenantCompositeForeignKeyManifestTest.class.getResourceAsStream(resource)) {
            assertThat(stream).as("classpath resource %s", resource).isNotNull();
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private record Edge(String childTable, List<String> childColumns,
                        String parentTable, List<String> parentColumns) {}
}
