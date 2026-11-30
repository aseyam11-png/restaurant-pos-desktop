param(
    [string]$HostName = "127.0.0.1",
    [int]$Port = 5432,
    [string]$Database = "restaurant_pos",
    [string]$RuntimeUser = "restaurant_pos_runtime",
    [string]$MigratorUser = "restaurant_pos_migrator",
    [string]$LegacyUser = "restaurant_pos"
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

$adminUser = Read-Host "PostgreSQL administrator username (usually postgres)"
if ([string]::IsNullOrWhiteSpace($adminUser) -or $adminUser -eq $RuntimeUser -or $adminUser -eq $MigratorUser -or $adminUser -eq $LegacyUser) {
    throw "Administrator username must be provided and must differ from the application roles."
}
$adminPassword = Read-SecretText "PostgreSQL administrator password"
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
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO "$RuntimeUser";
GRANT CONNECT ON DATABASE "$Database" TO "$RuntimeUser";
ALTER DEFAULT PRIVILEGES FOR ROLE "$MigratorUser" IN SCHEMA public
  GRANT SELECT, INSERT, UPDATE ON TABLES TO "$RuntimeUser";
ALTER DEFAULT PRIVILEGES FOR ROLE "$MigratorUser" IN SCHEMA public
  REVOKE DELETE ON TABLES FROM "$RuntimeUser";
ALTER DEFAULT PRIVILEGES FOR ROLE "$MigratorUser" IN SCHEMA public
  GRANT USAGE, SELECT ON SEQUENCES TO "$RuntimeUser";
"@
    $databaseSetupSql | & psql -X -v ON_ERROR_STOP=1 -h $HostName -p $Port -U $adminUser -d $Database
    if ($LASTEXITCODE -ne 0) { throw "Could not apply runtime DML grants." }

    if ($legacyExists.Trim() -eq "1") {
        $reassignSql = 'REASSIGN OWNED BY "{0}" TO "{1}";' -f $LegacyUser, $MigratorUser
        $reassignSql | & psql -X -v ON_ERROR_STOP=1 -h $HostName -p $Port -U $adminUser -d $Database
        if ($LASTEXITCODE -ne 0) { throw "Could not transfer existing database objects to the migrator role." }
        $disableLegacySql = 'ALTER ROLE "{0}" WITH NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS;' -f $LegacyUser
        & psql -X -v ON_ERROR_STOP=1 -h $HostName -p $Port -U $adminUser -d postgres -c $disableLegacySql
        if ($LASTEXITCODE -ne 0) { throw "Could not disable the legacy database login." }
    }

    $existingGrantsSql = @"
REVOKE ALL PRIVILEGES ON ALL TABLES IN SCHEMA public FROM "$RuntimeUser";
GRANT SELECT, INSERT, UPDATE ON ALL TABLES IN SCHEMA public TO "$RuntimeUser";
REVOKE ALL PRIVILEGES ON ALL SEQUENCES IN SCHEMA public FROM "$RuntimeUser";
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO "$RuntimeUser";
"@
    $existingGrantsSql | & psql -X -v ON_ERROR_STOP=1 -h $HostName -p $Port -U $adminUser -d $Database
    if ($LASTEXITCODE -ne 0) { throw "Could not grant runtime access to existing tables and sequences." }

    Write-Host "Separate non-superuser PostgreSQL roles are ready."
    Write-Host "Database: $Database"
    Write-Host "Runtime role: $RuntimeUser (SELECT/INSERT/UPDATE only; no DELETE, DDL, or schema ownership)"
    Write-Host "Migrator role: $MigratorUser (database/schema owner; used by Flyway)"
    Write-Host "Legacy role: $LegacyUser (NOLOGIN after ownership transfer, when it existed)"
    Write-Host "Enter both role names and passwords in Restaurant POS. Passwords are stored in the OS credential vault."
}
finally {
    Remove-Item Env:PGPASSWORD -ErrorAction SilentlyContinue
    $adminPassword = $null
    $runtimePassword = $null
    $migratorPassword = $null
    $escapedRuntimePassword = $null
    $escapedMigratorPassword = $null
}
