# CircleUp Notification Service | Windows test guide

Use Docker Desktop in Linux container mode, PowerShell and Postman Desktop. The Docker build includes Maven and Java 25. No other CircleUp services or Firebase account are needed for steps 1–6.

## 1. Upgrade your existing test project

Keep the old source and back up valuable test data. The ZIP contains a single notification-service folder. Extract it to D:\CircleUp-Notification-Complete. Open PowerShell and run the following for the previously running circleup-notification-test stack.

```powershell
Set-Location D:\CircleUp-Notification-Complete\notification-service
$old = 'D:\CircleUp-Notification-gRPC\notification-service'
if (!(Test-Path .test.env)) { Copy-Item "$old\.test.env" .test.env -ErrorAction Stop }
docker compose ls
```

If copying fails, locate your original .test.env before starting. Keep it private. For a first installation with no prior volume, skip the copy. The script generates credentials. If your existing project has a different name, set $env:COMPOSE_PROJECT_NAME to that exact name before startup. Avoid running the separate compose.yaml for these tests.

The project uses the same service names and testdata volume. Flyway adds V2 alongside V1. Rebuilding replaces the application container and may leave an old untagged image. The Kafka option adds one isolated broker with no host port. It can reuse the Event Service's Kafka image. The test Keycloak realm lives in its container. Recreating it can change the test subject, so always use the newly printed subject. Old inbox rows stay under their original IDs. If preserving that identity matters, back up Keycloak before changing the stack.

## 2. Build and run

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\docker-test.ps1 -Kafka
Invoke-RestMethod http://127.0.0.1:8084/actuator/health
Test-NetConnection 127.0.0.1 -Port 9193
```

Wait for "Docker test passed". Expect JWT creation of a notification, duplicate prevention, database read, 401 for a missing token, UP and TcpTestSucceeded True. REST and WebSocket use host 8084 mapped to 8083. gRPC uses 9193 mapped to 9093. Keycloak uses 18083. Leave application.properties alone. The Event Service can keep host 8083.

## 3. Check all six Kafka sources

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\verify-kafka.ps1
```

Expect seven new inbox rows and PASS. The script sends two copies per source plus an Event Service ReminderDue fixture. Use an unmuted account. If it fails, check the logs in step 8. For a manual dead-letter test, send an invalid event on the isolated broker.

```powershell
$dc = @('compose','--env-file','.test.env','-f','compose.test.yaml','-f','compose.kafka.yaml')
'{"type":"BAD_TEST"}' | docker @dc exec -T broker /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server broker:9092 --topic circleup.group.v1
docker @dc exec -T broker /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server broker:9092 --topic circleup.group.v1.DLT --from-beginning --max-messages 1 --timeout-ms 45000
```

Expect BAD_TEST on the dead-letter topic and no inbox record. Retriable processing failures get three retries at two-second intervals. Correct invalid data before replay and preserve the original eventId. The test broker is disposable.

## 4. Set up Postman and WebSocket

1. Import Delivery.postman_collection.json. The older CircleUp collection is for the local sandbox.
2. Create and select an environment named CircleUp JWT. Add jwtHeader and subjectId. Use local values only. Mark jwtHeader sensitive.
3. Run the command below. Paste the clipboard into jwtHeader first. It already includes Bearer and a space. Then copy the printed Recipient UUID into subjectId. Save the environment. Keep the collection's manual Authorization header and No Auth setting. Leave X-User-Id off.
4. Send 01 Inbox and expect 200. If you see 401, rerun the command, refresh jwtHeader and reconnect the socket.
5. Open New → WebSocket → ws://127.0.0.1:8084/ws/notifications. Under Headers add Authorization with value {{jwtHeader}}. Click Connect and leave the tab open.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\grpc-postman.ps1
```

## 5. Send each request individually

| Request | Expected result |
|---|---|
| 02–06 | One CREATED response and one WebSocket notification each for group, chat, expense, media and reminder. |
| 07 then 08 | RINGING, a RING_START frame and one active call ID. |
| 09 within 45 seconds | ANSWERED and RING_STOP. Send 08 again. That ID should be absent. |
| 10 | Wait about 9 seconds without answering. Expect a start, expiry stop and one missed call notification. |
| 11 then 12 | No expired ring in the active list. Inbox includes Missed call. |
| 13 then 12 | The terminal call stays closed. No second missed call for that call ID. |
| 14 then 15 | 401 without JWT, then 400 for a missing deadline with valid JWT. |
| 16–17 | Optional device tests in step 7. |

The pre-request scripts set ringCallId and deadline in the selected environment. Keep the PC clock accurate. To try rejection, cancellation, explicit missed call or end, send 07 again and change the type in a copy of 09 to CALL_REJECTED, CALL_CANCELLED, CALL_MISSED or CALL_ENDED.

The connected app handles sound and UI. Postman shows the signals. A client should stop at expiresAt or RING_STOP, ignore expired or already closed calls, and refresh GET /api/notifications/rings after reconnect. Use the JWT subject for the inbox. The test producer has notifications.write, which intentionally permits sending to others. Only trusted producers should receive this scope. Tests with separate identities cover recipient isolation. Missing credentials alone do not test that isolation.

## 6. Verify gRPC and regression tests

Follow POSTMAN-GRPC.md from step 2. Use 127.0.0.1:9193, TLS off for loopback, import src/main/proto/notifications.proto, and add lowercase authorization metadata with the full Bearer value. Invoke GetUnreadCount, GetNotificationPreferences, SendNotification and SendBulkNotification. Check 01 Inbox again. Plain CALL notifications through the old REST and gRPC APIs still create inbox messages. Use the new events endpoint for timed ringing.

The Dockerfile runs Maven verify on a fresh build. With JDK 25 installed locally you can also run .\mvnw.cmd test with TEST_DB_URL unset. Use a disposable database only for PostgreSQL tests.

## 7. Optional real phone delivery

Enable Firebase Cloud Messaging HTTP v1 in a test project. Use a client app configured for that project, with notification permission and a handler for data messages. Obtain its FCM registration token. Keep the service account JSON outside the repository.

```powershell
$env:FCM_PROJECT_ID = 'replace-with-project-id'
$env:FCM_KEY_FILE = 'D:\Secrets\firebase.json'
powershell -NoProfile -ExecutionPolicy Bypass -File .\docker-test.ps1 -Kafka -Firebase
```

Refresh the JWT and subject in step 4. Set deviceToken to the device's actual FCM token. Send 16 and expect 204. Send 03, then 07 and 09. Check the phone's message handler and the queries below. Send 17 to unregister (204). Check queue rows before removal since removal cascades. A provider acceptance cannot confirm phone display. Data-only ringing needs native client handling and may be subject to OS background restrictions. Never commit keys, JWTs or device tokens.

## 8. Inspect and stop

```powershell
$dc = @('compose','--env-file','.test.env','-f','compose.test.yaml','-f','compose.kafka.yaml')
docker @dc ps
docker @dc logs --tail 60 notifications
docker @dc exec -T db psql -U postgres -d circleup_notifications -c "SELECT state,call_id,expires_at FROM call_rings ORDER BY changed_at DESC LIMIT 10; SELECT state,count(*) FROM deliveries GROUP BY state; SELECT status,count(*) FROM ring_push GROUP BY status;"
docker @dc stop
```

Use docker @dc start to resume existing containers. Avoid down -v. For development with a shared broker see EVENTS.md.
