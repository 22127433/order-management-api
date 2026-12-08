param([uri]$BaseUrl = 'http://localhost:8080',
      [System.Management.Automation.PSCredential]$AdminCredential)

$ErrorActionPreference = 'Stop'
if (-not $BaseUrl.IsAbsoluteUri -or -not $BaseUrl.IsLoopback -or $BaseUrl.Scheme -notin @('http', 'https') -or
    $BaseUrl.AbsolutePath -ne '/' -or $BaseUrl.Query -or $BaseUrl.Fragment -or $BaseUrl.UserInfo) {
    throw 'Demo data is restricted to a loopback API URL, such as http://localhost:8080.'
}
$demoApiRoot = $BaseUrl.GetLeftPart([System.UriPartial]::Authority)
$demoAdminToken = ''

function Invoke-DemoRequest {
    param([string]$Method, [string]$Path, [object]$Body = $null,
          [int]$ExpectedStatus = 200, [string]$Key = '', [string]$AccessToken = $demoAdminToken)
    $options = @{
        Uri = $demoApiRoot + $Path
        Method = $Method
        UseBasicParsing = $true
        TimeoutSec = 30
        Headers = @{ Accept = 'application/json' }
    }
    # Windows PowerShell defaults an empty POST to form encoding; lifecycle endpoints accept optional JSON.
    if ($Method -in @('POST', 'PUT', 'PATCH')) { $options.ContentType = 'application/json' }
    if ($null -ne $Body) {
        $options.ContentType = 'application/json'
        $options.Body = ConvertTo-Json -InputObject $Body -Depth 8 -Compress
    }
    if ($Key) { $options.Headers['Idempotency-Key'] = $Key }
    if ($AccessToken) { $options.Headers['Authorization'] = 'Bearer ' + $AccessToken }
    try {
        $response = Invoke-WebRequest @options
    } catch {
        if ($ExpectedStatus -ge 400 -and $_.Exception.Response -and
            [int]$_.Exception.Response.StatusCode -eq $ExpectedStatus) {
            Write-Host "$Method $Path -> $ExpectedStatus (expected error)"
            return
        }
        throw
    }
    if ([int]$response.StatusCode -ne $ExpectedStatus) {
        throw "$Method $Path returned $($response.StatusCode); expected $ExpectedStatus."
    }
    Write-Host "$Method $Path -> $ExpectedStatus"
    return [pscustomobject]@{
        Body = if ($response.Content) { ConvertFrom-Json $response.Content } else { $null }
        Headers = $response.Headers
    }
}

