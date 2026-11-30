[CmdletBinding()]
param(
    [Parameter(Mandatory=$true)][string]$Archive,
    [Parameter(Mandatory=$true)][string]$Manifest,
    [Parameter(Mandatory=$true)][ValidatePattern('^[A-Za-z][A-Za-z0-9_]{0,62}$')][string]$TargetDatabase
)
$ErrorActionPreference = "Stop"
if (-not (Test-Path -LiteralPath $Archive -PathType Leaf) -or
    -not (Test-Path -LiteralPath $Manifest -PathType Leaf)) {
    throw "Backup archive or manifest was not found."
}
if (-not (Get-Command pg_restore -ErrorAction SilentlyContinue) -or
    -not (Get-Command psql -ErrorAction SilentlyContinue)) {
    throw "PostgreSQL client tools (pg_restore and psql) must be installed and available in PATH."
}
$metadata = Get-Content -Raw -LiteralPath $Manifest | ConvertFrom-Json
if ($metadata.archive -ne [IO.Path]::GetFileName($Archive)) { throw "Manifest archive name mismatch." }
$actualHash = (Get-FileHash -Algorithm SHA256 -Path $Archive).Hash.ToLowerInvariant()
if ($actualHash -ne $metadata.sha256.ToLowerInvariant()) { throw "Backup checksum mismatch." }

& pg_restore --list $Archive | Out-Null
if ($LASTEXITCODE -ne 0) { throw "Backup archive is invalid." }
$query = "SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE c.relkind IN ('r','p','v','m','S') AND n.nspname NOT IN ('pg_catalog','information_schema') AND n.nspname NOT LIKE 'pg_toast%';"
$count = (& psql --no-psqlrc --tuples-only --no-align --dbname=$TargetDatabase --command=$query).Trim()
if ($LASTEXITCODE -ne 0) { throw "Could not inspect the target database." }
if ([int]$count -ne 0) { throw "Target database is not empty. Restore into a new empty database; no objects were removed." }

& pg_restore --exit-on-error --no-owner --no-privileges --dbname=$TargetDatabase $Archive
if ($LASTEXITCODE -ne 0) { throw "pg_restore failed with exit code $LASTEXITCODE. Inspect the target database before retrying." }
$restoredCount = (& psql --no-psqlrc --tuples-only --no-align --dbname=$TargetDatabase --command=$query).Trim()
if ($LASTEXITCODE -ne 0 -or [int]$restoredCount -le 0) { throw "Restore did not produce user relations." }
Write-Output "Restore completed and verified: $restoredCount user relations detected."
