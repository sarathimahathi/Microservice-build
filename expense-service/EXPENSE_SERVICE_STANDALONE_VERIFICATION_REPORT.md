# CircleUp Expense Service â€” Standalone Verification Report

**Date:** 2026-12-25
**Target Directory:** `C:\Project\CircleUp\Expense-Service-Verify\expense-service`
**Git State:** Detached `HEAD` worktree
**Commit Verified:** `d6bdef41c7d75fc663b077cba9361b33c86a40a1` (`d6bdef4` â€” `feat(expense): improve security and integration readiness`)

---

## 1. Environment

| Component | Observed Value |
| --- | --- |
| Java | Oracle JDK `21.0.11+9-LTS` |
| Maven | Maven Wrapper `3.10.2` (`./mvnw.cmd`) |
| Framework | Spring Boot `4.2.1` |
| Host Database | PostgreSQL `18.7` on `127.0.0.1:5432`, database `expense_db` |
| Host Port Note | Docker container `codealpha-ecommerce-postgres` (`postgres:16-alpine`) binds `[::]:5432`; targeting `127.0.0.1:5432` explicitly ensures connections hit PostgreSQL `18.7`. |
| Docker Engine | Docker Desktop running (`postgres:18` and `apache/kafka:latest` used in disposable isolated network `circleup-verify-net`) |
| External Team Broker / Services | Host port `9092` closed (`False`); Identity Service, Group Service, and Apache APISIX not running or configured locally |
| Code Modifications | **None** (`git diff` empty; zero Java, test, migration, or configuration files changed) |

---

## 2. Architecture Summary

- **Pattern:** Layered `Controller -> Service -> Repository` (`ExpenseController`, `SettlementController`, `BalanceController` -> domain/reliability services -> Spring Data JPA repositories).
- **Financial Model:** Immutable minor-unit `BIGINT` / `long` arithmetic with soft cancellations (`ACTIVE`/`CANCELLED`, `RECORDED`/`CANCELLED`), adjustment deltas (`expense_adjustments`, `expense_adjustment_shares`), overflow guards (`Math.addExact` / `Math.negateExact`), zero-balance filtering, and greedy debt simplification.
- **Security & External Boundaries:**
  - `SecurityConfig`: Stateless OAuth2 JWT Resource Server protecting `/api/v1/**` (and `/v3/api-docs/**` / `/swagger-ui/**` when `SECURITY_PERMIT_SWAGGER=false`), exposing `/actuator/health`, `/actuator/health/**`, and `/actuator/info`. Fails closed via `failClosedJwtDecoder` (`@ConditionalOnMissingBean(JwtDecoder.class)`) when no Identity Service JWT issuer/JWK is configured.
  - `AuthenticatedUserProvider`: Extracts and validates caller identity (`1â€“100` chars) strictly from non-anonymous `SecurityContextHolder`.
  - `GroupMembershipClient`: Isolated behind `FailClosedGroupMembershipClient` (`GROUP_SERVICE_ENABLED=false` default -> HTTP `503`) and `RestGroupMembershipClient` (`GROUP_SERVICE_ENABLED=true` with configurable base URL, `{groupId}` path template, and connect/read timeouts).
- **Reliability:**
  - Mandatory `Idempotency-Key` on expense and settlement creation scoped by `CREATE_EXPENSE:<normalizedGroupId>` and `CREATE_SETTLEMENT:<normalizedGroupId>`, protected by PostgreSQL `pg_advisory_xact_lock`, SHA-256 canonical `TreeMap` request hash, and unique constraint `uq_idempotency_key_endpoint`.
  - Per-group settlement advisory lock (`pg_advisory_xact_lock(hashtext('SETTLEMENT'), hashtext(:groupId))`), configurable duplicate settlement cooldown (`60s` default), and sender/receiver balance cap validation.
  - Atomic ACID transaction binding business mutations, `expense_audit_log`, `outbox_events`, and `idempotency_keys`.
  - `OutboxPublisherService` + `OutboxBatchService` using `FOR UPDATE SKIP LOCKED`, `claim_token` CAS updates, lease expiry, linear retry backoff, exhausted event retention/requeue (`OutboxBatchService.requeueExhaustedEvent`), and disabled-by-default `OUTBOX_PUBLISHER_ENABLED=false`.
  - `IdempotencyCleanupService` opt-in retention cleanup (`IDEMPOTENCY_CLEANUP_ENABLED=false`, `>= 1` hour retention guard).

---

## 3. Database & Flyway Migration Verification

