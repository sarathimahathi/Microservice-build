param([ValidateSet('Token','Single','Bulk')][string]$Copy='Token')
$ErrorActionPreference='Stop'
$path=Join-Path $PSScriptRoot '.test.env'
if (!(Test-Path $path)) {throw 'Run docker-test.ps1 in this folder first.'}
$settings=Get-Content $path -Raw | ConvertFrom-StringData
$realm='http://127.0.0.1:18083/realms/circleup-notification-test'
$form=@{grant_type='client_credentials';client_id='notification-probe';client_secret=$settings.PROBE_SECRET}
$result=Invoke-RestMethod "$realm/protocol/openid-connect/token" -Method Post -Body $form
$token=$result.access_token
$payload=$token.Split('.')[1].Replace('-','+').Replace('_','/')
while ($payload.Length % 4) { $payload+='=' }
$subject=([Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($payload)) | ConvertFrom-Json).sub
if (!$subject) { throw 'No subject claim in the test token.' }
Write-Host "Recipient (sub) = $subject"
if ($Copy -eq 'Token') {
    Set-Clipboard -Value "Bearer $token"
    Write-Host "Copied the full authorization value. Valid for about $($result.expires_in) seconds."
    return
}
$first=[ordered]@{eventId=[guid]::NewGuid().ToString();recipient=$subject;category='CALL';title='Incoming call';body='Aathi is calling you'}
if ($Copy -eq 'Single') {
    $json=$first | ConvertTo-Json
} else {
    $second=[ordered]@{eventId=[guid]::NewGuid().ToString();recipient=$subject;category='EVENT';title='Temple Trip';body='Starts in 15 minutes'}
    $json=@{notifications=@($first,$second)} | ConvertTo-Json -Depth 5
}
Set-Clipboard -Value $json
Write-Host "Copied $Copy request JSON. The metadata in Postman stays unchanged."
Write-Host $json
