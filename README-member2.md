# CircleUp — Group Expense, Shared Media & Moderation Platform

CircleUp is a microservices-based group collaboration platform comprising three independent **Spring Boot 4.2.1 (Java 21)** backend services (**Expense Service**, **Media Service**, **Admin/Moderation Service**), an **Apache APISIX** API Gateway, a **React 19 + TypeScript** single-page frontend, and dedicated infrastructure (**PostgreSQL 16**, **Apache Kafka 4.0**, **MinIO**, and **ClamAV**).

> **Independent Local Demo Mode:** Teammate-owned external services (**Identity Service** and **Group Service**) are substituted locally using development-only mock containers ([dev-auth-issuer](dev-mocks/dev-auth-issuer/README.md) and [mock-group-service](dev-mocks/mock-group-service/README.md)) layered via `compose.dev-mocks.yaml`, leaving production configuration fail-closed.

---

## Documentation Index

| Document | Purpose |
| --- | --- |
| [System Architecture](docs/ARCHITECTURE.md) | Microservices overview, Mermaid diagrams, data ownership, Kafka flows, MinIO/ClamAV security, Redis/gRPC/TLS status |
| [Windows PowerShell Setup Guide](docs/SETUP_GUIDE.md) | Step-by-step installation, `.env` variables, RSA dev keys, Docker Compose startup, demo seed reset, troubleshooting |
| [Independent Service Guides](docs/SERVICES.md) | Deep dive into Expense, Media, and Admin/Moderation services, migrations, internal logic, and standalone tests |
| [API & OpenAPI Reference](docs/API_REFERENCE.md) | APISIX gateway routes, Swagger/OpenAPI endpoints, authentication/RBAC rules, sample requests and error codes |
| [Testing & Verification Evidence](docs/TESTING_AND_EVIDENCE.md) | Automated Maven/Vitest/Python test suites, security & failure checks, restart recovery, and rehearsal verification |
| [15–20 Minute Demonstration Script](docs/DEMO_SCRIPT.md) | Timed viva walkthrough with PowerShell commands, demo personas, and step-by-step UI highlights |
| [Viva Technical Q&A](docs/VIVA_QA.md) | Code-backed answers covering outbox, idempotency, splitting, presigned storage, ClamAV, concurrency, and JWT |

---

## Quick Start (Independent Demo Environment)

From `C:\Project\CircleUp\Member2-Integration` in **Windows PowerShell**:

```powershell
# 1. Start PostgreSQL, Kafka, MinIO, ClamAV, backend services, APISIX, dev mocks, and demo-seed
docker compose -f compose.member2.yaml -f compose.dev-mocks.yaml up -d

# 2. Verify all services are healthy
docker compose -f compose.member2.yaml -f compose.dev-mocks.yaml ps

# 3. Start the React frontend (in a separate terminal)
cd member2-frontend
npm run dev
```

- **Frontend URL:** `http://localhost:5173`
- **API Gateway (APISIX):** `http://localhost:9088`
- **Gateway Health Check:** `http://localhost:9088/gateway/health`
- **Demo Accounts:** Select `dev-user-alice`, `dev-user-bob`, `dev-user-carol`, or `dev-user-outsider` on the `/login` page (details in [DEMO_SCRIPT.md](docs/DEMO_SCRIPT.md)).
