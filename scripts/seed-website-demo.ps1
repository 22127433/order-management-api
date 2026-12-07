param([Uri]$BaseUrl='http://localhost:3000',[PSCredential]$AdminCredential)
$ErrorActionPreference='Stop'
if(-not $BaseUrl.IsLoopback -or $BaseUrl.AbsolutePath -ne '/'){throw 'Demo seeding is allowed only on a loopback website origin.'}
if(-not $AdminCredential){$AdminCredential=Get-Credential -Message 'ADMIN credential for the disposable local website.'}
$token=$null
function Invoke-Store([string]$Method,[string]$Path,$Body){
    $options=@{Method=$Method;Uri=($BaseUrl.GetLeftPart([UriPartial]::Authority)+$Path);Headers=@{}}
    if($token){$options.Headers.Authorization='Bearer '+$token}
    if($null -ne $Body){$options.Body=[Text.Encoding]::UTF8.GetBytes(($Body|ConvertTo-Json -Depth 12 -Compress));$options.ContentType='application/json; charset=utf-8'}
    return Invoke-RestMethod @options
}
try {
    $login=Invoke-Store POST '/api/auth/login' @{email=$AdminCredential.UserName;password=$AdminCredential.GetNetworkCredential().Password}
    $token=$login.accessToken;$login=$null
    $suffix=[Guid]::NewGuid().ToString('N').Substring(0,8)
    $category=Invoke-Store POST '/api/admin/categories' @{slug=('desk-essentials-'+$suffix);nameVi=('"G\u00f3c l\u00e0m vi\u1ec7c"'|ConvertFrom-Json);nameEn='Desk essentials';active=$true}
    $demo=@(
        @{vi=('"B\u00e0n ph\u00edm c\u01a1 Compact 75"'|ConvertFrom-Json);en='Compact 75 Mechanical Keyboard';price=750000},
        @{vi=('"Chu\u1ed9t kh\u00f4ng d\u00e2y Ergo"'|ConvertFrom-Json);en='Ergo Wireless Mouse';price=480000},
        @{vi=('"Tai nghe Studio One"'|ConvertFrom-Json);en='Studio One Headphones';price=1100000}
    )
    foreach($item in $demo){
        $product=Invoke-Store POST '/api/products' @{name=$item.vi;description='TechNest local portfolio demonstration';price=$item.price;stockQuantity=10}
        $id=$product.id
        $detail=Invoke-Store GET "/api/admin/catalog/products/$id" $null
        $sku=$detail.variants[0].id
        $null=Invoke-Store PATCH "/api/admin/catalog/products/$id/category" @{categoryId=$category.id;expectedMetadataRevision=0}
        $null=Invoke-Store PUT "/api/admin/catalog/products/$id/translations/en" @{name=$item.en;description='A thoughtfully selected workspace essential.';expectedMetadataRevision=1}
        $option=Invoke-Store POST "/api/admin/catalog/products/$id/options" @{code='color';nameVi=('"M\u00e0u"'|ConvertFrom-Json);nameEn='Color'}
        $white=Invoke-Store POST "/api/admin/catalog/products/$id/options/$option/values" @{code='white';labelVi=('"Tr\u1eafng"'|ConvertFrom-Json);labelEn='White'}
        $black=Invoke-Store POST "/api/admin/catalog/products/$id/options/$option/values" @{code='black';labelVi=('"\u0110en"'|ConvertFrom-Json);labelEn='Black'}
        $null=Invoke-Store PUT "/api/admin/catalog/products/$id/variants/$sku" @{sku="TN-$suffix-$id-W";price=$item.price;active=$true;valueIds=@($white)}
        $other=Invoke-Store POST "/api/admin/catalog/products/$id/variants" @{sku="TN-$suffix-$id-B";price=($item.price+100000);active=$true;valueIds=@($black)}
        $null=Invoke-Store POST "/api/admin/variants/$($other.id)/restock" @{quantity=5;reason='Explicit local demo opening delivery'}
        Write-Host "Created demo product #$id with two VND-confirmed SKUs."
    }
    Write-Host 'Demo catalog ready. Register your own CUSTOMER through the website to try checkout.'
    Write-Host 'Each run creates separate records. Images use the built-in illustration until ADMIN uploads its own images.'
}finally{$token=$null;$AdminCredential=$null}
