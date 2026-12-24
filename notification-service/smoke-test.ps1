$ErrorActionPreference = 'Stop'
$base = 'http://127.0.0.1:8083/api/notifications'
$user = 'smoke-' + [guid]::NewGuid()
$headers = @{'X-User-Id'=$user}
$data = @{eventId='test-1'; recipient=$user; category='EVENT'; title='Temple Trip'; body='Starts in 15 minutes'} | ConvertTo-Json
$params = @{Uri=$base; Method='Post'; Body=$data; Headers=$headers; ContentType='application/json'}
$result = Invoke-RestMethod @params
if ($result.status -ne 'CREATED') { throw 'Create failed' }
if ((Invoke-RestMethod @params).status -ne 'DUPLICATE') { throw 'Duplicate check failed' }
if ((Invoke-RestMethod "$base/unread-count" -Headers $headers).count -ne 1) { throw 'Wrong count' }
Invoke-RestMethod "$base/$($result.id)/read" -Method Patch -Headers $headers | Out-Null
if ((Invoke-RestMethod "$base/unread-count" -Headers $headers).count -ne 0) { throw 'Read failed' }
Invoke-RestMethod "$base/$($result.id)" -Method Delete -Headers $headers | Out-Null
Write-Host 'PASS - create, duplicate prevention, unread count, read and delete' -ForegroundColor Green
