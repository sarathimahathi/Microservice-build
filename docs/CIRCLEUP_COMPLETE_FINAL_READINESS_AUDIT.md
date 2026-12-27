# CircleUp â€” Complete Project-Wide Final Readiness Audit

**Workspace:** `C:\Project\CircleUp\Member2-Integration`
**Git Branch:** `member2-integration`
**Audit Nature:** Strictly Read-Only Comprehensive Audit (zero project code/config edits)

---

## 1. Executive Summary

CircleUp comprises three independent **Spring Boot 4.2.1 (Java 21)** backend microservices (**Expense Service**, **Media Service**, **Admin/Moderation Service**), an **Apache APISIX** standalone API Gateway, a **React 19 + Vite + TypeScript** frontend, three separated **PostgreSQL 16** databases (`expense_db`, `media_db`, `admin_db`), **Apache Kafka 4.0** (KRaft), **MinIO**, and **ClamAV**, plus local development substitutes (`dev-auth-issuer`, `mock-group-service`, `demo-seed`).

All three owned backend microservices and the React frontend are functionally complete and integrated for academic demonstration behind APISIX:
- **End-to-end synchronous workflows** (auth, group discovery, expenses, adjustments, balances, settlements, media uploads/downloads, albums, reporting, moderation, audit logs) operate cohesively across the UI, APISIX, backend services, PostgreSQL, MinIO, and ClamAV.
- **End-to-end asynchronous workflows** (transactional outbox -> Kafka -> `ADMIN_ENFORCEMENT_REQUESTED` takedown in Media Service) operate reliably with idempotent deduplication.
- **Database isolation** and **fail-closed RS256 security** are respected across services.
- **CI/CD pipelines do not exist** (`.github/workflows` is absent), production TLS/rate-limiting/resource limits remain unconfigured, and external teammate integrations (production Identity Service, production Group Service, downstream Notification consumers) remain **NOT VERIFIED** pending external service wiring.

---

## 2. Overall Project Verdict

**`READY WITH LIMITATIONS`**

- **Academic Demonstration:** Ready now using `compose.member2.yaml` + `compose.dev-mocks.yaml` without blocking functional defects.
- **Team Integration:** Ready for teammate Identity, Group, and Notification wiring via documented REST/JWT/Kafka contracts.
- **Production Deployment / Automation:** Not ready (`CI does not exist`, `CD does not exist`, external TLS/ingress, APISIX gateway rate limiting, and non-mock IdP/Group integration required).

---

## 3. Architecture Overview

```text
React 19 UI (:5173)
  â”œâ”€â”€ HTTP + Bearer RS256 JWT â”€â”€â–¶ Apache APISIX (:9088)
  â”‚     â”œâ”€â”€ /api/v1/dev-auth/token       â”€â”€â–¶ dev-auth-issuer (:8091, dev override)
  â”‚     â”œâ”€â”€ /api/groups*                 â”€â”€â–¶ mock-group-service (:8090, dev override)
  â”‚     â”œâ”€â”€ /api/v1/groups/*/expenses*   â”€â”€â–¶ Expense Service (:8081) â”€â”€â–¶ expense_db (V1-V6)
  â”‚     â”œâ”€â”€ /api/v1/expenses* /balances* /settlements*
  â”‚     â”œâ”€â”€ /api/v1/groups/*/media*, /media*, /albums*, /storage-usage â”€â”€â–¶ Media Service (:8082) â”€â”€â–¶ media_db (V1-V3)
  â”‚     â””â”€â”€ /api/v1/reports, /api/v1/admin/* â”€â”€â–¶ Admin Service (:8083) â”€â”€â–¶ admin_db (V1-V2)
  â””â”€â”€ Direct Presigned HTTP POST/GET (No JWT) â”€â”€â–¶ MinIO Private Storage (:9000)

Media Service (:8082) â”€â”€TCP zINSTREAM :3310â”€â”€â–¶ ClamAV (:3310)
Expense / Media / Admin Outbox Publishers â”€â”€acks=allâ”€â”€â–¶ Kafka 4.0 (:9092/:9094)
Kafka Topic circleup.admin.enforcement.v1 â”€â”€â–¶ Media AdminEnforcementKafkaListener â”€â”€â–¶ media_db + MinIO cleanup
```

- **Not Required / Absent by Design:** Redis caching and gRPC do not appear in any `pom.xml`, properties file, or Compose service; services communicate via REST/JSON + Kafka events. Local Compose runs plain HTTP; TLS termination belongs to external production ingress.

---

## 4. Expense Service Audit (`:8081`)

