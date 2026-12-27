# CircleUp Expense Service

Spring Boot 4.2.1 (Java 21) microservice responsible for **expenses, split calculations, adjustments, cancellations, net balances, debt simplification, settlements, audit logging, idempotency, and transactional outbox event recording** in CircleUp.

For cross-service integration requirements (Group Service, Identity Service, Apache APISIX), unresolved external contracts, and the integration checklist, see [docs/INTEGRATION_READINESS.md](docs/INTEGRATION_READINESS.md).

---

## 1. Status Overview: Implemented vs. Verified vs. Pending

| Area | Status | Notes |
| --- | --- | --- |
| 11 REST API endpoints (`/api/v1`) | Implemented & locally verified | Tested via JUnit, `@WebMvcTest`, `@SpringBootTest` + PostgreSQL 18.7, and live Docker container (`GET /balances`). |
| Split calculations (`EQUAL`, `CUSTOM`, `PERCENTAGE`) | Implemented & locally verified | Overflow-safe integer minor-unit math (`long`); remainder units assigned sequentially from the start or last share per strategy. |
| Soft cancellations & expense adjustments | Implemented & locally verified | Financial history preserved (`ACTIVE`/`CANCELLED`, `RECORDED`/`CANCELLED`, `expense_adjustments` + `expense_adjustment_shares`). |
| Request validation & JSON error handling | Implemented & locally verified | Jakarta Bean Validation + service checks + `GlobalExceptionHandler` (`400`, `404`, `409`, `500` without SQL/stack-trace exposure). |
| DB-backed `Idempotency-Key` | Implemented & locally verified | Required on expense creation and settlement recording; scoped as `<OPERATION>:<normalizedGroupId>` with `pg_advisory_xact_lock` + unique constraint. |
| Audit log & Transactional Outbox recording | Implemented & locally verified | Written atomically in the same `@Transactional` database transaction as business state. |
| Kafka outbox publisher (`Spring Kafka`) | Implemented & locally verified; downstream consumers pending | Verified in `@EmbeddedKafka` (`KafkaOutboxPublishingIntegrationTest`) and live local Docker Compose (`apache/kafka:4.0.0`) publishing `circleup.expense.events.v1` and `circleup.settlement.events.v1`. Disabled by default (`OUTBOX_PUBLISHER_ENABLED=false`). External team broker & downstream consumers remain pending. |
| Internal moderation gRPC server (`ExpenseModerationApi`) | Implemented & locally verified | Internal Netty gRPC server on port `9091` (`EXPENSE_GRPC_ENABLED=false` by default; `true` in local integration) enforcing RS256 JWT + `ROLE_ADMIN`/`ROLE_MODERATOR` RBAC and idempotent soft cancellation (`ExpenseModerationGrpcIntegrationTest` and live Docker Compose). |
| Swagger/OpenAPI & Actuator health probes | Implemented & locally verified | Verified via `OpenApiAndActuatorIntegrationTest` and live Docker container (`/v3/api-docs`, `/swagger-ui.html`, `/actuator/health/liveness`, `/actuator/health/readiness`). |
| Multi-stage Dockerfile & non-root runtime | Implemented & locally verified | Built `circleup/expense-service:local` (`appuser`) and verified live against PostgreSQL (`compose.member2.yaml` & standalone container). |
| Local APISIX Gateway & dev mock integration | Implemented & locally verified | Routed through Apache APISIX (`http://localhost:9088`) using mounted RSA dev public key and `compose.dev-mocks.yaml` (`mock-group-service`). |
| Real Group Service & Identity Service integration | Pending (fail-closed by default) | Production contracts fail closed until real external URLs/JWKS are configured (`GROUP_SERVICE_ENABLED=false` in base `compose.member2.yaml`). See [INTEGRATION_READINESS.md](docs/INTEGRATION_READINESS.md). |

---

## 2. Architecture

The service follows a straightforward **Controller -> Service -> Repository** Spring Boot structure backed by PostgreSQL, Flyway, and Kafka:

