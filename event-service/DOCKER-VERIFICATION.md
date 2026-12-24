# V4 verification record

The developer environment ran Java 21, PostgreSQL 17.5 and Kafka 3.9.2 on Linux. Maven packaged the service and executed 28 tests with zero failures, errors or skips. This includes the Windows-safe Kafka replay test and five new network gRPC tests. The packaged JAR also passed the HTTP health probe used by Compose, the gRPC verifier on port 9094 and the Kafka read-back check. React HTML was served on port 8083.

Docker Compose v2.39.4 parsed and validated the default and test configurations. The environment did not have a Docker daemon. Image builds, container startup, volume persistence and Windows .cmd execution still need verification on a Docker host.

For a complete host check, follow README.md. After creating an event, stop and restart the stack, then confirm it is still visible in the same group. Keep .env and the named volumes. Check docker compose logs if anything fails.

The standalone scope ends at publishing ReminderDue. No Call Service, notification delivery, Keycloak or other CircleUp integration is included.
