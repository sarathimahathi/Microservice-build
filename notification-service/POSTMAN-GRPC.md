# CircleUp notifications • Test gRPC in Postman

## 1. Switch stacks without losing data

Keep the old folder. In the **old** notification-service directory run the following in PowerShell. This stops the original test containers and retains their data and credentials.

```powershell
docker compose --env-file .test.env -f compose.test.yaml stop
```

If the Java process from start-local.ps1 is running, stop it with Ctrl+C too. Leave Docker Desktop running in Linux container mode.

Extract this ZIP to a fresh folder such as D:\CircleUp-Notification-gRPC. Open PowerShell in its notification-service folder, the one containing pom.xml. Do not copy the old .test.env or overwrite the old source. The new project circleup-notification-grpc-test creates a separate PostgreSQL volume and Keycloak test realm. Your previous test inbox stays in its original stack.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\docker-test.ps1
docker compose --env-file .test.env -f compose.test.yaml ps
docker compose --env-file .test.env -f compose.test.yaml logs notifications | Select-String 'JWT gRPC listening'
```

The first build downloads dependencies, generates Java code from the proto, and runs the tests. Wait for the green Docker test message. The script checks REST, JWT, persistence of the new record and the gRPC port mapping. The checks below invoke the RPCs. The server log shows internal port 9093. Postman uses host port **9193**. If that port is busy, set `$env:GRPC_HOST_PORT='9293'` before starting, then use 9293 below.

| Endpoint | Address on your PC |
|---|---|
| gRPC | 127.0.0.1:9193 |
| REST health | http://127.0.0.1:8083/actuator/health |
| REST inbox | http://127.0.0.1:8083/api/notifications |
| WebSocket | ws://127.0.0.1:8083/ws/notifications |
| Keycloak | http://127.0.0.1:18083 |

## 2. Import the gRPC service

1. In Postman Desktop select **+ → Request → gRPC** or **New → gRPC**.
2. Enter **127.0.0.1:9193** in Server URL. Leave TLS off for this local test. Do not append an HTTP route.
3. Open **Service definition** or the method dropdown. Choose the option to import a local protobuf file. Select **src/main/proto/notifications.proto** from the new project. Confirm the import and use that definition. Server reflection is disabled.
4. Confirm that **circleup.notifications.v1.NotificationService** lists four methods. The existing HTTP collection is still for local REST tests.

## 3. Authenticate with the new Keycloak realm

In PowerShell run this in the new folder.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\grpc-postman.ps1
```

It prints your current service-account subject and copies the complete Bearer value to the clipboard. Paste immediately before copying anything else.

1. Leave the Authorization tab at **No Auth**. Open **Metadata**.
2. Add one checked row with key **authorization** and press Ctrl+V in Value. It should begin with **Bearer ey**. Do not type Bearer a second time. Do not use the subject ID or X-User-Id here.
3. Reuse the same tab for all methods. Check that the metadata is still enabled when switching methods. For a new tab, add it again. If the token expires, repeat the command and replace the metadata value.
4. Use temporary requests. Avoid saving credentials in shared workspaces, screenshots or Git. Keep .test.env private.

## 4. Invoke the four methods

Select each method, replace the entire contents of **Message**, then click **Invoke**. A successful call shows gRPC status **0 OK**.

### A. GetUnreadCount

```json
{}
```

Write down the count as N. The startup check creates one event per run, so the baseline may be above zero. Protobuf JSON can show the count as a quoted number. The service reads the JWT subject automatically.

### B. GetNotificationPreferences

```json
{"category":"CALL"}
```

A fresh account returns enabled, pushEnabled and active set to true. The optional mutedUntil field appears only if configured. This is a preference, not confirmation that Firebase delivered anything.

### C. SendNotification

Generate a ready-to-paste request with the correct recipient. This replaces your clipboard with JSON and leaves the metadata in Postman unchanged.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\grpc-postman.ps1 -Copy Single
```

Paste into Message. The equivalent manual example follows. Replace YOUR_SUB with the current account subject if typing manually.

```json
{
  "eventId": "grpc-call-001",
  "recipient": "YOUR_SUB",
  "category": "CALL",
  "title": "Incoming call",
  "body": "Aathi is calling you"
}
```

1. Invoke once. Expect CREATED and a notification ID.
2. Invoke the **identical message** again, without rerunning the helper. Expect DUPLICATE with the same ID.
3. Invoke GetUnreadCount with {}. Expect N + 1 if no other notifications arrived or were read.

### D. SendBulkNotification

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\grpc-postman.ps1 -Copy Bulk
```