- **Host PostgreSQL 18.7 (`127.0.0.1:5432/expense_db`):**
  - `psql.exe` verified `PostgreSQL 18.7 on x86_64-windows` and all 10 expected tables: `expenses`, `expense_participants`, `expense_shares`, `expense_adjustments`, `expense_adjustment_shares`, `settlements`, `expense_audit_log`, `outbox_events`, `idempotency_keys`, and `flyway_schema_history`.
  - `flyway_schema_history` verified all 6 migrations (`V1`â€“`V6`) applied with `success = t`:
    - `V1__create_expense_tables.sql`
    - `V2__create_expense_adjustment_shares.sql`
    - `V3__add_outbox_delivery_metadata.sql`
    - `V4__add_outbox_claim_token.sql`
    - `V5__create_idempotency_keys_table.sql`
    - `V6__add_performance_indexes.sql` (`idx_expenses_group_status`, `idx_settlements_group_status`, `idx_expense_adjustments_expense_id`)
- **Fresh Schema Execution (Isolated Docker `postgres:18`):**
  - Connected `circleup/expense-service:verify-d6bdef4` to an empty `postgres:18` container (`verify-expense-pg`); Flyway detected no schema history table, executed `V1`â€“`V6` cleanly from scratch, and Hibernate `ddl-auto=validate` (`open-in-view=false`) passed with zero schema mismatches.
- **Query Performance & Rollback Safety:**
  - Verified in `MaintenanceAndPerformanceIntegrationTest` (Hibernate `Statistics` enabled): `BalanceService.calculateGroupBalances` runs `<= 5` prepared statements across 6 adjusted expenses (N+1 eliminated) and `ExpenseService.getExpensesByGroup` runs `<= 2`.
  - Verified in `AuditAndOutboxRollbackIntegrationTest`: simulated outbox failure rolls back expense, settlement, audit log, and idempotency records atomically, and retry with the same `Idempotency-Key` succeeds cleanly after rollback.

---

## 4. Test Suite Results (`.\mvnw.cmd clean test`)

Executed cleanly against `DB_URL=jdbc:postgresql://127.0.0.1:5432/expense_db` on commit `d6bdef4`:

- **Total tests:** `116`
- **Passed:** `116`
- **Failures:** `0`
- **Errors:** `0`
- **Skipped:** `0`
- **Build result:** `SUCCESS` (`47.116 s`)

| Test Class | Tests | Failures | Errors | Skipped |
| --- | --- | --- | --- | --- |
| `ExpenseServiceTest` | 20 | 0 | 0 | 0 |
| `ExpenseControllerTest` | 13 | 0 | 0 | 0 |
| `SettlementServiceTest` | 9 | 0 | 0 | 0 |
| `SplitCalculationServiceTest` | 9 | 0 | 0 | 0 |
| `SettlementControllerTest` | 7 | 0 | 0 | 0 |
| `BalanceServiceTest` | 6 | 0 | 0 | 0 |
| `OutboxPublisherServiceTest` | 6 | 0 | 0 | 0 |
| `IdempotencyIntegrationTest` | 5 | 0 | 0 | 0 |
| `IdempotencyServiceTest` | 5 | 0 | 0 | 0 |
| `DebtSimplificationTest` | 4 | 0 | 0 | 0 |
| `RestGroupMembershipClientTest` | 4 | 0 | 0 | 0 |
| `AuditAndOutboxRollbackIntegrationTest` | 3 | 0 | 0 | 0 |
| `CorrelationIdFilterTest` | 3 | 0 | 0 | 0 |
| `IdempotencyCleanupServiceTest` | 3 | 0 | 0 | 0 |
| `OpenApiAndActuatorIntegrationTest` | 3 | 0 | 0 | 0 |
| `OutboxClaimingIntegrationTest` | 3 | 0 | 0 | 0 |
| `BalanceControllerTest` | 2 | 0 | 0 | 0 |
| `MaintenanceAndPerformanceIntegrationTest` | 2 | 0 | 0 | 0 |
| `OutboxServiceTest` | 2 | 0 | 0 | 0 |
| `SecurityAndGroupIntegrationTest` | 2 | 0 | 0 | 0 |
| `AuditAndOutboxIntegrationTest` | 1 | 0 | 0 | 0 |
| `AuditLogServiceTest` | 1 | 0 | 0 | 0 |
| `ExpenseCorrectionAndCancellationIntegrationTest` | 1 | 0 | 0 | 0 |
| `ExpenseServiceApplicationTests` | 1 | 0 | 0 | 0 |
| `KafkaOutboxPublishingIntegrationTest` | 1 | 0 | 0 | 0 |

