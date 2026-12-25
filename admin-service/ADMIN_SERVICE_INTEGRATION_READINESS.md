# CircleUp Admin Service — Integration Readiness Guide

## 1. Service Overview

`admin-service` is the administrative moderation and audit microservice for CircleUp. It receives user-submitted moderation reports, manages a deterministic pending moderation queue, enforces the report lifecycle state machine (`PENDING`, `UNDER_REVIEW`, `APPROVED`, `DISMISSED`), records immutable moderation decisions (`ModerationAction`), and writes append-only administrative audit logs (`AdminAuditLog`) in an isolated PostgreSQL database (`admin_db`).

- **Technology Stack:** Java 21, Spring Boot `4.2.1`, Spring Data JPA (Hibernate `7.4.18.Final`), Flyway PostgreSQL, Spring Security OAuth2 Resource Server (JWT), Spring Boot Actuator, SpringDoc OpenAPI `3.3.0`, Docker.
- **Artifact:** `com.circleup:admin-service:0.0.1-SNAPSHOT`

---

## 2. Port and Database Configuration

- **HTTP Port:** `8083` (`server.port=${SERVER_PORT:8083}`)
- **Database:** PostgreSQL (`admin_db`)
  - JDBC URL: `jdbc:postgresql://${DB_HOST:localhost}:${DB_PORT:5432}/${DB_NAME:admin_db}`
  - Hibernate DDL mode: `spring.jpa.hibernate.ddl-auto=validate`
  - Open-in-view: `false`
  - JDBC timezone: `UTC`
- **Credentials Policy:** Database username and password are strictly externalized (`DB_USERNAME`, `DB_PASSWORD`). No production credentials or embedded fallback databases exist.

---

## 3. Required Environment Variables

| Variable | Required | Default | Description |
|---|---|---|---|
| `SERVER_PORT` | No | `8083` | HTTP listen port |
| `SPRING_PROFILES_ACTIVE` | No | *(default)* | Set `local` only for local dev SQL debug logging and public Swagger UI |
| `DB_HOST` | Yes (runtime) | `localhost` | PostgreSQL hostname |
| `DB_PORT` | No | `5432` | PostgreSQL port |
| `DB_NAME` | No | `admin_db` | Dedicated Admin Service database name |
| `DB_USERNAME` | Yes (runtime) | *(empty)* | PostgreSQL username |
| `DB_PASSWORD` | Yes (runtime) | *(empty)* | PostgreSQL password |
| `JWT_ISSUER_URI` | Yes* | *(empty)* | OIDC issuer URI for JWKS discovery |
| `JWT_JWK_SET_URI` | Yes* | *(empty)* | Direct JWKS endpoint URL |
| `JWT_PUBLIC_KEY_LOCATION` | Yes* | *(empty)* | PEM public key resource location |
| `JWT_USER_ID_CLAIM` | No | `sub` | JWT claim containing the authenticated user ID |
| `JWT_ROLES_CLAIM` | Yes (for admin/mod APIs) | *(empty)* | JWT claim containing user roles/authorities; defaults empty (fail-closed) |
| `JWT_ROLE_PREFIX` | No | `ROLE_` | Prefix applied if token roles omit it |
| `JWT_EXPECTED_AUDIENCE` | No | *(empty)* | Optional comma-separated expected `aud` claim values |
| `OPENAPI_ENABLED` | No | `true` | Enable `/v3/api-docs` generation |
| `SWAGGER_UI_ENABLED` | No | `true` | Enable Swagger UI |
| `OPENAPI_PUBLIC_ACCESS` | No | `false` | `false` restricts docs to `ADMIN`/`MODERATOR`; set `true` only for local dev |

*\*At least one of `JWT_ISSUER_URI`, `JWT_JWK_SET_URI`, or `JWT_PUBLIC_KEY_LOCATION` must be configured at runtime; otherwise startup fails closed (`InvalidSecurityConfigurationException`).*

See [`.env.example`](.env.example) for a safe template.

---

## 4. Database Migration Instructions

Flyway runs automatically at application startup (`spring.flyway.enabled=true`, `spring.flyway.validate-on-migrate=true`) from `classpath:db/migration`.

- **Migration:** [`V1__init_admin_schema.sql`](src/main/resources/db/migration/V1__init_admin_schema.sql)
- **Tables Created:**
  - `reports` (`id` UUID PK, `version` BIGINT optimistic lock, `evidence_snapshot` JSONB, `CHECK` constraints, and partial unique index `uq_reports_active_reporter_target` preventing duplicate active `PENDING`/`UNDER_REVIEW` reports by the same reporter on the same target)
  - `moderation_actions` (`id` UUID PK, `report_id` FK -> `reports(id) ON DELETE RESTRICT`, immutable action history)
  - `admin_audit_logs` (`id` UUID PK, `before_state`/`after_state` JSONB, standalone append-only ledger without cascading deletes)
