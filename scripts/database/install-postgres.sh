#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd -- "$SCRIPT_DIR/../.." && pwd)"
PORT="${POS_DB_PORT:-5432}"
DATABASE="${POS_DB_NAME:-restaurant_pos}"
RUNTIME_USER="${POS_RUNTIME_DB_USER:-restaurant_pos_runtime}"
MIGRATOR_USER="${POS_MIGRATOR_DB_USER:-restaurant_pos_migrator}"
LEGACY_USER="${POS_LEGACY_DB_USER:-restaurant_pos}"
FORMULA="postgresql@18"

SERVER_ALREADY_RUNNING="NO"
if command -v pg_isready >/dev/null 2>&1 &&
   pg_isready -h "127.0.0.1" -p "$PORT" -q; then
  SERVER_ALREADY_RUNNING="YES"
  echo "Detected a PostgreSQL server already listening on 127.0.0.1:$PORT. Reusing it without changing its administrator password."
fi

if [[ "$SERVER_ALREADY_RUNNING" == "NO" ]]; then
  command -v brew >/dev/null 2>&1 || {
    echo "PostgreSQL is not running and Homebrew is unavailable. Install Homebrew from https://brew.sh and rerun this script." >&2
    exit 1
  }

  if ! brew list --versions "$FORMULA" >/dev/null 2>&1; then
    echo "Installing PostgreSQL 18 using Homebrew."
    brew install "$FORMULA"
  fi

  BREW_PREFIX="$(brew --prefix "$FORMULA")"
  export PATH="$BREW_PREFIX/bin:$PATH"
  command -v psql >/dev/null 2>&1 || { echo "PostgreSQL client tools were not found after installation." >&2; exit 1; }

  echo "Starting the PostgreSQL 18 user service."
  brew services start "$FORMULA"

  for attempt in {1..30}; do
    if pg_isready -h "127.0.0.1" -p "$PORT" -q; then
      break
    fi
    if [[ "$attempt" == "30" ]]; then
      echo "PostgreSQL did not become ready on 127.0.0.1:$PORT." >&2
      exit 1
    fi
    sleep 2
  done
else
  command -v psql >/dev/null 2>&1 || {
    echo "A local PostgreSQL server is running, but psql is not in PATH. Install the PostgreSQL client tools and rerun this script." >&2
    exit 1
  }
fi

if [[ "$SERVER_ALREADY_RUNNING" == "YES" ]]; then
  DEFAULT_ADMIN_USER="postgres"
else
  DEFAULT_ADMIN_USER="$(id -un)"
fi
read -r -p "PostgreSQL administrator username [$DEFAULT_ADMIN_USER]: " ADMIN_USER
ADMIN_USER="${ADMIN_USER:-$DEFAULT_ADMIN_USER}"
read -r -s -p "PostgreSQL administrator password: " ADMIN_PASSWORD
printf '\n'
if [[ -z "$ADMIN_PASSWORD" || ${#ADMIN_PASSWORD} -gt 256 ]]; then
  echo "Administrator password must contain 1 to 256 characters." >&2
  exit 1
fi

export POS_PG_ADMIN_USER="$ADMIN_USER"
export POS_PG_ADMIN_PASSWORD="$ADMIN_PASSWORD"
trap 'unset ADMIN_PASSWORD POS_PG_ADMIN_USER POS_PG_ADMIN_PASSWORD PGPASSWORD ESCAPED_ADMIN_PASSWORD' EXIT

if [[ "$SERVER_ALREADY_RUNNING" == "NO" ]]; then
  ESCAPED_ADMIN_PASSWORD="${ADMIN_PASSWORD//\'/\'\'}"
  # Fresh Homebrew clusters authenticate the current OS account through the local socket.
  # Set its password once so the shared bootstrap can use loopback TCP.
  psql -X -v ON_ERROR_STOP=1 -d postgres <<SQL
ALTER ROLE "$ADMIN_USER" WITH LOGIN PASSWORD '$ESCAPED_ADMIN_PASSWORD';
SQL
  unset ESCAPED_ADMIN_PASSWORD
fi

export PGHOST="127.0.0.1"
export PGPORT="$PORT"
export PGPASSWORD="$ADMIN_PASSWORD"
if ! psql -X -h "$PGHOST" -p "$PGPORT" -U "$ADMIN_USER" -d postgres -tAc "SELECT 1" >/dev/null; then
  echo "Could not authenticate to PostgreSQL at $PGHOST:$PGPORT. Verify the administrator username, password, and host authentication rules." >&2
  exit 1
fi
unset PGPASSWORD ADMIN_PASSWORD

export POS_DB_NAME="$DATABASE"
export POS_RUNTIME_DB_USER="$RUNTIME_USER"
export POS_MIGRATOR_DB_USER="$MIGRATOR_USER"
export POS_LEGACY_DB_USER="$LEGACY_USER"

echo "Creating the least-privilege runtime and Flyway roles."
"$REPO_ROOT/scripts/database/bootstrap-postgres.sh"
echo "Local PostgreSQL setup completed. Existing database data and administrator credentials were preserved."
