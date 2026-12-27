# CircleUp Testing & Verification Evidence Summary

This summary cleanly distinguishes **automated unit/integration suites** from **live API, security, and browser end-to-end verification**, and specifies the exact phase in which each verification ran.

---

## 1. Automated Test Suites

| Component | Command | Result | Scope & Environment | Last Verified Phase |
| --- | --- | --- | --- | --- |
| **Frontend** (`member2-frontend/`) | `npm run typecheck && npm test` | **63/63 passed** (`13` test files; `0` TS errors) | Validation, idempotency guard, presigned MinIO upload builder, auth session & role guards, timeline merge, album & reliability workflows | **Final Audit Verification** |
| **Expense Service** (`expense-service/`) | `.\mvnw.cmd test` | **123/123 passed** (`0` failures/errors/skipped) | Unit + MockMvc + PostgreSQL 16 Flyway `V1`–`V6` + `@EmbeddedKafka` + idempotency, rollback & in-process gRPC `ExpenseModerationApi` suite | **gRPC Architecture Integration** (isolated `postgres:16-alpine`) |
| **Media Service** (`media-service/`) | `.\mvnw.cmd test` | **259/259 passed** (`0` failures/errors/skipped) | Unit + MockMvc + PostgreSQL 16 Flyway `V1`–`V3` + isolated MinIO + ClamAV/thumbnail/moderation idempotency, cleanup-failure telemetry & gRPC reflection/moderation suite | **Final Three Audit Fixes** (isolated Postgres & MinIO) |
| **Admin Service** (`admin-service/`) | `.\mvnw.cmd test` | **68/68 passed** (`0` failures/errors/skipped) | Unit + MockMvc + Testcontainers PostgreSQL 16 Flyway `V1`–`V3` + `@EmbeddedKafka` + self-moderation/concurrency + gRPC retry/failure/enforcement tests | **Final Post-Implementation Audit** |
| **Dev Auth Issuer** (`dev-mocks/dev-auth-issuer/`) | `python -m unittest discover -s tests -v` | **4/4 passed** | RSA keypair signing, valid persona combinations, invalid combo `400`/`422`, rate limit `429` | **Phase 4** (image verified unchanged in Phase 6) |
| **Mock Group Service** (`dev-mocks/mock-group-service/`) | `python -m unittest discover -s tests -v` | **11/11 passed** | RS256 Bearer auth, `/api/groups` scoping, member roles, `photos=false` rule, `403` non-member, `/members/validate` | **Phase 4** (re-checked live in Phase 6) |

**Total Automated Tests Across All Components:** **528** (`63` Frontend + `123` Expense + `259` Media + `68` Admin; plus `4` Dev Auth + `11` Mock Group verified in prior acceptance phases).

---

## 2. Live Infrastructure, Security & Failure Verification (API / Docker)

Executed live against the containerized Compose stack (`compose.member2.yaml` + `compose.dev-mocks.yaml`) in **Phases 4–6**:

- **Compose Restart Recovery (Phase 6):** `docker compose stop` -> `up -d` (preserving volumes) brought all 10 long-running containers (`postgres`, `kafka`, `minio`, `clamav`, `mock-group-service`, `dev-auth-issuer`, `expense-service`, `media-service`, `admin-service`, `apisix`) to `healthy`, re-ran `kafka-init` & `demo-seed` (`Exited (0)`), and kept `expense_db`, `media_db`, `admin_db`, and MinIO counts identical.
- **Seed Idempotency & Safe Reset (Phases 4–5):** Repeated runs of `demo-seed` produced `0` duplicate records; `demo-seed --reset` removed only deterministic `d4000000-*` test fixtures while leaving unrelated rows intact.
- **Standalone Readiness & Direct Service Auth (Phase 5):** Direct HTTP calls to `:8081`, `:8082`, and `:8083` confirmed `200` on `/actuator/health/readiness`, `401` on unauthenticated endpoints, duplicate `Idempotency-Key` replay (`201` same UUID) + payload mismatch (`409`), and Admin optimistic concurrency (`409 Conflict` on stale `expectedVersion`).
- **Gateway & Cross-Service Matrix (Phase 4 — `28/28` checks):** Verified APISIX routing, group directory scoping across Alice/Bob/Carol/Outsider, balances (`USD 35.00`), MinIO thumbnails (`HTTP 200`), and isolation boundaries.
- **Security & Failure Suite (Phase 6 — `22/22` checks):**
  - Expired RS256 JWT rejected (`401`) across Expense, Media, Admin, and Mock Group; `alg=none` JWT rejected (`401`).
  - OpenAPI/Swagger (`/v3/api-docs`) rejected (`401`) unauthenticated on `:8081`, `:8082`, and `:8083` (and confirmed `200`, `openapi: 3.1.0` with valid Bearer JWT in **Phase 7**).
  - RBAC enforced: `USER` on Admin -> `403`; `MODERATOR` on Audit Logs -> `403`; non-member/photos-disabled -> `403`.
  - Direct MinIO GET without signature & tampered presigned URL both rejected (`403`).
  - Validation/failure checks: negative expense (`400`), `.exe` upload (`400`), 50 MB upload (`413`), blank report (`400`), upload `/complete` missing MinIO object (`404`), malformed UUID error leaked zero credentials/URLs.