- **Prerequisite:** Target database `admin_db` and user credentials must exist before startup.

---

## 5. JWT Configuration Requirements

- Authentication is **stateless** (`SessionCreationPolicy.STATELESS`); CSRF, form login, HTTP Basic, and HTTP sessions are disabled.
- Arbitrary identity headers (`X-User-Id`, `X-User-Roles`, etc.) are **ignored**; actor identity is extracted exclusively from the cryptographically verified JWT via `ActorIdentityResolver`.
- **Fail-Closed Defaults:**
  - Missing `JwtDecoder` configuration stops application startup (`InvalidSecurityConfigurationException`).
  - Blank `JWT_ROLES_CLAIM` grants **zero** privileged roles, resulting in `403 Forbidden` on `/api/v1/admin/**`.
- **Unconfirmed External Contract:** The exact Identity Service issuer/JWKS URL, `userId` claim name, `roles` claim representation, and `aud` value must be supplied during gateway/environment integration.

---

## 6. REST Endpoints

| # | Method | Path | Purpose | Role Requirement | Success Status |
|---|---|---|---|---|---|
| 1 | `POST` | `/api/v1/reports` | Submit a moderation report | Any authenticated JWT | `201 Created` |
| 2 | `GET` | `/api/v1/admin/reports` | Paginated & filtered report list | `ROLE_ADMIN` or `ROLE_MODERATOR` | `200 OK` |
| 3 | `GET` | `/api/v1/admin/reports/pending` | Deterministic pending queue (`URGENT > HIGH > NORMAL > LOW`, oldest first) | `ROLE_ADMIN` or `ROLE_MODERATOR` | `200 OK` |
| 4 | `GET` | `/api/v1/admin/reports/{reportId}` | Retrieve full report details | `ROLE_ADMIN` or `ROLE_MODERATOR` | `200 OK` |
| 5 | `PATCH` | `/api/v1/admin/reports/{reportId}/status` | Transition report lifecycle status (`PENDING <-> UNDER_REVIEW`, or terminal) | `ROLE_ADMIN` or `ROLE_MODERATOR` (not reporter/owner) | `200 OK` |
| 6 | `POST` | `/api/v1/admin/reports/{reportId}/decisions` | Record `APPROVE` or `DISMISS` decision + action + audit log | `ROLE_ADMIN` or `ROLE_MODERATOR` (not reporter/owner) | `200 OK` |
| 7 | `GET` | `/api/v1/admin/reports/{reportId}/history` | Chronological moderation action history | `ROLE_ADMIN` or `ROLE_MODERATOR` | `200 OK` |
| 8 | `GET` | `/api/v1/admin/audit-logs` | Filtered read-only admin audit logs | `ROLE_ADMIN` only | `200 OK` |

Detailed request/response DTO contracts are documented in [`API_SPECIFICATION.md`](API_SPECIFICATION.md).

---

## 7. Role Permissions

| Role / Principal | Report Submission (`/api/v1/reports`) | Moderation Queue, Transitions & Decisions (`/api/v1/admin/reports/**`) | Audit Logs (`/api/v1/admin/audit-logs/**`) | Actuator Info & Default Docs |
|---|---|---|---|---|
| Anonymous | `401 Unauthorized` | `401 Unauthorized` | `401 Unauthorized` | `401` (`permitAll` only for `GET /actuator/health/**`) |
| Authenticated `USER` | Allowed | `403 Forbidden` | `403 Forbidden` | `403 Forbidden` |
| `ROLE_MODERATOR` | Allowed | Allowed (unless self-moderation) | `403 Forbidden` | `/actuator/info` `403`; OpenAPI `200` |
| `ROLE_ADMIN` | Allowed | Allowed (unless self-moderation) | Allowed | Allowed |

---

## 8. Actuator Endpoints

Only `health` and `info` are exposed (`management.endpoints.web.exposure.include=health,info`):

- `GET /actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness` — `permitAll()`, returns `{"status":"UP"}` (`show-details=never`, `show-components=never`, no DB/env metadata leaked).
- `GET /actuator/info` — `ROLE_ADMIN` only, returns non-sensitive `app.name`, `app.description`, `app.version` (`management.info.env.enabled=false`).
- Other endpoints (`/actuator/env`, `/actuator/beans`, `/actuator/mappings`, etc.) remain unexposed (`404`).

