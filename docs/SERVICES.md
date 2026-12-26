# CircleUp Independent Service Documentation

Each backend microservice owns its database, enforces fail-closed authentication and authorization, runs Flyway migrations automatically on startup, and can be started and tested independently.

---

## 1. Expense Service (`expense-service`)

### Responsibilities
- Manage group expenses (`EQUAL`, `CUSTOM`, `PERCENTAGE` splits in integer minor units).
- Preserve financial auditability through soft cancellations (`ACTIVE -> CANCELLED`, `RECORDED -> CANCELLED`) and append-only expense adjustments (`expense_adjustments`).
- Compute per-member net balances by currency and greedy debt-simplification suggestions.
- Enforce idempotent financial mutations (`Idempotency-Key`) and publish domain events via transactional outbox.

### Port, Configuration & Dependencies
- **Port:** `8081` HTTP (`SERVER_PORT`); `9091` internal gRPC (`EXPENSE_GRPC_PORT`, Docker network only)
- **Database:** PostgreSQL `expense_db` (`DB_URL`, `DB_USERNAME`, `DB_PASSWORD`)
- **Optional Runtime Dependencies:** Apache Kafka (`OUTBOX_PUBLISHER_ENABLED=true` -> topics `circleup.expense.events.v1`, `circleup.settlement.events.v1`); Group Service REST endpoint (`GROUP_SERVICE_ENABLED=true` -> fails closed with `503` when disabled/unconfigured); internal `ExpenseModerationApi` gRPC server (`EXPENSE_GRPC_ENABLED=true`).

### Database Schema & Flyway Migrations
Managed via `expense-service/src/main/resources/db/migration` (`ddl-auto=validate`):
- `V1__create_expense_tables.sql`: `expenses`, `expense_participants`, `expense_shares`, `settlements`, `expense_audit_log`, `outbox_events`
- `V2__create_expense_adjustment_shares.sql`: `expense_adjustment_shares`
- `V3__add_outbox_delivery_metadata.sql`: retry backoff & error tracking columns on `outbox_events`
- `V4__add_outbox_claim_token.sql`: atomic lease `claim_token` + `locked_until`
- `V5__create_idempotency_keys_table.sql`: `idempotency_keys` (`uq_idempotency_key_endpoint`)
- `V6__add_performance_indexes.sql`: group/time/status query indexes

### Key Internal Workflows
- **Splitting (`SplitCalculationService`):**
  - `EQUAL`: Divides `amountMinor / N`; distributes `amountMinor % N` extra minor units (`+1`) sequentially to the first shares using `Math.addExact` overflow protection.
  - `CUSTOM`: Validates every `shareMinor >= 0` and checks exact equality with `amountMinor`.
  - `PERCENTAGE`: Uses basis points (`0..10000` totaling exact `10000` = 100.00%); computes `(totalAmount / 10000) * bp + ((totalAmount % 10000) * bp) / 10000` and assigns remainder minor unit difference to the final share (`totalAmount - allocated`).
- **Adjustments & Cancellation:**
  - `POST /expenses/{expenseId}/adjustments` adds positive or negative minor-unit deltas per participant so effective expense totals update without mutating historical base shares.
  - Cancelling an expense or settlement flips status to `CANCELLED` inside a transaction that records `expense_audit_log` and enqueues `EXPENSE_CANCELLED` / `SETTLEMENT_CANCELLED` in `outbox_events`.
- **Balances & Settlements:** Net balances aggregate `(paid - base_shares - adjustment_shares) +/- settlements`. Debt simplification pairs largest creditors and debtors greedily, excluding zero balances. Recording a settlement enforces that the authenticated JWT `sub` matches `fromUserId` (otherwise `403`).
- **Idempotency (`IdempotencyService`):** Required header `Idempotency-Key` on `POST .../expenses` and `POST .../settlements`. Scoped by `<OPERATION>:<normalizedGroupId>` with PostgreSQL `pg_advisory_xact_lock`, canonical `TreeMap` JSON SHA-256 request hashing, replay of identical requests, and `409 Conflict` on hash mismatch.
- **Kafka Outbox:** `EXPENSE_CREATED`, `EXPENSE_ADJUSTED`, `EXPENSE_CANCELLED` -> `circleup.expense.events.v1`; `SETTLEMENT_RECORDED`, `SETTLEMENT_CANCELLED` -> `circleup.settlement.events.v1`.
- **Authentication & Authorization:** Spring OAuth2 Resource Server RS256 JWT validation (fail-closed if unconfigured; enforces `exp`, `nbf`, non-blank `sub`, optional `JWT_EXPECTED_ISSUER` and `JWT_EXPECTED_AUDIENCE`) + `RestGroupMembershipClient` membership check for all participants and actor.

