# Localhost only. Creates one temporary test identity and group and attempts a short audio room.
# No media is published. Diagnostic output excludes tokens and request headers.
$ErrorActionPreference = 'Stop'
$base = 'http://127.0.0.1:8081/api/v1'
$headers = @{Accept='application/json'}
function Invoke-CallProbe($Path, $Body) {
    $payload = if ($Body) { $Body | ConvertTo-Json -Compress }
    try {
        Invoke-RestMethod -Method Post -Uri "$base$Path" -ContentType 'application/json' -Body $payload -Headers $headers -TimeoutSec 25 -MaximumRedirection 0
    } catch {
        $status = [int]$_.Exception.Response.StatusCode
        $safe = ''
        try {
            $reason = ($_.ErrorDetails.Message | ConvertFrom-Json).message
            if ($reason -match '^LiveKit (CreateRoom|DeleteRoom): [A-Za-z0-9., ()/:_-]+$') { $safe = " $reason" }
        } catch { }
        throw "HTTP $status.$safe"
    }
}
$stage = 'Spring Boot on port 8081'
$path = $null
try {
    $setup = Invoke-RestMethod "$base/setup" -TimeoutSec 5 -MaximumRedirection 0
    if ($setup.team) {
        $code = Read-Host 'Current team code' -AsSecureString
        $headers['X-Team-Code'] = [Net.NetworkCredential]::new('', $code).Password.Trim()
    }
    $stage = 'Guest access'
    $guest = Invoke-CallProbe '/demo/guests' @{name='Call check'}
    $headers.Authorization = "Bearer $($guest.token)"
    $stage = 'Group creation'
    $group = Invoke-CallProbe '/demo/groups' @{name='Call connection check'}
    $stage = 'Spring Boot call creation'
    $room = Invoke-CallProbe "/groups/$($group.id)/calls" @{type='AUDIO'}
    $path = "/calls/$($room.id)"
    Write-Host 'PASS - Spring Boot and PostgreSQL created a test call.'
    $stage = 'LiveKit room creation and token'
    $ticket = Invoke-CallProbe "$path/token"
    if (-not $ticket.token) { throw 'No token returned.' }
    Write-Host 'PASS - Room and access token ready. Test microphone and audio separately in Chrome.'
} catch {
    Write-Host "FAILED - $stage. $($_.Exception.Message)"
} finally {
    if ($path) {
        try {
            $null = Invoke-CallProbe "$path/leave"
            Write-Host 'Test call closed.'
        } catch { Write-Host "Cleanup failed. $($_.Exception.Message)" }
    }
}
