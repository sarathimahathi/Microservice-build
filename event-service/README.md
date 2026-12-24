# CircleUp Event Service V4

Use the Docker path below or follow [WINDOWS.md](WINDOWS.md) to run the prebuilt ZIP locally. Both include the React UI, REST, nine gRPC methods, Flyway, PostgreSQL and Kafka reminder publishing. The Windows-safe replay test keeps one dedicated topic between runs. This is a standalone development setup. Call, Notification, Identity, Group, Policy and gateway services are not connected.

## Windows and Docker Desktop

1. Stop the old Event Service and local Kafka with Ctrl+C. Keep your old folder as a backup. Extract the V4 ZIP to a new writable folder and open PowerShell inside event-service. Use Docker Desktop with Linux containers and Compose v2. Internet access is needed for the first image build. No local Postgres or Kafka installation is required for Docker.
2. Check that Docker is running and start the stack.

~~~powershell
docker version
docker compose version
.\Start-Docker.cmd
docker compose ps
~~~

The launcher generates a local database password in .env on first use and leaves an existing file unchanged. Keep it private and keep it with these volumes. The database is on the internal network. Its named volume is separate from your Windows pgAdmin data. No Windows rows are transferred. If you need the same data right away, use the original Windows launch path and point DB_URL at the existing database. V4 uses the same V3 Flyway schema.

3. Expect events-db, events-kafka and event-service to become healthy. Visit http://127.0.0.1:8083/ and http://127.0.0.1:8083/actuator/health . Start with sasmitha in temple-trip. The UI is bundled into Spring Boot.
4. Run a gRPC check and a real Kafka delivery check. The two .cmd checks use the local JDK and bundled ZIP files. The gRPC check creates and cancels a sample event. The Kafka check leaves its sample event in the calendar.

~~~powershell
.\Test-gRPC.cmd
.\Test-Reminder.cmd
~~~

From a source-only Git clone or if you have no local Java, use the container for the gRPC check. The automated broker test in step 5 also runs in Docker.

~~~powershell
docker compose exec event-service java -Dloader.main=com.circleup.events.VerifyGrpc -cp /app/event-service.jar org.springframework.boot.loader.launch.PropertiesLauncher
~~~

5. Run the complete suite. It uses a separate disposable PostgreSQL instance and a dedicated replay topic. The tests start the application under test inside the test container. Use step 4 to check the running app separately.

~~~powershell
.\Test-Docker.cmd
~~~

Expected result is 28 tests, no failures, errors or skips. See [GRPC.md](GRPC.md) for Postman and [TESTING.md](TESTING.md) for manual scenarios. Run-Tests.cmd is for Windows mode with a local PostgreSQL test database.

6. Stop the stack when finished.

~~~powershell
.\Stop-Docker.cmd
~~~

The stop script preserves application volumes. Do not use down -v if you want to keep data. Ports on the Windows host are 8083 for REST and React, 9094 for gRPC and 9092 for Kafka. The Kafka controller stays internal. You can keep your existing PostgreSQL running on 5432.

## Manual Compose commands

For PowerShell on a new installation, create .env once. If you have a password already, keep the existing one.

~~~powershell
if (!(Test-Path .env)) { "EVENTS_DB_PASSWORD=$([guid]::NewGuid().ToString('N'))" | Set-Content .env -Encoding ASCII }
docker compose --profile test config --quiet
docker compose up --build -d --wait --wait-timeout 240
docker compose --profile test run --build --rm tests
docker compose --profile test down
~~~

## Troubleshooting

- If a port is busy, check the previous Event Service or Kafka process before starting another copy.
- If a container is unhealthy, inspect docker compose ps -a and docker compose logs --tail=100 events-db events-kafka event-service. After a slow initial start, inspect the logs before retrying.
- A password failure after an upgrade can mean a previously initialized Postgres volume has a different password. Restore the corresponding .env before changing anything else.
- Use docker compose exec events-db psql -U circleup_events -d circleup_events to query the Docker database. See Inspect.sql for queries.
- Demo identity is selected via x-user-id. Plaintext gRPC, reflection, the demo directory and Kafka are intended only for private local testing. The API checks membership and organizer permissions for the selected identity. It cannot prove who is operating the client. Keep these ports private.
- For Git, include the Docker and Compose files, wrapper, frontend sources, src and checked-in generated gRPC stubs. Do not commit .env, dist, target, node_modules, Kafka data, backups or bundled broker libraries. Docker builds from source without the bundled binaries. Native standalone launch scripts use the complete ZIP.