- `controller`: REST endpoints under `/api/v1` (`ExpenseController`, `SettlementController`, `BalanceController`)
- `filter`: `CorrelationIdFilter` (reads/validates `X-Correlation-Id` or `X-Request-Id`, sets MDC `correlationId`, echoes `X-Correlation-Id` response header, clears MDC)
- `service`:
  - `ExpenseService`, `SettlementService`, `SplitCalculationService`, `BalanceService`, `DebtSimplificationService`
  - `IdempotencyService` (header validation, canonical `TreeMap` + SHA-256 request hashing, advisory lock, replay/conflict checks)
  - `AuditLogService` (`expense_audit_log`)
  - `OutboxService` (`outbox_events`)
  - `OutboxBatchService` and `OutboxPublisherService` (`@ConditionalOnProperty` enabled only when `OUTBOX_PUBLISHER_ENABLED=true`)
- `repository`: Spring Data JPA repositories for PostgreSQL entities
- `exception`: `GlobalExceptionHandler` and `IdempotencyConflictException`
- `config`: `OpenApiConfig` and `KafkaPublishingConfig`

---

## 3. Prerequisites

- **Java:** JDK 21 (Maven wrapper `mvnw` / `mvnw.cmd` is included)
- **PostgreSQL:** 18.x (tested locally with PostgreSQL 18.7 on port `5432`)
- **Docker Desktop:** Optional for container builds/runs (tested with Docker `29.10.2`)
- **Apache Kafka:** Optional; required only when `OUTBOX_PUBLISHER_ENABLED=true`

---

## 4. Local PostgreSQL Setup

Create the owned database before starting the service locally:

```sql
CREATE DATABASE expense_db;
```

Flyway runs automatically on application startup (`spring.flyway.enabled=true`) and validates/applies migrations `V1` through `V6`. Hibernate runs with `spring.jpa.hibernate.ddl-auto=validate` (`spring.jpa.open-in-view=false`) and never mutates schema directly.

---

## 5. Environment Variables & Secrets Configuration

A template with safe placeholder values is provided in [.env.example](.env.example). **Never commit real credentials or `.env` files.**

> **Important:** **Spring Boot does not automatically load `.env` files.** For local Maven (`.\mvnw.cmd spring-boot:run` / `.\mvnw.cmd clean test`) or IDE runs, export environment variables directly in your shell (or IDE run configuration). A `.env` file is intended for Docker runs using `--env-file .env`.

