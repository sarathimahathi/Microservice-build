**gRPC + Docker + Keycloak:** Start with [POSTMAN-GRPC.md](POSTMAN-GRPC.md) for the upgrade, Postman examples and rollback. Local mode below remains REST/WebSocket only.

# CircleUp Notification Service

Spring Boot 3.5.16 • Java 25 • PostgreSQL 17 • HTTP 8083

## First run on Windows

1. Extract this ZIP into a fresh folder. Open the inner notification-service folder containing pom.xml. Keep the hidden .mvn folder.
2. Open PowerShell there. Run `java -version` and `javac -version`. Both should show 25. Set JAVA_HOME to the JDK folder if needed. The Maven wrapper needs internet access on first use.
3. In pgAdmin 4 open Servers → PostgreSQL 17 → Databases. Right-click Databases → Create → Database. Enter **circleup_notifications**, leave owner as postgres and save. Use an empty database. Flyway creates the tables automatically.
4. Start the service with the command below. Enter the PostgreSQL user's password at the hidden prompt. This is separate from the pgAdmin master password.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\start-local.ps1
```

The script builds and tests the app using H2, then launches the JAR against PostgreSQL. Wait for "Started NotificationApplication". Leave the window open. Stop with Ctrl+C.

5. Visit http://127.0.0.1:8083/actuator/health and look for UP.
6. In a second PowerShell window in this same folder run the following command.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\smoke-test.ps1
```

Expect a green PASS line. This creates and deletes a test notification for a random local user. Local mode trusts X-User-Id and permits test creation. Use it on your own machine only. Never expose it through a tunnel or reverse proxy.

If PowerShell scripts are unavailable, use these commands in a fresh PowerShell window instead.

```powershell
$env:AUTH_MODE='local'
$env:DB_PASSWORD=[System.Net.NetworkCredential]::new('',(Read-Host 'PostgreSQL password' -AsSecureString)).Password
.\mvnw.cmd clean verify
.\mvnw.cmd spring-boot:run
```

## Postman and pgAdmin

Open Postman Desktop → Import → select CircleUp.postman_collection.json. Run requests in order. The collection uses a local test account named sasmitha. The Create request generates a new event ID and saves the response ID. Replay reuses that event ID. The Read all request marks the entire test user's inbox as read. Use a dedicated test account and leave Firebase disabled for this collection.

To see live notifications, first open New → WebSocket in Postman. Enter ws://127.0.0.1:8083/ws/notifications and add X-User-Id with value sasmitha in Headers before clicking Connect. Send Create in the HTTP collection. Expect one JSON message. Replay should send none. Check the database before Delete by opening the Query Tool on circleup_notifications.

```sql
SELECT recipient, category, title, created_at, read_at, deleted
FROM inbox ORDER BY created_at DESC LIMIT 20;
SELECT * FROM preferences;
SELECT state, attempts, error, due FROM deliveries;
```

## API and event contract

All paths below are relative to /api/notifications. The user comes from the authenticated principal. For local testing provide X-User-Id. Send Content-Type application/json for JSON bodies.

| Method | Path | Action |
|---|---|---|
| POST | base | Accept a single recipient event |
| GET | base?unread=true&limit=20&offset=0 | List newest first. Omit unread to see all. Limit 1–100 |
| GET | /{id} | Inspect a notification |
| GET | /unread-count | Count unread |
| PATCH | /{id}/read | Mark one read |
| PATCH | /read-all | Mark all read |
| DELETE | /{id} | Clear content and retain the deduplication key |
| GET, PUT | /preferences/{category} | View or replace preferences |
| POST, DELETE | /devices | Register or remove a token with {"token":"device-token"} |

HTTP POST and Kafka use the same JSON. Send one record per recipient. Category options are CALL, CHAT, EVENT, GROUP, EXPENSE, LOCATION and SYSTEM.

```json
{"eventId":"reminder-42-15min","recipient":"sasmitha","category":"EVENT","title":"Temple Trip","body":"Starts in 15 minutes"}
```

Use a stable eventId across retries. The response contains status CREATED, DUPLICATE or MUTED and an id when stored. A disabled category or future mutedUntil suppresses new inbox records and delivery. Muted events are discarded without recording IDs, so replaying after unmute can create them. To keep the inbox but suppress push, PUT the following preference.

```json
{"enabled":true,"pushEnabled":false,"mutedUntil":null}
```

For temporary mute replace null with a quoted ISO UTC timestamp. Unregister tokens on logout before switching accounts. A token already registered to another user returns 409.

## Optional integrations

Set environment variables before launching. Restart after changes. The local script chooses local authentication. For JWT mode build with .\mvnw.cmd clean verify and run java -jar .\target\notification-service-1.0.0.jar with DB_PASSWORD set as above and AUTH_MODE set to jwt.

- **Keycloak**. JWT is the default outside the local script. Set KEYCLOAK_ISSUER to your exact realm issuer (default http://localhost:8080/realms/circleup) and JWT_AUDIENCE to notification-service. Configure a matching access-token audience in Keycloak. Use Bearer access tokens. The recipient must match the user's sub. Only grant the notifications.write scope to trusted producers. Ordinary users should have no write scope. Use a client supporting Authorization headers for the WebSocket handshake. Browser WebSocket clients need a suitable authenticated gateway or separate handshake adaptation.
- **Kafka**. Start your broker and create circleup.notifications.v1 and circleup.notifications.v1.DLT. Set KAFKA_ENABLED=true and KAFKA_SERVERS=127.0.0.1:9092. Send the example as a single JSON line with a string key. The consumer uses group circleup-notifications-v1. Retriable errors get three retries before dead-letter forwarding. Restrict topic writes to trusted producers. To use another topic set NOTIFICATION_TOPIC and create its .DLT topic. Existing CircleUp domain events such as ReminderDue need a producer or adapter matching this contract.
- **Firebase**. Enable Cloud Messaging HTTP v1, set FCM_ENABLED=true, FCM_PROJECT_ID and GOOGLE_APPLICATION_CREDENTIALS pointing to a credential file outside the repo. Use a dedicated Firebase project and a real device registration token from the client app. Register it before creating a notification. Push jobs are stored per device. HTTP 400 and 404 fail immediately. Other failures retry up to five total attempts. A SENT row indicates FCM acceptance. Delivery to the physical device still depends on the client. Push is at least once, so deduplicate by notificationId on clients. Avoid sensitive lock-screen text.
- **Docker**. Optional. Export DB_PASSWORD and a KEYCLOAK_ISSUER reachable from inside the container. Run docker compose up --build. This uses its own PostgreSQL volume and JWT authentication. Stop with docker compose down. The compose file leaves Kafka and Firebase disabled.

## Troubleshooting and scope

- Password error 28P01 means check DB_USER (default postgres) and DB_PASSWORD. Override DB_URL if PostgreSQL runs elsewhere. Default is jdbc:postgresql://localhost:5432/circleup_notifications.
- Port occupied means choose a free PORT and update the Postman base URL and smoke script accordingly.
- Run .\mvnw.cmd test for isolated H2 tests. TEST_DB_URL is reserved for a disposable PostgreSQL test database with a local test account. Never point it at shared data.
- This backend runs independently. WebSocket fan-out is local to one instance. Re-fetch the inbox after reconnecting. Multi-instance fan-out needs a shared transport. Client apps, upstream integrations, provider accounts and credentials are outside this ZIP.
