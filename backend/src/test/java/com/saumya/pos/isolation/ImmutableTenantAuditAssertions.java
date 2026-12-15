package com.saumya.pos.isolation;

import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.SQLException;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * MySQL 8.4 acceptance helper for immutable audit, event and serial-history rows.
 *
 * Foreign-key failures are not accepted as proof of immutability: both no-op
 * UPDATE and DELETE must be rejected by the table trigger itself with the
 * MySQL SIGNAL SQLSTATE / error code emitted by the migration.
 */
public final class ImmutableTenantAuditAssertions {
    private static final Pattern IDENTIFIER = Pattern.compile("[a-z][a-z0-9_]*");
    private static final Pattern SAFE_PREDICATE =
        Pattern.compile("[a-z][a-z0-9_]*\\s*=\\?([ ]+AND[ ]+[a-z][a-z0-9_]*\\s*=\\?)*",
            Pattern.CASE_INSENSITIVE);

    private ImmutableTenantAuditAssertions() {}

    public static void assertAppendOnly(JdbcTemplate db, String table,
                                        String whereClause, Object... parameters) {
        if (!isMySql(db)) return;

        if (!IDENTIFIER.matcher(table).matches() || !SAFE_PREDICATE.matcher(whereClause).matches()) {
            throw new IllegalArgumentException("Only static table identifiers and equality predicates are supported");
        }

        String predicate = " WHERE " + whereClause;
        assertTriggerSignal("append-only UPDATE must be rejected for " + table,
            () -> db.update("UPDATE " + table + " SET tenant_id=tenant_id" + predicate, parameters));
        assertTriggerSignal("append-only tenant substitution must be rejected for " + table,
            () -> db.update("UPDATE " + table + " SET tenant_id=tenant_id+1" + predicate, parameters));
        assertTriggerSignal("append-only DELETE must be rejected for " + table,
            () -> db.update("DELETE FROM " + table + predicate, parameters));
    }

    private static boolean isMySql(JdbcTemplate db) {
        try (var connection = db.getDataSource().getConnection()) {
            return "MySQL".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName());
        } catch (SQLException error) {
            throw new IllegalStateException("Unable to identify database for immutable-trigger acceptance", error);
        }
    }

    private static void assertTriggerSignal(String description,
            org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        assertThatThrownBy(operation)
            .as(description)
            .satisfies(error -> {
                Throwable cause = error;
                while (cause != null && !(cause instanceof SQLException)) cause = cause.getCause();
                org.assertj.core.api.Assertions.assertThat(cause).isInstanceOf(SQLException.class);
                SQLException sql = (SQLException) cause;
                org.assertj.core.api.Assertions.assertThat(sql.getSQLState()).isEqualTo("45000");
                org.assertj.core.api.Assertions.assertThat(sql.getErrorCode()).isEqualTo(1644);
            });
    }
}