| Variable | Default (`application.properties`) | Required | Purpose |
| --- | --- | --- | --- |
| `SERVER_PORT` | `8081` | No | HTTP server listening port. |
| `DB_URL` | `jdbc:postgresql://localhost:5432/expense_db` | No | PostgreSQL JDBC connection URL (use `host.docker.internal` in standalone Docker Desktop containers). |
| `DB_USERNAME` | `postgres` | No | PostgreSQL username. |
| `DB_PASSWORD` | *(none)* | **Yes** | PostgreSQL password. Must be provided at runtime; never hardcoded. |
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | No | Kafka broker bootstrap address. |
| `KAFKA_EXPENSE_EVENTS_TOPIC` | `circleup.expense.events.v1` | No | Topic for expense lifecycle events. |
| `KAFKA_SETTLEMENT_EVENTS_TOPIC` | `circleup.settlement.events.v1` | No | Topic for settlement lifecycle events. |
| `KAFKA_TOPIC_PARTITIONS` | `1` | No | Partition count for auto-created Kafka topics. |
| `KAFKA_TOPIC_REPLICAS` | `1` | No | Replication factor for auto-created Kafka topics. |
| `OUTBOX_PUBLISHER_ENABLED` | `false` | No | Enables scheduled Kafka outbox polling (`true` / `false`). |
| `OUTBOX_PUBLISHER_BATCH_SIZE` | `10` | No | Max outbox rows claimed per poll. |
| `OUTBOX_PUBLISHER_DELAY_MS` | `5000` | No | Fixed delay in ms between publisher runs. |
| `OUTBOX_PUBLISHER_ACK_TIMEOUT_MS` | `5000` | No | Kafka broker ack wait timeout per message in ms. |
| `OUTBOX_PUBLISHER_LEASE_SECONDS` | `120` | No | Minimum claim lease duration in seconds (automatically extended if smaller than batch ack budget + 30s buffer). |
| `OUTBOX_PUBLISHER_MAX_RETRIES` | `5` | No | Max failed delivery attempts before an outbox event is marked exhausted and retained for manual recovery. |
| `OUTBOX_PUBLISHER_RETRY_BACKOFF_SECONDS` | `30` | No | Base backoff in seconds (`backoff * nextRetries`). |
| `SECURITY_PERMIT_SWAGGER` | `false` | No | When `true`, permits unauthenticated access to `/v3/api-docs/**` and `/swagger-ui/**`; otherwise requires JWT auth. |
| `GROUP_SERVICE_ENABLED` | `false` | No | Enables REST calls to Group Service; when `false` (or unconfigured), fails closed with `503 Service Unavailable`. |
| `GROUP_SERVICE_BASE_URL` | *(empty)* | Conditional | Base URL of Group Service when `GROUP_SERVICE_ENABLED=true`. |
| `GROUP_SERVICE_MEMBERSHIP_PATH` | *(empty)* | Conditional | Membership validation path template (supports `{groupId}` placeholder). |
| `GROUP_SERVICE_CONNECT_TIMEOUT_MS` | `2000` | No | HTTP connect timeout for Group Service calls in ms. |
| `GROUP_SERVICE_READ_TIMEOUT_MS` | `3000` | No | HTTP read timeout for Group Service calls in ms. |
| `SETTLEMENT_DUPLICATE_WINDOW_SECONDS` | `60` | No | Cooldown window rejecting identical duplicate settlements created under distinct `Idempotency-Key`s. |
| `IDEMPOTENCY_CLEANUP_ENABLED` | `false` | No | Enables scheduled deletion of expired `idempotency_keys` rows. |
| `IDEMPOTENCY_RETENTION_HOURS` | `168` | No | Minimum retention window in hours (`>= 1`) before idempotency records expire. |
| `IDEMPOTENCY_CLEANUP_DELAY_MS` | `3600000` | No | Delay in ms between scheduled idempotency cleanup runs. |
| `SWAGGER_ENABLED` | `true` | No | Enables/disables `/v3/api-docs` and `/swagger-ui.html`. |
| `ACTUATOR_ENDPOINTS` | `health` | No | Exposed Actuator web endpoints. |
| `ACTUATOR_HEALTH_DETAILS` | `never` | No | Controls component detail visibility in `/actuator/health/**` (`never`, `when_authorized`, `always`). |
| `JWT_ISSUER_URI` / `JWT_JWK_SET_URI` / `JWT_PUBLIC_KEY_LOCATION` | *(empty)* | Conditional | OAuth2 Resource Server JWT verification source; fails closed with `401 Unauthorized` when all are empty. |
| `JWT_EXPECTED_ISSUER` | *(empty)* | No | Optional expected `iss` claim enforced across all configured JWT decoder modes. |
| `JWT_EXPECTED_AUDIENCE` | *(empty)* | No | Optional expected `aud` claim enforced across all configured JWT decoder modes. |
| `EXPENSE_GRPC_ENABLED` | `false` | No | Enables the internal `ExpenseModerationApi` gRPC server (`true` / `false`). |
| `EXPENSE_GRPC_PORT` | `9091` | No | Internal Netty gRPC server listening port (`ExpenseGrpcServerLifecycle`). |
| `JWT_ROLES_CLAIM` / `JWT_ROLE_PREFIX` | `roles` / `ROLE_` | No | Role claim name and authority prefix checked by `ExpenseGrpcAuthInterceptor`. |
| `GRPC_INTERNAL_SHARED_SECRET` | *(empty)* | No | Optional internal shared secret (`X-Internal-Service-Token`) checked on gRPC calls when set. |
| `EXPENSE_GRPC_EXPECTED_CALLER` | `admin-service` | No | Expected `X-Caller-Service` metadata value when `GRPC_INTERNAL_SHARED_SECRET` is configured. |

---

## 6. Maven Build, Test, and Run Commands

Run commands from the `expense-service` directory. Because Spring Boot and Maven do not auto-load `.env`, set the required environment variables in your shell session first (PostgreSQL must be running locally for Spring Boot integration tests):

**Windows PowerShell:**
```powershell
$env:DB_URL = "jdbc:postgresql://localhost:5432/expense_db"
$env:DB_USERNAME = "postgres"
$env:DB_PASSWORD = "<your-postgres-password>"
$env:OUTBOX_PUBLISHER_ENABLED = "false"

# Run full unit + PostgreSQL + EmbeddedKafka + OpenAPI/Actuator test suite
.\mvnw.cmd clean test

# Build executable JAR without tests
.\mvnw.cmd package -DskipTests

# Run service locally on port 8081
.\mvnw.cmd spring-boot:run
```

