$ErrorActionPreference = 'Stop'
$base = 'http://127.0.0.1:8081/api/v1'
$caller = @{'X-User-Id'='1'}
$guest = @{'X-User-Id'='2'}
$call = Invoke-RestMethod -Method Post -Uri "$base/groups/10/calls" -Headers $caller -ContentType 'application/json' -Body '{"type":"AUDIO"}'
$url = "$base/calls/$($call.id)"
$call | ConvertTo-Json
try {
    Invoke-RestMethod -Method Post -Uri "$url/join" -Headers $guest | ConvertTo-Json
    Invoke-RestMethod -Method Patch -Uri "$url/mute" -Headers $guest -ContentType 'application/json' -Body '{"muted":true}' | ConvertTo-Json
    Invoke-RestMethod -Method Post -Uri "$url/leave" -Headers $guest | ConvertTo-Json
} finally {
    Invoke-RestMethod -Method Post -Uri "$url/end" -Headers $caller | ConvertTo-Json
}
