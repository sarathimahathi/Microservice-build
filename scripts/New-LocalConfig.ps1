[CmdletBinding()]
param([switch]$WithDemoAdmin)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$dest = Join-Path $root '.env'
if (Test-Path $dest) { throw '.env already exists; no changes made.' }
function New-Secret {
    $bytes = New-Object byte[] 32
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    return ([BitConverter]::ToString($bytes)).Replace('-', '').ToLowerInvariant()
}
$lines = @('PG_PORT=55432')
foreach ($name in @('POSTGRES_ADMIN_PASSWORD','IDENTITY_DB_PASSWORD','GROUP_DB_PASSWORD','POLICY_DB_PASSWORD','LOCATION_DB_PASSWORD','INTERNAL_API_KEY')) {
    $lines += "$name=$(New-Secret)"
}
if ($WithDemoAdmin) {
    $lines += 'BOOTSTRAP_ADMIN_EMAIL=demo-admin@circleup.test'
    $lines += "BOOTSTRAP_ADMIN_PASSWORD=$(New-Secret)"
}
Set-Content -LiteralPath $dest -Value $lines -Encoding Ascii
Write-Host 'Created local .env. Keep it private. It is ignored by Git.'