**Linux / macOS:**
```bash
export DB_PASSWORD="<your-postgres-password>"
./mvnw clean test
./mvnw package -DskipTests
./mvnw spring-boot:run
```

---

## 7. Docker Build & Container Run Instructions

[Dockerfile](Dockerfile) uses a multi-stage build (`eclipse-temurin:21-jdk` -> `eclipse-temurin:21-jre`), runs as non-root user `appuser` (`uid=999`), excludes `.env*`/`.git`/`.idea`/`target/` via [.dockerignore](.dockerignore), and probes `/actuator/health/readiness`.

### Image Name & Tag Convention
- **Image Name:** `circleup/expense-service`
- **Configurable Compose Tag (`compose.member2.yaml`):** `circleup/expense-service:${EXPENSE_IMAGE_TAG:-${IMAGE_TAG:-local}}`
- **Default Tag:** `circleup/expense-service:local`

**Build image (from `expense-service/`):**
```powershell
docker build -t circleup/expense-service:local .
```

**Verify non-root user configured in image:**
```powershell
docker image inspect circleup/expense-service:local --format "User={{.Config.User}} ExposedPorts={{.Config.ExposedPorts}}"
```

**Run standalone container against host PostgreSQL (Kafka publisher disabled):**

Option A — using a local `.env` file copied from [.env.example](.env.example) (with `<your-postgres-password>` filled in locally):
```powershell
docker run -d --name expense-service -p 8081:8081 `
  --env-file .env `
  circleup/expense-service:local
```

Option B — passing variables explicitly from PowerShell without creating `.env`:
```powershell
$env:DB_PASSWORD = "<your-postgres-password>"
docker run -d --name expense-service -p 8081:8081 `
  -e SERVER_PORT=8081 `
  -e DB_URL=jdbc:postgresql://host.docker.internal:5432/expense_db `
  -e DB_USERNAME=postgres `
  -e DB_PASSWORD `
  -e JWT_PUBLIC_KEY_LOCATION=file:/app/keys/jwt-public.pem `
  -v "${PWD}\..\infra\keys\dev-jwt-public.pem:/app/keys/jwt-public.pem:ro" `
  -e OUTBOX_PUBLISHER_ENABLED=false `
  circleup/expense-service:local
```

> **JWT Note:** Without `JWT_ISSUER_URI`, `JWT_JWK_SET_URI`, or `JWT_PUBLIC_KEY_LOCATION`, Expense Service starts and fails closed with `401 Unauthorized` on protected endpoints while health probes remain `200 OK`.

> **Windows host port note:** If host port `8081` is reserved by Windows Hyper-V/WinNAT (socket bind error), map an available host port such as `-p 18081:8081`. The container continues listening internally on `8081`.

---

## 8. Swagger/OpenAPI & Health Probe URLs

With `SERVER_PORT=8081`:

- **Swagger UI:** `http://localhost:8081/swagger-ui.html` (redirects to `/swagger-ui/index.html`)
- **OpenAPI JSON:** `http://localhost:8081/v3/api-docs`
- **OpenAPI YAML:** `http://localhost:8081/v3/api-docs.yaml`
- **Actuator Health:** `http://localhost:8081/actuator/health`
- **Actuator Liveness:** `http://localhost:8081/actuator/health/liveness` (`livenessState` only; independent of PostgreSQL and Kafka)
- **Actuator Readiness:** `http://localhost:8081/actuator/health/readiness` (`readinessState` + PostgreSQL `db`; independent of Kafka)

---

## 9. REST API Reference (All 11 Endpoints)

### Common Headers & Conventions

