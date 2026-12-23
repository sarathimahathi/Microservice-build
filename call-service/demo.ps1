$ErrorActionPreference = 'Stop'
$base = 'http://127.0.0.1:8081/api/v1'
function Invoke-CircleRequest($Path, $Token, $Data, $Method='Post') {
    $headers = @{}
    if ($Token) { $headers.Authorization = "Bearer $Token" }
    $body = if ($Data) { $Data | ConvertTo-Json -Compress }
    Invoke-RestMethod -Method $Method -Uri "$base$Path" -Headers $headers -ContentType 'application/json' -Body $body
}
$caller = Invoke-CircleRequest '/demo/guests' $null @{name='Caller'}
$guest = Invoke-CircleRequest '/demo/guests' $null @{name='Guest'}
$group = Invoke-CircleRequest '/demo/groups' $caller.token @{name='API test'}
$null = Invoke-CircleRequest '/demo/groups/join' $guest.token @{invite=$group.invite}
$call = Invoke-CircleRequest "/groups/$($group.id)/calls" $caller.token @{type='AUDIO'}
$path = "/calls/$($call.id)"
try {
    Invoke-CircleRequest "$path/join" $guest.token $null
    Invoke-CircleRequest "$path/mute" $guest.token @{muted=$true} 'Patch'
    Invoke-CircleRequest "$path/leave" $guest.token $null
} finally {
    Invoke-CircleRequest "$path/end" $caller.token $null
}
