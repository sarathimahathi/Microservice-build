# CircleUp Technical Viva Question Bank

Each answer is grounded directly in the verified CircleUp codebase in `Member2-Integration`.

---

### 1. Why microservices instead of a monolith?
Each domain has distinct scaling, dependency, and security characteristics:
- **Expense Service** (`:8081`) requires strict integer arithmetic and transactional idempotency (`pg_advisory_xact_lock`).
- **Media Service** (`:8082`) handles large binary uploads, MinIO presigned URLs, CPU-bound image resizing (Thumbnailator), and ClamAV malware scanning without blocking financial APIs.
- **Admin/Moderation Service** (`:8083`) isolates privileged moderation queues and immutable compliance logs (`ROLE_ADMIN`/`ROLE_MODERATOR`) and continues operating even if Group Service or Media Service is temporarily down.

### 2. Why separate PostgreSQL databases (`expense_db`, `media_db`, `admin_db`)?
True database-per-service ownership guarantees loose coupling: no service can bypass another service's domain rules via SQL joins or foreign keys. Cross-service entity references (e.g., `group_id` in `expenses`/`media_assets`, `target_id` in `reports`) are stored as plain identifiers/UUIDs, and Flyway validates each schema independently (`ddl-auto=validate`).

### 3. Why use Apache APISIX as the API Gateway?
APISIX provides a single entry point (`http://localhost:9088`) for the React SPA so browser clients do not manage multiple service ports. In [apisix.yaml](file:///C:/Project/CircleUp/Member2-Integration/infra/apisix/apisix.yaml), global plugins enforce **CORS**, generate/propagate **`X-Correlation-Id`**, and strip untrusted identity headers (`X-User-Id`, `X-User-Roles`, `X-Actor-Id`, `X-Forwarded-User`) while forwarding the original RS256 Bearer token for zero-trust verification inside each microservice.

### 4. Why use Apache Kafka?
Kafka decouples services asynchronously after database commits:
- Expense mutations emit lifecycle events (`circleup.expense.events.v1`, `circleup.settlement.events.v1`).
- Media emits upload/ready/rejected/deleted events (`circleup.media.lifecycle.v1`).
- Admin moderation takedowns (`circleup.admin.enforcement.v1`) are processed asynchronously by Media Service so temporary broker/consumer downtime never fails or blocks a moderator's HTTP request.

### 5. What is the Transactional Outbox Pattern and how does CircleUp implement it?
Writing a database row and sending a Kafka message separately risks dual-write inconsistency (e.g., DB commits but Kafka publish fails). Each CircleUp service writes an `outbox_events` row **inside the exact same `@Transactional` database commit** as the domain mutation (`expenses`, `media_assets`, `reports`). Background publishers claim rows atomically (`claim_token` + lease timeout + `FOR UPDATE SKIP LOCKED`), wait for Kafka broker acknowledgement (`acks=all`), and mark `published_at` only after broker confirmation, with exponential/linear retry backoff on transient errors.

### 6. How does idempotency work in Expense Service?
`POST .../expenses` and `POST .../settlements` require an `Idempotency-Key` header (`IdempotencyService`):
1. Keys are scoped as `CREATE_EXPENSE:<normalizedGroupId>` or `CREATE_SETTLEMENT:<normalizedGroupId>`.
2. PostgreSQL `pg_advisory_xact_lock` serializes concurrent retries for the same scoped key.
3. The payload is canonicalized (`TreeMap`) and hashed with SHA-256.
4. Identical retries replay the original stored response cleanly (`201`); reusing the same key with a different payload fails with **`409 Conflict`** (`uq_idempotency_key_endpoint`).

### 7. How are expense splits calculated without floating-point rounding bugs?
`SplitCalculationService` operates strictly in integer minor units (`long`, e.g., cents) and overflow-checked math (`Math.addExact`):
- **`EQUAL`:** Computes `base = total / N` and assigns `remainder = total % N` extra `+1` minor units sequentially to initial participants.
- **`CUSTOM`:** Rejects negative amounts and requires exact sum equality with `amountMinor`.
- **`PERCENTAGE`:** Uses integer basis points (`0..10000` summing strictly to `10000`), allocating exact minor units and assigning any remaining rounding difference to the final share (`totalAmount - allocated`).

### 8. How does MinIO presigned upload work and why not proxy image bytes through Java?
Streaming multi-megabyte uploads through APISIX and Spring Boot would exhaust gateway/JVM heap and thread pools. Instead:
1. `MediaUploadController` (`POST .../uploads`) reserves storage quota and returns a short-lived (`300s`) MinIO presigned `POST` policy (`objectKey`, signed fields).
2. The browser uploads bytes **directly to MinIO** (without sending a CircleUp JWT).
3. `POST .../complete` verifies object presence/size/content-type in MinIO, computes SHA-256, and marks `UPLOADED` for async processing. Downloads also use `300s` presigned `GET` URLs after backend membership checks; direct unauthenticated MinIO requests fail `403`.

### 9. Why integrate ClamAV, and how does scanning run without blocking users?
User-uploaded images can hide malware payloads or corrupt headers. Media Service separates upload from exposure: after upload completion (`UPLOADED`), `MediaProcessingWorker` streams the object from MinIO over TCP to ClamAV (`clamav:3310`) using chunked **`zINSTREAM`**. Only `CLEAN` files proceed to Thumbnailator (`SMALL`/`MEDIUM`/`LARGE`) and become `READY` in the gallery; `INFECTED` or corrupt files are quarantined/deleted, quota is released, and `MEDIA_REJECTED` is published.

### 10. How does cross-service moderation enforcement work across Admin, Expense, and Media services?
CircleUp supports both synchronous internal **gRPC** enforcement (enabled in Compose via `ADMIN_GRPC_ENFORCEMENT_ENABLED=true`) and legacy Kafka outbox enforcement:
- **Target Inspection (`target-view`):** Moderators inspect reported expenses or images via `ExpenseModerationApi.GetExpenseModerationView` (`expense-service:9091`) and `MediaModerationApi.GetMediaModerationView` (`media-service:9095`) with RS256 Bearer JWT propagation and zero raw photo bytes.
- **Synchronous Command Execution:** When `APPROVE` + `CONTENT_REMOVAL_REQUESTED` is recorded, Admin persists TX1 (`Report=APPROVED`, `ModerationAction`, `ModerationEnforcementExecution=PENDING`), invokes `ApplyExpenseModerationAction` (soft cancellation `CANCEL_EXPENSE` only; `HARD_DELETE_EXPENSE` rejected) or `ApplyMediaModerationAction` (delegating to `ModerationEnforcementService` with idempotent `processed_moderation_events` receipts + post-commit MinIO deletion) with bounded transient retries (`UNAVAILABLE`, `DEADLINE_EXCEEDED`), and persists TX2 (`SUCCEEDED`, `FAILED_RETRYABLE` with HTTP `503` + `/enforcement/retry`, or `FAILED_TERMINAL` with HTTP `502`).
- **Kafka Coexistence:** In gRPC mode, Admin suppresses duplicate `ADMIN_ENFORCEMENT_REQUESTED` commands (emitting only informational `ADMIN_MODERATION_DECISION_RECORDED`), while Expense (`EXPENSE_CANCELLED`) and Media (`MEDIA_DELETED`) still publish domain lifecycle events to Kafka.

### 17. Why was Redis evaluated as optional and intentionally omitted?
Every critical concurrency, idempotency, and quota invariant already relies on ACID PostgreSQL primitives (`pg_advisory_xact_lock`, `SELECT ... FOR UPDATE`, transactional `outbox_events`, `idempotency_keys` uniqueness, and `CHECK (used_bytes + reserved_bytes <= quota_limit_bytes)`). Adding Redis for Group permission caching without Group revocation events risks stale authorization, while edge rate limiting belongs on APISIX (`limit-req`/`limit-count`) rather than application business logic. Therefore, Redis adds operational complexity without concrete benefit at current scale.

### 11. How is JWT validated?
Every backend microservice acts as a stateless Spring Security **OAuth2 Resource Server** configured with the RSA public key (`infra/keys/dev-jwt-public.pem`). Each service independently verifies:
- RS256 cryptographic signature
- Expiration (`exp`) and not-before (`nbf`) timestamps
- Non-blank subject (`sub`)
- Expected issuer (`JWT_EXPECTED_ISSUER`) and audience (`JWT_EXPECTED_AUDIENCE`) when configured (left blank by default in local `.env` so `dev-auth-issuer` omits `iss`/`aud`, and strictly enforced when populated)
- Role claims mapped to `ROLE_*` authorities.
Unconfigured decoders fail closed (`401`) on requests rather than permitting anonymous traffic.

### 12. How are group permissions checked, and why fail closed?
Expense (`RestGroupMembershipClient`) and Media (`RestClientGroupAuthorizationClient`) call Group Service (`mock-group-service` in local demo) before mutating or returning group resources:
- Non-members receive **`403 Forbidden`**.
- Groups with `rules.photos=false` return **`403 Forbidden`** on Media routes while still permitting Expenses (`200`).
- If Group Service is disabled or unreachable, both services fail closed with **`503 Service Unavailable`** rather than granting unverified access.

### 13. How does optimistic concurrency prevent stale moderation updates?
`Report` carries a JPA `@Version` column (`version BIGINT NOT NULL DEFAULT 0`). When a moderator opens a report, the UI receives `version` (e.g., `v0` before claim, `v1` before decision) and submits `expectedVersion` in `PATCH /status` or `POST /decisions`. If another moderator modified the report in the meantime (or a stale `expectedVersion` is sent), the service rejects the write with **`409 Conflict` (`CONCURRENT_MODIFICATION`)**.

### 14. How are audit logs protected from tampering?
- Domain state changes and audit inserts happen atomically in the same database transaction (`expense_audit_log`, `media_audit_log`, `admin_audit_logs`).
- In Admin Service, `AdminAuditLog` is annotated `@Immutable` (Hibernate ignores updates), repositories expose append/read operations without update/delete endpoints, and `GET /api/v1/admin/audit-logs` restricts read access strictly to `ROLE_ADMIN` (`ROLE_MODERATOR` receives `403`).

### 15. How does Docker Compose orchestrate the entire system cleanly?
- [compose.member2.yaml](file:///C:/Project/CircleUp/Member2-Integration/compose.member2.yaml) defines healthchecks on PostgreSQL, Kafka, MinIO, ClamAV, Expense, Media, Admin, and APISIX, using `condition: service_healthy` dependency ordering so Spring Boot services start only after Postgres/Kafka/MinIO/ClamAV are ready, `kafka-init` guarantees all 4 topics exist, and persistent named volumes (`postgres_data`, `minio_data`, `clamav_db`) retain state across restarts.
- [compose.dev-mocks.yaml](file:///C:/Project/CircleUp/Member2-Integration/compose.dev-mocks.yaml) layers `dev-auth-issuer`, `mock-group-service`, `demo-seed`, and dev APISIX routes cleanly on top without altering production files.

### 16. How does the independent demo environment differ from production integration?
In production, `compose.dev-mocks.yaml` is omitted: Identity Service supplies real OIDC/JWKS/public-key JWTs, Group Service supplies real memberships/rules, an ingress proxy terminates TLS/HTTPS externally, and `demo-seed` does not run. Because microservices communicate via standard RS256 JWTs, Group REST contracts, and Kafka envelopes, swapping local mocks for teammate services requires only environment-variable configuration.