- **Monetary Amounts:** All `*Minor` fields are signed/unsigned integers in minor currency units (`Long`, e.g., `10000` = ₹100.00).
- **`Idempotency-Key` (REQUIRED on create endpoints):** Mandatory header on `POST /api/v1/groups/{groupId}/expenses` and `POST /api/v1/groups/{groupId}/settlements`. Must be non-blank (max `128` chars after trimming). Scoped per operation and normalized group ID (`CREATE_EXPENSE:<normalizedGroupId>` / `CREATE_SETTLEMENT:<normalizedGroupId>`).
- **`X-Correlation-Id` (Optional):** Supported on all requests (`X-Request-Id` also accepted as fallback). Must match `^[A-Za-z0-9._:-]+$` (max `100` chars); otherwise a UUID is generated. Always echoed in `X-Correlation-Id` on the HTTP response.

### Endpoint Summary

| # | Method | Path | Mandatory Header | Success Status |
| --- | --- | --- | --- | --- |
| 1 | `POST` | `/api/v1/groups/{groupId}/expenses` | `Idempotency-Key` | `201 Created` (or stored status on replay) |
| 2 | `GET` | `/api/v1/groups/{groupId}/expenses` | — | `200 OK` |
| 3 | `GET` | `/api/v1/expenses/{expenseId}` | — | `200 OK` |
| 4 | `POST` | `/api/v1/expenses/{expenseId}/cancel` | — | `200 OK` |
| 5 | `POST` | `/api/v1/expenses/{expenseId}/adjustments` | — | `201 Created` |
| 6 | `GET` | `/api/v1/expenses/{expenseId}/adjustments` | — | `200 OK` |
| 7 | `POST` | `/api/v1/groups/{groupId}/settlements` | `Idempotency-Key` | `201 Created` (or stored status on replay) |
| 8 | `GET` | `/api/v1/groups/{groupId}/settlements` | — | `200 OK` |
| 9 | `POST` | `/api/v1/settlements/{settlementId}/cancel` | — | `200 OK` |
| 10 | `GET` | `/api/v1/groups/{groupId}/balances` | — | `200 OK` |
| 11 | `GET` | `/api/v1/groups/{groupId}/settlement-suggestions` | — | `200 OK` |

---

### Endpoint Examples (Actual DTO Structures)

#### 1. `POST /api/v1/groups/{groupId}/expenses`
Required header: `Idempotency-Key: <1-128 char unique key>`

Request (`EQUAL` split; `shareMinor` and `percentageBasisPoints` omitted):
```json
{
  "payerUserId": "user-1",
  "description": "Team Dinner",
  "amountMinor": 10000,
  "currency": "INR",
  "splitType": "EQUAL",
  "shares": [
    { "userId": "user-1" },
    { "userId": "user-2" }
  ]
}
```

Alternative `CUSTOM` split request (`shares` sum must equal `amountMinor`):
```json
{
  "payerUserId": "user-1",
  "description": "Groceries",
  "amountMinor": 10000,
  "currency": "INR",
  "splitType": "CUSTOM",
  "shares": [
    { "userId": "user-1", "shareMinor": 4000 },
    { "userId": "user-2", "shareMinor": 6000 }
  ]
}
```

Alternative `PERCENTAGE` split request (`percentageBasisPoints` must sum to `10000`):
```json
{
  "payerUserId": "user-1",
  "description": "Electricity Bill",
  "amountMinor": 10000,
  "currency": "INR",
  "splitType": "PERCENTAGE",
  "shares": [
    { "userId": "user-1", "percentageBasisPoints": 2500 },
    { "userId": "user-2", "percentageBasisPoints": 7500 }
  ]
}
```

Response (`201 Created`, `ExpenseResponse`):
```json
{
  "id": "550e8400-e29b-41d4-a716-446655440000",
  "groupId": "group-101",
  "payerUserId": "user-1",
  "description": "Team Dinner",
  "amountMinor": 10000,
  "effectiveAmountMinor": 10000,
  "currency": "INR",
  "status": "ACTIVE",
  "createdAt": "2026-12-24T01:00:00Z"
}
```

#### 2. `GET /api/v1/groups/{groupId}/expenses`
Response (`200 OK`, `List<ExpenseResponse>` ordered newest first):
```json
[
  {
    "id": "550e8400-e29b-41d4-a716-446655440000",
    "groupId": "group-101",
    "payerUserId": "user-1",
    "description": "Team Dinner",
    "amountMinor": 10000,
    "effectiveAmountMinor": 11000,
    "currency": "INR",
    "status": "ACTIVE",
    "createdAt": "2026-12-24T01:00:00Z"
  }
]
```

