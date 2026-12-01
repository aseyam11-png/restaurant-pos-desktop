param(
    [string]$HostName = "127.0.0.1",
    [int]$Port = 5432,
    [string]$Database = "restaurant_pos",
    [string]$RuntimeUser = "restaurant_pos_runtime",
    [string]$MigratorUser = "restaurant_pos_migrator",
    [string]$LegacyUser = "restaurant_pos",
    [switch]$DisableLegacyLogin
)

$ErrorActionPreference = "Stop"

function Read-SecretText([string]$Prompt) {
    $secure = Read-Host $Prompt -AsSecureString
    $ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try {
        return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr)
    }
    finally {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr)
    }
}

function Assert-Identifier([string]$Value, [string]$Label) {
    if ($Value -notmatch '^[A-Za-z][A-Za-z0-9_]{0,62}$') {
        throw "$Label must start with a letter and contain only letters, digits, or underscores."
    }
}

Assert-Identifier $Database "Database"
Assert-Identifier $RuntimeUser "Runtime role"
Assert-Identifier $MigratorUser "Migrator role"
Assert-Identifier $LegacyUser "Legacy role"
if ($RuntimeUser -eq $MigratorUser -or $RuntimeUser -eq $LegacyUser -or $MigratorUser -eq $LegacyUser) {
    throw "Runtime, migrator, and legacy role names must be different."
}
if (-not (Get-Command psql -ErrorAction SilentlyContinue)) {
    throw "psql was not found. Install PostgreSQL client tools and add its bin directory to PATH."
}

$adminUser = if ($env:POS_PG_ADMIN_USER) { $env:POS_PG_ADMIN_USER } else { Read-Host "PostgreSQL administrator username (usually postgres)" }
if ([string]::IsNullOrWhiteSpace($adminUser) -or $adminUser -eq $RuntimeUser -or $adminUser -eq $MigratorUser -or $adminUser -eq $LegacyUser) {
    throw "Administrator username must be provided and must differ from the application roles."
}
$adminPassword = if ($env:POS_PG_ADMIN_PASSWORD) { $env:POS_PG_ADMIN_PASSWORD } else { Read-SecretText "PostgreSQL administrator password" }
$runtimePassword = Read-SecretText "New runtime database password (DML only)"
$migratorPassword = Read-SecretText "New migrator database password (Flyway DDL)"
if ([string]::IsNullOrWhiteSpace($runtimePassword) -or $runtimePassword.Length -gt 256) {
    throw "Runtime password must contain 1 to 256 characters."
}
if ([string]::IsNullOrWhiteSpace($migratorPassword) -or $migratorPassword.Length -gt 256) {
    throw "Migrator password must contain 1 to 256 characters."
}
if ($runtimePassword -eq $migratorPassword) {
    throw "Runtime and migrator passwords must be different."
}

