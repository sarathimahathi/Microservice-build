# CircleUp Admin & Moderation Service

Spring Boot 4.2.1 (Java 21) microservice responsible for **moderation report intake, priority-ordered moderator queues, lifecycle transitions, approve/dismiss moderation decisions, self-moderation protection, immutable audit logging (`AdminAuditLog`), synchronous internal gRPC moderation enforcement, and transactional outbox Kafka publishing (`ADMIN_ENFORCEMENT_REQUESTED` / `ADMIN_MODERATION_DECISION_RECORDED`)**.

For full endpoint request/response schemas and integration details, see [API_SPECIFICATION.md](API_SPECIFICATION.md) and [ADMIN_SERVICE_INTEGRATION_READINESS.md](ADMIN_SERVICE_INTEGRATION_READINESS.md).

---

## 1. Docker Image & Tag Convention

- **Image Name:** `circleup/admin-service`
- **Configurable Compose Tag (`../compose.member2.yaml`):** `circleup/admin-service:${ADMIN_IMAGE_TAG:-${IMAGE_TAG:-local}}`
- **Default Tag:** `circleup/admin-service:local`
- **Base / Runtime:** Multi-stage `eclipse-temurin:21-jdk-noble` -> `eclipse-temurin:21-jre-alpine`, running as non-root `appuser:appgroup` (`uid=100`).
- **Build Context Exclusions:** Configured in [.dockerignore](.dockerignore) (excludes `.env`, `.env.*`, `.git`, `target`, IDE metadata, logs, and helper Markdown files).

---

## 2. Docker Build & Standalone Run Instructions

Run commands from `admin-service/`:

### Build Image
```powershell
docker build -t circleup/admin-service:local .
```

### Verify Non-Root Runtime User
```powershell
docker image inspect circleup/admin-service:local --format "User={{.Config.User}} ExposedPorts={{.Config.ExposedPorts}}"
```

### Run Standalone Container
Admin Service connects to PostgreSQL (`admin_db`, running Flyway `V1`–`V3`) and **requires at least one JWT verification configuration** (`JWT_PUBLIC_KEY_LOCATION`, `JWT_ISSUER_URI`, or `JWT_JWK_SET_URI`) at startup.

Option A — using a local `.env` copied from [.env.example](.env.example):
```powershell
docker run -d --name admin-service -p 8083:8083 `
  --env-file .env `
  -v "${PWD}\..\infra\keys\dev-jwt-public.pem:/app/keys/jwt-public.pem:ro" `
  circleup/admin-service:local
```

Option B — explicit PowerShell parameters (against host PostgreSQL):
```powershell
$env:DB_PASSWORD = "<your-postgres-password>"

docker run -d --name admin-service -p 8083:8083 `
  -e SERVER_PORT=8083 `
  -e DB_HOST=host.docker.internal `
  -e DB_PORT=5432 `
  -e DB_NAME=admin_db `
  -e DB_USERNAME=postgres `
  -e DB_PASSWORD `
  -e JWT_PUBLIC_KEY_LOCATION=file:/app/keys/jwt-public.pem `
  -e JWT_ROLES_CLAIM=roles `
  -e JWT_ROLE_PREFIX=ROLE_ `
  -v "${PWD}\..\infra\keys\dev-jwt-public.pem:/app/keys/jwt-public.pem:ro" `
  -e ADMIN_OUTBOX_PUBLISHER_ENABLED=false `
  circleup/admin-service:local
