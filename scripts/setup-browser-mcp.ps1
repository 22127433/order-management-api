param()
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
$node=(Get-Command node -ErrorAction Stop).Source
$npm=if($env:OS -eq 'Windows_NT'){'npm.cmd'}else{'npm'}
$null=Get-Command codex -ErrorAction Stop
$prefix=Join-Path $root '.cache/chrome-devtools'
$server=Join-Path $prefix 'node_modules/chrome-devtools-mcp/out/Default/gen/src/bin/chrome-devtools-mcp.js'
$servers=@(& codex mcp list --json | ConvertFrom-Json)
if($LASTEXITCODE -ne 0){throw 'Cannot inspect existing Codex MCP configuration.'}
$existing=$servers | Where-Object {$_.name -eq 'chrome-devtools'}
if($existing -and $existing.transport.args[0] -ne $server){
    throw 'A different chrome-devtools server already exists. Preserve it and review its settings manually.'
}
New-Item -ItemType Directory -Force $prefix | Out-Null
$oldPreference=$ErrorActionPreference
try {
    $ErrorActionPreference='Continue'
    & $npm install --prefix $prefix --no-save --package-lock=false chrome-devtools-mcp@1.15.0
    $installExit=$LASTEXITCODE
}finally{$ErrorActionPreference=$oldPreference}
if($installExit -ne 0){throw 'Chrome DevTools MCP installation failed.'}
if(-not $existing){
    & codex mcp add chrome-devtools --env CHROME_DEVTOOLS_MCP_NO_UPDATE_CHECKS=1 -- $node $server --isolated --no-usage-statistics --no-performance-crux --no-file-navigations --redact-network-headers "--workspace=$($root)/.cache"
    if($LASTEXITCODE -ne 0){throw 'Codex MCP registration failed.'}
    $codexConfigRoot=if($env:CODEX_HOME){$env:CODEX_HOME}else{Join-Path $env:USERPROFILE '.codex'}
    $config=Join-Path $codexConfigRoot 'config.toml'
    $text=[IO.File]::ReadAllText($config)
    $header='[mcp_servers.chrome-devtools]'
    if(([regex]::Matches($text,[regex]::Escape($header))).Count -ne 1){throw 'Unexpected MCP configuration layout; inspect timeouts manually.'}
    $text=$text.Replace($header,$header+"`nstartup_timeout_sec = 60`ntool_timeout_sec = 90")
    [IO.File]::WriteAllText($config,$text,(New-Object Text.UTF8Encoding($false)))
}
$configured=& codex mcp get chrome-devtools --json | ConvertFrom-Json
if($LASTEXITCODE -ne 0 -or -not $configured.enabled){throw 'Chrome MCP was not enabled.'}
Write-Host 'Chrome DevTools MCP is installed and enabled. Configuration and packages are local, outside tracked application files.'
Write-Host 'Restart the Codex extension after current work finishes to load the new tools. Chrome uses a separate temporary profile.'
