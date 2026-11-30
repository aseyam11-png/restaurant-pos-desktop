[CmdletBinding()]
param(
    [Parameter(Mandatory=$true)][string]$BackupDirectory
)
$ErrorActionPreference = "Stop"
if ([string]::IsNullOrWhiteSpace($env:PGDATABASE) -or
    [string]::IsNullOrWhiteSpace($env:PGHOST) -or
    [string]::IsNullOrWhiteSpace($env:PGUSER)) {
    throw "Set PGDATABASE, PGHOST and PGUSER in the process environment."
}
if (-not (Get-Command pg_dump -ErrorAction SilentlyContinue) -or
    -not (Get-Command pg_restore -ErrorAction SilentlyContinue)) {
    throw "PostgreSQL client tools (pg_dump and pg_restore) must be installed and available in PATH."
}
New-Item -ItemType Directory -Force -Path $BackupDirectory | Out-Null
$directory = (Resolve-Path $BackupDirectory).Path
$timestamp = (Get-Date).ToUniversalTime().ToString("yyyyMMddTHHmmssZ")
$safeDatabase = $env:PGDATABASE -replace '[^A-Za-z0-9_.-]', '_'
$archive = Join-Path $directory "$safeDatabase-$timestamp.dump"
$tempArchive = Join-Path $directory ([Guid]::NewGuid().ToString() + ".tmp")
$manifest = "$archive.manifest"
try {
    & pg_dump --format=custom --no-owner --no-acl --file=$tempArchive --dbname=$env:PGDATABASE
    if ($LASTEXITCODE -ne 0) { throw "pg_dump failed with exit code $LASTEXITCODE." }
    & pg_restore --list $tempArchive | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "pg_restore could not read the generated archive." }
    $hash = (Get-FileHash -Algorithm SHA256 -Path $tempArchive).Hash.ToLowerInvariant()
    $version = (& pg_dump --version).Trim()
    Move-Item -LiteralPath $tempArchive -Destination $archive
    [ordered]@{
        format = "postgres-custom"
        database = $env:PGDATABASE
        created_utc = $timestamp
        pg_dump_version = $version
        archive = [IO.Path]::GetFileName($archive)
        sha256 = $hash
    } | ConvertTo-Json | Set-Content -Encoding utf8 -Path $manifest
    Write-Output "Backup verified: $archive"
    Write-Output "Manifest: $manifest"
} finally {
    if (Test-Path $tempArchive) { Remove-Item -Force $tempArchive }
}
