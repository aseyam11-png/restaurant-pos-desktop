[CmdletBinding()]
param(
    [int]$Port = 5432,
    [string]$Database = "restaurant_pos",
    [string]$RuntimeUser = "restaurant_pos_runtime",
    [string]$MigratorUser = "restaurant_pos_migrator",
    [string]$LegacyUser = "restaurant_pos"
)

$ErrorActionPreference = "Stop"

Import-Module (Join-Path $PSScriptRoot "PostgresDiscovery.psm1") -Force

$services = @(Get-Service -Name "postgresql-x64-*" -ErrorAction SilentlyContinue)
if ($services.Count -eq 0) {
    if (-not (Get-Command winget -ErrorAction SilentlyContinue)) {
        throw "A PostgreSQL Windows service was not found and WinGet is unavailable. Install PostgreSQL 18 from https://www.postgresql.org/download/windows/ then rerun this script."
    }
    Write-Host "No PostgreSQL server service was found. Installing PostgreSQL 18 using the interactive EDB installer."
    Write-Host "Keep the default local port 5432 and remember the postgres administrator password."
    & winget install --id PostgreSQL.PostgreSQL.18 --exact --interactive --accept-package-agreements --accept-source-agreements
    if ($LASTEXITCODE -ne 0) { throw "WinGet PostgreSQL installation failed (exit $LASTEXITCODE)." }
    $services = @(Get-Service -Name "postgresql-x64-*" -ErrorAction SilentlyContinue)
}

if ($services.Count -eq 0) {
    throw "PostgreSQL installer completed but no Windows PostgreSQL service was registered."
}

$client = Find-PostgresClient
if (-not $client) {
    throw "A PostgreSQL service exists, but psql.exe could not be located. Repair the PostgreSQL installation and rerun this script."
}
$psqlPath = $client.Path
$binDirectory = Split-Path -Parent $psqlPath
$env:Path = "$binDirectory;$env:Path"
$psqlVersion = & $psqlPath --version
if ($LASTEXITCODE -ne 0) { throw "PostgreSQL client tools failed to start." }
Write-Host $psqlVersion

# Never pair an arbitrary PATH client with a different installed server major.
$service = Select-PostgresService -Services $services -ClientMajor $client.Major
if ($service.Status -ne "Running") {
    Start-Service -Name $service.Name
    $service = Get-Service -Name $service.Name
}
if ($service.Status -ne "Running") { throw "PostgreSQL service '$($service.Name)' did not reach Running state." }

$listener = Test-NetConnection -ComputerName "127.0.0.1" -Port $Port -WarningAction SilentlyContinue
if (-not $listener.TcpTestSucceeded) {
    throw "PostgreSQL service is running but 127.0.0.1:$Port is not accepting connections. Check the port selected in the installer."
}

Write-Host ""
Write-Host "PostgreSQL is installed and accepting local connections."
Write-Host "Creating the least-privilege runtime and Flyway roles."
$bootstrap = Join-Path $PSScriptRoot "bootstrap-postgres.ps1"
& $bootstrap -HostName "127.0.0.1" -Port $Port -Database $Database -RuntimeUser $RuntimeUser -MigratorUser $MigratorUser -LegacyUser $LegacyUser
if ($LASTEXITCODE -ne 0) { throw "PostgreSQL role/database bootstrap failed." }

Write-Host ""
Write-Host "Local PostgreSQL setup completed. Existing databases and data directories were not deleted."
