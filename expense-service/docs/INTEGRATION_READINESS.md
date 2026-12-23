# Expense Service — Integration Readiness & External Contracts

This document tracks how **Expense Service** (`server.port=${SERVER_PORT:8081}`) integrates with the rest of the CircleUp platform and separates **verified internal behavior** from **pending cross-service work**.

> **Important:** External contracts with Group Service, Identity Service, Apache APISIX, and Notification Service are **not yet confirmed or wired**. All cross-service details below marked **Pending** must be confirmed with their respective service owners before implementation.

---

## 1. Implementation & Verification Matrix

| Capability | State in Expense Service | Verification Status |
| --- | --- | --- |
| Expense CRUD, splits, adjustments, cancellations | Implemented | Verified locally (`.\mvnw.cmd clean test` — 93 tests passing against PostgreSQL 18.7) |
| Balances & simplified debt suggestions | Implemented | Verified locally |
| `Idempotency-Key` with advisory locks & unique DB constraint | Implemented | Verified locally (HTTP replay, 409 conflicts, multi-threaded concurrency, rollback retry) |
| Audit log & outbox recording in same transaction | Implemented | Verified locally (including simulated rollback test) |
| `X-Correlation-Id` / `X-Request-Id` filter & MDC | Implemented | Verified locally |
| Kafka outbox publisher (`circleup.expense.events.v1`, `circleup.settlement.events.v1`) | Implemented (`OUTBOX_PUBLISHER_ENABLED=false` default) | Verified against `@EmbeddedKafka` in unit/integration tests; **not yet verified against a live external Kafka cluster** |
| Swagger/OpenAPI + Actuator liveness/readiness probes | Implemented | Verified in `OpenApiAndActuatorIntegrationTest` and standalone Docker container (`host.docker.internal` PostgreSQL) |
| Group existence & membership authorization | **Pending integration** | Currently accepts any valid `groupId` string (1–100 chars) without calling Group Service |
| Caller authentication & user identity validation | **Pending integration** | Currently accepts caller-supplied `payerUserId`, `userId`, `createdBy`, `fromUserId`, `toUserId` strings without auth/JWT verification |
| API Gateway (Apache APISIX) routing & edge security | **Pending integration** | No gateway config present in this repository |
| Notification Service consumption & `eventId` deduplication | **External consumer responsibility** | Documented contract only; not owned by Expense Service |

---

## 2. Group Service Integration Requirements (Pending Confirmation)

According to [requirements.txt](../../requirements.txt), **Group Service** owns `Groups, memberships, invitations` and exposes `REST; Group/Member/Invite events`.

### Where Expense Service Currently Assumes Group Context
- Path parameter `groupId` (`POST/GET /api/v1/groups/{groupId}/expenses`, `POST/GET /api/v1/groups/{groupId}/settlements`, `GET /api/v1/groups/{groupId}/balances`, `GET /api/v1/groups/{groupId}/settlement-suggestions`) is validated only for non-blank trimmed length `1–100`.
- Participant IDs (`payerUserId`, `shares[].userId`, `fromUserId`, `toUserId`, `createdBy`) are validated only for formatting (`1–100` chars) and consistency (e.g., adjustment participants must belong to the original expense).

### Required Confirmation Before Wiring
1. **Validation mechanism (sync vs async):** Confirm whether Expense Service should:
   - Call Group Service synchronously over REST (with timeouts/circuit breaking), or
   - Maintain a local read projection of group memberships by consuming Group Service Kafka events (`Group/Member/Invite events`).
2. **Exact contract (pending Group Service owner):**
   - Base URL / Kubernetes or Compose service hostname and endpoint path for checking group existence, group lifecycle status (e.g., archived/deleted), and user membership.
   - Expected HTTP status mapping when a group does not exist (`404 Not Found`) or when the caller / a split participant is not an active member (`403 Forbidden` or `400 Bad Request`).
3. **Rule on historical expenses:** Confirm whether cancelling/viewing/adjusting past expenses or settlements remains allowed if a member later leaves the group.

---

## 3. Identity Service Integration Requirements (Pending Confirmation)

According to [requirements.txt](../../requirements.txt), **Identity & Access** owns `Users, credentials reference, roles` and exposes `REST; UserCreated/StatusChanged`.

### Current State in Expense Service
- Expense Service stores user identifiers (`VARCHAR(100)`) only and intentionally stores **no user PII** (names, emails, phone numbers).
- **No authentication filter, JWT decoder, or caller-identity header extraction (`X-User-Id`, JWT `sub`, etc.) is currently implemented in Expense Service.**

### Required Confirmation Before Wiring
1. **Authentication & principal propagation pattern (pending Identity Service & APISIX owners):**
   - Will Apache APISIX validate the JWT and forward trusted identity headers to Expense Service, or will Expense Service also validate bearer JWTs directly as an OAuth2 Resource Server (or both)?
   - Which exact claim or trusted header carries the authenticated user ID, and how are internal service-to-service calls authenticated?
2. **Caller binding rules to agree on:**
   - Whether authenticated caller ID must authorize requests (`payerUserId` / `createdBy` / `fromUserId` checks vs allowing another group member to record on behalf of a group).
   - Whether inactive/suspended accounts (`StatusChanged` events) can still be settled or only blocked from creating new expenses.

---

## 4. API Gateway (Apache APISIX) Integration Requirements (Pending Confirmation)

According to CircleUp architecture rules and [requirements.txt](../../requirements.txt), **Apache APISIX** acts as the API Gateway / BFF (`Routing, auth token validation, rate limiting, request correlation`).