#### 3. `GET /api/v1/expenses/{expenseId}`
Response (`200 OK`, `ExpenseResponse` — same JSON structure as above; `404` if not found).

#### 4. `POST /api/v1/expenses/{expenseId}/cancel`
No request body required. Marks an `ACTIVE` expense as `CANCELLED` (`409` if already `CANCELLED`).

Response (`200 OK`, `ExpenseResponse`):
```json
{
  "id": "550e8400-e29b-41d4-a716-446655440000",
  "groupId": "group-101",
  "payerUserId": "user-1",
  "description": "Team Dinner",
  "amountMinor": 10000,
  "effectiveAmountMinor": 10000,
  "currency": "INR",
  "status": "CANCELLED",
  "createdAt": "2026-12-24T01:00:00Z"
}
```

#### 5. `POST /api/v1/expenses/{expenseId}/adjustments`
Adjusts an `ACTIVE` expense (`409` if `CANCELLED`). Participant `shares` must belong to the original expense, contain no duplicates, sum to non-zero `amountDeltaMinor`, keep resulting total expense positive, and not push any participant's effective share below `0`.

Request (`CreateExpenseAdjustmentRequest`):
```json
{
  "reason": "Added delivery fee",
  "createdBy": "user-1",
  "amountDeltaMinor": 1000,
  "shares": [
    { "userId": "user-1", "shareDeltaMinor": 500 },
    { "userId": "user-2", "shareDeltaMinor": 500 }
  ]
}
```

Response (`201 Created`, `ExpenseAdjustmentResponse`):
```json
{
  "id": "661f9511-f30c-52e5-b827-557766551111",
  "expenseId": "550e8400-e29b-41d4-a716-446655440000",
  "reason": "Added delivery fee",
  "amountDeltaMinor": 1000,
  "createdBy": "user-1",
  "createdAt": "2026-12-24T01:05:00Z",
  "shares": [
    { "userId": "user-1", "shareDeltaMinor": 500 },
    { "userId": "user-2", "shareDeltaMinor": 500 }
  ]
}
```

#### 6. `GET /api/v1/expenses/{expenseId}/adjustments`
Response (`200 OK`, `List<ExpenseAdjustmentResponse>` — array of adjustment objects shown above; `404` if expense does not exist).

#### 7. `POST /api/v1/groups/{groupId}/settlements`
Required header: `Idempotency-Key: <1-128 char unique key>`

Request (`SettlementRequest`):
```json
{
  "fromUserId": "user-2",
  "toUserId": "user-1",
  "amountMinor": 5000,
  "currency": "INR"
}
```

Response (`201 Created`, `SettlementResponse`):
```json
{
  "id": "772a0622-041d-63f6-c938-668877662222",
  "groupId": "group-101",
  "fromUserId": "user-2",
  "toUserId": "user-1",
  "amountMinor": 5000,
  "currency": "INR",
  "status": "RECORDED",
  "createdAt": "2026-12-24T01:10:00Z"
}
```

#### 8. `GET /api/v1/groups/{groupId}/settlements`
Response (`200 OK`, `List<SettlementResponse>` ordered newest first).

#### 9. `POST /api/v1/settlements/{settlementId}/cancel`
No request body required. Marks a `RECORDED` settlement as `CANCELLED` (`409` if already `CANCELLED` or not `RECORDED`).

Response (`200 OK`, `SettlementResponse` with `"status": "CANCELLED"`).

#### 10. `GET /api/v1/groups/{groupId}/balances`
Response (`200 OK`, `List<BalanceResponse>` — non-zero balances per user and currency):
```json
[
  {
    "userId": "user-1",
    "currency": "INR",
    "netBalanceMinor": 5500
  },
  {
    "userId": "user-2",
    "currency": "INR",
    "netBalanceMinor": -5500
  }
]
```

#### 11. `GET /api/v1/groups/{groupId}/settlement-suggestions`
Response (`200 OK`, `List<SettlementSuggestionResponse>`):
```json
[
  {
    "fromUserId": "user-2",
    "toUserId": "user-1",
    "currency": "INR",
    "amountMinor": 5500
  }
]
```

---

### Error Responses (`GlobalExceptionHandler`)

All handled errors return consistent JSON without SQL queries or stack traces:

