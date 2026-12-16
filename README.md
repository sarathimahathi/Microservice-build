# CircleUp backend microservices

This local Java/Spring Boot project implements Sarathi's **Group, Policy and Location** services and the team's shared **Identity & Access and API Gateway**. Each runs as a separate application. The gateway routes requests; the receiving services independently validate the caller and enforce their own rules.

| App | Default local port | Owns |
|---|---:|---|
| Gateway | 8080 | Public API routes and initial JWT/role checks; no database |
| Identity | 8081 | Registration, login, BCrypt credentials, signed tokens, refresh rotation/logout, account status and audit |
| Group | 8082 | Groups, owner/member roles, invitations, membership and ownership transfer |
| Policy | 8083 | Draft/publish, scoped rule resolution, versions and audit |
| Location | 8084 | Temporary shares and pins, latest-only map data and an authenticated event stream |

## Start on Windows

Install/use JDK 21 (Java 17 or newer is required), Maven 3.9+ and Docker Desktop. Open **PowerShell at this project's root** (the folder with `pom.xml` and `compose.yaml`), not a service's `target` folder:

```powershell
java -version
mvn -version
docker compose version
.\scripts\New-LocalConfig.ps1 -WithDemoAdmin
docker compose up -d --wait postgres
mvn clean verify
```

Run the config command only once. It creates `.env` with local-only random secrets. Keep it out of Git. Docker Compose here starts **PostgreSQL**, with a separate database/user per service. It does not start Java.

Open five PowerShell tabs in the same directory and run one command in each:

```powershell
.\scripts\Start-LocalService.ps1 policy
.\scripts\Start-LocalService.ps1 identity
.\scripts\Start-LocalService.ps1 group
.\scripts\Start-LocalService.ps1 location
.\scripts\Start-LocalService.ps1 gateway
```

A running web service **keeps its PowerShell tab open on purpose**. Open another tab for requests; press Ctrl+C in the server tab to stop that service. Do not run `docker compose down -v` unless you intend to delete this local project's stored data.

## First end-to-end check

Once the services start, open `http://127.0.0.1:8080/actuator/health`. Run the smoke check only against a disposable stack:

```powershell
python .\scripts\smoke-test.py
```

It creates fictional accounts and coordinates and checks requests through the real gateway. For manual testing, use Postman with `http://localhost:8080` and the examples in [API walkthrough](docs/API.md). Production clients never talk directly to internal endpoints. Use `Authorization: Bearer <accessToken>` for protected requests. Don't put tokens in shared screenshots, query strings, or Git.

## Scope and follow-up

- This is a local backend implementation, not a deployed product. It does not include user interfaces, maps, mobile background tracking, media, expenses, events, or calls.
- Location streaming uses authenticated **server-sent events (SSE)** in this build. Send coordinates over REST; subscribe with a client that can set an Authorization header (for example, fetch streaming). The stream rechecks eligibility; neither polling cadence nor the design verifies the plan's 5,000-user or p95 latency targets. See [location-service](location-service/README.md) for details.
- Policy values seeded in a fresh database are **demo defaults**, not approved business or legal rules. Active reads resolve the published scope, and failures do not silently allow protected actions. Group creation starts with its owner; batch minimum-size semantics and assignment of verified organization/region are product decisions.
- Check [group-service](group-service/README.md) for invitation restrictions. This project does not send email/SMS or perform contact verification/account recovery. **Do not use external accounts, real DOBs, or real locations in the demo.** Add verified identity and recovery before deployment.
- Use TLS, managed signing keys and rotation, credential abuse controls and rate limiting, workload identity, production migrations/observability and a privacy sign-off before exposing it. Local service credentials and a shared key are not a production trust design.
- GitHub Actions is provided for build/tests; nothing is deployed on push by this project.
