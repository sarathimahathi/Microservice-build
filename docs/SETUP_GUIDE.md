# CircleUp Setup & Execution Guide (Windows PowerShell)

This guide enables another developer or reviewer to start, verify, reset, and troubleshoot CircleUp independently on Windows using PowerShell.

---

## 1. Prerequisites

- **OS:** Windows 10 / 11 with **Windows PowerShell 5.1+**
- **Docker Desktop:** Running Linux containers engine (`docker compose` v2+)
- **Node.js & npm:** Node 20+ (verified with Node 26 / npm) for the React + Vite frontend
- **Java 21 (JDK 21):** Required only if building/testing backend services locally outside Docker (`.\mvnw.cmd`)
- **OpenSSL** (or Python `cryptography`): Needed only if regenerating development RSA JWT keys

---

## 2. Repository Structure

```text
Member2-Integration/
├── compose.member2.yaml        # Base infra (postgres, kafka, kafka-init, minio, clamav) + 3 backend services + apisix
├── compose.dev-mocks.yaml      # Dev-only overlay: dev-auth-issuer, mock-group-service, demo-seed, dev APISIX routes
├── .env.example                # Root environment variable template
├── admin-service/              # Admin/Moderation Spring Boot microservice (:8083)
├── expense-service/            # Expense/Balance/Settlement Spring Boot microservice (:8081)
├── media-service/              # Media/Album/ClamAV/MinIO Spring Boot microservice (:8082)
├── dev-mocks/
│   ├── apisix/                 # Dev APISIX declarative config (adds /api/v1/dev-auth/token & /api/groups)
│   ├── demo-seed/              # Deterministic idempotent seed script & --reset tool
│   ├── dev-auth-issuer/        # Temporary RS256 token issuer for 4 demo accounts
│   └── mock-group-service/     # Temporary Group directory & membership/rule validator
├── docs/                       # Phase 7 architecture, API, testing, demo script, and Viva documentation
├── member2-frontend/           # React 19 + TypeScript + Vite SPA (:5173)
└── infra/
    ├── apisix/                 # Base production APISIX standalone config
    ├── keys/                   # Local RSA-2048 keypair (private key git-ignored)
    └── postgres/               # Idempotent DB init script (expense_db, media_db, admin_db)
```

---

## 3. Environment Configuration

Copy the environment templates if `.env` files do not already exist locally (never commit `.env`):

```powershell
Set-Location 'C:\Project\CircleUp\Member2-Integration'
if (-not (Test-Path '.env')) { Copy-Item '.env.example' '.env' }
if (-not (Test-Path 'member2-frontend\.env')) { Copy-Item 'member2-frontend\.env.example' 'member2-frontend\.env' }
```

### Required Root `.env` Variables (Descriptions Only)

| Category | Variable(s) | Purpose |
| --- | --- | --- |
| PostgreSQL | `POSTGRES_PORT`, `POSTGRES_USER`, `POSTGRES_PASSWORD`, `DB_USERNAME`, `DB_PASSWORD`, `EXPENSE_DB_NAME`, `MEDIA_DB_NAME`, `ADMIN_DB_NAME` | Database instance port (`5433` host), superuser/app credentials, and per-service DB names (`expense_db`, `media_db`, `admin_db`). |
| MinIO | `MINIO_API_PORT`, `MINIO_CONSOLE_PORT`, `MINIO_ENDPOINT`, `MINIO_PUBLIC_ENDPOINT`, `MINIO_BUCKET`, `MINIO_ACCESS_KEY`, `MINIO_SECRET_KEY` | Private object storage endpoints (`http://minio:9000` internal, `http://localhost:9000` browser presigned URLs) and credentials. |
| ClamAV | `CLAMAV_PORT` | TCP `zINSTREAM` malware daemon port (`3310`). |
| Kafka & Outbox | `KAFKA_PORT`, `KAFKA_BOOTSTRAP_SERVERS`, `OUTBOX_PUBLISHER_ENABLED`, `MEDIA_OUTBOX_PUBLISHER_ENABLED`, `MEDIA_MODERATION_CONSUMER_ENABLED`, `ADMIN_OUTBOX_PUBLISHER_ENABLED` | Kafka broker (`kafka:9092` internal, `9094` external) and feature flags (set `true` in `.env` for live event workflows). |
| Security & OpenAPI | `JWT_EXPECTED_ISSUER`, `JWT_EXPECTED_AUDIENCE`, `SECURITY_PERMIT_SWAGGER`, `OPENAPI_PUBLIC_ACCESS` | Optional RS256 `iss`/`aud` validation (blank by default in `.env` so `dev-auth-issuer` omits `iss`/`aud`; enforced when set) and fail-closed Swagger toggles (`false`). |
| Internal gRPC | `EXPENSE_GRPC_ENABLED`, `EXPENSE_GRPC_PORT`, `MEDIA_GRPC_ENABLED`, `MEDIA_GRPC_PORT`, `ADMIN_GRPC_ENFORCEMENT_ENABLED`, `GRPC_INTERNAL_SHARED_SECRET` | Internal Docker-network gRPC moderation (`:9091` / `:9095`, never exposed via APISIX) and shared service secret. |
| APISIX & Group Client | `APISIX_GATEWAY_PORT`, `GROUP_SERVICE_ENABLED`, `GROUP_SERVICE_AUTHZ_ENABLED`, `GROUP_SERVICE_AUTHZ_CONTRACT_VERIFIED` | Gateway host port (`9088`) and base fail-closed flags (overridden to `true` by `compose.dev-mocks.yaml`). |

