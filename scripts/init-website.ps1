param([string]$EnvFile = (Join-Path (Split-Path -Parent $PSScriptRoot) '.env.website'))
$ErrorActionPreference = 'Stop'
if (Test-Path -LiteralPath $EnvFile) { throw 'Environment file already exists. Edit it locally; this script never overwrites credentials.' }
$credential = Get-Credential -Message 'Choose the one-time ADMIN email and a password (12-72 characters, <=72 UTF-8 bytes).'
if (-not $credential) { throw 'An ADMIN credential is required.' }
$password = $credential.GetNetworkCredential().Password
if ($password.Length -lt 12 -or [Text.Encoding]::UTF8.GetByteCount($password) -gt 72 -or $password.Contains("`r") -or $password.Contains("`n")) { throw 'Invalid password length.' }
function New-RandomValue {
    $bytes = New-Object byte[] 32; $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    return [Convert]::ToBase64String($bytes)
}
function Quote-Env([string]$value) { return "'" + $value.Replace("'", "\'") + "'" }
$settings = [ordered]@{
    POSTGRES_DB='order_management'; POSTGRES_USER='order_app'; POSTGRES_ADMIN_USER='postgres'
    POSTGRES_PASSWORD=(New-RandomValue); POSTGRES_ADMIN_PASSWORD=(New-RandomValue); JWT_SECRET_BASE64=(New-RandomValue)
    BOOTSTRAP_ADMIN_ENABLED='true'; BOOTSTRAP_ADMIN_EMAIL=$credential.UserName; BOOTSTRAP_ADMIN_PASSWORD=$password
    WEB_PORT='3000'; BROWSER_COOKIE_SECURE='false'; SHOP_SHIPPING_FEE='30000'
}
$lines = @('# Local loopback website only. Never commit this file.')
foreach ($entry in $settings.GetEnumerator()) { $lines += $entry.Key + '=' + (Quote-Env ([string]$entry.Value)) }
[IO.File]::WriteAllLines($EnvFile, $lines, (New-Object Text.UTF8Encoding($false)))
$password=$null; $credential=$null
Write-Host 'Created the ignored website environment. No credential values were printed.'
Write-Host 'After first startup, set BOOTSTRAP_ADMIN_ENABLED=false and clear BOOTSTRAP_ADMIN_PASSWORD, then recreate api and web.'
