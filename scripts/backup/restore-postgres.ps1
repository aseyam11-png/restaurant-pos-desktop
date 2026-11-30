$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

if (-not $env:POS_RESTORE_DATABASE_URL) { throw 'Set POS_RESTORE_DATABASE_URL to a separately created empty restore database.' }
if (-not $env:POS_BACKUP_FILE) { throw 'Set POS_BACKUP_FILE to the encrypted backup file.' }
if ($env:POS_RESTORE_CONFIRM -ne 'RESTORE_TO_NEW_EMPTY_DATABASE') { throw 'Set POS_RESTORE_CONFIRM=RESTORE_TO_NEW_EMPTY_DATABASE after verifying the target.' }
if (-not (Test-Path -LiteralPath $env:POS_BACKUP_FILE -PathType Leaf)) { throw 'Backup file does not exist.' }
$manifest = $env:POS_BACKUP_FILE + '.sha256'
if (-not (Test-Path -LiteralPath $manifest -PathType Leaf)) { throw 'Backup checksum manifest is missing.' }
foreach ($command in @('gpg', 'pg_restore', 'psql')) { if (-not (Get-Command $command -ErrorAction SilentlyContinue)) { throw "Missing required command: $command" } }

$expected = ((Get-Content -Raw -LiteralPath $manifest).Trim() -split '\s+')[0].ToLowerInvariant()
$actual = (Get-FileHash -Algorithm SHA256 -Path $env:POS_BACKUP_FILE).Hash.ToLowerInvariant()
if (-not $expected -or $actual -ne $expected) { throw 'Backup checksum verification failed.' }

$tempArchive = Join-Path ([IO.Path]::GetTempPath()) ('restaurant-pos-restore-' + [guid]::NewGuid().ToString('N') + '.dump')
try {
    & gpg --batch --output $tempArchive --decrypt $env:POS_BACKUP_FILE
    if ($LASTEXITCODE -ne 0) { throw "GPG decryption failed with exit code $LASTEXITCODE" }
    & pg_restore --list $tempArchive *> $null
    if ($LASTEXITCODE -ne 0) { throw 'Backup archive is invalid.' }
    $tableCount = (& psql $env:POS_RESTORE_DATABASE_URL -X -A -t -v ON_ERROR_STOP=1 -c "SELECT count(*) FROM pg_catalog.pg_tables WHERE schemaname NOT IN ('pg_catalog','information_schema')").Trim()
    if ($LASTEXITCODE -ne 0 -or $tableCount -notmatch '^\d+$') { throw 'Could not verify restore target contents.' }
    if ($tableCount -ne '0') { throw 'Restore target is not empty; refusing to overwrite data.' }
    & pg_restore --dbname $env:POS_RESTORE_DATABASE_URL --no-owner --no-privileges --exit-on-error --single-transaction $tempArchive
    if ($LASTEXITCODE -ne 0) { throw "pg_restore failed with exit code $LASTEXITCODE" }
    Write-Output 'Restore completed into the verified empty target database.'
} finally {
    Remove-Item -LiteralPath $tempArchive -Force -ErrorAction SilentlyContinue
}
