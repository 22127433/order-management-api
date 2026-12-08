param([string]$Image = 'order-management-api:portfolio-verification')

$ErrorActionPreference = 'Stop'
if ($Image -notmatch '^[A-Za-z0-9][A-Za-z0-9._:/@-]*$') { throw 'Expected a Docker image reference.' }
$repositoryRoot = Split-Path -Parent $PSScriptRoot
$demoProject = 'oma-demo-' + [guid]::NewGuid().ToString('N').Substring(0, 12)
$fixtureDirectory = Join-Path $repositoryRoot ('.cache/' + $demoProject)
$null = New-Item -ItemType Directory -Path $fixtureDirectory -Force
$fixtureEnvironment = Join-Path $fixtureDirectory 'fixture.env'
$fixtureOverride = Join-Path $fixtureDirectory 'compose.override.yaml'
$utf8 = New-Object System.Text.UTF8Encoding($false)

function New-FixtureSecret {
    $bytes = New-Object byte[] 32
    $generator = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $generator.GetBytes($bytes) } finally { $generator.Dispose() }
    return [Convert]::ToBase64String($bytes)
}

$fixturePassword = New-FixtureSecret
$fixtureAdminEmail = 'admin-' + [guid]::NewGuid().ToString('N') + '@example.com'
$fixtureAdminPassword = New-FixtureSecret
$fixtureJwt = New-FixtureSecret
$environmentLines = @(
    "POSTGRES_DB=order_management", "POSTGRES_USER=order_app", "POSTGRES_PASSWORD='$fixturePassword'",
    "JWT_SECRET_BASE64='$fixtureJwt'", "BOOTSTRAP_ADMIN_ENABLED=true",
    "BOOTSTRAP_ADMIN_EMAIL=$fixtureAdminEmail", "BOOTSTRAP_ADMIN_PASSWORD='$fixtureAdminPassword'",
    'ORDER_EXPIRATION_ENABLED=false', 'API_DOCS_ENABLED=true'
)
$savedEnvironment = @{}
$override = @"
services:
  postgres:
    ports: !override
      - "127.0.0.1::5432"
  api:
    image: "$Image"
    pull_policy: never
    ports: !override
      - "127.0.0.1::8080"
"@
$composeArguments = @('compose', '--env-file', $fixtureEnvironment, '--project-name', $demoProject,
    '-f', (Join-Path $repositoryRoot 'compose.yaml'), '-f', $fixtureOverride, '--profile', 'app')

function Invoke-FixtureCompose {
    param([string[]]$Arguments)
    # Docker writes normal progress to stderr. Windows PowerShell must use the
    # native exit code rather than treat that progress as a terminating error.
    $previousPreference = $ErrorActionPreference
    try {
        $ErrorActionPreference = 'Continue'
        & docker @composeArguments @Arguments 2>&1 | ForEach-Object { Write-Host $_ }
        $composeExitCode = $LASTEXITCODE
    } finally { $ErrorActionPreference = $previousPreference }
    if ($composeExitCode -ne 0) { throw 'Disposable demo Compose command failed.' }
}