> **Frontend (`member2-frontend/.env`):** Requires only `VITE_API_BASE_URL=http://localhost:9088`. No secrets or tokens live in frontend configuration.

---

## 4. Development JWT Keypair Setup

Verify `infra/keys/dev-jwt-private.pem` and `infra/keys/dev-jwt-public.pem` exist. Only `dev-jwt-public.pem` is mounted into Expense, Media, Admin, and Mock Group services; `dev-jwt-private.pem` is mounted read-only **only** into `dev-auth-issuer`.

If regenerating keys in a fresh clone:

```powershell
New-Item -ItemType Directory -Force -Path 'infra\keys' | Out-Null
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out 'infra\keys\dev-jwt-private.pem'
openssl rsa -pubout -in 'infra\keys\dev-jwt-private.pem' -out 'infra\keys\dev-jwt-public.pem'
```

---

## 5. Starting the Full Stack, Demo Seed & Frontend

### Step 1: Validate Compose and Start Containers
```powershell
Set-Location 'C:\Project\CircleUp\Member2-Integration'
docker compose -f compose.member2.yaml -f compose.dev-mocks.yaml config -q
docker compose -f compose.member2.yaml -f compose.dev-mocks.yaml up -d
```

Wait ~45–75 seconds (first ClamAV signature startup can take up to 2–3 minutes if its volume is cold) and verify health:

```powershell
docker compose -f compose.member2.yaml -f compose.dev-mocks.yaml ps -a
```

Expected status:
- **10 long-running services `Up (healthy)`:** `postgres`, `kafka`, `minio`, `clamav`, `mock-group-service`, `dev-auth-issuer`, `expense-service`, `media-service`, `admin-service`, `apisix`
- **2 one-shot init jobs `Exited (0)`:** `kafka-init` and `demo-seed`

### Step 2: Verify Gateway & Backend Readiness
```powershell
Invoke-RestMethod http://localhost:9088/gateway/health
Invoke-RestMethod http://localhost:8081/actuator/health/readiness
Invoke-RestMethod http://localhost:8082/actuator/health/readiness
Invoke-RestMethod http://localhost:8083/actuator/health/readiness
```

### Step 3: Install & Start Frontend
```powershell
Set-Location 'C:\Project\CircleUp\Member2-Integration\member2-frontend'
npm install   # first run only
npm run dev
```
Open **`http://localhost:5173`** in your browser.

---

## 6. Safe Demo Data Reseed & Reset

Re-run idempotent seeding anytime without duplicating rows or disturbing user-created records:

```powershell
Set-Location 'C:\Project\CircleUp\Member2-Integration'
docker compose -f compose.member2.yaml -f compose.dev-mocks.yaml run --rm demo-seed
```

Reset **only** the fixed `d4000000-0000-4000-8000-*` seeded rows and demo MinIO objects, then re-seed cleanly:

```powershell
docker compose -f compose.member2.yaml -f compose.dev-mocks.yaml run --rm demo-seed --reset
docker compose -f compose.member2.yaml -f compose.dev-mocks.yaml run --rm demo-seed
```

---

## 7. Shutdown (Preserving Data & Volumes)

To stop containers while keeping `postgres_data`, `minio_data`, and `clamav_db` intact:

```powershell
Set-Location 'C:\Project\CircleUp\Member2-Integration'
docker compose -f compose.member2.yaml -f compose.dev-mocks.yaml stop
```

> **Warning:** Never run `docker compose down -v` unless you intend to wipe all databases, MinIO uploads, and ClamAV virus definitions.

---

## 8. Troubleshooting Common Failures

| Symptom | Cause | Resolution |
| --- | --- | --- |
| `clamav` unhealthy during initial boot | Fresh signature download (`clamav_db`) takes 1–3 minutes (`start_period: 180s`). | Wait and monitor `docker compose logs -f clamav`; Media Service will wait for ClamAV healthy state automatically. |
| `up -d --wait` exits with code `1` after `kafka-init exited (0)` | Docker Compose `--wait` expects all listed containers to remain running; one-shot `kafka-init` & `demo-seed` exit `0`. | Run `docker compose -f compose.member2.yaml -f compose.dev-mocks.yaml up -d` (without `--wait`) and check `ps -a`. |
| Backend Maven `.\mvnw.cmd test` fails with password / MinIO errors | Spring Boot integration tests do not read `.env` automatically and target localhost default ports (`5432`, `9000`). | Export isolated test env vars (`DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, etc.) as documented in [SERVICES.md](SERVICES.md) so live demo data on `5433` is untouched. |
| `401 Unauthorized` after reloading browser tab | Dev JWTs live strictly in React memory (`AuthContext`); browser refresh clears the token and redirects to `/login`. | Click **Sign In (Dev Token)** again to resume. |
| `503 Service Unavailable` on Expense or Media routes | Base `compose.member2.yaml` started without `-f compose.dev-mocks.yaml` (Group checks fail closed). | Start with `docker compose -f compose.member2.yaml -f compose.dev-mocks.yaml up -d`. |