| HTTP Status | Triggered By |
| --- | --- |
| `400 Bad Request` | `IllegalArgumentException`, `MethodArgumentNotValidException` (includes `fieldErrors`), `MissingRequestHeaderException` (missing `Idempotency-Key`), `HttpMessageNotReadableException` (malformed JSON), `MethodArgumentTypeMismatchException` (invalid UUID). |
| `404 Not Found` | `NoSuchElementException` (expense or settlement ID not found). |
| `409 Conflict` | `IllegalStateException` (repeated cancellation, adjusting cancelled expense) or `IdempotencyConflictException` (same `Idempotency-Key` reused with a different payload in the same group and operation). |
| `500 Internal Server Error` | Unhandled exceptions (`"An unexpected internal error occurred"`). |

Example `400 Bad Request` validation error:
```json
{
  "timestamp": "2026-12-24T01:00:00Z",
  "status": 400,
  "error": "Bad Request",
  "message": "Request validation failed",
  "fieldErrors": {
    "description": "must not be blank",
    "amountMinor": "must be greater than 0"
  }
}
```

Example `409 Conflict` idempotency error:
```json
{
  "timestamp": "2026-12-24T01:00:00Z",
  "status": 409,
  "error": "Conflict",
  "message": "Idempotency-Key was already used with a different request payload"
}
```

---

## 10. Database Schema & Flyway Migrations

Migrations reside in `src/main/resources/db/migration/`:

| Migration | Purpose |
| --- | --- |
| `V1__create_expense_tables.sql` | Creates `expenses`, `expense_participants`, `expense_shares`, `settlements`, `expense_adjustments`, `expense_audit_log`, `outbox_events`, plus group/user/unpublished-outbox indexes. |
| `V2__create_expense_adjustment_shares.sql` | Creates `expense_adjustment_shares` (`uq_expense_adjustment_share` on `(adjustment_id, user_id)`) and indexes. |
| `V3__add_outbox_delivery_metadata.sql` | Adds `correlation_id`, `retry_count`, `last_error`, `next_attempt_at`, `locked_until`, and `idx_outbox_pending_delivery` to `outbox_events`. |
| `V4__add_outbox_claim_token.sql` | Adds `claim_token UUID` to `outbox_events` for stale-publisher claim ownership checks. |
| `V5__create_idempotency_keys_table.sql` | Creates `idempotency_keys` (`uq_idempotency_key_endpoint` on `(idempotency_key, endpoint)`, `response_status`, JSONB `response_body`, and `idx_idempotency_keys_created_at`). |
| `V6__add_performance_indexes.sql` | Adds composite indexes `idx_expenses_group_status`, `idx_settlements_group_status`, and `idx_expense_adjustments_expense_id`. |

---

## 11. Kafka Event & Transactional Outbox Documentation

> **Verification scope:** Transactional outbox persistence, batch claiming with lease + `claim_token`, broker acknowledgment handling, retry backoff, and 8-field envelope publishing are verified in `@EmbeddedKafka` (`KafkaOutboxPublishingIntegrationTest`) and against the local Docker Compose Kafka broker (`apache/kafka:4.0.0`). External team Kafka brokers and downstream consumers remain pending until team integration.

### Topics & Event Types

| Topic (`application.properties`) | Event Types | Kafka Message Key |
| --- | --- | --- |
| `circleup.expense.events.v1` | `EXPENSE_CREATED`, `EXPENSE_CANCELLED`, `EXPENSE_ADJUSTED` | `aggregateId` (Expense UUID string) |
| `circleup.settlement.events.v1` | `SETTLEMENT_RECORDED`, `SETTLEMENT_CANCELLED` | `aggregateId` (Settlement UUID string) |

### Standard 8-Field Event Envelope (`OutboxEventEnvelope`)

`payload` is serialized as a nested JSON object (not an escaped JSON string):

```json
{
  "eventId": "883b1733-152e-7407-da49-779988773333",
  "eventType": "EXPENSE_CREATED",
  "schemaVersion": 1,
  "occurredAt": "2026-12-24T01:00:00Z",
  "producer": "expense-service",
  "aggregateId": "550e8400-e29b-41d4-a716-446655440000",
  "correlationId": "corr-12345",
  "payload": {
    "expenseId": "550e8400-e29b-41d4-a716-446655440000",
    "groupId": "group-101",
    "payerUserId": "user-1",
    "description": "Team Dinner",
    "amountMinor": 10000,
    "currency": "INR",
    "status": "ACTIVE",
    "createdBy": "user-1",
    "createdAt": "2026-12-24T01:00:00Z",
    "shares": [
      { "userId": "user-1", "shareMinor": 5000 },
      { "userId": "user-2", "shareMinor": 5000 }
    ]
  }
}
```