---

## 9. OpenAPI and Swagger URLs

- **OpenAPI JSON:** `/v3/api-docs` (YAML: `/v3/api-docs.yaml`)
- **Swagger UI:** `/swagger-ui.html` (redirects to `/swagger-ui/index.html`)
- **Security Scheme:** `bearerAuth` (`HTTP` `bearer`, `JWT`)
- **Access Control:** Restricted to `ROLE_ADMIN` / `ROLE_MODERATOR` by default (`OPENAPI_PUBLIC_ACCESS=false`); public read-only `GET` access can be explicitly enabled in local development via `SPRING_PROFILES_ACTIVE=local` or `OPENAPI_PUBLIC_ACCESS=true`.

---

## 10. Docker Build and Run Instructions

Build image from `admin-service/`:

```powershell
docker build -t circleup/admin-service:latest .
```

Run container with externalized database and JWT configuration:

```powershell
docker run --rm -p 8083:8083 `
  -e DB_HOST=<postgres-host> `
  -e DB_PORT=5432 `
  -e DB_NAME=admin_db `
  -e DB_USERNAME=<db-username> `
  -e DB_PASSWORD=<db-password> `
  -e JWT_ISSUER_URI=<identity-issuer-uri> `
  -e JWT_ROLES_CLAIM=<identity-roles-claim> `
  circleup/admin-service:latest
```

Image verification highlights:
- Multi-stage build (`eclipse-temurin:21-jdk-alpine` -> `eclipse-temurin:21-jre-alpine`)
- Non-root runtime user `appuser:appgroup` (`uid=100`, `gid=101`)
- Exposed port `8083/tcp`

---

## 11. Health Check Details

Configured in [`Dockerfile`](Dockerfile):

- **Command:** `wget -qO- http://127.0.0.1:8083/actuator/health/readiness | grep -q '"status":"UP"' || exit 1`
- **Schedule:** `--interval=30s --timeout=5s --start-period=25s --retries=3`

---

## 12. Error Response Format

All security filter errors (`401`, `403`) and MVC/domain exceptions (`400`, `403`, `404`, `405`, `409`, `500`) return sanitized [`ApiErrorResponse`](src/main/java/com/circleup/admin_service/exception/ApiErrorResponse.java) JSON payloads with `X-Correlation-Id` response headers:

```json
{
  "timestamp": "2026-12-24T18:00:00Z",
  "status": 409,
  "error": "Conflict",
  "code": "DUPLICATE_ACTIVE_REPORT",
  "message": "An active report already exists for this target from the current user.",
  "path": "/api/v1/reports",
  "correlationId": "8f91c2a0-4e3b-4c6f-9b2a-1d3e5f7a9b0c"
}
```

Stack traces, SQL errors, raw tokens, and credentials are never included in HTTP responses.

---

## 13. External Dependencies

1. **PostgreSQL (`admin_db`):** Dedicated database provisioned via Compose/infrastructure.
2. **CircleUp Identity Service:** Live OIDC issuer / JWKS endpoint and finalized JWT claim contract (`userId`, `roles`, `aud`).
3. **Apache APISIX API Gateway:** Route configuration forwarding `/api/v1/reports`, `/api/v1/admin/**`, `Authorization`, and `X-Correlation-Id` headers to `admin-service:8083`.
4. **Downstream Services (User, Group, Expense, Media):** Optional future target validation and enforcement event/API integration.

---

## 14. Known Limitations

- **Deferred Downstream Enforcement:** `EnforcementInstruction` values (`CONTENT_REMOVAL_REQUESTED`, `USER_WARNED`, `USER_SUSPENSION_REQUESTED`, `GROUP_RESTRICTED`) are recorded in `moderation_actions` and handed to `NoOpEnforcementDispatchAdapter`, which logs locally without modifying external services.
- **No Target Existence Lookup:** `targetType` and `targetId` are persisted as opaque references without remote cross-service verification.
- **External System Integration Pending:** While isolated Docker runtime smoke testing succeeded against a disposable PostgreSQL 18.7 container and a temporary RSA-2048 public key, live integration with the CircleUp Identity Service (actual JWT issuer, JWKS endpoint, and role-claim contract), Apache APISIX gateway routing, Compose-managed `admin_db`, and downstream moderation enforcement has not yet been verified; therefore, production deployment readiness is not claimed.

---

## 15. Integration Assumptions

