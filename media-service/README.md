# CircleUp Media Service

Spring Boot 4.2.1 (Java 21) microservice responsible for **presigned MinIO photo uploads, ClamAV malware scanning (`zINSTREAM`), image format/dimension validation, multi-size thumbnail generation, group galleries, original downloads, group storage quota tracking, group-wise photo albums, and Kafka moderation takedown enforcement**.

---

## 1. Docker Image & Tag Convention

- **Image Name:** `circleup/media-service`
- **Configurable Compose Tag (`../compose.member2.yaml`):** `circleup/media-service:${MEDIA_IMAGE_TAG:-${IMAGE_TAG:-local}}`
- **Default Tag:** `circleup/media-service:local`
- **Base / Runtime:** Multi-stage `eclipse-temurin:21-jdk-noble` -> `eclipse-temurin:21-jre-noble`, running as non-root `appuser:appgroup` (`uid=999`).
- **Build Context Exclusions:** Configured in [.dockerignore](.dockerignore) (excludes `.env`, `.env.*`, `.git`, `target/`, IDE metadata, logs, and helper scripts).

---

## 2. Docker Build & Standalone Run Instructions

Run commands from `media-service/`:

### Build Image
```powershell
docker build -t circleup/media-service:local .
```

### Verify Non-Root Runtime User
```powershell
docker image inspect circleup/media-service:local --format "User={{.Config.User}} ExposedPorts={{.Config.ExposedPorts}}"
```

### Run Standalone Container
Ensure PostgreSQL (`media_db`), MinIO, and ClamAV are reachable before starting standalone Media Service.

Option A — using a local `.env` copied from [.env.example](.env.example):
```powershell
docker run -d --name media-service -p 8082:8082 `
  --env-file .env `
  circleup/media-service:local
```

Option B — explicit PowerShell parameters (against host services):
```powershell
$env:DB_PASSWORD = "<your-postgres-password>"
$env:MINIO_ACCESS_KEY = "<your-minio-access-key>"
$env:MINIO_SECRET_KEY = "<your-minio-secret-key>"

docker run -d --name media-service -p 8082:8082 `
  -e SERVER_PORT=8082 `
  -e DB_HOST=host.docker.internal `
  -e DB_PORT=5432 `
  -e DB_NAME=media_db `
  -e DB_USERNAME=postgres `
  -e DB_PASSWORD `
  -e MINIO_ENDPOINT=http://host.docker.internal:9000 `
  -e MINIO_PUBLIC_ENDPOINT=http://localhost:9000 `
  -e MINIO_ACCESS_KEY `
  -e MINIO_SECRET_KEY `
  -e CLAMAV_HOST=host.docker.internal `
  -e CLAMAV_PORT=3310 `
  -e JWT_PUBLIC_KEY_LOCATION=file:/app/keys/jwt-public.pem `
  -v "${PWD}\..\infra\keys\dev-jwt-public.pem:/app/keys/jwt-public.pem:ro" `
  -e MEDIA_OUTBOX_PUBLISHER_ENABLED=false `
  -e MEDIA_MODERATION_CONSUMER_ENABLED=false `
  circleup/media-service:local