```

---

## 3. Runtime Environment Variables

| Variable | Default (`application.properties`) | Required | Purpose |
| --- | --- | --- | --- |
| `SERVER_PORT` | `8083` | No | HTTP listening port. |
| `DB_HOST` | `localhost` | No | PostgreSQL host (`postgres` in Compose). |
| `DB_PORT` | `5432` | No | PostgreSQL port. |
| `DB_NAME` | `admin_db` | No | Owned PostgreSQL database (`V1`–`V3` Flyway migrations). |
| `DB_USERNAME` | *(empty)* | **Yes** | PostgreSQL username. |
| `DB_PASSWORD` | *(empty)* | **Yes** | PostgreSQL password. |
| `JWT_ISSUER_URI` / `JWT_JWK_SET_URI` / `JWT_PUBLIC_KEY_LOCATION` | *(empty)* | **Yes (any 1)** | Fail-closed OAuth2 Resource Server verification source (`InvalidSecurityConfigurationException` on startup if all are blank). |
| `JWT_USER_ID_CLAIM` | `sub` | No | Actor subject claim name. |
| `JWT_ROLES_CLAIM` | *(empty)* | Recommended | JWT claim containing user roles (e.g., `roles`). |
| `JWT_ROLE_PREFIX` | `ROLE_` | No | Authority prefix normalization. |
| `JWT_EXPECTED_ISSUER` | *(empty)* | No | Optional strict `iss` claim validation. |
| `JWT_EXPECTED_AUDIENCE` | *(empty)* | No | Optional strict `aud` claim validation. |
| `OPENAPI_ENABLED` / `SWAGGER_UI_ENABLED` | `true` / `true` | No | Enables OpenAPI spec & Swagger UI generation. |
| `OPENAPI_PUBLIC_ACCESS` | `false` | No | When `false`, `/v3/api-docs` and `/swagger-ui/**` require `ROLE_ADMIN` or `ROLE_MODERATOR`. |
| `KAFKA_BOOTSTRAP_SERVERS` | *(empty)* | Conditional | Kafka broker (`kafka:9092` in Compose) when outbox publisher enabled. |
| `ADMIN_OUTBOX_PUBLISHER_ENABLED` | `false` | No | Enables publishing outbox events (`ADMIN_ENFORCEMENT_REQUESTED` when gRPC enforcement is disabled; `ADMIN_MODERATION_DECISION_RECORDED` when gRPC enforcement is enabled). |
| `ADMIN_OUTBOX_PUBLISHER_TOPIC` | *(empty)* | Conditional | Target Kafka topic (`circleup.admin.enforcement.v1`) for enforcement/decision outbox events. |

---

## 4. Ports, Health & OpenAPI Endpoints

With default `SERVER_PORT=8083`:
- **Service HTTP Port:** `8083`
- **Actuator Health:** `http://localhost:8083/actuator/health`
- **Actuator Liveness Probe:** `http://localhost:8083/actuator/health/liveness`
- **Actuator Readiness Probe (Docker `HEALTHCHECK`):** `http://localhost:8083/actuator/health/readiness`
- **Actuator Info (`ROLE_ADMIN` JWT):** `http://localhost:8083/actuator/info`
- **OpenAPI JSON (`ADMIN` / `MODERATOR` by default):** `http://localhost:8083/v3/api-docs`
- **Swagger UI (`ADMIN` / `MODERATOR` by default):** `http://localhost:8083/swagger-ui.html`

---

## 5. Standalone Test Execution
Admin Service tests run automatically with Testcontainers PostgreSQL 16 and `@EmbeddedKafka`:
```powershell
Set-Location 'C:\Project\CircleUp\Member2-Integration\admin-service'
.\mvnw.cmd test
```

---

## 6. Synchronous Internal gRPC Enforcement & Tracking (`V3`)

- **Clients:** `ExpenseModerationGrpcClient` (`expense-service:9091`) and `MediaModerationGrpcClient` (`media-service:9095`), activated when `ADMIN_GRPC_ENFORCEMENT_ENABLED=true`.
- **Tracking & Failure Safety (`V3__add_moderation_enforcement_executions.sql`):** Records `moderation_enforcement_executions` (`PENDING -> SUCCEEDED | FAILED_RETRYABLE | FAILED_TERMINAL`) in separate TX1/TX2 commits so unavailable targets never cause Admin to claim enforcement succeeded (`503 SERVICE_UNAVAILABLE` with retryable state preserved for `POST /api/v1/admin/reports/{reportId}/enforcement/retry`).
- **REST Endpoints:** `GET /api/v1/admin/reports/{reportId}/target-view`, `GET /api/v1/admin/reports/{reportId}/enforcement`, and `POST /api/v1/admin/reports/{reportId}/enforcement/retry`.
- **Kafka Coexistence:** Suppresses duplicate `ADMIN_ENFORCEMENT_REQUESTED` commands when `ADMIN_GRPC_ENFORCEMENT_ENABLED=true`, emitting only informational `ADMIN_MODERATION_DECISION_RECORDED`.
- **Teammate Event Service Interface:** Documented pending contract in `com.circleup.admin_service.grpc.ExternalEventModerationPort`.