- **Controllers (`3`, `11` endpoints):** `ExpenseController` (`POST/GET /groups/{groupId}/expenses`, `GET/POST /expenses/{id}[/cancel|/adjustments]`), `SettlementController` (`POST/GET /groups/{groupId}/settlements`, `POST /settlements/{id}/cancel`), `BalanceController` (`GET /groups/{groupId}/balances`, `GET /groups/{groupId}/settlement-suggestions`).
- **Business Logic & Concurrency:**
  - `SplitCalculationService`: overflow-checked (`Math.addExact`) minor-unit integer arithmetic for `EQUAL`, `CUSTOM`, and `PERCENTAGE` (`0..10000` bps).
  - `BalanceService` & `DebtSimplificationService`: computes per-currency net balances (`paid - base shares - adjustment shares +/- settlements`) and greedy creditor/debtor simplification excluding zeros.
  - `IdempotencyService`: enforces required `Idempotency-Key` on expense/settlement `POST`s using `pg_advisory_xact_lock`, canonical `TreeMap` SHA-256 hashing, identical response replay, and `409 Conflict` on payload mismatch.
  - **Concurrency Weakness (`MED`):** `Expense.java` has no `@Version`, and `ExpenseService.cancelExpense` / `createAdjustment` do not lock the parent `expenses` row (`SELECT ... FOR UPDATE`), unlike Media (`findByIdForUpdate`) and Admin (`@Version`). Concurrent adjustment + cancellation under `READ_COMMITTED` could race.
  - **DTO Limitation (`LOW`):** `ExpenseResponse.java` omits `splitType` and per-participant base `shares`, preventing clients from displaying initial split allocations from `GET /expenses/{id}`.
- **Security Observation (`LOW`):** `SecurityConfig.java` validates RS256 signatures, `exp`/`nbf`, non-blank `sub`, issuer, audience, and Group membership (`RestGroupMembershipClient` failing closed `503`/`403`), but uses `Customizer.withDefaults()` without mapping the configured `"roles"` claim to `ROLE_*`. Consequently, `ADMIN` JWTs receive `403` on `/actuator/info` (verified live).
- **Database & Outbox:** Strictly isolated to `expense_db` (`V1`â€“`V6`, `ddl-auto=validate`); `OutboxPublisherService` publishes `EXPENSE_CREATED`, `EXPENSE_ADJUSTED`, `EXPENSE_CANCELLED` (`circleup.expense.events.v1`) and `SETTLEMENT_RECORDED`, `SETTLEMENT_CANCELLED` (`circleup.settlement.events.v1`).

---

## 5. Media Service Audit (`:8082`)

- **Controllers (`6`, `15` operations):** `MediaUploadController`, `MediaCompletionController`, `MediaRetrievalController`, `MediaManagementController`, `AlbumController`, `StorageUsageController`.
- **Verified Media Lifecycle:**
  1. `UploadSessionService` verifies group upload permission (`rules.photos=true`), reserves quota under pessimistic lock (`storage_usage` `CHECK (used_bytes + reserved_bytes <= quota_limit_bytes)`), writes `PENDING_UPLOAD` + `INITIATED`, and issues `300s` MinIO presigned `POST` policy.
  2. Browser uploads directly to private bucket `circleup-media` without CircleUp JWT.
  3. `UploadCompletionService` verifies MinIO object existence/size/type, computes SHA-256, transitions asset to `UPLOADED`, and commits quota.
  4. `MediaProcessingWorker` (`5s` scheduler) streams object from MinIO to ClamAV (`zINSTREAM :3310`); infected/corrupt files are deleted from MinIO, quota released, status `REJECTED`, and `MEDIA_REJECTED` enqueued. Clean images produce `SMALL` (`200px`), `MEDIUM` (`600px`), and `LARGE` (`1200px`) thumbnails, status `READY`/`CLEAN`, and `MEDIA_READY` outbox row.
  5. Gallery (`GET /groups/{id}/media`), detail, presigned thumbnails/download (`300s`), uploader-only caption `PATCH`, uploader-only soft `DELETE /media/{id}`, and full album CRUD (`albums`, `album_items`, cover clearing) execute atomically with post-commit MinIO deletion.
  6. `AdminEnforcementKafkaListener` + `ModerationEnforcementService` consume `ADMIN_ENFORCEMENT_REQUESTED`, deduplicate via `processed_moderation_events` (`Propagation.REQUIRES_NEW` conflict check on `DataIntegrityViolationException`), transition to `MODERATED_REMOVED`, clear albums, release quota, enqueue `MEDIA_DELETED`, and delete MinIO objects post-commit.
- **Note:** `MediaUploadController` supports single-asset initiation per call; UI does not batch-select multiple files at once.

---