```

> **Fail-Closed Defaults:** Without `JWT_ISSUER_URI`, `JWT_JWK_SET_URI`, or `JWT_PUBLIC_KEY_LOCATION`, protected endpoints reject requests with `401 Unauthorized`. Without verified `GROUP_SERVICE_AUTHZ_ENABLED=true` and `GROUP_SERVICE_AUTHZ_CONTRACT_VERIFIED=true`, group-scoped endpoints fail closed with `503 Service Unavailable`.

---

## 3. Runtime Environment Variables

| Variable | Default (`application.properties`) | Required | Purpose |
| --- | --- | --- | --- |
| `SERVER_PORT` | `8082` | No | HTTP listening port. |
| `DB_HOST` | `localhost` | No | PostgreSQL host (`postgres` inside Docker Compose). |
| `DB_PORT` | `5432` | No | PostgreSQL port. |
| `DB_NAME` | `media_db` | No | Owned PostgreSQL database (`V1`–`V3` Flyway migrations). |
| `DB_USERNAME` | *(none)* | **Yes** | PostgreSQL username. |
| `DB_PASSWORD` | *(none)* | **Yes** | PostgreSQL password. |
| `MINIO_ENDPOINT` | `http://localhost:9000` | No | Internal S3/MinIO endpoint (`http://minio:9000` in Compose). |
| `MINIO_PUBLIC_ENDPOINT` | *(empty)* | Conditional | Browser-facing presigned upload/download base URL (`http://localhost:9000` in Compose). |
| `MINIO_REGION` | `us-east-1` | No | S3 signing region. |
| `MINIO_ACCESS_KEY` | *(none)* | **Yes** | MinIO access key. |
| `MINIO_SECRET_KEY` | *(none)* | **Yes** | MinIO secret key. |
| `MINIO_BUCKET` | `circleup-media` | No | Private bucket initialized/checked on startup. |
| `MINIO_PRESIGNED_URL_EXPIRY_SECONDS` | `300` | No | Presigned POST/GET TTL in seconds. |
| `CLAMAV_HOST` | `localhost` | No | ClamAV daemon host (`clamav` in Compose). |
| `CLAMAV_PORT` | `3310` | No | ClamAV TCP `zINSTREAM` port. |
| `KAFKA_BOOTSTRAP_SERVERS` | *(empty)* | Conditional | Kafka broker (`kafka:9092` in Compose) when outbox/consumer enabled. |
| `MEDIA_OUTBOX_PUBLISHER_ENABLED` | `false` | No | Enables publishing `MEDIA_READY`, `MEDIA_REJECTED`, `MEDIA_DELETED` to `circleup.media.lifecycle.v1`. |
| `MEDIA_MODERATION_CONSUMER_ENABLED` | `false` | No | Enables consuming `ADMIN_ENFORCEMENT_REQUESTED` from `circleup.admin.enforcement.v1`. |
| `JWT_ISSUER_URI` / `JWT_JWK_SET_URI` / `JWT_PUBLIC_KEY_LOCATION` | *(empty)* | Conditional | RS256 JWT signature verification contract. |
| `JWT_EXPECTED_ISSUER` / `JWT_EXPECTED_AUDIENCE` | *(empty)* | No | Optional strict `iss` and `aud` validation. |
| `JWT_ROLES_CLAIM` / `JWT_ROLE_PREFIX` | `roles` / `ROLE_` | No | Role claim mapping for Actuator/Admin authorities. |
| `OPENAPI_PUBLIC_ACCESS` | `false` | No | Keeps `/v3/api-docs` and `/swagger-ui/**` authenticated by default. |
| `GROUP_SERVICE_AUTHZ_ENABLED` / `GROUP_SERVICE_AUTHZ_CONTRACT_VERIFIED` | `false` / `false` | Conditional | Group Service authorization flags (overridden in `compose.dev-mocks.yaml`). |
| `MEDIA_GRPC_ENABLED` | `false` | No | Enables the internal `MediaModerationApi` gRPC server (`true` / `false`). |
| `MEDIA_GRPC_PORT` | `9095` | No | Internal Netty gRPC server listening port (`MediaGrpcServerLifecycle`). |

---

## 4. Ports, Health & OpenAPI Endpoints

With default `SERVER_PORT=8082`:
- **Service HTTP Port:** `8082`
- **Actuator Health:** `http://localhost:8082/actuator/health`
- **Actuator Liveness Probe:** `http://localhost:8082/actuator/health/liveness`
- **Actuator Readiness Probe (Docker `HEALTHCHECK`):** `http://localhost:8082/actuator/health/readiness`
- **Actuator Info (`ROLE_ADMIN` JWT):** `http://localhost:8082/actuator/info`
- **OpenAPI JSON (authenticated by default):** `http://localhost:8082/v3/api-docs`
- **Swagger UI (authenticated by default):** `http://localhost:8082/swagger-ui.html`

---

## 5. Supported Image Formats & Validation Constraints
- **Accepted Formats:** `JPEG` (`image/jpeg`, `.jpg`/`.jpeg`), `PNG` (`image/png`, `.png`), and **single-frame static `GIF`** (`image/gif`, `.gif`).
- **Limits:** Maximum `10 MB` (`10,485,760` bytes), dimensions `1x1` to `4096x4096`, `MAX_GIF_FRAMES = 1` (animated GIFs are rejected with `ANIMATED_IMAGE_NOT_SUPPORTED`; WebP/AVIF/SVG/BMP/TIFF are rejected).

---

## 6. Internal Moderation gRPC Server (`MediaModerationApi`)

- **Proto Contract:** `src/main/proto/media_moderation_v1.proto` (`circleup.media.moderation.v1.MediaModerationApi`)
- **Internal Port:** `9095` (`MEDIA_GRPC_PORT`), enabled via `MEDIA_GRPC_ENABLED=true` (internal Docker network only; never exposed on APISIX).
- **RPCs:**
  - `GetMediaModerationView`: returns metadata, moderation status, ClamAV scan status, and ready thumbnail variants (`SMALL`/`MEDIUM`/`LARGE`) with zero raw image bytes or storage keys (`ROLE_ADMIN` / `ROLE_MODERATOR`).
  - `ApplyMediaModerationAction`: delegates `REMOVE_MEDIA` takedowns to `ModerationEnforcementService`, using `processed_moderation_events` for idempotent replay, releasing group quota, clearing album references, emitting `MEDIA_DELETED` outbox, and deleting MinIO objects post-commit.
- **Security:** Independently validates RS256 Bearer JWT (`JwtDecoder`), `ROLE_ADMIN`/`ROLE_MODERATOR`, and optional `X-Caller-Service` + `X-Internal-Service-Token` (`GRPC_INTERNAL_SHARED_SECRET`).
