# Local API check only. Creates a test group, one ended call and temporary guest records.
$ErrorActionPreference = 'Stop'
$base = 'http://127.0.0.1:8081/api/v1'
$settings = Invoke-RestMethod -Uri "$base/setup"
$common = @{}
if ($settings.team) {
    $inputCode = Read-Host 'Team code' -AsSecureString
    $common['X-Team-Code'] = [Net.NetworkCredential]::new('', $inputCode).Password.Trim()
}
function Invoke-CapacityRequest($Path, $Token, $Payload) {
    $headers = $common.Clone()
    if ($Token) { $headers['Authorization'] = "Bearer $Token" }
    $body = if ($Payload) { $Payload | ConvertTo-Json -Compress }
    Invoke-RestMethod -Method Post -Uri "$base$Path" -Headers $headers -ContentType 'application/json' -Body $body
}
$owner = Invoke-CapacityRequest '/demo/guests' $null @{name='Capacity host'}
$group = Invoke-CapacityRequest '/demo/groups' $owner.token @{name='Capacity check'}
$call = Invoke-CapacityRequest "/groups/$($group.id)/calls" $owner.token @{type='AUDIO'}
$path = "/calls/$($call.id)"
try {
    for ($i=2; $i -le 16; $i++) {
        $guest = Invoke-CapacityRequest '/demo/guests' $null @{name="Tester $i"}
        $null = Invoke-CapacityRequest '/demo/groups/join' $guest.token @{invite=$group.invite}
        if ($i -eq 16) { break }
        $joined = Invoke-CapacityRequest "$path/join" $guest.token
        if ($i -eq 15) { $last = $guest }
    }
    if (@($joined.mutedByUser.PSObject.Properties).Count -ne 15) { throw 'Expected 15 participants' }
    Write-Host 'PASS - 15 participants including the host'
    try {
        $null = Invoke-CapacityRequest "$path/join" $guest.token
        throw 'Unexpectedly allowed guest 16'
    } catch {
        if ([int]$_.Exception.Response.StatusCode -ne 409) { throw }
        Write-Host 'PASS - guest 16 rejected with HTTP 409'
    }
    $null = Invoke-CapacityRequest "$path/leave" $last.token
    $null = Invoke-CapacityRequest "$path/join" $guest.token
    Write-Host 'PASS - guest 16 joined after a seat opened'
} finally {
    $null = Invoke-CapacityRequest "$path/end" $owner.token
    Write-Host "Test call closed in group $($group.id)"
}