- Apache APISIX forwards the original `Authorization: Bearer <jwt>` header to `admin-service` (the service validates JWTs directly rather than trusting gateway-injected user headers).
- Identity Service JWTs include a non-blank user identifier claim and a parseable string or array roles claim matching `ADMIN` / `MODERATOR` (with or without `ROLE_`).
- Downstream enforcement will later replace `NoOpEnforcementDispatchAdapter` using a confirmed REST or transactional outbox/Kafka contract.

---

## 16. Final Verification Results

### Verified Inside `admin-service/` (Executed `.\mvnw.cmd clean verify`)
- **Total Tests:** `50` run, `0` failures, `0` errors, `0` skipped (exit code `0`, `BUILD SUCCESS`)
- **Verified Behaviors (against real PostgreSQL `16.16` via Testcontainers `2.0.5` & ephemeral RS256 test keys):**
  - Flyway `V1__init_admin_schema.sql` migration & Hibernate `ddl-auto=validate`
  - JSONB persistence, partial unique index duplicate protection, terminal re-reporting, FK `ON DELETE RESTRICT`, `@Version` optimistic locking, and concurrent thread race safety
  - All 8 REST endpoints, validation, pagination bounds, deterministic queue ordering, self-moderation block, and `@Transactional` rollback atomicity
  - Fail-closed JWT boundary (`401`/`403`), configurable claim mapping, `X-Correlation-Id` sanitization, Actuator endpoint exposure/sanitization, and OpenAPI JSON/Swagger UI generation
- **Docker Image Verification:** `docker build -t circleup/admin-service:latest .` succeeded; verified non-root `uid=100(appuser) gid=101(appgroup)`, `EXPOSE 8083`, `HEALTHCHECK` readiness probe, and fail-closed startup failure when DB is absent.

### Awaiting External Integration
- Actual CircleUp Identity Service JWT issuer, JWKS endpoint, and role-claim integration
- Live connection to shared/Compose-managed `admin_db` PostgreSQL infrastructure
- Apache APISIX API Gateway routing and end-to-end gateway verification
- Downstream moderation enforcement dispatch to User, Group, Expense, and Media services

---

## 17. Docker Runtime Smoke-Test Verification

An isolated end-to-end Docker runtime smoke test was executed using a disposable PostgreSQL 18.7 container and a temporary RSA-2048 key pair (with the private key kept strictly outside the container).

| Step / Check | Scope / Target | Verified Result |
|---|---|---|
| Fresh Docker image build | `circleup/admin-service:docker-smoke` | Built successfully |
| Isolated Docker network | `circleup-admin-smoke-net` | Created successfully |
| Disposable PostgreSQL 18 container | `admin-smoke-db` | Started and `pg_isready` confirmed accepting connections |
| Temporary RSA-2048 key pair | Host temp dir + container read-only mount | Public key mounted read-only; private key remained outside container |
| Admin Service container | `admin-service-smoke` | Started successfully |
| Container runtime user | `admin-service-smoke` | Ran as non-root user `appuser` |
| Docker container health | `HEALTHCHECK` | `Up (healthy)` |
| PostgreSQL connectivity | `admin-smoke-db` | Connected to PostgreSQL `18.7` |
| Flyway schema migration | `V1__init_admin_schema.sql` | Validated and applied V1 migration (`init admin schema`) |
| Spring Boot runtime | Container port `8083` | Application started successfully on port `8083` |
| Actuator health endpoint | `GET /actuator/health` | Returned HTTP `200` with status `UP` |
| Unauthenticated boundary check | `GET /api/v1/admin/reports` | Returned HTTP `401` with `AUTHENTICATION_REQUIRED` |
| Environment cleanup | Containers, network, temp RSA keys | `admin-service-smoke`, `admin-smoke-db`, `circleup-admin-smoke-net`, and temporary RSA keys removed |

### Verified vs. Pending Integration Scope
- **Verified:** Containerized Java 21 / Spring Boot `4.2.1` startup as non-root `appuser`, PostgreSQL `18.7` connectivity, Flyway `V1` schema migration (`init admin schema`), Docker health check (`Up (healthy)`), `/actuator/health` (`200` `UP`), and fail-closed `401 AUTHENTICATION_REQUIRED` enforcement using a read-only mounted RSA public key.
- **Pending (Not Production-Ready Until Verified):** Actual Identity Service JWT issuer, JWKS, and role-claim integration; Apache APISIX gateway integration; and downstream moderation enforcement across User, Group, Expense, and Media services. Production deployment readiness is not claimed until these external integrations are completed and verified.
