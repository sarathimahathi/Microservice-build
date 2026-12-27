# CircleUp Local Independent Demo Environment

Development-only startup, seeding, and reset guide for running CircleUp independently using `compose.member2.yaml` + `compose.dev-mocks.yaml`.

> **Important:** `dev-auth-issuer`, `mock-group-service`, `demo-seed`, and `compose.dev-mocks.yaml` are temporary local demo substitutes for external Identity and Group services. Production `compose.member2.yaml`, `infra/apisix/apisix.yaml`, and backend authorization remain strict and fail-closed.

## 1. Start the Full Demo Stack + Seed Data

From `C:\Project\CircleUp\Member2-Integration`:

```powershell
docker compose -f compose.member2.yaml -f compose.dev-mocks.yaml up -d
```

This starts:
- Shared infrastructure: `postgres`, `kafka`, `kafka-init`, `minio`, `clamav`
- Core microservices: `expense-service` (`:8081`), `media-service` (`:8082`), `admin-service` (`:8083`)
- API Gateway: `apisix` (`:9088`)
- Dev-only substitutes: `dev-auth-issuer` (`POST /api/v1/dev-auth/token`), `mock-group-service` (`GET /api/groups`, `GET /api/groups/{id}`, `POST /internal/groups/{id}/members/validate`)
- One-shot `demo-seed` job: populates idempotent demo expenses, settlements, media assets + thumbnails + album in MinIO/`media_db`, and moderation reports/decisions/audit logs in `admin_db`

Then start the React frontend in `member2-frontend/`:

```powershell
cd member2-frontend
npm run dev
```

Open `http://localhost:5173`.

## 2. Demo Personas (`dev-auth-issuer`)

| Account | Subject (`sub`) | Allowed Personas | Demo Group Access |
| --- | --- | --- | --- |
| Alice (Dev) | `dev-user-alice` | `USER`, `MODERATOR`, `ADMIN` | Primary Group (OWNER), Photos-Disabled Group (MEMBER) |
| Bob (Dev) | `dev-user-bob` | `USER`, `MODERATOR` | Primary Group (MEMBER) |
| Carol (Dev) | `dev-user-carol` | `USER`, `MODERATOR`, `ADMIN` | Photos-Disabled Group (OWNER) |
| Outsider (Dev) | `dev-user-outsider` | `USER` | None (`[]` / 403 boundary check) |

## 3. Demo Groups (`mock-group-service`)

- **Primary Demo Group** (`11111111-1111-4111-8111-111111111111`): `photos=true`, `expenses=true`; members `dev-user-alice` (`OWNER`), `dev-user-bob` (`MEMBER`).
- **Photos-Disabled Demo Group** (`22222222-2222-4222-8222-222222222222`): `photos=false`, `expenses=true`; members `dev-user-carol` (`OWNER`), `dev-user-alice` (`MEMBER`).

## 4. Repeatable Seeding and Safe Reset

Re-run idempotent seeding at any time without duplicating rows or overwriting user-created records:

```powershell
docker compose -f compose.member2.yaml -f compose.dev-mocks.yaml run --rm demo-seed
```

Reset **only** the fixed `d4000000-0000-4000-8000-*` demo rows and demo MinIO objects, then re-seed cleanly:

```powershell
docker compose -f compose.member2.yaml -f compose.dev-mocks.yaml run --rm demo-seed --reset
docker compose -f compose.member2.yaml -f compose.dev-mocks.yaml run --rm demo-seed
```

Neither command deletes Docker volumes or touches non-demo records.
