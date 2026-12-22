# CircleUp · Identity and API Gateway

This branch demonstrates sign-in, account details and sign-out in the existing React interface. Keycloak is the identity service and PostgreSQL stores its realm. APISIX serves [realm discovery](http://localhost:9080/realms/circle/.well-known/openid-configuration) on port 9080.

## Start locally

Use Node.js 22 and Docker Desktop with Linux containers. When switching branches stop Vite and run **docker compose down** on the outgoing branch first. Keep volumes to preserve accounts. Install dependencies using **npm.cmd ci** from frontend and run **.\start.ps1** from the project root.

Open [CircleUp](http://localhost:5173/) and sign in as asha or ravi with the seeded development password CircleDemo47! on a fresh realm. Use only on this computer. Sign out to return to Keycloak. [Identity discovery](http://localhost:8180/realms/circle/.well-known/openid-configuration) lists the OpenID Connect endpoints.

The [identity configuration](backend/identity/circle.json) imports on a fresh database. An existing realm keeps its users and prior client configuration. [Login code](frontend/src/api.ts) uses the circle-web public client with S256 PKCE. The [account screen](frontend/src/main.tsx) displays the authenticated name, email if provided and Keycloak subject ID.

See [the sign-in walkthrough](docs/Guide.md), [test instructions](docs/Verification.md) and [Android setup](mobile/README.md).

## Backend folders

- [Identity](backend/identity) contains Keycloak realm configuration, default roles and database initialization.
- [API Gateway](backend/api-gateway) contains APISIX configuration and routes on port 9080.