if ($null -eq $AdminCredential) { $AdminCredential = Get-Credential -Message 'Local ADMIN account created by operator bootstrap' }
$adminLogin = (Invoke-DemoRequest POST '/api/auth/login' @{
    email = $AdminCredential.UserName; password = $AdminCredential.GetNetworkCredential().Password
}).Body
if ($adminLogin.user.role -ne 'ADMIN') { throw 'Demo requires an ADMIN account for product and inventory operations.' }
$demoAdminToken = $adminLogin.accessToken
$demoCustomerEmail = 'demo-' + [guid]::NewGuid().ToString('N') + '@example.com'
$demoCustomerPassword = 'demo-' + [guid]::NewGuid().ToString('N')
$demoCustomer = (Invoke-DemoRequest POST '/api/auth/register' @{ email = $demoCustomerEmail; password = $demoCustomerPassword } 201).Body
$demoCustomerToken = (Invoke-DemoRequest POST '/api/auth/login' @{ email = $demoCustomerEmail; password = $demoCustomerPassword }).Body.accessToken
Write-Host 'Creating demo records through the local API. Each run creates a CUSTOMER for denial checks, two products and two ADMIN compatibility orders.'
Write-Host 'No startup seed, direct SQL, or automatic cleanup is performed.'
$demoRunId = [guid]::NewGuid().ToString('N').Substring(0, 8)
$keyboard = (Invoke-DemoRequest POST '/api/products' @{
    name = "Demo Mechanical Keyboard $demoRunId"; description = 'Local portfolio demo'; price = 59.90; stockQuantity = 20
} 201).Body
$mouse = (Invoke-DemoRequest POST '/api/products' @{
    name = "Demo USB Mouse $demoRunId"; description = 'Local portfolio demo'; price = 19.99; stockQuantity = 10
} 201).Body
$demoKeyword = [uri]::EscapeDataString($keyboard.name.ToUpperInvariant())
$demoSearchPath = "/api/products?keyword=$demoKeyword&minPrice=10&maxPrice=100&inStock=true&page=0&size=1&sort=price,asc"
$catalog = (Invoke-DemoRequest GET $demoSearchPath -AccessToken '').Body
if ($catalog.totalElements -ne 1 -or $catalog.content[0].id -ne $keyboard.id) {
    throw 'Case-insensitive search and filtered pagination must find this run''s unique keyboard.'
}
$null = Invoke-DemoRequest PUT "/api/products/$($keyboard.id)" @{
    name = $keyboard.name; description = 'Metadata updated by local demo'; price = 59.90
    expectedMetadataRevision = $keyboard.metadataRevision
}
$null = Invoke-DemoRequest PUT "/api/products/$($keyboard.id)" @{
    name = 'Stale overwrite'; description = $null; price = 59.90
    expectedMetadataRevision = $keyboard.metadataRevision
} -ExpectedStatus 409