### Run & Test Independently (PowerShell)
```powershell
docker run -d --rm --name exp-pg -e POSTGRES_USER=postgres -e POSTGRES_PASSWORD=test_pg -p 127.0.0.1:15432:5432 postgres:16-alpine
docker exec exp-pg psql -U postgres -c "CREATE DATABASE expense_db;"
Set-Location 'C:\Project\CircleUp\Member2-Integration\expense-service'
$env:DB_URL='jdbc:postgresql://127.0.0.1:15432/expense_db'; $env:DB_USERNAME='postgres'; $env:DB_PASSWORD='test_pg'
.\mvnw.cmd test
docker rm -f exp-pg
```

---

## 2. Media Service (`media-service`)

### Responsibilities
- Reserve per-group storage quota (`1 GB` default) and issue short-lived MinIO presigned `POST` policies.
- Complete uploads, scan bytes asynchronously via ClamAV (`zINSTREAM`), extract dimensions/metadata, and generate `SMALL`, `MEDIUM`, and `LARGE` PNG/JPEG thumbnails via Thumbnailator.
- Serve gallery listings, presigned download URLs (`300s` TTL), caption updates, and album CRUD with cover cleanup.
- Consume `ADMIN_ENFORCEMENT_REQUESTED` Kafka events for durable idempotent moderation takedowns.

### Port, Configuration & Dependencies
- **Port:** `8082` HTTP (`SERVER_PORT`); `9095` internal gRPC (`MEDIA_GRPC_PORT`, Docker network only)
- **Database:** PostgreSQL `media_db` (`DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USERNAME`, `DB_PASSWORD`)
- **Infra Dependencies:** MinIO (`MINIO_ENDPOINT`, `MINIO_PUBLIC_ENDPOINT`, `MINIO_ACCESS_KEY`, `MINIO_SECRET_KEY`, `MINIO_BUCKET=circleup-media`), ClamAV (`CLAMAV_HOST`, `CLAMAV_PORT=3310`), Group Service (`GROUP_SERVICE_AUTHZ_ENABLED`), Kafka (`KAFKA_BOOTSTRAP_SERVERS`, `MEDIA_OUTBOX_PUBLISHER_ENABLED`, `MEDIA_MODERATION_CONSUMER_ENABLED`).

### Database Schema & Flyway Migrations
Managed via `media-service/src/main/resources/db/migration`:
- `V1__create_media_schema.sql`: `media_assets`, `upload_sessions`, `albums`, `album_items`, `media_thumbnails`, `storage_usage` (with DB `CHECK (used_bytes + reserved_bytes <= quota_limit_bytes)`), `media_audit_log`, `outbox_events`
- `V2__add_malware_scan_tracking.sql`: `scan_status` (`PENDING`, `SCANNING`, `CLEAN`, `INFECTED`, `FAILED`) and `scanned_at`
- `V3__add_moderated_removed_and_enforcement_idempotency.sql`: `MODERATED_REMOVED` status + `processed_moderation_events` deduplication table (`uq_processed_moderation_event_id`, `uq_processed_moderation_action_id`)

