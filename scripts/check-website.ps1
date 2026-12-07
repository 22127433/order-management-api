param([switch]$SkipBuild,[string]$ApiImage='order-management-api:website',[string]$WebImage='order-management-web:website',[ValidateRange(0,900)][int]$ReviewSeconds=0)
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
$project='oma-web-check-'+[Guid]::NewGuid().ToString('N').Substring(0,10)
$fixture=Join-Path $root ('.cache/'+$project+'.env')
$reviewInfo=Join-Path $root ('.cache/'+$project+'.review.json')
$reviewHold=Join-Path $root ('.cache/'+$project+'.review.hold')
$previous=@{}
function Random-Value {
    $bytes=New-Object byte[] 32;$rng=[Security.Cryptography.RandomNumberGenerator]::Create()
    try{$rng.GetBytes($bytes)}finally{$rng.Dispose()}
    return [Convert]::ToBase64String($bytes)
}
$adminEmail=$project+'@example.test';$adminPassword=Random-Value
$values=@{POSTGRES_DB='website_check';POSTGRES_USER='order_app';POSTGRES_ADMIN_USER='postgres';POSTGRES_PASSWORD=(Random-Value);POSTGRES_ADMIN_PASSWORD=(Random-Value);JWT_SECRET_BASE64=(Random-Value);BOOTSTRAP_ADMIN_ENABLED='true';BOOTSTRAP_ADMIN_EMAIL=$adminEmail;BOOTSTRAP_ADMIN_PASSWORD=$adminPassword;WEB_PORT='0';BROWSER_COOKIE_SECURE='false';SHOP_SHIPPING_FEE='30000';API_IMAGE=$ApiImage;WEB_IMAGE=$WebImage}
foreach($name in $values.Keys){$previous[$name]=[Environment]::GetEnvironmentVariable($name,'Process');[Environment]::SetEnvironmentVariable($name,$values[$name],'Process')}
$argsCompose=@('-f',(Join-Path $root 'compose.website.yaml'),'--project-name',$project,'--env-file',$fixture)
function Invoke-WebsiteCompose([string[]]$Command) {
    $oldPreference=$ErrorActionPreference
    try {
        $ErrorActionPreference='Continue'
        & docker compose @argsCompose @Command 2>&1 | ForEach-Object { Write-Host $_ }
        $code=$LASTEXITCODE
    } finally { $ErrorActionPreference=$oldPreference }
    if($code -ne 0){throw 'Website Compose command failed.'}
}
function Invoke-WebsiteTool([string]$Tool,[string[]]$Command) {
    $oldPreference=$ErrorActionPreference
    try {
        $ErrorActionPreference='Continue'
        & $Tool @Command 2>&1 | ForEach-Object { Write-Host $_ }
        $code=$LASTEXITCODE
    } finally {$ErrorActionPreference=$oldPreference}
    if($code -ne 0){throw 'Website development tool failed; see its exit output above.'}
}
$previous['E2E_BASE_URL']=$env:E2E_BASE_URL;$previous['E2E_ADMIN_EMAIL']=$env:E2E_ADMIN_EMAIL;$previous['E2E_ADMIN_PASSWORD']=$env:E2E_ADMIN_PASSWORD;$previous['PLAYWRIGHT_BROWSERS_PATH']=$env:PLAYWRIGHT_BROWSERS_PATH
try {
    New-Item -ItemType Directory -Force (Join-Path $root '.cache') | Out-Null
    [IO.File]::WriteAllLines($fixture,($values.GetEnumerator() | ForEach-Object {$_.Key+'='+$_.Value}),(New-Object Text.UTF8Encoding($false)))
    if(-not $SkipBuild){Invoke-WebsiteCompose @('build')}
    Invoke-WebsiteCompose @('up','-d','--wait','--wait-timeout','240')
    $binding=(& docker compose @argsCompose port web 8080 | Select-Object -Last 1).Trim()
    $env:E2E_BASE_URL='http://'+$binding;$env:E2E_ADMIN_EMAIL=$adminEmail;$env:E2E_ADMIN_PASSWORD=$adminPassword
    $env:PLAYWRIGHT_BROWSERS_PATH=Join-Path $root '.cache/playwright'
    $npmCommand=if($env:OS -eq 'Windows_NT'){'npm.cmd'}else{'npm'}
    $npxCommand=if($env:OS -eq 'Windows_NT'){'npx.cmd'}else{'npx'}
    Push-Location (Join-Path $root 'frontend')
    try {
        Invoke-WebsiteTool $npmCommand @('ci')
        if($env:CI){Invoke-WebsiteTool $npxCommand @('playwright','install','--with-deps','chromium')}else{Invoke-WebsiteTool $npxCommand @('playwright','install','chromium')}
        Invoke-WebsiteTool $npmCommand @('run','test:e2e')
    } finally {Pop-Location}
    $before=Invoke-RestMethod -Uri ($env:E2E_BASE_URL+'/api/catalog/products')
    if($before.totalElements -lt 1 -or -not $before.content[0].imageUrl){throw 'Browser workflow did not leave its expected catalog/image fixture.'}
    $imagePath=$before.content[0].imageUrl
    $values.BOOTSTRAP_ADMIN_ENABLED='false';$values.BOOTSTRAP_ADMIN_PASSWORD=''
    [Environment]::SetEnvironmentVariable('BOOTSTRAP_ADMIN_ENABLED','false','Process')
    [Environment]::SetEnvironmentVariable('BOOTSTRAP_ADMIN_PASSWORD','','Process')
    [IO.File]::WriteAllLines($fixture,($values.GetEnumerator() | ForEach-Object {$_.Key+'='+$_.Value}),(New-Object Text.UTF8Encoding($false)))
    Invoke-WebsiteCompose @('up','-d','--force-recreate','--wait','--wait-timeout','240')
    $binding=(& docker compose @argsCompose port web 8080 | Select-Object -Last 1).Trim()
    $env:E2E_BASE_URL='http://'+$binding
    $health=$null
    $deadline=[DateTime]::UtcNow.AddMinutes(2)
    do {
        try {$health=Invoke-WebRequest -UseBasicParsing -Uri ($env:E2E_BASE_URL+'/api/categories') -TimeoutSec 4;if($health.StatusCode -eq 200){break}}catch{}
        Start-Sleep -Milliseconds 500
    }while([DateTime]::UtcNow -lt $deadline)
    if(-not $health -or $health.StatusCode -ne 200){throw 'Website did not recover after restart.'}
    $after=Invoke-RestMethod -Uri ($env:E2E_BASE_URL+'/api/catalog/products')
    if($after.totalElements -ne $before.totalElements){throw 'Catalog data did not persist across recreation.'}
    $photo=Invoke-WebRequest -UseBasicParsing -Uri ($env:E2E_BASE_URL+$imagePath)
    if($photo.StatusCode -ne 200){throw 'Image volume did not persist across recreation.'}
    $relogin=Invoke-RestMethod -Method Post -Uri ($env:E2E_BASE_URL+'/api/auth/login') -ContentType 'application/json' -Body (@{email=$adminEmail;password=$adminPassword}|ConvertTo-Json)
    if($relogin.user.role -ne 'ADMIN'){throw 'ADMIN login did not survive with bootstrap disabled.'}
    $relogin=$null
    $securePassword=ConvertTo-SecureString $adminPassword -AsPlainText -Force
    $demoCredential=New-Object Management.Automation.PSCredential($adminEmail,$securePassword)
    & (Join-Path $PSScriptRoot 'seed-website-demo.ps1') -BaseUrl $env:E2E_BASE_URL -AdminCredential $demoCredential
    $demoCredential=$null;$securePassword=$null
    $seeded=Invoke-RestMethod -Uri ($env:E2E_BASE_URL+'/api/catalog/products')
    if($seeded.totalElements -ne $after.totalElements+3){throw 'Explicit demo seeding did not create three storefront products.'}
    Write-Host 'Website browser flow, image upload, mobile view, authorization, durable retries, volume persistence and bootstrap-off recreation passed.'
    if($ReviewSeconds -gt 0){
        [IO.File]::WriteAllText($reviewHold,'Remove this generated file to finish the isolated browser review.')
        @{baseUrl=$env:E2E_BASE_URL;project=$project;releaseFile=$reviewHold} | ConvertTo-Json | Set-Content -LiteralPath $reviewInfo -Encoding UTF8
        Write-Host ('Isolated manual review: '+$env:E2E_BASE_URL+'. Metadata: '+$reviewInfo)
        $reviewDeadline=[DateTime]::UtcNow.AddSeconds($ReviewSeconds)
        while((Test-Path -LiteralPath $reviewHold) -and [DateTime]::UtcNow -lt $reviewDeadline){Start-Sleep -Seconds 1}
    }
} finally {
    try {Invoke-WebsiteCompose @('down','--volumes','--remove-orphans')}
    finally {
        if(Test-Path -LiteralPath $fixture){Remove-Item -LiteralPath $fixture -Force}
        if(Test-Path -LiteralPath $reviewInfo){Remove-Item -LiteralPath $reviewInfo -Force}
        if(Test-Path -LiteralPath $reviewHold){Remove-Item -LiteralPath $reviewHold -Force}
        foreach($name in $previous.Keys){[Environment]::SetEnvironmentVariable($name,$previous[$name],'Process')}
    }
}