$demoKey = 'demo-' + [guid]::NewGuid().ToString()
$demoFrom = [uri]::EscapeDataString([DateTimeOffset]::UtcNow.ToString('o'))
$orderBody = @{ items = @(@{ productId = $keyboard.id; quantity = 2 }, @{ productId = $mouse.id; quantity = 1 }) }
# Direct creation is administrative only; CUSTOMER must use the website checkout.
$null = Invoke-DemoRequest POST '/api/orders' $orderBody 403 -AccessToken $demoCustomerToken
$null = Invoke-DemoRequest POST '/api/orders' $orderBody 403 -Key 'customer-forbidden' -AccessToken $demoCustomerToken
$created = Invoke-DemoRequest POST '/api/orders' $orderBody 201 $demoKey $demoAdminToken
$retry = Invoke-DemoRequest POST '/api/orders' $orderBody 200 $demoKey $demoAdminToken
if ($created.Body.id -ne $retry.Body.id -or $retry.Headers['Idempotency-Replayed'] -ne 'true' -or
    $created.Headers['Idempotency-Replayed'] -ne 'false' -or $created.Body.userId -ne $adminLogin.user.id -or
    [decimal]$created.Body.totalAmount -ne [decimal]139.79) {
    throw 'The idempotency replay did not match the created order.'
}
$null = Invoke-DemoRequest POST '/api/orders' @{ items = @(@{ productId = $keyboard.id; quantity = 1 }) } 409 $demoKey $demoAdminToken
$afterOrder = (Invoke-DemoRequest GET "/api/products/$($keyboard.id)").Body
if ($afterOrder.stockQuantity -ne 18) { throw 'Expected stock 18 after keyed creation and retry.' }
$metadataUpdated = (Invoke-DemoRequest PUT "/api/products/$($keyboard.id)" @{
    name = $keyboard.name; description = 'Metadata updated after ordering'; price = 59.90
    expectedMetadataRevision = $afterOrder.metadataRevision
}).Body
if ($metadataUpdated.stockQuantity -ne 18 -or $metadataUpdated.metadataRevision -ne ($afterOrder.metadataRevision + 1)) {
    throw 'Guarded metadata PUT must preserve current stock and advance only the edit revision.'
}
$null = Invoke-DemoRequest GET "/api/orders/$($created.Body.id)"
$null = Invoke-DemoRequest GET "/api/orders/$($created.Body.id)" -ExpectedStatus 404 -AccessToken $demoCustomerToken
$customerOrders = (Invoke-DemoRequest GET '/api/orders' -AccessToken $demoCustomerToken).Body
if ($customerOrders.totalElements -ne 0) { throw 'CUSTOMER must not see administrative orders.' }
$ownCreated = (Invoke-DemoRequest GET "/api/orders?status=CREATED&page=0&size=1&from=$demoFrom").Body
if ($ownCreated.totalElements -ne 1 -or $ownCreated.content[0].id -ne $created.Body.id -or
    $ownCreated.content[0].PSObject.Properties.Name -contains 'items') {
    throw 'ADMIN listing must contain its one new order as a summary without items.'
}
$null = Invoke-DemoRequest GET '/api/orders' -ExpectedStatus 401 -AccessToken ''
$null = Invoke-DemoRequest POST "/api/orders/$($created.Body.id)/confirm" -ExpectedStatus 403 -AccessToken $demoCustomerToken
$expectedStates = @('CONFIRMED', 'SHIPPED', 'DELIVERED')
$actions = @('confirm', 'ship', 'deliver')
for ($index = 0; $index -lt $actions.Count; $index++) {
    $transition = (Invoke-DemoRequest POST "/api/orders/$($created.Body.id)/$($actions[$index])").Body
    $currentProduct = (Invoke-DemoRequest GET "/api/products/$($keyboard.id)" -AccessToken '').Body
    if ($transition.status -ne $expectedStates[$index] -or $currentProduct.stockQuantity -ne 18) {
        throw 'Lifecycle actions must advance the state without another stock deduction.'
    }
}
$delivered = (Invoke-DemoRequest GET "/api/orders/$($created.Body.id)").Body
if ($delivered.status -ne 'DELIVERED') { throw 'Expected the fulfillment order to be delivered.' }
$null = Invoke-DemoRequest POST "/api/orders/$($created.Body.id)/cancel" -ExpectedStatus 409
$null = Invoke-DemoRequest POST "/api/orders/$($created.Body.id)/deliver" -ExpectedStatus 409
$deliveredPage = (Invoke-DemoRequest GET "/api/orders?status=DELIVERED&page=0&size=1&from=$demoFrom").Body
if ($deliveredPage.totalElements -ne 1 -or $deliveredPage.content[0].id -ne $delivered.id) { throw 'Delivered listing filter failed.' }

# Availability only controls new sales. Repeating PATCH must not change inventory/history.
foreach ($repeat in 1..2) {
    $inactive = (Invoke-DemoRequest PATCH "/api/products/$($keyboard.id)/availability" @{ active = $false }).Body
    if ($inactive.active -or $inactive.stockQuantity -ne 18) { throw 'Deactivation must preserve inventory.' }
}
$null = Invoke-DemoRequest GET "/api/products/$($keyboard.id)" -ExpectedStatus 404 -AccessToken ''
$hiddenCatalog = (Invoke-DemoRequest GET $demoSearchPath -AccessToken '').Body
if ($hiddenCatalog.totalElements -ne 0) { throw 'Inactive products must be hidden from the public catalog.' }
$adminCatalog = (Invoke-DemoRequest GET "/api/admin/products?active=false&keyword=$demoKeyword&page=0&size=1").Body
if ($adminCatalog.totalElements -ne 1 -or $adminCatalog.content[0].id -ne $keyboard.id) { throw 'ADMIN must still find inactive products.' }
$inactiveHistory = (Invoke-DemoRequest GET "/api/products/$($keyboard.id)/stock-movements").Body
if ($inactiveHistory.totalElements -ne 2) { throw 'Repeated availability changes must not create inventory movements.' }
$secondKey = 'demo-' + [guid]::NewGuid().ToString()
$secondBody = @{ items = @(@{ productId = $keyboard.id; quantity = 1 }) }
$null = Invoke-DemoRequest POST '/api/orders' $secondBody 409 $secondKey $demoAdminToken
$creationSnapshot = (Invoke-DemoRequest POST '/api/orders' $orderBody 200 $demoKey $demoAdminToken).Body
if ($creationSnapshot.status -ne 'CREATED') { throw 'A replay must retain the creation snapshot after delivery/deactivation.' }
$retained = (Invoke-DemoRequest GET "/api/orders/$($delivered.id)").Body
if ($retained.status -ne 'DELIVERED') { throw 'Existing orders must remain readable after product deactivation.' }

