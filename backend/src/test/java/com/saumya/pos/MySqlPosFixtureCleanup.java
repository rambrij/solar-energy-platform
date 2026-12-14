package com.saumya.pos;

import java.sql.SQLException;
import java.util.Locale;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Test-only reset helper for the shared MySQL test schema.
 *
 * The V9 production migration deliberately makes POS audit/document records
 * append-only. Tests that reuse fixed fixture IDs must temporarily remove only
 * the DELETE guards while clearing fixture rows, then restore the exact guards
 * before the test body executes. Production migration/application code is not
 * changed by this helper.
 */
final class MySqlPosFixtureCleanup {
    private MySqlPosFixtureCleanup() {}

    static void clearPosImmutableArtifacts(JdbcTemplate db) {
        boolean mysql = isMySql(db);
        if (mysql) dropDeleteGuards(db, true);
        try {
            db.update("DELETE FROM pos_credit_notes");
            db.update("DELETE FROM pos_document_records");
            db.update("DELETE FROM pos_audit");
        } finally {
            if (mysql) createDeleteGuards(db, true);
        }
    }

    static void clearAudit(JdbcTemplate db, String sql, Object... args) {
        boolean mysql = isMySql(db);
        if (mysql) dropDeleteGuards(db, false);
        try {
            db.update(sql, args);
        } finally {
            if (mysql) createDeleteGuards(db, false);
        }
    }

    private static boolean isMySql(JdbcTemplate db) {
        try (var connection = db.getDataSource().getConnection()) {
            return connection.getMetaData().getDatabaseProductName()
                .toLowerCase(Locale.ROOT).contains("mysql");
        } catch (SQLException error) {
            throw new IllegalStateException("Cannot identify POS test database", error);
        }
    }

    private static void dropDeleteGuards(JdbcTemplate db, boolean documents) {
        db.execute("DROP TRIGGER IF EXISTS trg_pos_audit_no_delete");
        if (documents) {
            db.execute("DROP TRIGGER IF EXISTS trg_pos_document_records_no_delete");
            db.execute("DROP TRIGGER IF EXISTS trg_pos_credit_notes_no_delete");
        }
    }

    private static void createDeleteGuards(JdbcTemplate db, boolean documents) {
        db.execute("""
            CREATE TRIGGER trg_pos_audit_no_delete
            BEFORE DELETE ON pos_audit FOR EACH ROW
            SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = 'POS audit events cannot be deleted'
            """);
        if (documents) {
            db.execute("""
                CREATE TRIGGER trg_pos_document_records_no_delete
                BEFORE DELETE ON pos_document_records FOR EACH ROW
                SIGNAL SQLSTATE '45000'
                SET MESSAGE_TEXT = 'POS document records cannot be deleted'
                """);
            db.execute("""
                CREATE TRIGGER trg_pos_credit_notes_no_delete
                BEFORE DELETE ON pos_credit_notes FOR EACH ROW
                SIGNAL SQLSTATE '45000'
                SET MESSAGE_TEXT = 'POS credit notes cannot be deleted'
                """);
        }
    }
}
