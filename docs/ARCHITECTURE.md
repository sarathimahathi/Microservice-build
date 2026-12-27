# CircleUp Architecture Documentation

## 1. System Overview

CircleUp enables groups to share expenses, simplify group balances, upload and curate photos into albums safely, and enforce community moderation across content and expenses. The workspace implements three independent bounded contexts behind an Apache APISIX gateway and a WhatsApp-inspired React 19 + TypeScript workspace client.

```mermaid
flowchart LR
  UI["React 19 + Vite UI (:5173)"] -->|"HTTP + Bearer JWT"| GW["Apache APISIX Gateway (:9088)"]
  UI -.->|"Presigned POST / GET (No JWT)"| MINIO["MinIO Private Object Storage (:9000)"]

  GW -->|"RS256 + Group Authz"| EXP["Expense Service (:8081)"]
  GW -->|"RS256 + Group Authz"| MED["Media Service (:8082)"]
  GW -->|"RS256 + RBAC"| ADM["Admin / Moderation Service (:8083)"]

  GW -->|"Dev Override Only"| AUTH["dev-auth-issuer (:8091)"]
  GW -->|"Dev Override Only"| GRP["mock-group-service (:8090)"]

  EXP --> PG_E["PostgreSQL: expense_db"]
  MED --> PG_M["PostgreSQL: media_db"]
  ADM --> PG_A["PostgreSQL: admin_db"]

  MED --> MINIO
  MED -->|"zINSTREAM TCP :3310"| CLAM["ClamAV Scanner (:3310)"]

  EXP -.->|"Optional Group Check"| GRP
  MED -.->|"Group Access Check"| GRP

  EXP -->|"Outbox Publisher"| KAFKA["Apache Kafka 4.0 (:9094)"]
  MED -->|"Outbox Publisher"| KAFKA
  ADM -->|"Outbox Publisher (Informational / Fallback)"| KAFKA
  KAFKA -->|"ADMIN_ENFORCEMENT_REQUESTED (Legacy Mode)"| MED
  ADM -->|"Internal gRPC :9091 (RS256 + Moderator RBAC)"| EXP
  ADM -->|"Internal gRPC :9095 (RS256 + Moderator RBAC)"| MED
```

---

## 2. Microservices Architecture & Database Ownership

Each service is independently deployable, builds from its own Dockerfile, owns an isolated PostgreSQL schema managed exclusively by Flyway (`spring.jpa.hibernate.ddl-auto=validate`, `open-in-view=false`), and performs no cross-database joins or foreign keys.

```mermaid
flowchart TD
  PG["PostgreSQL 16 Instance (:5432 internal / :5433 host)"]
  PG --> DB1["expense_db (Flyway V1-V6)"]
  PG --> DB2["media_db (Flyway V1-V3)"]
  PG --> DB3["admin_db (Flyway V1-V3)"]

  DB1 --> T1["expenses, expense_participants, expense_shares, expense_adjustments, expense_adjustment_shares, settlements, expense_audit_log, idempotency_keys, outbox_events"]
  DB2 --> T2["media_assets, upload_sessions, albums, album_items, media_thumbnails, storage_usage, media_audit_log, outbox_events, processed_moderation_events"]
  DB3 --> T3["reports, moderation_actions, moderation_enforcement_executions, admin_audit_logs, outbox_events"]
```

| Component | Owned Database / Store | Core Responsibility |
| --- | --- | --- |
| **Expense Service** (`:8081`) | `expense_db` | Group expenses (`EQUAL`, `CUSTOM`, `PERCENTAGE`), adjustments, net balances, greedy debt simplification, settlements, DB-backed `Idempotency-Key` enforcement, outbox events |
| **Media Service** (`:8082`) | `media_db` + MinIO `circleup-media` + ClamAV | Quota reservations, presigned MinIO upload sessions, `zINSTREAM` malware scanning, Thumbnailator (`SMALL`/`MEDIUM`/`LARGE`) processing, albums, takedown consumption |
| **Admin/Moderation Service** (`:8083`) | `admin_db` | User report intake, priority queue, claim/approve/dismiss state machine, `@Version` optimistic locking, self-moderation blocks, `@Immutable` audit logs, synchronous gRPC enforcement client + execution tracking, outbox |

---

## 3. Apache APISIX API Gateway

