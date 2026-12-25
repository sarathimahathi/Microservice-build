param([switch]$Stop,[switch]$Kafka,[switch]$Firebase)
$ErrorActionPreference='Stop'
Push-Location $PSScriptRoot
try {
    docker info --format '{{.OSType}}' | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Start Docker Desktop with Linux containers first.' }
    if (!(Test-Path .test.env)) {
        if ($Stop) { throw 'Missing .test.env. Run this script from the original extracted folder.' }
        $project = if ($env:COMPOSE_PROJECT_NAME) { $env:COMPOSE_PROJECT_NAME } else { 'circleup-notification-test' }
        $existing = docker volume ls --filter "label=com.docker.compose.project=$project" --filter 'label=com.docker.compose.volume=testdata' -q
        if ($LASTEXITCODE -ne 0) { throw 'Could not inspect Docker volumes.' }
        if ($existing) { throw 'Existing test database detected. Copy the original .test.env to this directory before upgrading.' }
        @("DB_PASSWORD=$([guid]::NewGuid().ToString('N'))","PROBE_SECRET=$([guid]::NewGuid().ToString('N'))") | Set-Content .test.env -Encoding ascii
    }
    $settings=Get-Content .test.env -Raw | ConvertFrom-StringData
    $env:DB_PASSWORD=$settings.DB_PASSWORD
    $env:PROBE_SECRET=$settings.PROBE_SECRET
    $composeArgs=@('compose','--env-file','.test.env','-f','compose.test.yaml')
    if ($Kafka) { $composeArgs+=@("-f","compose.kafka.yaml") }
    if ($Firebase) { $composeArgs+=@("-f","compose.firebase.yaml") }
    if ($Stop) {
        docker @composeArgs down
        if ($LASTEXITCODE -ne 0) {throw 'Compose stop failed.'}
        return
    }
    docker @composeArgs config -q
    if ($LASTEXITCODE -ne 0) { throw 'Check Docker Compose version and test configuration.' }
    docker @composeArgs up --build -d
    if ($LASTEXITCODE -ne 0) { throw 'Check Docker output above. Ports 8084, 9193 and 18083 must be free.' }
    docker @composeArgs ps
    $api='http://127.0.0.1:8084'
    $realm='http://127.0.0.1:18083/realms/circleup-notification-test'
    $ready=$false
    Write-Host 'Waiting for Spring and the test realm...'
    for ($i=0;$i -lt 75;$i++) {
        try {
            $health=Invoke-RestMethod "$api/actuator/health" -TimeoutSec 4
            $metadata=Invoke-RestMethod "$realm/.well-known/openid-configuration" -TimeoutSec 4
            if ($health.status -eq 'UP' -and $metadata.issuer -eq $realm) {$ready=$true; break}
        } catch {}
        Start-Sleep -Seconds 3
    }
    if (!$ready) {
        docker @composeArgs logs --tail 35 notifications keycloak
        throw 'Service or test realm unavailable.'
    }
    Write-Host 'PASS - Spring Boot and Keycloak ready'
    $form=@{grant_type='client_credentials';client_id='notification-probe';client_secret=$settings.PROBE_SECRET}
    $token=(Invoke-RestMethod "$realm/protocol/openid-connect/token" -Method Post -Body $form).access_token
    $claims=$token.Split('.')[1].Replace('-','+').Replace('_','/')
    while ($claims.Length % 4) { $claims+='=' }
    $user=([Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($claims)) | ConvertFrom-Json).sub
    if (!$user) {throw 'Missing subject in the Keycloak token.'}
    $headers=@{Authorization="Bearer $token"}
    $url="$api/api/notifications"
    $data=@{eventId=[guid]::NewGuid().ToString();recipient=$user;category='EVENT';title='Docker test';body='CircleUp reminder'} | ConvertTo-Json
    $req=@{Uri=$url;Method='Post';Headers=$headers;ContentType='application/json';Body=$data}
    $result=Invoke-RestMethod @req
    if ($result.status -ne 'CREATED') {throw 'Create failed'}
    if ((Invoke-RestMethod @req).status -ne 'DUPLICATE') {throw 'Replay failed'}
    $saved=Invoke-RestMethod "$url/$($result.id)" -Headers $headers
    if ($saved.id -ne $result.id) {throw 'Read failed'}
    Write-Host 'PASS - JWT create, duplicate prevention and database read'
    try {
        Invoke-RestMethod $url -Headers @{'X-User-Id'='sasmitha'} | Out-Null
        throw 'Unexpected access without a bearer token'
    } catch {
        if ([int]$_.Exception.Response.StatusCode -ne 401) {throw}
    }
    Write-Host 'PASS - unauthenticated request rejected (401)'
    docker @composeArgs port notifications 9093
    if ($LASTEXITCODE -ne 0) {throw 'Missing gRPC port mapping.'}
    Write-Host 'Open POSTMAN-GRPC.md to test the four RPCs.'
    Write-Host 'Docker test passed. Services remain running.' -ForegroundColor Green
} finally {Pop-Location}