---

## 5. REST API & Standalone Host Runtime Verification

1. **Standalone Host JVM (`java -jar target\expense-service-0.0.1-SNAPSHOT.jar` on port `8081` against `127.0.0.1:5432/expense_db`):**
   - Started in `10.775 s`, validated 6 Flyway migrations, `open-in-view` disabled cleanly (`0` WARN/ERROR startup lines).
   - `GET /actuator/health` -> `200` `{"groups":["liveness","readiness"],"status":"UP"}` (echoed `X-Correlation-Id: host-corr-1`).
   - `GET /actuator/health/liveness` -> `200` `{"status":"UP"}`.
   - `GET /actuator/health/readiness` -> `200` `{"status":"UP"}`.
   - With `SECURITY_PERMIT_SWAGGER=false`: `GET /v3/api-docs` -> `401` (fail-closed).
   - `GET /api/v1/groups/g1/balances` unauthenticated and with forged Bearer token -> `401` (fail-closed `JwtDecoder`).
2. **All 11 Documented REST Endpoints:**
   - Endpoints: `POST/GET /api/v1/groups/{groupId}/expenses`, `GET /api/v1/expenses/{expenseId}`, `POST /api/v1/expenses/{expenseId}/cancel`, `POST/GET /api/v1/expenses/{expenseId}/adjustments`, `POST/GET /api/v1/groups/{groupId}/settlements`, `POST /api/v1/settlements/{settlementId}/cancel`, `GET /api/v1/groups/{groupId}/balances`, `GET /api/v1/groups/{groupId}/settlement-suggestions`.
   - Note: Expense edits use immutable `POST /api/v1/expenses/{expenseId}/adjustments` and `POST /api/v1/expenses/{expenseId}/cancel` (no mutable `PUT`/`PATCH` endpoint exists by design).
   - Business logic, validation, over-settlement caps, zero-balance exclusion, debt simplification, and idempotency replay/conflict/concurrency are verified across MockMvc (`SecurityMockMvcRequestPostProcessors.jwt()`) and PostgreSQL integration tests (note `SettlementControllerTest` lacks a direct MockMvc test for `GET /settlements` and `ExpenseControllerTest` lacks direct MockMvc `200` tests for `GET /expenses` and `GET /expenses/{id}`, though underlying services are covered by integration tests and paths are verified in `OpenApiAndActuatorIntegrationTest`).

---

## 6. Security Verification

- **Verified:**
  - Unauthenticated requests to `/api/v1/**` return `401 Unauthorized` with JSON body (`status: 401`, `error: "Unauthorized"`, `message: "Authentication is required"`).
  - Unconfigured JWT verification fails closed (`failClosedJwtDecoder` throws `BadJwtException`, returning `401` even when a synthetic Bearer token is supplied).
  - Caller-to-payer / caller-to-creator / caller-to-sender authorization returns `403 Forbidden` when JWT `sub` mismatches (`ExpenseControllerTest`, `SettlementControllerTest`, `BalanceControllerTest`, `SecurityAndGroupIntegrationTest`).
  - Group validation fails closed (`503 Service Unavailable`) when `GROUP_SERVICE_ENABLED=false` (`SecurityAndGroupIntegrationTest`, `ExpenseServiceApplicationTests`) and handles `404`/`403`/`400`/timeouts safely when `RestGroupMembershipClient` is mocked (`RestGroupMembershipClientTest`).
  - Swagger/OpenAPI endpoints fail closed (`401`) unless `SECURITY_PERMIT_SWAGGER=true`.
- **Security Observation (Minor Bug â€” No Source Modified):**
  - `CorrelationIdFilter` lacks `@Order(Ordered.HIGHEST_PRECEDENCE)`, so it executes **after** Spring Security's filter chain. Runtime `curl -i` and host probes confirmed `401` security rejections do **not** include the `X-Correlation-Id` response header (`X-Correlation-Id` is present on `200` responses).

---

## 7. Kafka Standalone Verification (Disposable Isolated `apache/kafka:latest`)

Verified inside isolated Docker network `circleup-verify-net` (`verify-expense-pg` + `verify-expense-kafka` + `verify-expense-app` with `OUTBOX_PUBLISHER_ENABLED=true`):