## 6. Admin / Moderation Service Audit (`:8083`)

- **Controllers (`3`, `8` endpoints):** `ReportSubmissionController` (`POST /api/v1/reports`), `AdminReportController` (`GET /pending`, `GET /`, `GET /{id}`, `PATCH /{id}/status`, `POST /{id}/decisions`, `GET /{id}/history`), `AdminAuditLogController` (`GET /api/v1/admin/audit-logs`).
- **Business Logic & Enforcement:**
  - Server resolves `reporterUserId` exclusively from JWT `sub`, computes priority via `ReportPriorityPolicy`, and prevents duplicate active reports via partial unique index `uq_reports_active_reporter_target`.
  - `ModerationDecisionService` + `ReportStateMachine` validate state transitions (`PENDING` <-> `UNDER_REVIEW` -> `APPROVED`/`DISMISSED`), enforce `@Version` optimistic locking (`409 CONCURRENT_MODIFICATION`), block self-moderation if actor equals `reporterUserId` or `targetOwnerId` (`403 SELF_MODERATION_NOT_ALLOWED`), force `NONE` enforcement when `DISMISS`, write `@Immutable AdminAuditLog` rows, and emit `ADMIN_ENFORCEMENT_REQUESTED` to `outbox_events` (`circleup.admin.enforcement.v1`).
  - Role matrix: any authenticated user submits reports; `ROLE_ADMIN | ROLE_MODERATOR` access moderation endpoints & `/v3/api-docs`; `ROLE_ADMIN` only accesses `/api/v1/admin/audit-logs` (`MODERATOR` gets `403`).
- **Independence:** Does not call Group Service; depends strictly on `admin_db` (`V1`â€“`V2`) and optional Kafka.

---

## 7. Frontend Completeness Matrix & UX Evaluation

| Backend Capability | API Method Exists | UI Exists | User Can Perform | Verified E2E | Classification | UX / Limitation Note |
| --- | --- | --- | --- | --- | --- | --- |
| Dev Sign-In / Sign-Out / Role Guards | Yes (`authApi.ts`) | Yes (`LoginPage`, `ProtectedRoute`, `Sidebar`) | Yes | Yes | **FULLY IMPLEMENTED** | Token stored strictly in React memory; page reload requires re-login. |
| Group Directory & Policy Display | Yes (`groupApi.ts`) | Yes (`GroupsPage`, `Sidebar`, `RightInfoPanel`) | Yes | Yes | **FULLY IMPLEMENTED** | Auto-opens primary demo group; falls back to manual Group ID input in standalone mode. |
| Create Expense (`EQUAL`, `CUSTOM`, `PERCENTAGE`) | Yes | Yes (`CreateExpenseForm`, `CreateExpenseDialog`) | Yes | Yes | **FULLY IMPLEMENTED** | Inputs accept raw integer minor units (`1000`) & bps (`2500`); formatted previews aid clarity. |
| Expense List, Detail & Adjustments | Yes | Yes (`ExpensesPage`, `ExpenseDetailPage`) | Yes | Yes | **FULLY IMPLEMENTED** | Base split breakdown absent in detail view because backend `ExpenseResponse` omits `shares`/`splitType`. |
| Cancel Expense | Yes | Yes (`ExpenseDetailPage` + `ConfirmDialog`) | Yes | Yes | **FULLY IMPLEMENTED** | No cancellation reason input (backend endpoint accepts no body). |
| Balances, Suggestions & Settlements | Yes | Yes (`SettlementsPage`) | Yes | Yes | **FULLY IMPLEMENTED** | Enforces sender == logged-in user; no settlement note/reference field (backend omits it). |
| Cancel Settlement | Yes | Yes (`SettlementsPage` + `ConfirmDialog`) | Yes | Yes | **FULLY IMPLEMENTED** | No cancellation reason field (matches backend). |
| Upload Image -> Scan -> Gallery -> Preview -> Download | Yes (`mediaApi.ts`, `presignedUpload.ts`) | Yes (`MediaPage`, `UploadMediaPanel`, `MediaDetailPage`, `MediaPreviewDialog`) | Yes | Yes | **PARTIALLY IMPLEMENTED** (Single-file upload; live modal polls until `READY`/`CLEAN`) | Single image per upload dialog (`<input type="file">` without `multiple`); real MinIO images render cleanly. |
| Caption Update & Delete Media | Yes | Yes (`MediaDetailPage`) | Yes (uploader) | Yes | **FULLY IMPLEMENTED** | Non-uploader members receive `403` on delete/edit without pre-disabled button hint on gallery cards. |
| Album CRUD & Album Items | Yes | Yes (`MediaPage`, `AlbumDetailPage`) | Yes | Yes | **FULLY IMPLEMENTED** | Create/list/view/add/remove/delete work end-to-end; no UI control for setting custom album cover media. |
| Storage Quota Usage Bar | Yes | Yes (`MediaPage`) | Yes | Yes | **FULLY IMPLEMENTED** | Displays exact `usedBytes`, limit, active count, and reserved bytes. |
| Submit Moderation Report | Yes (`adminApi.ts`) | Yes (`SubmitReportPage`, `SubmitReportPanel`, `/media/:id` shortcut) | Yes | Yes | **FULLY IMPLEMENTED** | `targetOwnerId` optional; server determines priority from category + target type. |
| Moderation Queue, Filters, Claim, Decide, Status, History | Yes | Yes (`AdminPage`, `ReportDetailPage`) | Yes | Yes | **FULLY IMPLEMENTED** | Self-moderation actions disabled cleanly in UI and enforced `403` in backend. |
| Immutable Admin Audit Logs | Yes | Yes (`AuditLogsSection`) | Yes (`ADMIN`) | Yes | **FULLY IMPLEMENTED** | Hidden & `403`-blocked for `MODERATOR` / `USER`. |