### Current Service Surface
- **Base path:** `/api/v1/**` on port `${SERVER_PORT:8081}`
- **Operational endpoints:** `/actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness`, `/actuator/info`
- **Documentation endpoints:** `/v3/api-docs`, `/v3/api-docs.yaml`, `/swagger-ui.html` (can be disabled via `SWAGGER_ENABLED=false`)

### Gateway Configuration Items to Confirm
1. **Upstream service hostname & Compose network:** Confirm container/service name (`expense-service` or team Compose name) and shared Docker network before integrating into any root `docker-compose.yml`.
2. **Path routing & prefix rewriting:** Confirm whether external clients call `/api/v1/...` directly or through an API prefix (e.g. `/expense-service/api/v1/...`) stripped by APISIX.
3. **Header forwarding:**
   - APISIX **must preserve** `Idempotency-Key` on `POST` requests to expenses and settlements.
   - APISIX should pass or inject `X-Correlation-Id` (or `X-Request-Id`); Expense Service echoes `X-Correlation-Id` on every response.
   - Auth forwarding headers (pending Identity + APISIX decision).
4. **Public edge restrictions:** Restrict or block external access to `/actuator/**` and disable or protect `/swagger-ui.html` and `/v3/api-docs` in non-dev environments (`SWAGGER_ENABLED=false`).
5. **Timeouts & retries:** Because `POST /expenses` and `POST /settlements` require `Idempotency-Key`, APISIX upstream retries on transient `502`/`504` timeouts are safe only when the same `Idempotency-Key` and identical payload are preserved.

---

## 5. Downstream Kafka Consumers (Pending Integration)

Expense Service publishes to `circleup.expense.events.v1` and `circleup.settlement.events.v1` with at-least-once delivery semantics when `OUTBOX_PUBLISHER_ENABLED=true`.

- **Consumer-side deduplication required:** Because retries after broker timeouts or lease expiry can emit the same outbox record more than once, downstream consumers (such as **Notification Service**) must deduplicate using `eventId` (`UUID` in the envelope), while preserving ordering per `aggregateId` (used as Kafka message key).
- **Audit-event ownership & consumption (pending):** Expense Service writes immutable audit records to its own `expense_audit_log` table and publishes lifecycle events to Kafka; whether external audit-event consumption or centralized audit aggregation will be handled by another component is unconfirmed and **audit-event ownership and consumption must be confirmed with the Admin/Moderation team**.
- **Live broker verification pending:** End-to-end publishing against the team's Docker/Kafka broker and Notification Service consumer has not yet been executed.

---

## 6. Known Limitations

1. **No group or user verification:** `groupId` and user IDs are not checked against Group Service or Identity Service yet.
2. **No endpoint authentication/authorization yet:** Any caller reaching port `8081` can call `/api/v1/**` directly without a token until APISIX / Spring Security integration is finalized.
3. **No `idempotency_keys` retention cleanup job:** `idx_idempotency_keys_created_at` exists in `V5`, but expired idempotency keys are not automatically purged yet.
4. **Exhausted outbox events require manual inspection/recovery:** After `OUTBOX_PUBLISHER_MAX_RETRIES` (default `5`), failed outbox rows stay in `outbox_events` with `published_at IS NULL` and must be inspected/reset manually once the root cause is fixed.
5. **Single-partition topic defaults in `KafkaPublishingConfig`:** Auto-created `NewTopic` beans default to `1` partition and replication factor `1` when `OUTBOX_PUBLISHER_ENABLED=true` (adjust or pre-create topics in multi-broker deployments).
6. **Adjustment & cancellation endpoints do not use `Idempotency-Key`:** Only `POST /api/v1/groups/{groupId}/expenses` and `POST /api/v1/groups/{groupId}/settlements` require `Idempotency-Key` (cancellations return `409 Conflict` if repeated).
7. **`spring.jpa.open-in-view` default enabled:** Spring Boot's default `open-in-view=true` logs a startup warning; no lazy associations are rendered during serialization, and disabling it can be evaluated later if desired.

---

## 7. Final Integration-Readiness Checklist

### Already Verified (Local & Standalone Container)
- [x] `DB_PASSWORD` externalized; zero hardcoded secrets in properties or Docker image layers
- [x] Flyway migrations `V1`–`V5` validated cleanly against PostgreSQL 18.7 (`ddl-auto=validate`)
- [x] All 11 REST endpoints implemented, documented in OpenAPI (`/v3/api-docs`, `/swagger-ui.html`), and tested (`93` Maven tests passing)
- [x] `Idempotency-Key` required on expense and settlement creation with advisory lock + DB unique constraint + rollback safety
- [x] Multi-stage Docker image built and verified running as non-root `appuser` connected to host PostgreSQL (`OUTBOX_PUBLISHER_ENABLED=false`)
- [x] `/actuator/health/liveness` (no DB/Kafka dependency) and `/actuator/health/readiness` (DB-checked) verified `UP`

### Pending Team Integration
- [ ] Confirm Group Service group-existence and membership validation contract (REST vs event projection)
- [ ] Confirm Identity Service + Apache APISIX authentication/principal propagation contract
- [ ] Configure Apache APISIX routes, `Idempotency-Key` / `X-Correlation-Id` header passthrough, and edge protection for `/actuator/**` and Swagger
- [ ] Confirm audit-event ownership and downstream audit-event consumption with the Admin/Moderation team
- [ ] Wire service into shared team `docker-compose.yml` network (PostgreSQL + Kafka service hostnames)
- [ ] Enable `OUTBOX_PUBLISHER_ENABLED=true` against live Kafka broker and verify end-to-end delivery with confirmed downstream consumers (such as Notification Service) using `eventId` deduplication