Paste the generated JSON into Message and invoke. The manual equivalent is shown below.

```json
{
  "notifications": [
    {"eventId":"grpc-bulk-001","recipient":"YOUR_SUB","category":"CALL","title":"Missed call","body":"Aathi called"},
    {"eventId":"grpc-bulk-002","recipient":"YOUR_SUB","category":"EVENT","title":"Temple Trip","body":"Starts in 15 minutes"}
  ]
}
```

Expect two CREATED results in order. Replay the unchanged batch to see two DUPLICATE results. GetUnreadCount should now be N + 3. A batch accepts 1–100 items. An invalid item rolls back the entire batch. MUTED and DUPLICATE are valid outcomes that add no record. Use a new eventId for each new event and retain it for retries.

## 5. Check the existing features

- **REST**. In an HTTP GET to the inbox URL, select No Auth. Run the token helper again and paste the full value into a single Authorization header under Headers. Click Send. Look for the IDs created over gRPC.
- **WebSocket**. Create a WebSocket request to the address above. Add the same Authorization header before connecting. Click Connect. Send a fresh Single gRPC request. The socket should receive the same ID once. Replaying the request should produce no additional message. If a token expires, disconnect, replace the header and reconnect.
- **PostgreSQL**. In PowerShell run the following command.

```powershell
docker compose --env-file .test.env -f compose.test.yaml exec db psql -U postgres -d circleup_notifications -c "SELECT id, recipient, event_id, title, read_at FROM inbox ORDER BY created_at DESC LIMIT 8;"
```

## 6. Negative tests and troubleshooting

| Check | Expected outcome or remedy |
|---|---|
| Uncheck authorization and invoke GetUnreadCount | 16 UNAUTHENTICATED. Restore the checkbox. |
| Paste Bearer invalid in authorization | 16 UNAUTHENTICATED. Refresh the token. |
| Use a valid read-only JWT to send | 7 PERMISSION_DENIED. The included probe has write scope. |
| SendNotification with {} or an unknown category | 3 INVALID_ARGUMENT |
| SendBulkNotification with {"notifications":[]} | 3 INVALID_ARGUMENT |
| No methods or reflection error | Import the included .proto manually. |
| 14 UNAVAILABLE | Check docker compose ps, port 9193, TLS off, and the gRPC startup log. |
| Count unchanged after a new send | Compare recipient with current sub. Check for MUTED or DUPLICATE. |
| Port 8083 or 18083 occupied | Stop the old service and old Keycloak test stack. |

## 7. Stop or roll back

In the new folder run the following to stop and remove the new containers while retaining the database volume.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\docker-test.ps1 -Stop
```

In the old folder you can bring the old containers back with the following command.

```powershell
docker compose --env-file .test.env -f compose.test.yaml start
```

## Integration notes

The test stack accepts a Keycloak service account, not personal logins. Both read RPCs use the caller's subject. Both write RPCs require notifications.write. The service uses the existing Spring JWT decoder, inbox, preferences, transaction events, duplicate key and push queue. No new DB migration is required. Kafka and Firebase remain optional and off in the test stack.

Other containers on the same Compose network use notifications:9093. Treat this as local development only. The gRPC listener uses plaintext HTTP/2 with host publishing limited to loopback. Use TLS or mTLS before routing outside a trusted local environment. For a separate identity provider, configure compose.yaml with an issuer reachable from the service. The existing start-local.ps1 keeps gRPC off. Never set GRPC_ENABLED=true with AUTH_MODE=local.

References: [Postman gRPC setup](https://learning.postman.com/docs/use/send-requests/protocols/grpc/using-service-definition) and [Spring JWT resource server](https://docs.spring.io/spring-security/reference/6.5/servlet/oauth2/resource-server/jwt.html).
