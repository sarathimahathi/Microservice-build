**New gRPC setup:** Start with [POSTMAN-GRPC.md](POSTMAN-GRPC.md). This stack has a separate project name and database. Stop the previous stack first.

# CircleUp • Docker test on Windows

This is a separate local test stack. Keep your existing service directory and PostgreSQL data. Stop the running local Java service with Ctrl+C so port 8083 is free. Start Docker Desktop with Linux containers. Extract the ZIP to a fresh directory and open PowerShell in the folder containing docker-test.ps1.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\docker-test.ps1
```

The first run downloads images and Maven dependencies, runs the Java tests during the image build, then starts PostgreSQL 17, a development Keycloak realm and the notification service. No preinstalled Kafka or Keycloak is needed. Wait for the green Docker test passed line. If an error occurs, use the diagnostic commands below.

The script generates local credentials in .test.env on first run. Keep this private and in the same folder for later runs. The service account can write test messages. The script checks readiness, obtains a token, creates a notification, replays it, reads it back and verifies rejection of a request without a token. It leaves the test notification in the Docker database.

- Public health endpoint on this computer only — http://127.0.0.1:8083/actuator/health
- Development realm — http://127.0.0.1:18083/realms/circleup-notification-test
- Regular API requests require Bearer tokens. The X-User-Id collection is for start-local.ps1 only.
- This test realm is separate from the team's users and unsuitable for deployment. The local Keycloak instance is recreated after stopping the stack. Service account IDs may change. The database uses a persistent Docker volume.
- Kafka and Firebase are off in this Docker smoke test. The original compose.yaml is retained for a separately configured identity provider. Use the script to select compose.test.yaml.

## Diagnostics

```powershell
docker compose --env-file .test.env -f compose.test.yaml ps
docker compose --env-file .test.env -f compose.test.yaml logs --tail 40 notifications keycloak
docker compose --env-file .test.env -f compose.test.yaml exec db psql -U postgres -d circleup_notifications -c "SELECT id, title, created_at FROM inbox ORDER BY created_at DESC LIMIT 5;"
```

## Stop the stack and preserve the database

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\docker-test.ps1 -Stop
```

After stopping, use start-local.ps1 if you want the previous local Postman workflow. See README.md for local API details.

## Verification before packaging

- Passed 10 Java 25 JUnit tests on PostgreSQL 17.5 via the JUnit console, including temporary mute expiry, category isolation, suppression of push jobs and simulated retry exhaustion.
- Kafka 4.1.2 with Spring and H2 received two identical valid events and stored one notification. An invalid event reached the dead-letter topic after three retries.
- Keycloak 26.4.7 with the included realm and Spring running outside Docker issued a service token. Create and list returned 200. A request with only X-User-Id returned 401.
- Docker Compose configuration and PowerShell syntax validated. The Docker image build and startup on Windows still require Docker Desktop. No live Firebase credentials or physical device were used.
