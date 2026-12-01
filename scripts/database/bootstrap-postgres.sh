#!/usr/bin/env bash
set -euo pipefail

HOST_NAME="${PGHOST:-127.0.0.1}"
PORT="${PGPORT:-5432}"
DATABASE="${POS_DB_NAME:-restaurant_pos}"
RUNTIME_USER="${POS_RUNTIME_DB_USER:-restaurant_pos_runtime}"
MIGRATOR_USER="${POS_MIGRATOR_DB_USER:-restaurant_pos_migrator}"
LEGACY_USER="${POS_LEGACY_DB_USER:-restaurant_pos}"
DISABLE_LEGACY_LOGIN="${POS_DISABLE_LEGACY_ROLE:-NO}"
if [[ "$DISABLE_LEGACY_LOGIN" != "NO" && "$DISABLE_LEGACY_LOGIN" != "YES_I_CONFIRMED_NO_OTHER_DEPENDENCIES" ]]; then
  echo "POS_DISABLE_LEGACY_ROLE must be NO or the explicit confirmation token." >&2
  exit 1
fi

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

ADMIN_USER="${POS_PG_ADMIN_USER:-}"
if [[ -z "$ADMIN_USER" ]]; then
  read -r -p "PostgreSQL administrator username (usually postgres): " ADMIN_USER
fi
ADMIN_PASSWORD="${POS_PG_ADMIN_PASSWORD:-}"
if [[ -z "$ADMIN_PASSWORD" ]]; then
  read -r -s -p "PostgreSQL administrator password: " ADMIN_PASSWORD
  printf '\n'
fi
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
  unset PGPASSWORD ADMIN_PASSWORD RUNTIME_PASSWORD MIGRATOR_PASSWORD ESCAPED_RUNTIME_PASSWORD ESCAPED_MIGRATOR_PASSWORD POS_PG_ADMIN_PASSWORD POS_PG_ADMIN_USER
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
REVOKE CREATE ON DATABASE "$DATABASE" FROM PUBLIC;
REVOKE CREATE ON DATABASE "$DATABASE" FROM "$RUNTIME_USER";
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
REVOKE ALL ON SCHEMA public FROM "$RUNTIME_USER";
GRANT USAGE ON SCHEMA public TO "$RUNTIME_USER";
GRANT CONNECT ON DATABASE "$DATABASE" TO "$RUNTIME_USER";

-- Remove role memberships; NOINHERIT alone does not prevent a session from SET ROLE.
SELECT format('REVOKE %I FROM %I', granted.rolname, member.rolname)
FROM pg_auth_members membership
JOIN pg_roles granted ON granted.oid = membership.roleid
JOIN pg_roles member ON member.oid = membership.member
WHERE member.rolname IN ('$RUNTIME_USER', '$MIGRATOR_USER')
\gexec

ALTER DEFAULT PRIVILEGES FOR ROLE "$MIGRATOR_USER" IN SCHEMA public
  REVOKE ALL ON TABLES FROM PUBLIC;
ALTER DEFAULT PRIVILEGES FOR ROLE "$MIGRATOR_USER" IN SCHEMA public
  REVOKE ALL ON SEQUENCES FROM PUBLIC;
ALTER DEFAULT PRIVILEGES FOR ROLE "$MIGRATOR_USER" IN SCHEMA public
  GRANT SELECT, INSERT, UPDATE ON TABLES TO "$RUNTIME_USER";
ALTER DEFAULT PRIVILEGES FOR ROLE "$MIGRATOR_USER" IN SCHEMA public
  REVOKE DELETE ON TABLES FROM "$RUNTIME_USER";
ALTER DEFAULT PRIVILEGES FOR ROLE "$MIGRATOR_USER" IN SCHEMA public
  GRANT USAGE, SELECT ON SEQUENCES TO "$RUNTIME_USER";
SQL

# Transfer any objects accidentally owned by the runtime identity before applying
# table grants. This keeps the runtime account from retaining owner-level powers.
psql -X -v ON_ERROR_STOP=1 -h "$HOST_NAME" -p "$PORT" -U "$ADMIN_USER" -d "$DATABASE" <<SQL
REASSIGN OWNED BY "$RUNTIME_USER" TO "$MIGRATOR_USER";
SQL

if [[ "$LEGACY_EXISTS" == "1" ]]; then
  psql -X -v ON_ERROR_STOP=1 -h "$HOST_NAME" -p "$PORT" -U "$ADMIN_USER" -d "$DATABASE" <<SQL
REASSIGN OWNED BY "$LEGACY_USER" TO "$MIGRATOR_USER";
SQL
  if [[ "$DISABLE_LEGACY_LOGIN" == "YES_I_CONFIRMED_NO_OTHER_DEPENDENCIES" ]]; then
    psql -X -v ON_ERROR_STOP=1 -h "$HOST_NAME" -p "$PORT" -U "$ADMIN_USER" -d postgres <<SQL
ALTER ROLE "$LEGACY_USER" WITH NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS;
SQL
  else
    echo "Legacy role '$LEGACY_USER' remains LOGIN-enabled. Disable it only after checking all other databases/services on this PostgreSQL server."
  fi
fi

psql -X -v ON_ERROR_STOP=1 -h "$HOST_NAME" -p "$PORT" -U "$ADMIN_USER" -d "$DATABASE" <<SQL
REVOKE ALL ON ALL TABLES IN SCHEMA public FROM PUBLIC;
REVOKE ALL ON ALL SEQUENCES IN SCHEMA public FROM PUBLIC;
REVOKE ALL PRIVILEGES ON ALL TABLES IN SCHEMA public FROM "$RUNTIME_USER";
GRANT SELECT, INSERT, UPDATE ON ALL TABLES IN SCHEMA public TO "$RUNTIME_USER";
REVOKE ALL PRIVILEGES ON ALL SEQUENCES IN SCHEMA public FROM "$RUNTIME_USER";
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO "$RUNTIME_USER";

-- Flyway history is readable by runtime but only writable by the migrator.
SELECT format(
  'REVOKE INSERT, UPDATE, DELETE, TRUNCATE, REFERENCES, TRIGGER ON TABLE public.flyway_schema_history FROM %I',
  '$RUNTIME_USER'
)
WHERE to_regclass('public.flyway_schema_history') IS NOT NULL
\gexec
SELECT format(
  'GRANT SELECT ON TABLE public.flyway_schema_history TO %I',
  '$RUNTIME_USER'
)
WHERE to_regclass('public.flyway_schema_history') IS NOT NULL
\gexec
SQL

echo "Separate non-superuser PostgreSQL roles are ready."
echo "Database: $DATABASE"
echo "Runtime role: $RUNTIME_USER (SELECT/INSERT/UPDATE and sequence USAGE/SELECT only; no DELETE, DDL, or schema ownership)"
echo "Migrator role: $MIGRATOR_USER (database/schema owner; used by Flyway)"
if [[ "$DISABLE_LEGACY_LOGIN" == "YES_I_CONFIRMED_NO_OTHER_DEPENDENCIES" ]]; then
  echo "Legacy role: $LEGACY_USER (NOLOGIN; operator explicitly confirmed no other dependencies)"
else
  echo "Legacy role: $LEGACY_USER (login state unchanged; disable only after checking other databases/services)"
fi
echo "Enter both role names and passwords in Restaurant POS. Passwords are stored in the OS credential vault."