$demoAdjustmentKey = 'demo-adjust-' + [guid]::NewGuid().ToString()
$adjusted = (Invoke-DemoRequest POST "/api/products/$($keyboard.id)/adjust-stock" @{
    delta = -3; reason = 'Local demo damaged products'
} -Key $demoAdjustmentKey).Body
if ($adjusted.stockQuantity -ne 15 -or $adjusted.active) { throw 'Negative adjustment must preserve inactive status and remove three units.' }
$adjustmentRetry = Invoke-DemoRequest POST "/api/products/$($keyboard.id)/adjust-stock" @{
    delta = -3; reason = 'Local demo damaged products'
} -Key $demoAdjustmentKey
if ($adjustmentRetry.Headers['Idempotency-Replayed'] -ne 'true' -or $adjustmentRetry.Body.stockQuantity -ne 15) {
    throw 'Adjustment retry must replay without a second deduction.'
}
$null = Invoke-DemoRequest POST "/api/products/$($keyboard.id)/adjust-stock" @{
    delta = -4; reason = 'Local demo damaged products'
} -Key $demoAdjustmentKey -ExpectedStatus 409
$demoRestockKey = 'demo-restock-' + [guid]::NewGuid().ToString()
$restocked = (Invoke-DemoRequest POST "/api/products/$($keyboard.id)/restock" @{
    quantity = 5; reason = 'Local demo supplier delivery'
} -Key $demoRestockKey).Body
if ($restocked.stockQuantity -ne 20 -or $restocked.active) { throw 'Restock must remain compatible with inactive products.' }
$restockRetry = Invoke-DemoRequest POST "/api/products/$($keyboard.id)/restock" @{
    quantity = 5; reason = 'Local demo supplier delivery'
} -Key $demoRestockKey
if ($restockRetry.Headers['Idempotency-Replayed'] -ne 'true' -or $restockRetry.Body.stockQuantity -ne 20) {
    throw 'Restock retry must replay without a second addition.'
}
$positiveAdjustment = (Invoke-DemoRequest POST "/api/products/$($keyboard.id)/adjust-stock" @{
    delta = 2; reason = 'Local demo stock count correction'
}).Body
if ($positiveAdjustment.stockQuantity -ne 22 -or $positiveAdjustment.active) { throw 'Positive adjustment must add two units without reactivating.' }
$reactivated = (Invoke-DemoRequest PATCH "/api/products/$($keyboard.id)/availability" @{ active = $true }).Body
if (-not $reactivated.active -or $reactivated.stockQuantity -ne 22) { throw 'Reactivation must preserve corrected inventory.' }
# The earlier inactive-product failure rolled back the key; the same intended order can now succeed.
$cancellable = (Invoke-DemoRequest POST '/api/orders' $secondBody 201 $secondKey $demoAdminToken).Body
$null = Invoke-DemoRequest POST "/api/orders/$($cancellable.id)/cancel"
$null = Invoke-DemoRequest POST "/api/orders/$($cancellable.id)/cancel" -ExpectedStatus 409
$cancelReplay = (Invoke-DemoRequest POST '/api/orders' $secondBody 200 $secondKey $demoAdminToken).Body
if ($cancelReplay.id -ne $cancellable.id -or $cancelReplay.status -ne 'CREATED') { throw 'Cancelled order replay must retain the creation snapshot.' }
$listed = (Invoke-DemoRequest GET "/api/orders?page=0&size=1&from=$demoFrom").Body
$secondPage = (Invoke-DemoRequest GET "/api/orders?page=1&size=1&from=$demoFrom").Body
if ($listed.totalElements -ne 2 -or $listed.totalPages -ne 2 -or $listed.content[0].id -ne $cancellable.id -or
    $secondPage.content[0].id -ne $delivered.id) { throw 'ADMIN pagination must return its two orders in newest-first order.' }