try {
    [IO.File]::WriteAllText($fixtureEnvironment, ($environmentLines -join "`n") + "`n", $utf8)
    [IO.File]::WriteAllText($fixtureOverride, $override, $utf8)
    foreach ($line in $environmentLines) {
        $pair = $line.Split('=', 2)
        $savedEnvironment[$pair[0]] = [Environment]::GetEnvironmentVariable($pair[0], 'Process')
        # Compose gives process variables precedence over --env-file: never inherit real credentials.
        [Environment]::SetEnvironmentVariable($pair[0], $pair[1].Trim("'"), 'Process')
    }
    Invoke-FixtureCompose -Arguments @('up', '-d', '--no-build', '--wait', '--wait-timeout', '180')
    $fixtureAddress = (& docker @composeArguments port api 8080).Trim()
    if ($LASTEXITCODE -ne 0 -or $fixtureAddress -notmatch '^127\.0\.0\.1:\d+$') { throw 'Expected only a loopback demo API port.' }
    $fixtureUrl = [uri]('http://' + $fixtureAddress)
    $credential = New-Object System.Management.Automation.PSCredential($fixtureAdminEmail,
        (ConvertTo-SecureString -String $fixtureAdminPassword -AsPlainText -Force))
    $first = & (Join-Path $PSScriptRoot 'demo.ps1') -BaseUrl $fixtureUrl -AdminCredential $credential
    if ($first.FinalKeyboardStock -ne 22 -or $first.KeyboardMovementCount -ne 7) { throw 'Fresh-database demo assertions failed.' }

    # Keep the account/JWT key, but remove the one-time bootstrap password before recreation.
    $environmentLines = $environmentLines | ForEach-Object {
        if ($_ -eq 'BOOTSTRAP_ADMIN_ENABLED=true') { 'BOOTSTRAP_ADMIN_ENABLED=false' }
        elseif ($_ -like 'BOOTSTRAP_ADMIN_PASSWORD=*') { 'BOOTSTRAP_ADMIN_PASSWORD=' }
        else { $_ }
    }
    [IO.File]::WriteAllText($fixtureEnvironment, ($environmentLines -join "`n") + "`n", $utf8)
    [Environment]::SetEnvironmentVariable('BOOTSTRAP_ADMIN_ENABLED', 'false', 'Process')
    [Environment]::SetEnvironmentVariable('BOOTSTRAP_ADMIN_PASSWORD', '', 'Process')
    Invoke-FixtureCompose -Arguments @('up', '-d', '--no-build', '--force-recreate', '--wait', '--wait-timeout', '180', 'api')
    # A random published port can change when the API container is recreated.
    $fixtureAddress = (& docker @composeArguments port api 8080).Trim()
    if ($LASTEXITCODE -ne 0 -or $fixtureAddress -notmatch '^127\.0\.0\.1:\d+$') { throw 'Expected only a loopback demo API port.' }
    $fixtureUrl = [uri]('http://' + $fixtureAddress)
    $second = & (Join-Path $PSScriptRoot 'demo.ps1') -BaseUrl $fixtureUrl -AdminCredential $credential
    if ($second.FinalKeyboardStock -ne 22 -or $second.KeyboardMovementCount -ne 7 -or
        $second.KeyboardId -eq $first.KeyboardId) { throw 'Populated-database demo assertions failed.' }
    $retained = Invoke-RestMethod -Uri ($fixtureUrl.GetLeftPart([UriPartial]::Authority) + '/api/products/' + $first.KeyboardId)
    if ($retained.stockQuantity -ne 22) { throw 'First-run product must survive API recreation.' }
    $swagger = Invoke-WebRequest -UseBasicParsing -Uri ($fixtureUrl.GetLeftPart([UriPartial]::Authority) + '/swagger-ui/index.html')
    if ([int]$swagger.StatusCode -ne 200) { throw 'Local Swagger UI must be available.' }
    Write-Host 'PASS: fresh + populated HTTP demos, bootstrap disabled after provisioning, persistent records and local Swagger UI.'
} finally {
    try {
        # Project and filenames are generated here; callers cannot select an existing stack or env file.
        if (Test-Path -LiteralPath $fixtureOverride) { Invoke-FixtureCompose -Arguments @('down', '--volumes', '--remove-orphans') }
        foreach ($fixtureFile in @($fixtureEnvironment, $fixtureOverride)) {
            if (Test-Path -LiteralPath $fixtureFile) { Remove-Item -LiteralPath $fixtureFile -Force }
        }
        Remove-Item -LiteralPath $fixtureDirectory -Force
    } finally {
        foreach ($key in $savedEnvironment.Keys) {
            [Environment]::SetEnvironmentVariable($key, $savedEnvironment[$key], 'Process')
        }
        $fixturePassword = $fixtureAdminPassword = $fixtureJwt = $null
    }
}