- **Topic Auto-Creation:** `circleup.expense.events.v1` and `circleup.settlement.events.v1` created automatically (`partitions=1, replicas=1`).
- **Live Outbox Polling & Publishing (`EXPENSE_CREATED`, `SETTLEMENT_RECORDED`):**
  - Both rows claimed and marked `published_at IS NOT NULL`, `retry_count = 0`, `claim_token = NULL`, `last_error = NULL`.
  - Consumed messages from `circleup.expense.events.v1` and `circleup.settlement.events.v1` confirmed: message key equals `aggregateId` UUID, 8-field envelope (`eventId`, `eventType`, `schemaVersion`, `occurredAt`, `producer`, `aggregateId`, `correlationId`, nested `payload` JSON object).
- **Broker Unavailability & Recovery (`EXPENSE_ADJUSTED`):**
  - Stopped `verify-expense-kafka`; inserted `EXPENSE_ADJUSTED` (`id=4034c130-b6fa-43f8-920c-4e0a0c401bf4`).
  - While broker was down: `/actuator/health/readiness` remained `HTTP 200 UP`, row remained `published_at IS NULL` with `retry_count=1` and `next_attempt_at` backoff set.
  - Restarted `verify-expense-kafka`: row recovered automatically (`published_at IS NOT NULL`, `retry_count=2`, `last_error=NULL`) and the exact original `eventId` was consumed from `circleup.expense.events.v1`.
- **Duplicate Delivery Semantics:** `enable.idempotence=true` protects producer retries against broker-side duplicates; consumer-side deduplication via stable `eventId` belongs to downstream consumers (Notification Service).
- **Minor Kafka Defect Observed (No Source Modified):** When `CompletableFuture.get(ackTimeoutMs)` throws `java.util.concurrent.TimeoutException`, `ex.getMessage()` is `null`, so attempt #1 logged `Failed to publish ...: null` and stored `last_error = "Unknown publishing error"` instead of including the exception class name.

---

## 8. Docker Verification

- **Dockerfile Audit (`Dockerfile` & `.dockerignore`):** Multi-stage (`eclipse-temurin:21-jdk` builder -> `eclipse-temurin:21-jre` runtime), creates non-root `appuser:appgroup`, excludes `target/`, `.git/`, `.env*`, defines `HEALTHCHECK` against `/actuator/health/readiness`, and passes zero secrets into image layers.
- **Image Preservation:** Existing `circleup/expense-service:final` (`6dded5365ee5`) and `circleup/expense-service:phase5` (`315715c3cc49`) left untouched. Built separate verification tag `circleup/expense-service:verify-d6bdef4` (`929dee1e48e5`).
- **Runtime Verification (`circleup-verify-net`):**
  - User: `Config.User=appuser`, `id` -> `uid=999(appuser) gid=999(appgroup)`.
  - Docker `HEALTHCHECK`: `healthy`.
  - Probes (`-p 18086:8081`): `/actuator/health`, `/liveness`, `/readiness`, `/v3/api-docs`, `/swagger-ui/index.html` all `HTTP 200`; unauthenticated & invalid-JWT `/api/v1/groups/g1/balances` both `HTTP 401` JSON.
  - Container logs: Clean Flyway V1â€“V6 migration and startup; no unexpected `ERROR` or `WARN` (except simulated broker-stop retries during Phase 6B).
  - Cleanup: All disposable verification containers (`verify-expense-app`, `verify-expense-kafka`, `verify-expense-pg`) and network (`circleup-verify-net`) removed cleanly.

---

## 9. Source Audit Defects & Known Limitations (No Source Modified)

| Severity | Finding | Location |
| --- | --- | --- |
| **Medium** | Concurrent `createAdjustment` / `cancelExpense` on the same `expenseId` lacks a row/advisory lock (unlike `SettlementService` group advisory locks), risking concurrent status/negative-share races under simultaneous requests. | `ExpenseService.java` (`cancelExpense`, `createAdjustment`) |
| **Medium** | `PERCENTAGE` split assigns remainder `(totalAmount - allocated)` to the last list entry even if that entry has `percentageBasisPoints == 0`, charging a 0% participant the rounding remainder. | `SplitCalculationService.java:129-145` |
| **Medium** | `CorrelationIdFilter` lacks `@Order(Ordered.HIGHEST_PRECEDENCE)`, so Spring Security `401`/`403` responses omit `X-Correlation-Id` and security logs lack MDC `correlationId`. | `CorrelationIdFilter.java` |
| **Low** | `CompletableFuture.get(ackTimeoutMs)` `TimeoutException` has `null` message, logging `: null` and storing `"Unknown publishing error"` in `outbox_events.last_error`. | `OutboxPublisherService.java:97-105`, `OutboxBatchService.java` |
| **Low** | `DebtSimplificationService` lacks null guards, negative-`Long.MIN_VALUE` guard, and duplicate-user guard per currency, and `BalanceService` `HashMap` iteration makes multi-party suggestion pairing non-deterministic. | `DebtSimplificationService.java`, `BalanceService.java` |
| **Low** | `expense_audit_log` lacks indexes on `target_id` and `actor_user_id`; `expense_adjustments` lacks DB-level `CHECK (amount_delta_minor <> 0)`; `OutboxBatchService.requeueExhaustedEvent` has no HTTP/Actuator ops endpoint. | `V1__create_expense_tables.sql`, `OutboxBatchService.java` |
| **Low** | `ApiErrorResponse` DTO has no setters/constructor and is unused at runtime (`GlobalExceptionHandler` constructs `LinkedHashMap`); missing direct MockMvc tests for `GET /settlements`, `GET /expenses`, `GET /expenses/{id}`, plus unit tests for `OutboxBatchService` and `AuthenticatedUserProvider`. | `ApiErrorResponse.java`, controller/service test classes |