- Configured declaratively in standalone mode via [infra/apisix/apisix.yaml](file:///C:/Project/CircleUp/Member2-Integration/infra/apisix/apisix.yaml) (production baseline) and overridden in local demo mode via [dev-mocks/apisix/apisix.dev-mocks.yaml](file:///C:/Project/CircleUp/Member2-Integration/dev-mocks/apisix/apisix.dev-mocks.yaml).
- **Edge Security & Normalization (`global_rules`):**
  - Enforces CORS for frontend origins (`http://localhost:5173`, `http://127.0.0.1:5173`, `http://localhost:3000`, `http://127.0.0.1:3000`), permitting `Authorization`, `Content-Type`, `Idempotency-Key`, `X-Correlation-Id`, and `X-Request-Id`.
  - Generates or propagates `X-Correlation-Id` end-to-end.
  - Strips spoofable identity headers (`X-User-Id`, `X-User-Roles`, `X-User-Role`, `X-Actor-Id`, `X-Forwarded-User`) via `proxy-rewrite` so backend services trust only cryptographically verified JWT claims.
- Backend OpenAPI/Swagger (`/v3/api-docs/**`, `/swagger-ui/**`) and `/actuator/**` health probes are not exposed as public unauthenticated routes on APISIX.

---

## 4. Asynchronous Kafka Event Flows & Outbox Pattern

All domain event producers implement a **PostgreSQL Transactional Outbox** (`outbox_events`) written in the exact same `@Transactional` database boundary as business mutations, preventing dual-write drift. Publishers poll using `FOR UPDATE SKIP LOCKED` / lease claiming (`claim_token` + `locked_until`), wait for broker acknowledgement (`acks=all`), and apply bounded retry backoff before marking `published_at`.

```mermaid
flowchart LR
  EXP_TX["Expense TX -> expense_db.outbox_events"] -->|"EXPENSE_CREATED / ADJUSTED / CANCELLED"| K_EXP["Topic: circleup.expense.events.v1"]
  EXP_TX -->|"SETTLEMENT_RECORDED / CANCELLED"| K_SET["Topic: circleup.settlement.events.v1"]
  MED_TX["Media TX -> media_db.outbox_events"] -->|"MEDIA_UPLOAD_COMPLETED / MEDIA_READY / REJECTED / DELETED"| K_MED["Topic: circleup.media.lifecycle.v1"]
  ADM_TX["Admin TX -> admin_db.outbox_events"] -->|"ADMIN_ENFORCEMENT_REQUESTED"| K_ADM["Topic: circleup.admin.enforcement.v1"]
  K_ADM -->|"ModerationConsumerConfig (Retry + Optional DLQ)"| MED_CONS["Media Enforcement Service -> processed_moderation_events"]
```

---

## 5. Media Upload, ClamAV Scan & Thumbnail Workflow

```mermaid
sequenceDiagram
  actor User as Group Member (React UI)
  participant GW as APISIX (:9088)
  participant MED as Media Service (:8082)
  participant DB as PostgreSQL media_db
  participant MINIO as MinIO (:9000 Private Bucket)
  participant CLAM as ClamAV (:3310)

  User->>GW: POST /api/v1/groups/{id}/media/uploads
  GW->>MED: Forward JWT + file metadata
  MED->>DB: Reserve storage quota + create PENDING_UPLOAD & INITIATED session
  MED-->>User: Presigned POST policy (5 min TTL)
  User->>MINIO: Direct multipart POST (no JWT header)
  MINIO-->>User: HTTP 204 No Content
  User->>GW: POST /api/v1/media/{mediaId}/complete
  GW->>MED: Verify object exists in MinIO + commit quota + status=UPLOADED
  MED->>DB: Enqueue MEDIA_UPLOAD_COMPLETED outbox
  loop Scheduled MediaProcessingWorker (5s poll)
    MED->>MINIO: Stream original image bytes
    MED->>CLAM: Scan bytes over zINSTREAM TCP (:3310)
    alt CLEAN Image
      MED->>MINIO: Store SMALL / MEDIUM / LARGE thumbnails
      MED->>DB: Status=READY, scan=CLEAN, commit MEDIA_READY outbox
    else INFECTED or Corrupt Image
      MED->>MINIO: Delete unsafe object
      MED->>DB: Status=REJECTED, release quota, commit MEDIA_REJECTED outbox
    end
  end
```

---

## 6. Admin Moderation: Synchronous gRPC & Kafka Coexistence

```mermaid
sequenceDiagram
  actor Reporter as Group Member
  actor Mod as Moderator (Non-Owner/Reporter)
  participant ADM as Admin Service (:8083)
  participant EXP as Expense gRPC (:9091 Internal)
  participant MED as Media gRPC (:9095 Internal)
  participant KAFKA as Kafka
  participant MINIO as MinIO

  Reporter->>ADM: POST /api/v1/reports (JWT user)
  ADM-->>Reporter: 201 Created (PENDING)
  Mod->>ADM: GET /api/v1/admin/reports/{id}/target-view
  ADM->>EXP: GetExpenseModerationView (RS256 JWT + Correlation ID)
  ADM->>MED: GetMediaModerationView (Metadata only, zero bytes)
  Mod->>ADM: POST /decisions (APPROVE + CONTENT_REMOVAL_REQUESTED)
  Note over ADM: TX1 saves APPROVED + ModerationAction + PENDING moderation_enforcement_executions
  ADM->>EXP: Cancel Expense / ApplyExpenseModerationAction (idempotent operation_id)
  ADM->>MED: Remove Media / ApplyMediaModerationAction (reuses ModerationEnforcementService)
  MED->>MINIO: Post-commit delete original + thumbnails
  EXP->>KAFKA: Outbox emits EXPENSE_CANCELLED
  MED->>KAFKA: Outbox emits MEDIA_DELETED
  Note over ADM: TX2 marks SUCCEEDED + emits informational ADMIN_MODERATION_DECISION_RECORDED (or preserves FAILED_RETRYABLE & returns 503 if unavailable)
```

- **Zero Dual Command Execution:** When `ADMIN_GRPC_ENFORCEMENT_ENABLED=true`, Admin Service enforces moderation via internal gRPC (`expense-service:9091` / `media-service:9095`), persists outcomes in `moderation_enforcement_executions` (`V3`), and skips emitting `ADMIN_ENFORCEMENT_REQUESTED` commands to Kafka (emitting only informational `ADMIN_MODERATION_DECISION_RECORDED`). Expense cancellation (`HARD_DELETE_EXPENSE` is strictly rejected) still emits `EXPENSE_CANCELLED`, and Media removal still emits `MEDIA_DELETED`.
- **Internal-Only gRPC Ports:** Ports `9091` and `9095` are bound exclusively inside `circleup-net` (`compose.member2.yaml` does not expose them on localhost or APISIX). Both gRPC servers independently verify RS256 Bearer JWTs, require `ROLE_ADMIN` or `ROLE_MODERATOR`, validate `X-Caller-Service` and constant-time `X-Internal-Service-Token`, and enforce idempotent `operation_id` replay semantics.
- **Event Service Moderation Contract:** Teammate-owned Event Service integration is abstracted behind [ExternalEventModerationPort.java](file:///C:/Project/CircleUp/Member2-Integration/admin-service/src/main/java/com/circleup/admin_service/grpc/ExternalEventModerationPort.java) and remains a documented pending interface.

---

## 7. Security: Authentication & Group Authorization

- **RS256 JWT Resource Servers:** Expense, Media, and Admin services each configure Spring Security OAuth2 Resource Server using the shared public key (`infra/keys/dev-jwt-public.pem` mounted read-only at `/app/keys/jwt-public.pem`). Services validate RS256 signature, `exp`/`nbf`, non-blank `sub`, and optional expected issuer (`JWT_EXPECTED_ISSUER`) and audience (`JWT_EXPECTED_AUDIENCE`) when configured. In the default local demo `.env`, `JWT_EXPECTED_ISSUER` and `JWT_EXPECTED_AUDIENCE` are left blank so `dev-auth-issuer` omits `iss`/`aud` claims; when non-empty values are configured, `dev-auth-issuer`, `mock-group-service`, Expense, Media, and Admin enforce matching `iss` and `aud` claims. Missing key/issuer config fails closed on startup or rejects requests with `401`.
- **RBAC:**
  - `POST /api/v1/reports` allows any authenticated user (`sub` derived solely from JWT).
  - `/api/v1/admin/reports/**` requires `ROLE_ADMIN` or `ROLE_MODERATOR`, plus backend enforcement blocking self-moderation (moderator cannot be `reporterUserId` or `targetOwnerId`).
  - `/api/v1/admin/audit-logs` requires `ROLE_ADMIN`.
- **Group Membership & Feature Authorization:** Both Expense (`RestGroupMembershipClient`) and Media (`RestClientGroupAuthorizationClient`) fail closed with `503` when `GROUP_SERVICE_ENABLED` / `GROUP_SERVICE_AUTHZ_ENABLED` is `false` or unreachable, and `403` when the caller is not an active member or when a group disables photos (`rules.photos=false`).

---

## 8. Independent Demo Environment vs. Production

| Aspect | Independent Demo (`compose.dev-mocks.yaml`) | Production Contract (`compose.member2.yaml` + `infra/apisix/apisix.yaml`) |
| --- | --- | --- |
| Identity Provider | Local `dev-auth-issuer` (`POST /api/v1/dev-auth/token`) using local RSA keypair; `4` fixed demo personas | External Identity Service (`JWT_ISSUER_URI` / `JWT_JWK_SET_URI` / public key) |
| Group Service | Local `mock-group-service` (`2` fixture groups, member & rule validation) | External Group Service REST API + real memberships |
| Demo Data | Idempotent `demo-seed` populating fixed `d4000000-*` records (`ON CONFLICT DO NOTHING`) | Real user-generated data; no synthetic seed service |
| Transport Security | Plain HTTP on localhost (`:9088`, `:5173`, `:9000`) and internal Docker network | **TLS termination is external** (reverse proxy / load balancer / Kubernetes ingress) |
| Caching / RPC | **Internal gRPC (`:9091`, `:9095`) + No Redis** (Redis evaluated & omitted as optional; PostgreSQL ACID locks/outboxes used instead) | **Internal gRPC + External TLS**; Redis only if cross-instance ephemeral rate-limit/cache contract is later justified |