$null = Invoke-DemoRequest GET '/api/orders?status=DELIVERED&page=0&size=20' # ADMIN listing
$null = Invoke-DemoRequest POST "/api/products/$($keyboard.id)/adjust-stock" @{ delta = 0; reason = 'Invalid adjustment' } 400
$null = Invoke-DemoRequest POST "/api/products/$($keyboard.id)/adjust-stock" @{ delta = -2147483648; reason = 'Would make stock negative' } 409
$null = Invoke-DemoRequest POST "/api/products/$($keyboard.id)/adjust-stock" @{ delta = 1; reason = 'Unauthorized adjustment' } 403 -AccessToken $demoCustomerToken
$null = Invoke-DemoRequest POST '/api/orders' @{ items = @(@{ productId = $keyboard.id; quantity = 0 }) } 400
$null = Invoke-DemoRequest POST '/api/orders' @{ items = @(@{ productId = $keyboard.id; quantity = 1000000 }) } 409
$null = Invoke-DemoRequest DELETE "/api/products/$($keyboard.id)" $null 409
$finalProduct = (Invoke-DemoRequest GET "/api/products/$($keyboard.id)" -AccessToken '').Body
$history = (Invoke-DemoRequest GET "/api/products/$($keyboard.id)/stock-movements?page=0&size=20&sort=createdAt,asc").Body
if ($finalProduct.stockQuantity -ne 22 -or $history.totalElements -ne 7 -or
    ($history.content.quantityDelta -join ',') -ne '20,-2,-3,5,2,-1,1') {
    throw 'Expected final keyboard stock 22 and seven inventory movements with the exact signed deltas.'
}
$previousStock = 0L
foreach ($movement in $history.content) {
    if ($movement.stockBefore -ne $previousStock -or $movement.stockAfter -ne ($previousStock + $movement.quantityDelta)) {
        throw 'Inventory history must form a continuous before/delta/after chain.'
    }
    $previousStock = [long]$movement.stockAfter
}
$reconciled = (Invoke-DemoRequest GET "/api/products/$($keyboard.id)/stock-reconciliation").Body
if ($reconciled.status -ne 'CONSISTENT' -or $reconciled.currentStock -ne 22 -or
    $reconciled.movementCount -ne 7 -or -not $reconciled.matchesCurrentStock) {
    throw 'Database reconciliation must agree with the seven-movement demo history.'
}
$null = Invoke-DemoRequest GET "/api/products/$($keyboard.id)/stock-reconciliation" -ExpectedStatus 403 -AccessToken $demoCustomerToken
Write-Host 'Demo completed. Inspect these IDs in Swagger UI; records remain in your local database.'
[pscustomobject]@{
    KeyboardId = $keyboard.id
    AdministrativeOrderOwnerId = $created.Body.userId
    MouseId = $mouse.id
    CancelledOrderId = $cancellable.id
    DeliveredOrderId = $delivered.id
    IdempotencyKey = $demoKey
    FinalKeyboardStock = $finalProduct.stockQuantity
    KeyboardMovementCount = $history.totalElements
    MatchingCatalogProducts = $catalog.totalElements
    AdministrativeOrderCount = $listed.totalElements
    ProductActive = $finalProduct.active
    MetadataRevision = $finalProduct.metadataRevision
    ReconciliationStatus = $reconciled.status
    SwaggerUi = $demoApiRoot + '/swagger-ui/index.html'
}
