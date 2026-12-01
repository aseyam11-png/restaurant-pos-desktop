Set-StrictMode -Version Latest

function Get-PostgresClientMajor {
    param([Parameter(Mandatory)][string]$ClientPath)

    if (-not (Test-Path -LiteralPath $ClientPath -PathType Leaf)) {
        throw "PostgreSQL client executable does not exist: $ClientPath"
    }

    $versionOutput = & $ClientPath --version 2>&1
    if ($LASTEXITCODE -ne 0) {
        throw "Could not read the PostgreSQL client version from '$ClientPath'."
    }
    if ("$versionOutput" -notmatch '\\bPostgreSQL\\)\\s+(\\d+)\\.') {
        throw "Could not parse the PostgreSQL major version from '$versionOutput'."
    }
    return [int]$Matches[1]
}

function Find-PostgresClient {
    $root = Join-Path $env:ProgramFiles "PostgreSQL"
    if (Test-Path -LiteralPath $root -PathType Container) {
        $candidates = @(
            Get-ChildItem -LiteralPath $root -Directory -ErrorAction SilentlyContinue |
                Where-Object { $_.Name -match '^\\d+$' } |
                Sort-Object { [int]$_.Name } -Descending
        )
        foreach ($candidate in $candidates) {
            $path = Join-Path $candidate.FullName "bin\\psql.exe"
            if (Test-Path -LiteralPath $path -PathType Leaf) {
                return [pscustomobject]@{
                    Path = $path
                    Major = [int]$candidate.Name
                }
            }
        }
    }

    $command = Get-Command psql.exe -ErrorAction SilentlyContinue
    if (-not $command) { $command = Get-Command psql -ErrorAction SilentlyContinue }
    if ($command) {
        $major = Get-PostgresClientMajor -ClientPath $command.Source
        return [pscustomobject]@{ Path = $command.Source; Major = $major }
    }
    return $null
}

function Select-PostgresService {
    param(
        [Parameter(Mandatory)][object[]]$Services,
        [Parameter(Mandatory)][int]$ClientMajor
    )

    $matching = @(
        $Services | Where-Object {
            $_.Name -match '^postgresql-x64-(\\d+)$' -and [int]$Matches[1] -eq $ClientMajor
        }
    )
    if ($matching.Count -eq 0) {
        $names = ($Services | ForEach-Object { $_.Name }) -join ", "
        throw "No PostgreSQL Windows service matches client major version $ClientMajor. Detected services: $names"
    }

    return $matching | Sort-Object @{ Expression = { if ($_.Status -eq "Running") { 1 } else { 0 } }; Descending = $true } |
        Select-Object -First 1
}

Export-ModuleMember -Function Find-PostgresClient, Get-PostgresClientMajor, Select-PostgresService
