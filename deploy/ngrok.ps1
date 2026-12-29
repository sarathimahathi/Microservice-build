param([ValidateSet('prepare','start','publish','stop','status','calls','google','push','chat')][string]$Action='status',
      [string]$Domain='volley-ellipse-qualified.ngrok-free.dev')
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
$stage = Join-Path $root 'dist/ngrok/circleup'
$account = Join-Path $root 'dist/ngrok/account.dpapi'
$livekit = Join-Path $root 'dist/ngrok/livekit.dpapi'
$names = 'LIVEKIT_URL','LIVEKIT_API_KEY','LIVEKIT_API_SECRET','LIVEKIT_INTERNAL_URL'
$original = @{}
function Invoke-DemoCompose {
    docker compose -p circleup-ngrok --env-file "$stage/deploy/.env" -f "$stage/deploy/compose.yaml" @args
    if ($LASTEXITCODE) { throw 'Docker Compose command failed.' }
}
Push-Location $root
try {
    if (Test-Path $livekit) {
        $values = Get-Content -LiteralPath $livekit
        if ($values.Count -ne 3) { throw 'Run livekit-setup.ps1 again.' }
        foreach ($name in $names) { $original[$name] = [Environment]::GetEnvironmentVariable($name) }
        for ($i=0; $i -lt 3; $i++) {
            $secure = ConvertTo-SecureString $values[$i]
            [Environment]::SetEnvironmentVariable($names[$i], [PSCredential]::new('livekit',$secure).GetNetworkCredential().Password)
        }
        $env:LIVEKIT_INTERNAL_URL = $env:LIVEKIT_URL
    }
    if ($Action -eq 'chat') {
        python deploy/ngrok.py $Domain
        if ($LASTEXITCODE) { throw 'Could not prepare chat.' }
        Invoke-DemoCompose build chat
        foreach ($replica in 'chat2','chat') {
            Invoke-DemoCompose up -d --no-deps --no-build --wait --wait-timeout 180 $replica
        }
        return
    }
    if ($Action -eq 'push') {
        python deploy/ngrok.py $Domain
        if ($LASTEXITCODE) { throw 'Could not prepare Web Push.' }
        Invoke-DemoCompose config --quiet
        Invoke-DemoCompose build web-push
        Invoke-DemoCompose run --rm --no-deps -T push-setup
        Invoke-DemoCompose up -d --no-deps web-push
        Invoke-DemoCompose exec -T web caddy reload --config /etc/caddy/Caddyfile
        return
    }
    if ($Action -eq 'google') {
        # Use the existing OAuth client only for this one-shot Keycloak job.
        # Keep the demo's passwords and email verification policy independent.
        docker compose -p circleup-ngrok --env-file "$root/.env" --env-file "$stage/deploy/.env" -f "$stage/deploy/compose.yaml" run --rm --no-deps -T -e CIRCLE_SMTP_USER= -e CIRCLE_SMTP_PASSWORD= oauth
        if ($LASTEXITCODE) { throw 'Keycloak Google configuration failed.' }
        return
    }
    if ($Action -eq 'calls') {
        if (!(Test-Path $livekit)) { throw 'Save the LiveKit Cloud credentials first.' }
        python deploy/check-livekit.py
        if ($LASTEXITCODE) { throw 'LiveKit did not verify. The running app was left unchanged.' }
        python deploy/ngrok.py $Domain
        if ($LASTEXITCODE) { throw 'Could not prepare the call service.' }
        Invoke-DemoCompose config --quiet
        Invoke-DemoCompose build call-service
        Invoke-DemoCompose up -d --no-build --no-deps --wait --wait-timeout 240 calls-db
        Invoke-DemoCompose up -d --no-build --no-deps --wait --wait-timeout 240 call-service
        Invoke-DemoCompose exec -T web caddy reload --config /etc/caddy/Caddyfile
        return
    }
    if ($Action -eq 'prepare') {
        python deploy/ngrok.py $Domain
        if ($LASTEXITCODE) { throw 'Could not prepare demo configuration.' }
        $oldOrigin = $env:VITE_PUBLIC_ORIGIN
        try {
            $env:VITE_PUBLIC_ORIGIN = "https://$Domain"
            npm.cmd --prefix frontend run build -- --outDir "$stage/frontend/dist" --emptyOutDir
        } finally { $env:VITE_PUBLIC_ORIGIN = $oldOrigin }
        if ($LASTEXITCODE) { throw 'Frontend build failed.' }
        New-Item -ItemType Directory -Force "$stage/frontend/dist/.well-known" | Out-Null
        Copy-Item "$stage/deploy/generated/assetlinks.json" "$stage/frontend/dist/.well-known/"
        Invoke-DemoCompose --profile public config --quiet
        Invoke-DemoCompose build web-push chat
        if (Test-Path $livekit) { Invoke-DemoCompose build call-service }
        return
    }
    if ($Action -eq 'stop') {
        Invoke-DemoCompose --profile public down
        return
    }
    if ($Action -eq 'status') {
        Invoke-DemoCompose --profile public ps
        return
    }
    if (!(Test-Path "$stage/frontend/dist/index.html") -or
        !(Get-Content "$stage/deploy/.env" | Where-Object { $_ -eq "DOMAIN=$Domain" })) {
        throw 'Run prepare with the assigned hostname first.'
    }
    if ($Action -eq 'start') {
        if (docker ps -q --filter label=com.docker.compose.project=testwhatsappbuild) {
            throw 'Stop the development project first to free Docker memory.'
        }
        Invoke-DemoCompose up -d --no-build
        return
    }
    $data = Get-Content -LiteralPath $account
    if ($data[0] -ne $Domain) { throw 'The saved ngrok hostname differs from the prepared hostname.' }
    $url = 'http://127.0.0.1:18761'
    $issuer = curl.exe -fsS --max-time 10 -H "Host: $Domain" "$url/realms/circle/.well-known/openid-configuration" | ConvertFrom-Json
    if ($issuer.issuer -ne "https://$Domain/realms/circle") { throw 'Login service is not ready.' }
    $html = curl.exe -fsS --max-time 10 -H "Host: $Domain" "$url/"
    if (($html -join "`n") -notmatch 'id="root"') { throw 'Frontend is not ready.' }
    $code = curl.exe -s -o NUL -w '%{http_code}' --max-time 10 -H "Host: $Domain" "$url/api/groups"
    if ($code -notin '401','403') { throw "Unexpected groups response $code" }
    $oldToken = $env:NGROK_AUTHTOKEN
    try {
        $secret = ConvertTo-SecureString $data[1]
        $env:NGROK_AUTHTOKEN = [PSCredential]::new('ngrok',$secret).GetNetworkCredential().Password
        Invoke-DemoCompose --profile public up -d --no-deps tunnel
    } finally { $env:NGROK_AUTHTOKEN = $oldToken }
    Write-Host "Tunnel started. Verify https://$Domain before sharing."
} finally {
    foreach ($name in $original.Keys) { [Environment]::SetEnvironmentVariable($name, $original[$name]) }
    Pop-Location
}
