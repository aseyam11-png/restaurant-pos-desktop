#!/usr/bin/env bash
set -euo pipefail

HOST_NAME="${PGHOST:-127.0.0.1}"
PORT="${PGPORT:-5432}"
DATABASE="${POS_DB_NAME:-restaurant_pos}"
RUNTIME_USER="${POS_RUNTIME_DB_USER:-restaurant_pos_runtime}"
MIGRATOR_USER="${POS_MIGRATOR_DB_USER:-restaurant_pos_migrator}"
LEGACY_USER="${POS_LEGACY_DB_USER:-restaurant_pos}"

validate_identifier() {
  local value="$1"
  local label="$2"
  if [[ ! "$value" =~ ^[A-Za-z][A-Za-z0-9_]{0,62}$ ]]; then
    printf '%s must start with a letter and contain only letters, digits, or underscores.\n' "$label" >&2
    exit 1
  fi
}

validate_identifier "$DATABASE" "Database"
validate_identifier "$RUNTIME_USER" "Runtime role"
validate_identifier "$MIGRATOR_USER" "Migrator role"
validate_identifier "$LEGACY_USER" "Legacy role"
if [[ "$RUNTIME_USER" == "$MIGRATOR_USER" || "$RUNTIME_USER" == "$LEGACY_USER" || "$MIGRATOR_USER" == "$LEGACY_USER" ]]; then
  echo "Runtime, migrator, and legacy role names must be different." >&2
  exit 1
fi
command -v psql >/dev/null 2>&1 || { echo "psql not found. Install PostgreSQL client tools first." >&2; exit 1; }

read -r -p "PostgreSQL administrator username (usually postgres): " ADMIN_USER
read -r -s -p "PostgreSQL administrator password: " ADMIN_PASSWORD
printf '\n'
read -r -s -p "New runtime database password (DML only): " RUNTIME_PASSWORD
printf '\n'
read -r -s -p "New migrator database password (Flyway DDL): " MIGRATOR_PASSWORD
printf '\n'

