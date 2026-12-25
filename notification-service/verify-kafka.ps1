$ErrorActionPreference='Stop'
Push-Location $PSScriptRoot
try {
    $settings=Get-Content .test.env -Raw | ConvertFrom-StringData
    $form=@{grant_type='client_credentials';client_id='notification-probe';client_secret=$settings.PROBE_SECRET}
    $token=(Invoke-RestMethod 'http://127.0.0.1:18083/realms/circleup-notification-test/protocol/openid-connect/token' -Method Post -Body $form).access_token
    $part=$token.Split('.')[1].Replace('-','+').Replace('_','/')
    while ($part.Length % 4) {$part+='='}
    $sub=([Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($part))|ConvertFrom-Json).sub
    if (!$sub) {throw 'No JWT subject'}
    $run=[Guid]::NewGuid().ToString('N')
    $argsCompose=@('compose','--env-file','.test.env','-f','compose.test.yaml','-f','compose.kafka.yaml')
    $types=[ordered]@{group='GROUP_INVITATION';chat='CHAT_MESSAGE';expense='EXPENSE_ADDED';media='MEDIA_SHARED';event='EVENT_REMINDER';call='CALL_MISSED'}
    foreach ($entry in $types.GetEnumerator()) {
        $key=$entry.Key
        $data=@{eventId="$run-$key";type=$entry.Value;recipient=$sub;body="Test $key";callId=$run} | ConvertTo-Json -Compress
        @($data,$data) | docker @argsCompose exec -T broker /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server broker:9092 --topic "circleup.$key.v1"
        if ($LASTEXITCODE -ne 0) {throw "Failed to publish $key"}
    }
    $msg=@{type='ReminderDue';version=1;messageId="$run-reminder";eventId=$run;title='Trip';startsAt='2030-01-01T10:00:00Z';attendeeIds=@($sub)} | ConvertTo-Json -Compress
    $msg | docker @argsCompose exec -T broker /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server broker:9092 --topic circleup.events.reminder-due.v1
    if ($LASTEXITCODE -ne 0) {throw 'Failed to publish ReminderDue'}
    for ($i=0;$i -lt 30;$i++) {
        $rows=Invoke-RestMethod 'http://127.0.0.1:8084/api/notifications?limit=100' -Headers @{Authorization="Bearer $token"}
        $found=@($rows | Where-Object { $_.eventId -like "$run-*" -or $_.eventId -eq "missed:$run" })
        if ($found.Count -eq 7) {break}
        Start-Sleep -Seconds 2
    }
    $found | Format-Table category,title,eventId
    if ($found.Count -ne 7) {throw 'Expected 7 messages. Check the listener logs and account mute settings.'}
    Write-Host 'PASS - six source topics, duplicate suppression and ReminderDue' -ForegroundColor Green
} finally {Pop-Location}
