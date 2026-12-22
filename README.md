# CircleUp · Identity and Location

This branch uses Keycloak for identity and a Spring Boot service for direct location sharing. No group membership server is required. The React and Android clients use the same member page.

## Start

Install Docker Desktop with Linux containers and Node.js 22. In PowerShell at the project root, run **.\start.ps1**. When switching branches, first stop Vite, run **docker compose down** on the outgoing branch and reinstall the frontend dependencies with **npm.cmd ci** in frontend after checkout. Keep Docker volumes to retain accounts.

| Component | Address |
|---|---|
| React | [CircleUp](http://localhost:5173/) |
| Identity | [Keycloak discovery](http://localhost:8180/realms/circle/.well-known/openid-configuration) |
| Location | [Spring health](http://localhost:8084/actuator/health) |
| APISIX | [Swagger](http://localhost:9080/swagger-ui/index.html) |
| PostgreSQL and Redis | Internal Docker network |

Use localhost for sign-in. Local users asha, ravi and manager have the development password CircleDemo47! on a fresh realm. Use synthetic test data. Never expose this development stack to the public internet.

## Share

1. Sign in as Asha and open a private browser as Ravi. Each page displays that user's Keycloak ID.
2. By default, a point is private. To share directly, verify and exchange IDs with someone you trust. Each person enters the other person's ID and selects the contact. The app cannot verify the contact's name or existence.
3. Choose Live map and a duration to send your coordinates. Viewing a map does not start sharing. The selected recipient can read the sender's point without sharing their own. OpenStreetMap tile requests can reveal the area being viewed.
4. Choose Stop sharing before signing out. A disconnected browser may leave the last point until expiry. The maximum duration is eight hours.

[API and access rules](docs/Guide.md) · [Checks](docs/Verification.md) · [Android](mobile/README.md)

## Backend folders

- [Identity](backend/identity) contains Keycloak realm configuration, default roles and database initialization.
- [API Gateway](backend/api-gateway) contains APISIX configuration and routes on port 9080.
- [Location](backend/location) contains the Spring Boot location API on port 8084.