**UX Coherence Assessment:** The frontend feels cohesive rather than disconnected thanks to the WhatsApp-inspired three-pane shell (`AppLayout`, `Sidebar`, `Header`, `RightInfoPanel`), shared `GroupWorkspaceContext`, combined `DashboardPage` activity feed, and unified inline validation/error alerts. Main UX friction points are minor: raw minor-unit/basis-point integer entry on Expense forms, single-photo upload only, missing base-split breakdown (`ExpenseResponse` gap), missing album cover picker, and expected in-memory session loss on browser reload (`F5`).

---

## 8. API Contract Matrix (Backend <-> Gateway <-> Frontend)

- **Route & DTO Alignment:** All `34` REST endpoints across Expense (`11`), Media (`15`), and Admin (`8`), plus dev mock auth (`1`) and group directory (`2`) routes, match APISIX URI patterns, HTTP methods, headers (`Authorization`, `Idempotency-Key`, `X-Correlation-Id`), request DTOs, and response parsers in `expenseApi.ts`, `mediaApi.ts`, `adminApi.ts`, `authApi.ts`, and `groupApi.ts`.
- **Zero Mismatches / Nonexistent Endpoint Calls Found.** One minor OpenAPI configuration difference exists: `ADMIN`/`MODERATOR` restriction on `/v3/api-docs` in Admin Service vs authenticated `USER`-readable `/v3/api-docs` in Expense and Media Services.

---

## 9. Inter-Service Communication Audit

| Source | Destination | Protocol / Topic | Auth / Integrity | Verified Status |
| --- | --- | --- | --- | --- |
| React UI | APISIX (`:9088`) | HTTP CORS + Bearer JWT | Strips identity headers; injects `X-Correlation-Id` | **PASS** (verified) |
| React UI | MinIO (`:9000`) | Direct HTTP multipart `POST` / `GET` | Presigned S3 signature (`300s` TTL); zero JWT sent | **PASS** (verified) |
| Expense (`:8081`) | `mock-group-service` | `POST /internal/groups/{id}/members/validate` | RestTemplate timeout (`2s`/`3s`); fails `503` if off | **PASS** (dev mock; prod **NOT VERIFIED**) |
| Media (`:8082`) | `mock-group-service` | `GET /api/groups/{id}` | Forwarded JWT + `rules.photos` check (`403`/`503`) | **PASS** (dev mock; prod **NOT VERIFIED**) |
| Media (`:8082`) | ClamAV (`:3310`) | TCP `zINSTREAM` chunked scan | Health indicator + scan failure rejection | **PASS** (verified) |
| Outbox Publishers | Kafka (`kafka:9092`) | `circleup.expense.events.v1`, `circleup.settlement.events.v1`, `circleup.media.lifecycle.v1`, `circleup.admin.enforcement.v1` | `acks=all`, `claim_token`, retry backoff (`FixedBackOff` / linear) | **PASS** (verified; Media DLQ optional `false` default) |
| Kafka | Media (`:8082`) | `AdminEnforcementKafkaListener` (`media-service-moderation-enforcement`) | `processed_moderation_events` unique constraints + `REQUIRES_NEW` | **PASS** (verified live; lag `0`) |
| Producers | External Notification Service | Kafka lifecycle topics | â€” | **NOT VERIFIED / OUT OF SCOPE** |
| Services | Redis / gRPC | â€” | â€” | **NOT REQUIRED / OUT OF SCOPE** |

---

