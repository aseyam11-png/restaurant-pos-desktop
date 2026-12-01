$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

if (-not $env:POS_DATABASE_URL) { throw 'Set POS_DATABASE_URL to the source PostgreSQL connection URI.' }
if (-not $env:POS_BACKUP_DIR) { throw 'Set POS_BACKUP_DIR to a protected backup directory.' }
if (-not $env:POS_BACKUP_GPG_RECIPIENT) { throw 'Set POS_BACKUP_GPG_RECIPIENT to a GPG public-key recipient.' }
foreach ($command in @('pg_dump', 'gpg')) { if (-not (Get-Command $command -ErrorAction SilentlyContinue)) { throw "Missing required command: $command" } }

$null = New-Item -ItemType Directory -Force -Path $env:POS_BACKUP_DIR
$timestamp = (Get-Date).ToUniversalTime().ToString('yyyyMMddTHHmmssZ')
$base = "restaurant-pos-$timestamp-$PID"
$tempDir = Join-Path $env:POS_BACKUP_DIR ('.' + $base + '-' + [guid]::NewGuid().ToString('N'))
$null = New-Item -ItemType Directory -Path $tempDir
$dump = Join-Path $tempDir 'backup.dump'
$encrypted = Join-Path $tempDir 'backup.dump.gpg'
$manifest = Join-Path $tempDir 'backup.dump.gpg.sha256'
try {
    & pg_dump $env:POS_DATABASE_URL --format=custom --compress=9 --no-owner --no-privileges --file $dump
    if ($LASTEXITCODE -ne 0) { throw "pg_dump failed with exit code $LASTEXITCODE" }
    & gpg --batch --yes --trust-model always --output $encrypted --encrypt --recipient $env:POS_BACKUP_GPG_RECIPIENT $dump
    if ($LASTEXITCODE -ne 0) { throw "GPG encryption failed with exit code $LASTEXITCODE" }
    $hash = (Get-FileHash -Algorithm SHA256 -Path $encrypted).Hash.ToLowerInvariant()
    $archive = Join-Path $env:POS_BACKUP_DIR ($base + '.dump.gpg')
    Move-Item -LiteralPath $encrypted -Destination $archive
    "$hash  $([IO.Path]::GetFileName($archive))" | Set-Content -Encoding ascii -NoNewline -Path ($archive + '.sha256')
    Write-Output "Encrypted backup created: $archive"
} finally {
    Remove-Item -LiteralPath $tempDir -Recurse -Force -ErrorAction SilentlyContinue
}
