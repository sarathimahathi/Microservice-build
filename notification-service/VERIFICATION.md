# Verification record

The Java 25 service and generated gRPC sources were compiled directly. JUnit ran all 21 tests against H2 and then all 21 against PostgreSQL 17. Both runs passed. This includes the original tests and six new business tests.

A separate live check ran Spring Boot, PostgreSQL, Keycloak 26.4.7, and Kafka 4.1.2 directly on Linux. Duplicate source messages and a ReminderDue fixture yielded seven inbox records, seven WebSocket notifications and seven unread via gRPC. A malformed message reached the group dead-letter topic. An authenticated ring followed by an answer produced RING_START and RING_STOP.

Compose configuration validation and PowerShell parsing passed. Docker Desktop, the Dockerfile Maven build, the packaged Kafka 3.9.2 broker, the Postman UI, real Firebase credentials, mobile app behavior and other teams’ publishers were not exercised here. START-HERE.md includes the checks to run on Windows. This build is based on the gRPC ZIP. Review any later edits on your Git branch before replacing files.
