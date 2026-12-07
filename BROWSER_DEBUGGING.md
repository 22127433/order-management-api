# Browser debugging with Chrome DevTools MCP

Chrome DevTools MCP is an optional developer tool, separate from the website runtime and CI's Playwright suite. It can inspect the live DOM, console/network and screenshots. Use synthetic local data and a separate browser profile.

## Windows setup

Prerequisites: the Codex CLI/VS Code extension, Node 22.17+ and installed Google Chrome. From this checkout:

```powershell
.\scripts\setup-browser-mcp.ps1
codex mcp list
```

The script installs the verified `chrome-devtools-mcp@1.15.0` package under ignored `.cache/chrome-devtools/` and registers `chrome-devtools` in the local Codex configuration. It preserves a differently configured existing server. The absolute installation path belongs to this checkout; rerun/review settings after moving or deleting the checkout/cache. No MCP configuration, browser profile or credentials is committed.

Configuration uses a temporary isolated Chrome profile, disables usage statistics/CrUX/update checks, disables file navigation, redacts sensitive network headers and limits filesystem tools to `.cache/`. Header redaction is not a guarantee that response bodies/screenshots cannot contain secrets. Never inspect or export authentication bodies, actual passwords, personal browser sessions or customer addresses into shared artifacts.

In Codex settings, select **MCP servers**, then **Restart extension** after current tasks finish. A CLI registration check verifies configuration; actual tool availability is checked separately after restart. See [OpenAI's MCP guide](https://developers.openai.com/codex/mcp) and [Chrome DevTools client configuration](https://github.com/ChromeDevTools/chrome-devtools-mcp/blob/main/docs/client-configurations.md).

## Direct verification without restarting the active Codex task

The same package includes an official CLI client for its MCP daemon. Start the website first using README. These commands use their own session; they do not attach to personal Chrome tabs:

```powershell
$cli = '.cache/chrome-devtools/node_modules/chrome-devtools-mcp/out/Default/gen/src/bin/chrome-devtools.js'
$session = [Guid]::NewGuid().ToString()
node $cli --sessionId $session start --headless --isolated --no-usage-statistics --no-performance-crux --redact-network-headers "--workspace=$PWD/.cache" --idleTimeout=10m
node $cli --sessionId $session new_page http://localhost:3000
# Use the returned page ID; new_page commonly returns 2 after its initial blank tab.
node $cli --sessionId $session take_snapshot 2
node $cli --sessionId $session list_network_requests 2 --resourceTypes fetch xhr
node $cli --sessionId $session take_screenshot 2 "--filePath=$PWD/.cache/browser-review.png" --fullPage
node $cli --sessionId $session stop
```

Use the latest snapshot's element UIDs for `click`; inspect `node $cli <command> --help` for each tool's positional arguments. Set `--headless=false` at startup if you want to watch the separate Chrome window. [Official CLI documentation](https://github.com/ChromeDevTools/chrome-devtools-mcp/blob/main/docs/cli.md).

Anonymous startup attempts session restoration: `/api/auth/refresh` can correctly return 401 when no refresh cookie exists. Catalog/categories must still return 200 and the page must remain usable. This expected response is different from an uncaught UI exception.

On 2026-12-07, the installed MCP/CLI opened the loopback Docker website, returned its accessibility tree, captured a screenshot, inspected 200 catalog/category responses and clicked the Vietnamese/English switch. This manual smoke check does not replace PostgreSQL or end-to-end regression tests.


For an isolated review window after all browser/persistence/seed checks, run `scripts/check-website.ps1 -ReviewSeconds 900`. It writes a generated `.cache/oma-web-check-*.review.json` with the loopback URL and a release-file path, never credentials. Remove that generated hold file to finish early; cleanup otherwise runs after the bounded timeout. Default CI runs do not pause.

The native MCP tools were subsequently loaded and used for search/SKU selection, registration, address/cart/COD checkout, customer cancellation/history and mobile/English checks. A stale post-checkout banner was found, fixed and rechecked on the rebuilt frontend. This evidence is separate from automated Playwright assertions.