---

## 3. Live Browser End-to-End Verification (Manual / Browser Automation)

Executed through **React Vite UI (`http://localhost:5173`) -> APISIX (`http://localhost:9088`) -> Backend Services / MinIO / ClamAV / Kafka -> PostgreSQL**:
- **Phase 3 & Phase 4 UI Verification:** Desktop (`1440×900`) and Mobile (`390×844`) responsive checks (`0` horizontal overflow, `0` console errors, `0` broken images), automatic group discovery on login, and honest empty states for `dev-user-outsider`.
- **Phase 5 Functional & Defect-Fix Verification:** Verified `EQUAL`/`CUSTOM`/`PERCENTAGE` creation, invalid split block, adjustments, sender-matched settlements & cancellations, real PNG upload -> MinIO -> ClamAV `CLEAN` -> live modal status polling -> caption `PATCH` -> full album CRUD -> delete & quota reconciliation, self-moderation UI guards, clean cross-user sign-out redirects, and live `ADMIN_ENFORCEMENT_REQUESTED` -> `MODERATED_REMOVED` Kafka takedown.
- **Phase 6 13-Step Complete Demonstration Rehearsal:** Executed the full end-to-end showcase sequence cleanly (`0` JS console errors) followed by surgical cleanup restoring exact demo DB/MinIO baselines (`minio_count=8`, `used_bytes=6756`, `asset_count=2`).

---

## 4. Live gRPC + Kafka Coexistence Verification (Containerized Compose Stack)

Executed live against the rebuilt `expense-service` (`:9091` internal gRPC), `media-service` (`:9095` internal gRPC), and `admin-service` (`ADMIN_GRPC_ENFORCEMENT_ENABLED=true`) containers behind APISIX (`http://localhost:9088`) with full surgical cleanup restoring baseline DB row counts (`expenses=6`, `media_assets=26`, `reports=4`):

- **Container Health, Flyway & Security Isolation:** All 10 containers healthy; `expense-service` (`uid=999`) started gRPC on internal `:9091`; `media-service` (`uid=999`) started gRPC on internal `:9095`; `admin-service` (`uid=100`) applied Flyway `V3__add_moderation_enforcement_executions.sql`; internal gRPC ports are not published on `127.0.0.1` or APISIX; unauthenticated Admin GET returned `401`; non-moderator `USER` call to `/target-view` returned `403`.
- **Admin -> Expense gRPC + Kafka:** `GET /api/v1/admin/reports/{id}/target-view` returned live Expense metadata (`sourceService=expense-service`); `POST /decisions` (`APPROVE` + `CONTENT_REMOVAL_REQUESTED`) cancelled the synthetic expense via internal gRPC (`newStatus=APPROVED`, `enforcementStatus=SUCCEEDED`, `outcome=CANCELLED`); Expense persisted `CANCELLED` and published `EXPENSE_CREATED` + `EXPENSE_CANCELLED` (`published_at IS NOT NULL`); Admin published only informational `ADMIN_MODERATION_DECISION_RECORDED` (`published_at IS NOT NULL`) with zero duplicate `ADMIN_ENFORCEMENT_REQUESTED` commands.
- **Admin -> Media gRPC + MinIO + ClamAV + Kafka:** Uploaded a synthetic PNG via presigned MinIO POST (`204`), waited for ClamAV `READY`/`CLEAN`, verified `GET /target-view` (`sourceService=media-service`), executed `POST /decisions` (`APPROVE` + `CONTENT_REMOVAL_REQUESTED` -> `enforcementStatus=SUCCEEDED`, `outcome=REMOVED`), verified `/enforcement` (`transport=GRPC`, `attemptCount=1`), confirmed `processed_moderation_events` recorded `REMOVED`, and verified `MEDIA_UPLOAD_COMPLETED`, `MEDIA_READY`, and `MEDIA_DELETED` were published to Kafka.