for item in "$RUNTIME_PASSWORD" "$MIGRATOR_PASSWORD"; do
  if [[ -z "$item" || ${#item} -gt 256 ]]; then
    echo "Database role passwords must contain 1 to 256 characters." >&2
    exit 1
  fi
done
if [[ "$RUNTIME_PASSWORD" == "$MIGRATOR_PASSWORD" ]]; then
  echo "Runtime and migrator passwords must be different." >&2
  exit 1
fi

if [[ -z "$ADMIN_USER" || "$ADMIN_USER" == "$RUNTIME_USER" || "$ADMIN_USER" == "$MIGRATOR_USER" || "$ADMIN_USER" == "$LEGACY_USER" ]]; then
  echo "Administrator username must be provided and must differ from the application roles." >&2
  exit 1
fi

export PGPASSWORD="$ADMIN_PASSWORD"
cleanup() {
  unset PGPASSWORD ADMIN_PASSWORD RUNTIME_PASSWORD MIGRATOR_PASSWORD ESCAPED_RUNTIME_PASSWORD ESCAPED_MIGRATOR_PASSWORD
}
trap cleanup EXIT

# Secrets are sent to psql over stdin, never as command-line arguments.
ESCAPED_RUNTIME_PASSWORD="${RUNTIME_PASSWORD//\'/\'\'}"
ESCAPED_MIGRATOR_PASSWORD="${MIGRATOR_PASSWORD//\'/\'\'}"

RUNTIME_EXISTS="$(psql -X -v ON_ERROR_STOP=1 -h "$HOST_NAME" -p "$PORT" -U "$ADMIN_USER" -d postgres -tAc "SELECT 1 FROM pg_roles WHERE rolname = '$RUNTIME_USER'")"
if [[ "$RUNTIME_EXISTS" == "1" ]]; then
  psql -X -v ON_ERROR_STOP=1 -h "$HOST_NAME" -p "$PORT" -U "$ADMIN_USER" -d postgres <<SQL
ALTER ROLE "$RUNTIME_USER" WITH LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD '$ESCAPED_RUNTIME_PASSWORD';
SQL
else
  psql -X -v ON_ERROR_STOP=1 -h "$HOST_NAME" -p "$PORT" -U "$ADMIN_USER" -d postgres <<SQL
CREATE ROLE "$RUNTIME_USER" WITH LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD '$ESCAPED_RUNTIME_PASSWORD';
SQL
fi

MIGRATOR_EXISTS="$(psql -X -v ON_ERROR_STOP=1 -h "$HOST_NAME" -p "$PORT" -U "$ADMIN_USER" -d postgres -tAc "SELECT 1 FROM pg_roles WHERE rolname = '$MIGRATOR_USER'")"
if [[ "$MIGRATOR_EXISTS" == "1" ]]; then
  psql -X -v ON_ERROR_STOP=1 -h "$HOST_NAME" -p "$PORT" -U "$ADMIN_USER" -d postgres <<SQL
ALTER ROLE "$MIGRATOR_USER" WITH LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD '$ESCAPED_MIGRATOR_PASSWORD';
SQL
else
  psql -X -v ON_ERROR_STOP=1 -h "$HOST_NAME" -p "$PORT" -U "$ADMIN_USER" -d postgres <<SQL
CREATE ROLE "$MIGRATOR_USER" WITH LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD '$ESCAPED_MIGRATOR_PASSWORD';
SQL
fi

DB_EXISTS="$(psql -X -v ON_ERROR_STOP=1 -h "$HOST_NAME" -p "$PORT" -U "$ADMIN_USER" -d postgres -tAc "SELECT 1 FROM pg_database WHERE datname = '$DATABASE'")"
if [[ "$DB_EXISTS" == "1" ]]; then
  psql -X -v ON_ERROR_STOP=1 -h "$HOST_NAME" -p "$PORT" -U "$ADMIN_USER" -d postgres -c "ALTER DATABASE \"$DATABASE\" OWNER TO \"$MIGRATOR_USER\";"
else
  psql -X -v ON_ERROR_STOP=1 -h "$HOST_NAME" -p "$PORT" -U "$ADMIN_USER" -d postgres -c "CREATE DATABASE \"$DATABASE\" OWNER \"$MIGRATOR_USER\";"
fi

LEGACY_EXISTS="$(psql -X -v ON_ERROR_STOP=1 -h "$HOST_NAME" -p "$PORT" -U "$ADMIN_USER" -d postgres -tAc "SELECT 1 FROM pg_roles WHERE rolname = '$LEGACY_USER'")"
psql -X -v ON_ERROR_STOP=1 -h "$HOST_NAME" -p "$PORT" -U "$ADMIN_USER" -d "$DATABASE" <<SQL
ALTER SCHEMA public OWNER TO "$MIGRATOR_USER";
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO "$RUNTIME_USER";
GRANT CONNECT ON DATABASE "$DATABASE" TO "$RUNTIME_USER";
ALTER DEFAULT PRIVILEGES FOR ROLE "$MIGRATOR_USER" IN SCHEMA public
  GRANT SELECT, INSERT, UPDATE ON TABLES TO "$RUNTIME_USER";
ALTER DEFAULT PRIVILEGES FOR ROLE "$MIGRATOR_USER" IN SCHEMA public
  REVOKE DELETE ON TABLES FROM "$RUNTIME_USER";
ALTER DEFAULT PRIVILEGES FOR ROLE "$MIGRATOR_USER" IN SCHEMA public
  GRANT USAGE, SELECT ON SEQUENCES TO "$RUNTIME_USER";
SQL

if [[ "$LEGACY_EXISTS" == "1" ]]; then
  psql -X -v ON_ERROR_STOP=1 -h "$HOST_NAME" -p "$PORT" -U "$ADMIN_USER" -d "$DATABASE" <<SQL
REASSIGN OWNED BY "$LEGACY_USER" TO "$MIGRATOR_USER";
SQL
  psql -X -v ON_ERROR_STOP=1 -h "$HOST_NAME" -p "$PORT" -U "$ADMIN_USER" -d postgres <<SQL
ALTER ROLE "$LEGACY_USER" WITH NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS;
SQL
fi

psql -X -v ON_ERROR_STOP=1 -h "$HOST_NAME" -p "$PORT" -U "$ADMIN_USER" -d "$DATABASE" <<SQL
REVOKE ALL PRIVILEGES ON ALL TABLES IN SCHEMA public FROM "$RUNTIME_USER";
GRANT SELECT, INSERT, UPDATE ON ALL TABLES IN SCHEMA public TO "$RUNTIME_USER";
REVOKE ALL PRIVILEGES ON ALL SEQUENCES IN SCHEMA public FROM "$RUNTIME_USER";
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO "$RUNTIME_USER";
SQL

echo "Separate non-superuser PostgreSQL roles are ready."
echo "Database: $DATABASE"
echo "Runtime role: $RUNTIME_USER (SELECT/INSERT/UPDATE and sequence USAGE/SELECT only; no DELETE, DDL, or schema ownership)"
echo "Migrator role: $MIGRATOR_USER (database/schema owner; used by Flyway)"
echo "Legacy role: $LEGACY_USER (NOLOGIN after ownership transfer, when it existed)"
echo "Enter both role names and passwords in Restaurant POS. Passwords are stored in the OS credential vault."
