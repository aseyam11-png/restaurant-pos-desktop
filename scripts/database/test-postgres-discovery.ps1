$ErrorActionPreference = "Stop"
Import-Module (Join-Path $PSScriptRoot "PostgresDiscovery.psm1") -Force

$services = @(
    [pscustomobject]@{ Name = "postgresql-x64-9"; Status = "Running" },
    [pscustomobject]@{ Name = "postgresql-x64-18"; Status = "Stopped" },
    [pscustomobject]@{ Name = "postgresql-x64-16"; Status = "Running" }
)

$selected = Select-PostgresService -Services $services -ClientMajor 18
if ($selected.Name -ne "postgresql-x64-18") {
    throw "Expected PostgreSQL 18 service, received '$($selected.Name)'."
}

$selected = Select-PostgresService -Services $services -ClientMajor 16
if ($selected.Name -ne "postgresql-x64-16") {
    throw "Expected PostgreSQL 16 service, received '$($selected.Name)'."
}

$threw = $false
try {
    Select-PostgresService -Services $services -ClientMajor 17 | Out-Null
} catch {
    $threw = $true
}
if (-not $threw) {
    throw "A client/server major-version mismatch must fail closed."
}

Write-Host "PostgreSQL Windows client/service discovery tests passed."