### Upload, Scanning, Thumbnails, Albums & Kafka
- **Upload & Completion:** `POST /groups/{groupId}/media/uploads` reserves `expectedSizeBytes` and creates `PENDING_UPLOAD` + `INITIATED` session (max `10 MB`; MIME/extension whitelist for JPEG/PNG/GIF). Browser uploads directly to MinIO without JWT headers. `POST /media/{id}/complete` verifies object presence/size/type in MinIO, computes SHA-256, moves status to `UPLOADED`, and commits quota (`used_bytes += size_bytes`, `reserved_bytes -= reserved`).
- **ClamAV & Thumbnails:** `MediaProcessingWorker` claims `UPLOADED` assets, streams bytes over TCP (`clamav:3310`, `zINSTREAM` chunked scan), rejects & deletes infected/corrupt files (releasing quota and emitting `MEDIA_REJECTED`), or generates `SMALL` (200px), `MEDIUM` (600px), `LARGE` (1200px) thumbnails stored privately in MinIO, setting status `READY` / `CLEAN` and emitting `MEDIA_READY`.
- **Albums & Quota:** Supports album creation, adding/removing `READY` items, album deletion, and soft deletion (`DELETE /media/{id}`) which clears album covers/associations, releases committed quota, emits `MEDIA_DELETED`, and schedules post-commit MinIO cleanup of original + thumbnails.
- **Moderation Consumer:** Listens on `circleup.admin.enforcement.v1` (`group-id: media-service-moderation-enforcement`, manual ack, `FixedBackOff` retry + optional DLQ in [ModerationConsumerConfig.java](file:///C:/Project/CircleUp/Member2-Integration/media-service/src/main/java/com/circleup/media_service/config/ModerationConsumerConfig.java)). Uses `processed_moderation_events` + `Propagation.REQUIRES_NEW` conflict checks so duplicates are idempotent and non-UUID/unsupported events skip cleanly without crashing.
- **Authentication & Authorization:** Fail-closed RS256 OAuth2 Resource Server + `RestClientGroupAuthorizationClient` (verifies canonical UUID `groupId`, membership, and `rules.photos=true`; missing permission or photos-disabled group returns `403`, unconfigured client returns `503`).

### Run & Test Independently (PowerShell)
```powershell
docker run -d --rm --name med-pg -e POSTGRES_USER=postgres -e POSTGRES_PASSWORD=test_pg -p 127.0.0.1:15432:5432 postgres:16-alpine
docker run -d --rm --name med-minio -e MINIO_ROOT_USER=minio_test_access -e MINIO_ROOT_PASSWORD=minio_test_secret -p 127.0.0.1:19000:9000 pgsty/minio:latest server /data
docker exec med-pg psql -U postgres -c "CREATE DATABASE media_db;"
Set-Location 'C:\Project\CircleUp\Member2-Integration\media-service'
$env:DB_HOST='127.0.0.1'; $env:DB_PORT='15432'; $env:DB_NAME='media_db'; $env:DB_USERNAME='postgres'; $env:DB_PASSWORD='test_pg'
$env:MINIO_ENDPOINT='http://127.0.0.1:19000'; $env:MINIO_PUBLIC_ENDPOINT='http://127.0.0.1:19000'; $env:MINIO_ACCESS_KEY='minio_test_access'; $env:MINIO_SECRET_KEY='minio_test_secret'
.\mvnw.cmd test
docker rm -f med-pg med-minio
```

---

## 3. Admin / Moderation Service (`admin-service`)

### Responsibilities
- Accept content/expense/group/user reports from authenticated members (`POST /api/v1/reports`) with server-computed priority and duplicate active report prevention.
- Provide moderator triage queues, status claims, approve/dismiss decisions, and history timelines.
- Enforce self-moderation blocks, `@Version` optimistic locking, `@Immutable` audit logging, and durable `ADMIN_ENFORCEMENT_REQUESTED` outbox publishing.

### Port, Configuration & Dependencies
- **Port:** `8083` (`SERVER_PORT`)
- **Database:** PostgreSQL `admin_db` (`DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USERNAME`, `DB_PASSWORD`)
- **Dependencies:** Runs completely standalone against `admin_db`; optional Kafka (`ADMIN_OUTBOX_PUBLISHER_ENABLED=true` -> `circleup.admin.enforcement.v1`) and synchronous internal gRPC enforcement clients (`ADMIN_GRPC_ENFORCEMENT_ENABLED=true` targeting `expense-service:9091` and `media-service:9095`). **Does not require Group Service.**

### Database Schema & Flyway Migrations
Managed via `admin-service/src/main/resources/db/migration`:
- `V1__init_admin_schema.sql`: `reports` (`uq_reports_active_reporter_target` partial unique index while `PENDING`/`UNDER_REVIEW`, `@Version`), `moderation_actions`, `admin_audit_logs`
- `V2__add_admin_outbox.sql`: `outbox_events` (`claim_token`, `locked_until`, retry backoff)
- `V3__add_moderation_enforcement_executions.sql`: `moderation_enforcement_executions` (`operation_id`, `transport`, `status`, `target_outcome`, `attempt_count`, error diagnostics)

### Lifecycle, Decisions, Concurrency, Audit & RBAC
- **Report Lifecycle (`ReportStateMachine`):**
  - `PENDING -> UNDER_REVIEW | APPROVED | DISMISSED`
  - `UNDER_REVIEW -> APPROVED | DISMISSED | PENDING`
  - `APPROVED` and `DISMISSED` are terminal.
- **Decisions & Synchronous gRPC / Outbox Enforcement:** When `ADMIN_GRPC_ENFORCEMENT_ENABLED=true`, `APPROVE` with `CONTENT_REMOVAL_REQUESTED` on `EXPENSE` or `MEDIA` persists the report decision and `PENDING` execution first (TX1), invokes `ExpenseModerationApi` / `MediaModerationApi` over gRPC with bounded transient retries, and updates `moderation_enforcement_executions` in TX2 (`SUCCEEDED`, `FAILED_RETRYABLE` returning HTTP `503`, or `FAILED_TERMINAL` returning HTTP `502`) without emitting duplicate `ADMIN_ENFORCEMENT_REQUESTED` commands to Kafka. When gRPC mode is disabled, legacy Kafka `ADMIN_ENFORCEMENT_REQUESTED` outbox publishing remains supported for `MEDIA`. `DISMISS` forces `enforcementInstruction = NONE`.
- **Optimistic Concurrency:** Passing a stale `expectedVersion` or encountering a concurrent `ObjectOptimisticLockingFailureException` rejects cleanly with `409 CONCURRENT_MODIFICATION`.
- **Self-Moderation Restriction:** Moderators/admins are blocked (`403 SELF_MODERATION_NOT_ALLOWED`) if their JWT `sub` matches `reporterUserId` or `targetOwnerId`.
- **Immutable Audit Logs:** `AdminAuditLog` is marked `@Immutable` and exposed via append-only service writes + read-only `GET /api/v1/admin/audit-logs` (`ROLE_ADMIN` only; `ROLE_MODERATOR` receives `403`).

### Run & Test Independently (PowerShell)
```powershell
# Uses Testcontainers PostgreSQL + EmbeddedKafka automatically
Set-Location 'C:\Project\CircleUp\Member2-Integration\admin-service'
.\mvnw.cmd test
```