$escapedRuntimePassword = $runtimePassword.Replace("'", "''")
$escapedMigratorPassword = $migratorPassword.Replace("'", "''")
try {
    $env:PGPASSWORD = $adminPassword

    # Passwords are provided over psql stdin, never as command-line arguments.
    $roleExists = & psql -X -v ON_ERROR_STOP=1 -h $HostName -p $Port -U $adminUser -d postgres -tAc ("SELECT 1 FROM pg_roles WHERE rolname = '{0}'" -f $RuntimeUser)
    if ($LASTEXITCODE -ne 0) { throw "Could not query PostgreSQL runtime role." }
    if ($roleExists.Trim() -eq "1") {
        $runtimeRoleSql = 'ALTER ROLE "{0}" WITH LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD ''{1}'';' -f $RuntimeUser, $escapedRuntimePassword
    } else {
        $runtimeRoleSql = 'CREATE ROLE "{0}" WITH LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD ''{1}'';' -f $RuntimeUser, $escapedRuntimePassword
    }
    $runtimeRoleSql | & psql -X -v ON_ERROR_STOP=1 -h $HostName -p $Port -U $adminUser -d postgres
    if ($LASTEXITCODE -ne 0) { throw "Could not create or update the runtime role." }

    $migratorExists = & psql -X -v ON_ERROR_STOP=1 -h $HostName -p $Port -U $adminUser -d postgres -tAc ("SELECT 1 FROM pg_roles WHERE rolname = '{0}'" -f $MigratorUser)
    if ($LASTEXITCODE -ne 0) { throw "Could not query PostgreSQL migrator role." }
    if ($migratorExists.Trim() -eq "1") {
        $migratorRoleSql = 'ALTER ROLE "{0}" WITH LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD ''{1}'';' -f $MigratorUser, $escapedMigratorPassword
    } else {
        $migratorRoleSql = 'CREATE ROLE "{0}" WITH LOGIN NOINHERIT NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD ''{1}'';' -f $MigratorUser, $escapedMigratorPassword
    }
    $migratorRoleSql | & psql -X -v ON_ERROR_STOP=1 -h $HostName -p $Port -U $adminUser -d postgres
    if ($LASTEXITCODE -ne 0) { throw "Could not create or update the migrator role." }

    $databaseExists = & psql -X -v ON_ERROR_STOP=1 -h $HostName -p $Port -U $adminUser -d postgres -tAc ("SELECT 1 FROM pg_database WHERE datname = '{0}'" -f $Database)
    if ($LASTEXITCODE -ne 0) { throw "Could not query PostgreSQL databases." }
    if ($databaseExists.Trim() -eq "1") {
        $databaseSql = 'ALTER DATABASE "{0}" OWNER TO "{1}";' -f $Database, $MigratorUser
    } else {
        $databaseSql = 'CREATE DATABASE "{0}" OWNER "{1}";' -f $Database, $MigratorUser
    }
    & psql -X -v ON_ERROR_STOP=1 -h $HostName -p $Port -U $adminUser -d postgres -c $databaseSql
    if ($LASTEXITCODE -ne 0) { throw "Could not create or assign the application database." }

    $legacyExists = & psql -X -v ON_ERROR_STOP=1 -h $HostName -p $Port -U $adminUser -d postgres -tAc ("SELECT 1 FROM pg_roles WHERE rolname = '{0}'" -f $LegacyUser)
    if ($LASTEXITCODE -ne 0) { throw "Could not query the legacy application role." }

    $databaseSetupSql = @"
ALTER SCHEMA public OWNER TO "$MigratorUser";
REVOKE CREATE ON DATABASE "$Database" FROM PUBLIC;
REVOKE CREATE ON DATABASE "$Database" FROM "$RuntimeUser";
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
REVOKE ALL ON SCHEMA public FROM "$RuntimeUser";
GRANT USAGE ON SCHEMA public TO "$RuntimeUser";
GRANT CONNECT ON DATABASE "$Database" TO "$RuntimeUser";

SELECT format('REVOKE %I FROM %I', granted.rolname, member.rolname)
FROM pg_auth_members membership
JOIN pg_roles granted ON granted.oid = membership.roleid
JOIN pg_roles member ON member.oid = membership.member
WHERE member.rolname IN ('$RuntimeUser', '$MigratorUser')
\gexec

ALTER DEFAULT PRIVILEGES FOR ROLE "$MigratorUser" IN SCHEMA public
  REVOKE ALL ON TABLES FROM PUBLIC;
ALTER DEFAULT PRIVILEGES FOR ROLE "$MigratorUser" IN SCHEMA public
  REVOKE ALL ON SEQUENCES FROM PUBLIC;
ALTER DEFAULT PRIVILEGES FOR ROLE "$MigratorUser" IN SCHEMA public
  GRANT SELECT, INSERT, UPDATE ON TABLES TO "$RuntimeUser";
ALTER DEFAULT PRIVILEGES FOR ROLE "$MigratorUser" IN SCHEMA public
  REVOKE DELETE ON TABLES FROM "$RuntimeUser";
ALTER DEFAULT PRIVILEGES FOR ROLE "$MigratorUser" IN SCHEMA public
  GRANT USAGE, SELECT ON SEQUENCES TO "$RuntimeUser";
"@
    $databaseSetupSql | & psql -X -v ON_ERROR_STOP=1 -h $HostName -p $Port -U $adminUser -d $Database
    if ($LASTEXITCODE -ne 0) { throw "Could not apply runtime DML grants." }

    $runtimeReassignSql = 'REASSIGN OWNED BY "{0}" TO "{1}";' -f $RuntimeUser, $MigratorUser
    $runtimeReassignSql | & psql -X -v ON_ERROR_STOP=1 -h $HostName -p $Port -U $adminUser -d $Database
    if ($LASTEXITCODE -ne 0) { throw "Could not transfer objects owned by the runtime role to the migrator." }

    if ($legacyExists.Trim() -eq "1") {
        $reassignSql = 'REASSIGN OWNED BY "{0}" TO "{1}";' -f $LegacyUser, $MigratorUser
        $reassignSql | & psql -X -v ON_ERROR_STOP=1 -h $HostName -p $Port -U $adminUser -d $Database
        if ($LASTEXITCODE -ne 0) { throw "Could not transfer existing database objects to the migrator role." }
        if ($DisableLegacyLogin) {
            $disableLegacySql = 'ALTER ROLE "{0}" WITH NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS;' -f $LegacyUser
            & psql -X -v ON_ERROR_STOP=1 -h $HostName -p $Port -U $adminUser -d postgres -c $disableLegacySql
            if ($LASTEXITCODE -ne 0) { throw "Could not disable the legacy database login." }
        } else {
            Write-Warning "Legacy role '$LegacyUser' remains LOGIN-enabled. Disable it only after checking all other databases/services on this PostgreSQL server."
        }
    }

    $existingGrantsSql = @"
REVOKE ALL ON ALL TABLES IN SCHEMA public FROM PUBLIC;
REVOKE ALL ON ALL SEQUENCES IN SCHEMA public FROM PUBLIC;
REVOKE ALL PRIVILEGES ON ALL TABLES IN SCHEMA public FROM "$RuntimeUser";
GRANT SELECT, INSERT, UPDATE ON ALL TABLES IN SCHEMA public TO "$RuntimeUser";
REVOKE ALL PRIVILEGES ON ALL SEQUENCES IN SCHEMA public FROM "$RuntimeUser";
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO "$RuntimeUser";
SELECT format('REVOKE INSERT, UPDATE, DELETE, TRUNCATE, REFERENCES, TRIGGER ON TABLE public.flyway_schema_history FROM %I', '$RuntimeUser')
WHERE to_regclass('public.flyway_schema_history') IS NOT NULL
\gexec
SELECT format('GRANT SELECT ON TABLE public.flyway_schema_history TO %I', '$RuntimeUser')
WHERE to_regclass('public.flyway_schema_history') IS NOT NULL
\gexec
"@
    $existingGrantsSql | & psql -X -v ON_ERROR_STOP=1 -h $HostName -p $Port -U $adminUser -d $Database
    if ($LASTEXITCODE -ne 0) { throw "Could not grant runtime access to existing tables and sequences." }

    Write-Host "Separate non-superuser PostgreSQL roles are ready."
    Write-Host "Database: $Database"
    Write-Host "Runtime role: $RuntimeUser (SELECT/INSERT/UPDATE only; no DELETE, DDL, or schema ownership)"
    Write-Host "Migrator role: $MigratorUser (database/schema owner; used by Flyway)"
    if ($DisableLegacyLogin) {
        Write-Host "Legacy role: $LegacyUser (NOLOGIN; operator explicitly confirmed no other dependencies)"
    } else {
        Write-Host "Legacy role: $LegacyUser (login state unchanged; disable only after checking other databases/services)"
    }
    Write-Host "Enter both role names and passwords in Restaurant POS. Passwords are stored in the OS credential vault."
}
finally {
    Remove-Item Env:PGPASSWORD, Env:POS_PG_ADMIN_PASSWORD, Env:POS_PG_ADMIN_USER -ErrorAction SilentlyContinue
    $adminPassword = $null
    $runtimePassword = $null
    $migratorPassword = $null
    $escapedRuntimePassword = $null
    $escapedMigratorPassword = $null
}
