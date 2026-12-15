#!/usr/bin/env bash
set -euo pipefail
MYSQL_HOST="$MYSQL_HOST"
MYSQL_PORT="$MYSQL_PORT"
MYSQL_USER="$MYSQL_USER"
MYSQL_PASSWORD="$MYSQL_PASSWORD"
MYSQL_SOURCE_DATABASE="$MYSQL_SOURCE_DATABASE"
MYSQL_RESTORE_DATABASE="$MYSQL_RESTORE_DATABASE"
for database in "$MYSQL_SOURCE_DATABASE" "$MYSQL_RESTORE_DATABASE"; do
  if [[ ! "$database" =~ ^[A-Za-z0-9_]+$ ]]; then
    echo "Database names must contain only letters, digits and underscores." >&2
    exit 2
  fi
done
if [[ "$MYSQL_SOURCE_DATABASE" == "$MYSQL_RESTORE_DATABASE" ]]; then
  echo "Restore schema must differ from source schema." >&2
  exit 2
fi
command -v mysql >/dev/null || { echo "mysql client is required." >&2; exit 2; }
command -v mysqldump >/dev/null || { echo "mysqldump client is required." >&2; exit 2; }

export MYSQL_PWD="$MYSQL_PASSWORD"
mysql_exec() {
  mysql --protocol=tcp --host="$MYSQL_HOST" --port="$MYSQL_PORT" --user="$MYSQL_USER" --batch --skip-column-names --raw "$@"
}
DUMP_FILE="$(mktemp)"
SOURCE_TABLES="$(mktemp)"
RESTORE_TABLES="$(mktemp)"
cleanup() {
  mysql_exec --execute="DROP DATABASE IF EXISTS $MYSQL_RESTORE_DATABASE" >/dev/null 2>&1 || true
  rm -f "$DUMP_FILE" "$SOURCE_TABLES" "$RESTORE_TABLES"
}
trap cleanup EXIT

source_exists="$(mysql_exec --execute="SELECT COUNT(*) FROM information_schema.SCHEMATA WHERE SCHEMA_NAME='$MYSQL_SOURCE_DATABASE'")"
if [[ "$source_exists" != "1" ]]; then
  echo "Source schema does not exist." >&2
  exit 1
fi
IFS=$'\t' read -r charset collation < <(
  mysql_exec --execute="SELECT DEFAULT_CHARACTER_SET_NAME, DEFAULT_COLLATION_NAME FROM information_schema.SCHEMATA WHERE SCHEMA_NAME='$MYSQL_SOURCE_DATABASE'"
)
if [[ ! "$charset" =~ ^[A-Za-z0-9_]+$ || ! "$collation" =~ ^[A-Za-z0-9_]+$ ]]; then
  echo "Could not resolve source schema charset/collation safely." >&2
  exit 1
fi
table_count="$(mysql_exec --execute="SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='$MYSQL_SOURCE_DATABASE' AND TABLE_TYPE='BASE TABLE'")"
if [[ ! "$table_count" =~ ^[1-9][0-9]*$ ]]; then
  echo "Source schema contains no base tables." >&2
  exit 1
fi

echo "Dumping disposable MySQL 8.4 schema."
mysqldump --protocol=tcp --host="$MYSQL_HOST" --port="$MYSQL_PORT" --user="$MYSQL_USER" \
  --single-transaction --skip-lock-tables --routines --triggers --events --hex-blob \
  --no-tablespaces --set-gtid-purged=OFF "$MYSQL_SOURCE_DATABASE" > "$DUMP_FILE"
if [[ ! -s "$DUMP_FILE" ]]; then
  echo "mysqldump produced an empty file." >&2
  exit 1
fi

mysql_exec --execute="DROP DATABASE IF EXISTS $MYSQL_RESTORE_DATABASE"
mysql_exec --execute="CREATE DATABASE $MYSQL_RESTORE_DATABASE CHARACTER SET $charset COLLATE $collation"
echo "Restoring to separate disposable schema."
mysql_exec "$MYSQL_RESTORE_DATABASE" < "$DUMP_FILE"

mysql_exec --execute="SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA='$MYSQL_SOURCE_DATABASE' AND TABLE_TYPE='BASE TABLE' ORDER BY TABLE_NAME" > "$SOURCE_TABLES"
mysql_exec --execute="SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA='$MYSQL_RESTORE_DATABASE' AND TABLE_TYPE='BASE TABLE' ORDER BY TABLE_NAME" > "$RESTORE_TABLES"
diff -u "$SOURCE_TABLES" "$RESTORE_TABLES"

while IFS= read -r table; do
  [[ -n "$table" ]] || continue
  if [[ ! "$table" =~ ^[A-Za-z0-9_$]+$ ]]; then
    echo "Unexpected table identifier in information_schema." >&2
    exit 1
  fi
  source_rows="$(mysql_exec --execute="SELECT COUNT(*) FROM $MYSQL_SOURCE_DATABASE.$table")"
  restored_rows="$(mysql_exec --execute="SELECT COUNT(*) FROM $MYSQL_RESTORE_DATABASE.$table")"
  if [[ "$source_rows" != "$restored_rows" ]]; then
    echo "Row-count mismatch for $table: source=$source_rows restored=$restored_rows" >&2
    exit 1
  fi
done < "$SOURCE_TABLES"

compare_metadata_count() {
  local label="$1"
  local sql="$2"
  local source_sql restored_sql source_count restored_count
  source_sql="$(printf '%s' "$sql" | sed "s/__SCHEMA__/$MYSQL_SOURCE_DATABASE/g")"
  restored_sql="$(printf '%s' "$sql" | sed "s/__SCHEMA__/$MYSQL_RESTORE_DATABASE/g")"
  source_count="$(mysql_exec --execute="$source_sql")"
  restored_count="$(mysql_exec --execute="$restored_sql")"
  if [[ "$source_count" != "$restored_count" ]]; then
    echo "$label count mismatch: source=$source_count restored=$restored_count" >&2
    exit 1
  fi
}
compare_metadata_count "Foreign key" "SELECT COUNT(*) FROM information_schema.KEY_COLUMN_USAGE WHERE TABLE_SCHEMA='__SCHEMA__' AND REFERENCED_TABLE_NAME IS NOT NULL"
compare_metadata_count "Check constraint" "SELECT COUNT(*) FROM information_schema.CHECK_CONSTRAINTS WHERE CONSTRAINT_SCHEMA='__SCHEMA__'"
compare_metadata_count "View" "SELECT COUNT(*) FROM information_schema.VIEWS WHERE TABLE_SCHEMA='__SCHEMA__'"
compare_metadata_count "Trigger" "SELECT COUNT(*) FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA='__SCHEMA__'"
compare_metadata_count "Routine" "SELECT COUNT(*) FROM information_schema.ROUTINES WHERE ROUTINE_SCHEMA='__SCHEMA__'"
compare_metadata_count "Event" "SELECT COUNT(*) FROM information_schema.EVENTS WHERE EVENT_SCHEMA='__SCHEMA__'"

echo "MYSQL_BACKUP_RESTORE|PASS|table_count=$table_count|source=$MYSQL_SOURCE_DATABASE|restored=$MYSQL_RESTORE_DATABASE"
