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
  ADM -->|"Outbox Publisher"| KAFKA
  KAFKA -->|"ADMIN_ENFORCEMENT_REQUESTED"| MED
```

---

## 2. Microservices Architecture & Database Ownership

Each service is independently deployable, builds from its own Dockerfile, owns an isolated PostgreSQL schema managed exclusively by Flyway (`spring.jpa.hibernate.ddl-auto=validate`, `open-in-view=false`), and performs no cross-database joins or foreign keys.

```mermaid
flowchart TD
  PG["PostgreSQL 16 Instance (:5432 internal / :5433 host)"]
  PG --> DB1["expense_db (Flyway V1-V6)"]
  PG --> DB2["media_db (Flyway V1-V3)"]
  PG --> DB3["admin_db (Flyway V1-V2)"]

  DB1 --> T1["expenses, expense_participants, expense_shares, expense_adjustments, expense_adjustment_shares, settlements, expense_audit_log, idempotency_keys, outbox_events"]
  DB2 --> T2["media_assets, upload_sessions, albums, album_items, media_thumbnails, storage_usage, media_audit_log, outbox_events, processed_moderation_events"]
  DB3 --> T3["reports, moderation_actions, admin_audit_logs, outbox_events"]
```

| Component | Owned Database / Store | Core Responsibility |
| --- | --- | --- |
| **Expense Service** (`:8081`) | `expense_db` | Group expenses (`EQUAL`, `CUSTOM`, `PERCENTAGE`), adjustments, net balances, greedy debt simplification, settlements, DB-backed `Idempotency-Key` enforcement, outbox events |
| **Media Service** (`:8082`) | `media_db` + MinIO `circleup-media` + ClamAV | Quota reservations, presigned MinIO upload sessions, `zINSTREAM` malware scanning, Thumbnailator (`SMALL`/`MEDIUM`/`LARGE`) processing, albums, takedown consumption |
| **Admin/Moderation Service** (`:8083`) | `admin_db` | User report intake, priority queue, claim/approve/dismiss state machine, `@Version` optimistic locking, self-moderation blocks, `@Immutable` audit logs, outbox enforcement |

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

## 6. Admin Moderation & Cross-Service Enforcement Flow

```mermaid
sequenceDiagram
  actor Reporter as Group Member
  actor Mod as Moderator (Non-Owner/Reporter)
  participant ADM as Admin Service (:8083)
  participant KAFKA as Kafka (circleup.admin.enforcement.v1)
  participant MED as Media Service (:8082)
  participant MINIO as MinIO

  Reporter->>ADM: POST /api/v1/reports (JWT user)
  ADM-->>Reporter: 201 Created (PENDING)
  Mod->>ADM: PATCH /status -> UNDER_REVIEW (expectedVersion=0)
  Mod->>ADM: POST /decisions (APPROVE + CONTENT_REMOVAL_REQUESTED, expectedVersion=1)
  Note over ADM: Tx writes reports + moderation_actions + admin_audit_logs + outbox_events
  ADM->>KAFKA: Outbox publisher sends ADMIN_ENFORCEMENT_REQUESTED (schemaVersion=1)
  KAFKA->>MED: AdminEnforcementKafkaListener consumes event
  Note over MED: Deduplicates via processed_moderation_events (REQUIRES_NEW conflict check)
  MED->>MINIO: Post-commit delete original + all thumbnails
  Note over MED: Sets MODERATED_REMOVED, clears album items/covers, releases quota, writes MEDIA_DELETED outbox
```

---

## 7. Security: Authentication & Group Authorization

- **RS256 JWT Resource Servers:** Expense, Media, and Admin services each configure Spring Security OAuth2 Resource Server using the shared public key (`infra/keys/dev-jwt-public.pem` mounted read-only at `/app/keys/jwt-public.pem`). Services validate RS256 signature, `exp`/`nbf`, non-blank `sub`, expected issuer (`circleup-dev-auth` locally), and expected audience (`circleup-api` locally). Missing key/issuer config fails closed on startup or rejects requests with `401`.
- **RBAC:**
  - `POST /api/v1/reports` allows any authenticated user (`sub` derived solely from JWT).
  - `/api/v1/admin/reports/**` requires `ROLE_ADMIN` or `ROLE_MODERATOR`, plus backend enforcement blocking self-moderation (moderator cannot be `reporterUserId` or `targetOwnerId`).
  - `/api/v1/admin/audit-logs` requires `ROLE_ADMIN`.
- **Group Membership & Feature Authorization:** Both Expense (`RestGroupMembershipClient`) and Media (`RestClientGroupAuthorizationClient`) fail closed with `503` when `GROUP_SERVICE_ENABLED` / `GROUP_SERVICE_AUTHZ_ENABLED` is `false` or unreachable, and `403` when the caller is not an active member or when a group disables photos (`rules.photos=false`).

---

## 8. Independent Demo Environment vs. Production

| Aspect | Independent Demo (`compose.dev-mocks.yaml`) | Production Contract (`compose.yaml` + `infra/apisix/apisix.yaml`) |
| --- | --- | --- |
| Identity Provider | Local `dev-auth-issuer` (`POST /api/v1/dev-auth/token`) using local RSA keypair; `4` fixed demo personas | External Identity Service (`JWT_ISSUER_URI` / `JWT_JWK_SET_URI` / public key) |
| Group Service | Local `mock-group-service` (`2` fixture groups, member & rule validation) | External Group Service REST API + real memberships |
| Demo Data | Idempotent `demo-seed` populating fixed `d4000000-*` records (`ON CONFLICT DO NOTHING`) | Real user-generated data; no synthetic seed service |
| Transport Security | Plain HTTP on localhost (`:9088`, `:5173`, `:9000`) and internal Docker network | **TLS termination is external** (reverse proxy / load balancer / Kubernetes ingress) |
| Caching / RPC | **No Redis, No gRPC** (direct PostgreSQL persistence + REST/HTTP + Kafka) | **No Redis, No gRPC** required by service implementations |