### Event Payload Fields by Type

- **`EXPENSE_CREATED`:** `expenseId`, `groupId`, `payerUserId`, `description`, `amountMinor`, `currency`, `status`, `createdBy`, `createdAt`, `shares` (`userId`, `shareMinor`)
- **`EXPENSE_CANCELLED`:** `expenseId`, `groupId`, `payerUserId`, `amountMinor`, `effectiveAmountMinor`, `currency`, `status`
- **`EXPENSE_ADJUSTED`:** `adjustmentId`, `expenseId`, `groupId`, `reason`, `amountDeltaMinor`, `resultingAmountMinor`, `currency`, `createdBy`, `createdAt`, `shares` (`userId`, `shareDeltaMinor`)
- **`SETTLEMENT_RECORDED`:** `settlementId`, `groupId`, `fromUserId`, `toUserId`, `amountMinor`, `currency`, `status`, `createdBy`, `createdAt`
- **`SETTLEMENT_CANCELLED`:** `settlementId`, `groupId`, `fromUserId`, `toUserId`, `amountMinor`, `currency`, `status`

### Transactional Outbox, Claim Ownership & Retry Behavior

1. **Atomic Save:** Business state, `expense_audit_log`, `outbox_events`, and (when applicable) `idempotency_keys` commit or roll back inside the same `@Transactional` DB transaction.
2. **Short Claim Transaction (`OutboxBatchService.claimNextBatch`):** Queries claimable rows using PostgreSQL `FOR UPDATE SKIP LOCKED`, sets `locked_until` and a fresh `claim_token` (`UUID`), and commits before network I/O.
3. **Outside-Transaction Kafka Send (`OutboxPublisherService`):** Sends synchronously with `kafkaTemplate.send(topic, aggregateId, envelope).get(ackTimeoutMs, MILLISECONDS)`. On `InterruptedException`, restores interrupt flag and halts remaining batch without incrementing `retry_count` for unattempted events.
4. **Ownership-Protected Completion (`markPublished` / `markFailed`):** Updates `published_at` or `retry_count` only if the row's current `claim_token` still matches and `published_at IS NULL`.
5. **Linear Backoff & Exhaustion Retention:** On failure, increments `retry_count` and sets `next_attempt_at = now + (backoffSeconds * nextRetries)` until `retry_count >= maxRetries`. Exhausted events are logged at `ERROR` and retained in `outbox_events` (never deleted).
6. **At-Least-Once Delivery:** Downstream consumers (such as Notification Service) must deduplicate by `eventId`.

---

## 12. Internal Moderation gRPC Server (`ExpenseModerationApi`)

- **Proto Contract:** `src/main/proto/expense_moderation_v1.proto` (`circleup.expense.moderation.v1.ExpenseModerationApi`)
- **Internal Port:** `9091` (`EXPENSE_GRPC_PORT`), enabled via `EXPENSE_GRPC_ENABLED=true` (internal Docker network only; never exposed on APISIX).
- **RPCs:**
  - `GetExpenseModerationView`: returns sanitized expense metadata, effective adjusted amount, adjustment count, and participant shares (`ROLE_ADMIN` / `ROLE_MODERATOR`).
  - `ApplyExpenseModerationAction`: performs idempotent soft cancellation (`CANCEL_EXPENSE` -> `CANCELLED`, `EXPENSE_CANCELLED` outbox event, audit log) keyed by `operation_id`; `HARD_DELETE_EXPENSE` is strictly rejected (`PERMISSION_DENIED`) to preserve financial auditability.
- **Security & Internal Service Auth:** Enforces RS256 Bearer `JwtDecoder` validation, `ROLE_ADMIN`/`ROLE_MODERATOR`, and optional `X-Caller-Service` + constant-time `X-Internal-Service-Token` (`GRPC_INTERNAL_SHARED_SECRET`).