## 10. Database & Data Integrity Audit

Direct code inspection and read-only live database inspection confirm strict schema separation:
- **Isolation:** No service contains JDBC/JPA/SQL references to another service's database.
- **Flyway History:** `expense_db` (`V1`â€“`V6`), `media_db` (`V1`â€“`V3`), and `admin_db` (`V1`â€“`V2`) all succeeded cleanly (`ddl-auto=validate`, `open-in-view=false`).
- **Constraints & Integrity Verified:**
  - `expense_db`: foreign keys on participants/shares/adjustments, `uq_idempotency_key_endpoint`, `chk_settlement_users (from_user_id <> to_user_id)`, `expenses_without_shares = 0`, `unpublished outbox = 0`. *(Rehearsal record `c448b375-...` remains safely `CANCELLED`, demo balance intact.)*
  - `media_db`: `chk_storage_usage_within_quota`, `uq_processed_moderation_event_id`, `uq_processed_moderation_action_id`, `storage_usage = (6756 used, 0 reserved, 2 active assets)` exact match to MinIO `8` objects after Kafka takedown.
  - `admin_db`: `uq_reports_active_reporter_target`, `version BIGINT` optimistic lock, `@Immutable` `admin_audit_logs`, `unpublished outbox = 0`.

---

## 11. Security Audit

- **Authentication:** Stateless RS256 OAuth2 Resource Server using mounted public key (`dev-jwt-public.pem`, private key mounted read-only strictly inside `dev-auth-issuer` and git-ignored). Signature, `exp`, `nbf`, `sub`, issuer (`circleup-dev-auth`), and audience (`circleup-api`) are enforced (`401` when expired, `alg=none`, tampered, or unconfigured).
- **Authorization:** Fail-closed Group checks (`403`/`503`), RBAC (`USER` blocked `403` on Admin, `MODERATOR` blocked `403` on `audit-logs`), self-moderation prohibition (`403`), uploader-only media edit/delete, sender == actor settlements, APISIX identity-header stripping (`proxy-rewrite`), CORS allowlist (`localhost:5173`, `127.0.0.1:5173`, `localhost:3000`, `127.0.0.1:3000`).
- **Storage & Input Hardening:** Private MinIO bucket (`circleup-media`, unauthenticated `403`, presigned `300s` expiry), upload extension/MIME/10 MB enforcement + ClamAV `zINSTREAM` scan, Spring Data JPA parameterized queries, Bean Validation (`@Valid`), sanitized JSON error responses.
- **Rate Limiting (`MEDIUM` Production Gap):** APISIX declares no gateway `limit-req` / `limit-count` plugin (`infra/apisix/apisix.yaml` & `dev-mocks/apisix/apisix.dev-mocks.yaml`); rate limiting exists only inside `dev-auth-issuer` (`30 req / 60s`).
- **Swagger & Actuator (`LOW`):** Unauthenticated `/v3/api-docs` fails `401` across all three services and `/actuator/health` exposes no env/secrets; however, Expense `SecurityConfig` omits role mapping (blocking `ADMIN` tokens from `/actuator/info` with `403`), and Expense/Media permit any authenticated `USER` on `/v3/api-docs`.

---

## 12. Infrastructure & Docker Audit

- `docker compose -f compose.member2.yaml -f compose.dev-mocks.yaml config -q` passed (`0`).
- **Containers:** All `10` long-running containers (`postgres`, `kafka`, `minio`, `clamav`, `mock-group-service`, `dev-auth-issuer`, `expense-service`, `media-service`, `admin-service`, `apisix`) running and `healthy`; `kafka-init` & `demo-seed` exited `0`.
- **Dockerfiles:** All 3 Spring Boot services use multi-stage Eclipse Temurin 21 builds and run as non-root `appuser`. Python dev-mock Dockerfiles omit a non-root `USER` (low dev-only concern).
- **Networking & Persistence:** Single bridge network `circleup-net`; loopback host port bindings (`127.0.0.1:5433`, `:8081â€“8083`, `:9000â€“9001`, `:9088`, `:9094`, `:3310`); 4 persistent named volumes (`postgres_data`, `kafka_data`, `minio_data`, `clamav_db`).
- **Production Infrastructure Gaps:** `compose.member2.yaml` defines no container `deploy.resources.limits` (CPU/RAM bounds), and local HTTP lacks TLS termination.

---

## 13. CI/CD Audit

- **CI Status:** **C. CI does not exist.** Verified `.github/` directory does not exist anywhere in `C:\Project\CircleUp\Member2-Integration`. There are no automated GitHub Actions workflows for Maven tests, Vitest, TypeScript checks, linting, or Docker builds.
- **CD Status:** **C. CD does not exist.** Verified zero deployment workflows, automated image tagging/publishing (`ghcr.io` / Docker Hub), environment approvals, or automated rollback pipelines exist.