---

## 10. Verification Classification & Pending External Integrations

### 1. Verified (on commit `d6bdef4`)
- PostgreSQL 18.7 (`127.0.0.1:5432/expense_db`) schema & `V1`â€“`V6` validation + fresh `V1`â€“`V6` schema initialization on isolated PostgreSQL 18.
- Complete Maven suite: `116/116` tests passing (`0` failures, `0` errors, `0` skipped).
- Standalone host JVM startup (`10.775 s`), Actuator liveness/readiness (`200 UP`), Swagger fail-closed when `SECURITY_PERMIT_SWAGGER=false`, and fail-closed `401` on missing/arbitrary JWT tokens.
- Isolated Docker build (`circleup/expense-service:verify-d6bdef4`), non-root execution (`uid=999(appuser)`), Docker `HEALTHCHECK` (`healthy`), OpenAPI/Swagger (`200`), and JSON `401` enforcement.
- Live standalone Apache Kafka integration (`circleup.expense.events.v1`, `circleup.settlement.events.v1` auto-creation, key = `aggregateId`, 8-field envelope, nested `payload`, broker outage retry/backoff, and automatic recovery).

### 2. Previously Verified & Evidence Confirmed
- Full codebase Phase 1â€“6 engineering invariants documented in `README.md` and `docs/INTEGRATION_READINESS.md` match `d6bdef4` source code, except `Kafka` live standalone broker publishing and fresh `V1`â€“`V6` empty-DB migration were newly verified in this run (no longer "unverified against real Kafka" for standalone broker mechanics).

### 3. Failed
- **`CorrelationIdFilter` header propagation on Spring Security `401` responses** (runtime `curl -i` and host probes showed `X-Correlation-Id` missing on `401` rejections due to filter precedence).

### 4. Blocked
- Live end-to-end authenticated HTTP CRUD smoke testing through a real JWT issuer against the running standalone container (blocked by absence of Identity Service `issuer-uri`/`jwk-set-uri` and Group Service endpoint).

### 5. Pending External Integration
- **Identity & Access Service:** Real JWT `issuer-uri` / `jwk-set-uri` configuration and claim mapping contract.
- **Group Service:** Confirmed REST endpoint URL, authorization/membership contract, and lifecycle rules before enabling `GROUP_SERVICE_ENABLED=true`.
- **Apache APISIX Gateway:** Route mapping, header preservation (`Idempotency-Key`, `X-Correlation-Id`, `Authorization`), and edge protection for `/actuator/**` and Swagger.
- **Team Kafka & Downstream Consumers:** Integration into shared CircleUp Compose/broker and Notification Service `eventId` deduplication verification, plus Admin/Moderation confirmation on audit-event ownership.

---

## 11. Final Verdict

**`READY FOR STANDALONE VERIFICATION PASS WITH MINOR CODE DEFECTS AND PENDING PLATFORM INTEGRATIONS (NOT YET FULL-PLATFORM PRODUCTION READY)`**

The Expense Service standalone core (`d6bdef4`) builds cleanly, validates/runs `V1`â€“`V6` on PostgreSQL 18.7, passes all `116/116` unit and PostgreSQL/`@EmbeddedKafka` integration tests, enforces fail-closed JWT & Group boundaries, runs as non-root `appuser` inside Docker, and reliably publishes/recovers outbox events against a live Apache Kafka broker. Before platform production deployment, resolve the Identity/Group/APISIX integrations and review approval for fixing the `CorrelationIdFilter` ordering, `SplitCalculationService` 0%-remainder allocation, `ExpenseService` adjustment/cancellation lock, and `TimeoutException` error message defects listed in Section 9.
