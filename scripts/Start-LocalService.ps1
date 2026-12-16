[CmdletBinding()]
param(
    [Parameter(Mandatory=$true)]
    [ValidateSet('identity','group','policy','location','gateway')][string]$Service
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
if (-not (Test-Path (Join-Path $root '.env'))) { throw 'Run scripts\New-LocalConfig.ps1 first.' }
$values = @{}
Get-Content -LiteralPath (Join-Path $root '.env') | ForEach-Object {
    if ($_ -match '^([A-Z_][A-Z0-9_]*)=(.*)$') { $values[$matches[1]] = $matches[2] }
}
function Get-Setting([string]$name) {
    if (-not $values[$name]) { throw "Missing $name in .env" }
    return $values[$name]
}
$env:BIND_ADDRESS = '127.0.0.1'
$env:SERVER_ADDRESS = '127.0.0.1'
$env:INTERNAL_API_KEY = Get-Setting 'INTERNAL_API_KEY'
$env:JWT_ISSUER = 'http://localhost:8081'
$env:JWT_JWKS_URI = 'http://localhost:8081/.well-known/jwks.json'
$env:IDENTITY_URL = 'http://localhost:8081'
$env:GROUP_URL = 'http://localhost:8082'
$env:POLICY_URL = 'http://localhost:8083'
$env:LOCATION_URL = 'http://localhost:8084'
$ports = @{ gateway=8080; identity=8081; group=8082; policy=8083; location=8084 }
$env:SERVER_PORT = [string]$ports[$Service]
$env:PORT = $env:SERVER_PORT
$module = 'gateway'
if ($Service -ne 'gateway') {
    $module = "$Service-service"
    $pg = Get-Setting 'PG_PORT'
    $env:DB_USER = "circleup_$Service"
    $env:DB_URL = "jdbc:postgresql://127.0.0.1:${pg}/circleup_$Service"
    $env:DB_PASSWORD = Get-Setting ($Service.ToUpperInvariant() + '_DB_PASSWORD')
}
if ($Service -eq 'identity') {
    $env:BOOTSTRAP_ADMIN_EMAIL = $values['BOOTSTRAP_ADMIN_EMAIL']
    $env:BOOTSTRAP_ADMIN_PASSWORD = $values['BOOTSTRAP_ADMIN_PASSWORD']
}
$jar = Join-Path $root "$module/target/$module-0.1.0-SNAPSHOT.jar"
if (-not (Test-Path -LiteralPath $jar)) { throw 'Build from the project root with mvn clean verify first.' }
# Set UTC for this JVM so PostgreSQL accepts the JDBC startup timezone.
& java '-Duser.timezone=UTC' -jar $jar
exit $LASTEXITCODE