---

## 14. Documentation Audit

Reviewed all 8 Markdown files created in Phase 7 (`README-member2.md` + `docs/*.md`):
- **Generally Accurate:** Startup workflow, ports, database ownership, API routes, test counts, and Viva Q&As accurately reflect the codebase.
- **Verified Discrepancies (`LOW` / `INFO`):**
  1. `docs/SETUP_GUIDE.md` table lists `POSTGRES_PORT` and `KAFKA_PORT`, whereas `.env.example` and `compose.member2.yaml` use `POSTGRES_HOST_PORT` and `KAFKA_HOST_PORT`.
  2. `docs/ARCHITECTURE.md` external Kafka diagram arrow mentions `MEDIA_UPLOAD_COMPLETED` alongside `MEDIA_READY`/`MEDIA_REJECTED`/`MEDIA_DELETED`, whereas `OutboxPublishStateService.java` publishes only the latter three externally.
  3. `docs/API_REFERENCE.md` describes `DELETE /api/v1/media/{mediaId}` as `"Uploader / Authorized Member JWT"`, whereas `MediaManagementStateService.java` restricts deletion strictly to the original uploader (admins remove content via moderation enforcement).

---

## 15. Fresh Test Execution Evidence (Executed During This Audit)

| Suite / Check | Environment | Executed | Passed | Failed / Errors / Skipped | Notes |
| --- | --- | --- | --- | --- | --- |
| **Admin Service Maven** (`.\mvnw.cmd test`) | Testcontainers Postgres 16 + `@EmbeddedKafka` | 63 | **63** | 0 / 0 / 0 | Freshly executed cleanly |
| **Dev Auth Issuer** (`python -m unittest`) | `circleup-local-dev-auth-issuer:latest` | 4 | **4** | 0 / 0 / 0 | Freshly executed cleanly |
| **Mock Group Service** (`python -m unittest`) | `circleup-local-mock-group-service:latest` | 11 | **11** | 0 / 0 / 0 | Freshly executed cleanly |
| **Frontend Typecheck + Vitest + Vite Build** | Node / `member2-frontend/` | 50 | **50** | 0 / 0 / 0 | `0` TS errors; built `86` modules (`511ms`) |
| **Compose Config & Runtime Health** | `compose.member2.yaml` + `compose.dev-mocks.yaml` | 12 containers | **12/12** | 0 | 10 `healthy`, 2 init `Exited (0)` |
| **Live Postgres, Kafka Lag & MinIO Read Audit** | `postgres`, `kafka`, `minio` | All 3 DBs + Kafka + MinIO | **Pass** | 0 | Lag `0`, `8` MinIO objects, `6756` used bytes |

---

## 16. Historical Verification Evidence (From Immediately Preceding Phase 6 Final Audit)

*(Distinct from fresh checks above; executed in the same unmodified codebase prior to this read-only audit.)*
- **Expense Service Maven** (`.\mvnw.cmd test` on isolated `postgres:16-alpine`): **121 / 121 passed** (`0` failures/errors/skipped).
- **Media Service Maven** (`.\mvnw.cmd test` on isolated `postgres:16-alpine` & `minio`): **255 / 255 passed** (`0` failures/errors/skipped).
- **Live Security & Failure Probes:** **23 / 23 passed** (expired RS256 JWT `401`, Swagger fail-closed `401`, Admin `USER` `403`, Mod Audit `403`, outsider/photos-disabled `403`, direct MinIO `403`, Expense `/actuator/info` `403` finding confirmed).
- **Live Browser End-to-End Rehearsal (`http://localhost:5173`):** **12 / 12 checks (`16` workflow steps) passed**, `0` JS console errors (login, group auto-discovery, expense `EQUAL` & balance `USD 35 -> 40 -> 35`, settlement `USD 35 -> 30 -> 35`, PNG upload -> ClamAV `CLEAN` -> `SMALL`/`MEDIUM`/`LARGE` thumbnails, album CRUD, report -> moderation -> live Kafka takedown -> quota `6756 B`, `ADMIN` audit logs, outsider `403`).

---

## 17. Findings Register (Categorized by Remediation Priority)

### A. MUST FIX BEFORE DEMO
*None.* Zero blocking defects exist for local academic demonstration.

### B. MUST FIX BEFORE FINAL SUBMISSION
| ID | Severity | Component | Finding | Impact | Recommended Action |
| --- | --- | --- | --- | --- | --- |
| FIN-01 | MEDIUM | Repository / GitHub (`.github/workflows` missing) | Neither CI nor CD exists in the repository; all checks run manually. | No automated PR verification gate for shared team integration. | Add at minimum a GitHub Actions CI workflow running frontend `typecheck`/`test`/`build`, dev-mock unit tests, and service Maven builds/tests before final team submission. |
| FIN-02 | LOW | `docs/SETUP_GUIDE.md` (#L53-L56), `docs/ARCHITECTURE.md` (#L70), `docs/API_REFERENCE.md` (#L86) | Minor documentation inaccuracies (`POSTGRES_PORT`/`KAFKA_PORT` names, `MEDIA_UPLOAD_COMPLETED` external Kafka label, uploader-only delete phrasing). | Confuses reviewers inspecting env overrides or delete permissions. | Correct those three doc lines during post-audit doc polish. |

### C. REQUIRED ONLY FOR PRODUCTION
| ID | Severity | Component | Finding | Impact | Recommended Action |
| --- | --- | --- | --- | --- | --- |
| FIN-03 | HIGH | `compose.dev-mocks.yaml`, `dev-mocks/*`, `infra/keys/dev-jwt-private.pem` | Local Identity & Group services are dev mocks; real teammate Identity (`JWT_JWK_SET_URI` / `JWT_ISSUER_URI`), Group Service, and downstream Notification consumers are **NOT VERIFIED**. | System cannot go to production with static dev mocks. | Wire real teammate Identity/Group/Kafka URLs via `.env` and exclude `compose.dev-mocks.yaml`. |
| FIN-04 | MEDIUM | `infra/apisix/apisix.yaml`, `compose.member2.yaml` | No TLS termination, no APISIX rate limiting (`limit-req`/`limit-count`), and no Docker container CPU/memory limits. | Unbounded resource usage and lack of edge throttling/HTTPS in production. | Terminate TLS at ingress/reverse proxy, enable APISIX rate-limiting plugins, and add container resource limits in production Compose/manifests. |
| FIN-05 | MEDIUM | `expense-service` (`Expense.java`, `ExpenseService.java`) | No optimistic `@Version` or pessimistic row lock (`findByIdForUpdate`) on `expenses` during concurrent `cancelExpense` / `createAdjustment`. | Rare concurrent adjustment + cancellation race could persist inconsistent state under simultaneous requests. | Add `@Version` or `SELECT ... FOR UPDATE` on `expenses` during `createAdjustment` and `cancelExpense`. |
| FIN-06 | LOW | `expense-service` (`SecurityConfig.java`), `media-service` (`SecurityConfig.java`) | Expense does not map custom `"roles"` claim to `ROLE_*` (blocking `ADMIN` from `/actuator/info`), and Expense/Media allow any authenticated `USER` on `/v3/api-docs`. | Minor RBAC inconsistency across internal actuator/OpenAPI endpoints. | Add role converter to Expense `SecurityConfig` and restrict `/v3/api-docs` consistently to `ADMIN|MODERATOR` if desired. |
| FIN-07 | LOW | `dev-mocks/*/Dockerfile` | Dev mock Python containers run as `root` instead of a non-root user. | Non-prod containers only; low risk. | Add non-root user if keeping mock images in shared dev registries. |

### D. OPTIONAL ENHANCEMENTS
| ID | Severity | Component | Finding | Impact | Recommended Action |
| --- | --- | --- | --- | --- | --- |
| FIN-08 | LOW | `expense-service` (`ExpenseResponse.java`) & `member2-frontend` (`ExpenseDetailPage.tsx`) | Base `splitType` and participant shares are persisted in DB but omitted from `ExpenseResponse`, and `UploadMediaPanel.tsx` uploads one file per submission. | Detail page cannot show base per-user split table; users upload photos sequentially. | Optionally extend `ExpenseResponse` with base shares and support sequential multi-file queue in `UploadMediaPanel`. |
| FIN-09 | INFORMATIONAL | `member2-frontend` (`MediaPage.tsx`, `AlbumDetailPage.tsx`) | Gallery cards lack uploader-only delete badge hints; albums lack custom cover-photo selector UI. | Minor polish only; backend enforces rules accurately. | Add optional UI affordances if time permits post-demo. |

---

## 18. Missing Functionality & Actual Blockers
- **Actual Demo Blockers:** **0.**
- **Production Integration Blockers:** External Identity Service (JWKS/OIDC), external Group Service (`POST /internal/groups/{id}/members/validate`, `GET /api/groups/{id}`), CI pipeline (`.github/workflows`), and external TLS ingress.
- **Unimplemented Backend/Frontend Extras (Non-Required for Core Flows):** Multi-file batch upload queue, custom album cover picker UI, initial expense split breakdown in `ExpenseResponse`, cancellation reason input on expense/settlement cancellation, and Expense `/actuator/info` role mapping.

---

## 19. Final Readiness Matrix

| Domain | Verdict | Evidence Basis |
| --- | --- | --- |
| 1. Backend feature completeness | **READY** | All Expense, Media, and Admin domain workflows & schemas verified. |
| 2. Backend integration readiness | **READY WITH LIMITATIONS** | Admin->Kafka->Media live & verified; Group/Identity verified against dev mocks only. |
| 3. Frontend feature completeness | **READY** | Every backend capability mapped cleanly except non-required base split table / batch upload. |
| 4. Frontend usability | **READY WITH LIMITATIONS** | Cohesive 3-pane workspace (`50/50` tests, `0` console errors); minor raw-minor-unit input UX friction. |
| 5. API contract consistency | **READY** | Zero URL/method/DTO mismatches between React clients, APISIX, and Spring controllers. |
| 6. Security readiness | **READY WITH LIMITATIONS** | Fail-closed RS256, RBAC, private MinIO, ClamAV verified; lacks APISIX rate limiting & Expense role converter. |
| 7. Infrastructure readiness | **READY WITH LIMITATIONS** | Compose healthchecks, Kafka, Postgres, MinIO, ClamAV healthy locally; lacks TLS & container limits for prod. |
| 8. CI readiness | **NOT READY** | `.github/workflows` does not exist (`C. CI does not exist`). |
| 9. CD readiness | **NOT READY** | No automated deployment/image-publishing pipeline exists (`C. CD does not exist`). |
| 10. Documentation readiness | **READY WITH LIMITATIONS** | Full docs & Viva Q&As present; `3` minor wording/env-name typos (`FIN-02`). |
| 11. Academic demo readiness | **READY** | `10` containers healthy + demo rehearsal passed end-to-end without teammate services. |
| 12. Production readiness | **NOT READY** | Awaits teammate Identity/Group services, CI/CD, TLS, APISIX rate limiting, and `FIN-05`. |

---

## 20. Direct Answers to Key Readiness Questions

1. **Is the existing backend sufficient for the other developers to continue?** **Yes.** REST APIs, OpenAPI v3 schemas, RS256 verification, Group REST contracts, and Kafka event envelopes are stable and documented.
2. **Are all three services functionally complete for the academic project?** **Yes.** Expense (`121/121`), Media (`255/255`), and Admin (`63/63`) implement their complete planned scopes.
3. **Is the frontend feature-complete?** **Yes for project scope** (all operational routes, Auth, Dashboard, Groups, Expenses, Settlements, Media, Albums, Admin Queue, Audit Logs work end-to-end against real APIs; only minor optional UX enhancements remain).
4. **Is the project genuinely integrated?** **Yes within owned boundaries** (Frontend <-> APISIX <-> Spring Services <-> Postgres/MinIO/ClamAV <-> Kafka -> Media Takedown all run live); external Identity & Group integrations use isolated dev substitutes.
5. **Does CI work?** **No â€” CI does not exist** (`.github/workflows` is absent).
6. **Does CD work?** **No â€” CD does not exist.**
7. **What is the exact remaining work?** Add GitHub Actions CI (`FIN-01`), fix 3 minor doc lines (`FIN-02`), andâ€”when teammates are readyâ€”plug real Identity & Group URLs into `.env` (`FIN-03`); for production, add TLS/rate limits/container resource limits/`@Version` on `Expense` (`FIN-04`â€“`FIN-06`).
8. **Can we freeze backend development?** **Yes for academic demonstration.** (Apply `FIN-05` & `FIN-06` only after demo or if targeting production hardening.)
9. **What should we do next?** Approve fixing the 3 minor doc typos (`FIN-02`) and adding a minimal CI workflow (`FIN-01`) if required before submission, or freeze immediately for demonstration using the documented rehearsal script.
10. **What can safely be left out?** Redis caching, gRPC communication, custom album cover picker UI, batch multi-file upload queue, and automated CD deployment are unnecessary for the academic demonstration.

---

## Recommended Next Steps (Ranked)
1. **Freeze code before viva** or, if time permits before final repo submission, fix the 3 small documentation typos (`FIN-02`) and add a lightweight `.github/workflows/ci.yml` (`FIN-01`).
2. **Wire teammate Identity & Group services** (`FIN-03`) once those services are available by updating `.env` and dropping `compose.dev-mocks.yaml`.
3. **Apply production hardening** (`FIN-04`, `FIN-05`, `FIN-06`) prior to any live/cloud deployment.
