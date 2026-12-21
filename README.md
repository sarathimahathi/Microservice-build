# CircleUp · local learning project

Start with [the feature walkthrough](docs/Guide.md) and [test results and operating notes](docs/Verification.md). This project runs on this computer. It has two modes. Demo mode saves sample chats in your browser. Live mode uses Spring Boot and Keycloak. The two modes never exchange records.

## Swagger UI

Open [the shared API explorer](http://localhost:9080/swagger.html) after startup. Use localhost for the exact Keycloak callback. Choose Groups first, click **Authorize**, leave the client secret blank and confirm. Sign in as a local member in the Keycloak popup. Close the authorization dialog and expand **GET /api/groups**. Choose **Try it out** then **Execute**. Copy a returned group ID for Activity, Location or Calls. Sign in again if prompted after changing service or when the access token expires.

This is the live local database. Writes and deletes change real local records. Keep bearer tokens and generated curl commands private. Each service also hosts /swagger-ui/index.html and /v3/api-docs on its direct port. Direct tests bypass APISIX rate limits. The shared page uses the gateway for both the specs and API calls. WebSocket frames and WebRTC media are outside the HTTP API explorer.

Springdoc generates each definition from controller methods. ApiDocs.java declares Keycloak authorization code flow, and application.properties enables PKCE. Only documentation assets, specs and the previously public paths are accessible before authentication. The dedicated circle-swagger public client in infra/circle.json permits only the five local Swagger callbacks. For an older realm, import that client once through the Keycloak admin console if missing. The current PC already has it. A fresh realm imports it automatically.

Run the read-only Swagger browser checks from frontend with **npm.cmd run test:live -- swagger.spec.js**.

## Local Spring services

Keep the frontend on localhost:5173 and APISIX on 9080. These direct service ports bind only to 127.0.0.1 and bypass the gateway rate limits. All four protect business endpoints with JWT validation.

| Service | Health | Gateway paths |
|---|---|---|
| Groups | [8082](http://127.0.0.1:8082/actuator/health) | /api/groups and its children |
| Activity | [8083](http://127.0.0.1:8083/actuator/health) | /api/activity including chat, expenses, events, pins, albums and sockets |
| Location | [8084](http://127.0.0.1:8084/actuator/health) | /api/activity/{id}/locations |
| Calls | [8085](http://127.0.0.1:8085/actuator/health) | /api/activity/{id}/call and /call/incoming |

[Location](backend/location/src/main/java/dev/circle/Locations.java) uses Redis. [Calls](backend/calls/src/main/java/dev/circle/Calls.java) owns its PostgreSQL database. [CallEvents](backend/calls/src/main/java/dev/circle/CallEvents.java) sends room starts via Kafka to [CallHistory](backend/activity/src/main/java/dev/circle/CallHistory.java). See [the walkthrough](docs/Internals.md).

## Start here

**Already installed on this computer?** Open PowerShell in this folder and run `./start.ps1`. It starts Docker Desktop, builds the services, checks that Keycloak and the API endpoints respond, and runs Vite. Leave the terminal open. If your PowerShell policy blocks scripts, use the manual commands below.

Open [Chats](http://localhost:5173) as **asha** and use a private window for **ravi**. The local password is **CircleDemo47!**. Use **manager** for [Admin](http://localhost:5173/admin.html). Sample groups named Weekend plans come from the browser tests.

The commands below require downloads on the first run. Run them only when ready. Use PowerShell from the project folder. Node and Docker Desktop with Linux containers are sufficient. You do not need Spring Initializr, a separate PostgreSQL installer, Redis on Windows or a local Java 21 installation. The four Maven projects are initialized already. Docker builds them with Java 21.

### 1. Try the interface

```powershell
Set-Location frontend
npm.cmd install
npm.cmd run build
npm.cmd run dev
```

Open [Chats](http://localhost:5173) and [Admin](http://localhost:5173/admin.html). Click Goa getaway, send a message, vote on breakfast or use + to split an expense. Use the settings icon to change a demo rule. Changes appear within ten seconds. Demo mode is single-browser only. The sample members are fictional. Browser storage key circle-demo-v1 contains all demo data, including any pin you choose to save. Use test data.

### 2. Run the real services

Start Docker Desktop and wait for its engine to be ready. In another PowerShell window at the project root run

```powershell
docker compose config --quiet
docker compose up --build -d
docker compose ps
docker compose logs --tail 60 groups activity location calls gateway keycloak
```

Wait for all four Java services and Keycloak to finish starting. Building the activity image runs SplitTest. The database volume keeps records across restarts. PostgreSQL runs infra/init.sql only on first initialization. Flyway applies new numbered migrations on each service startup. Keycloak imports the realm on first creation.

Stop the demo Vite process with Ctrl+C. In the frontend directory run

```powershell
npm.cmd run live
```

Use localhost because the redirect URI is registered for localhost. The live script reads frontend/.env.live. Stop Vite and run npm.cmd run dev to return to the browser demo.

### 3. Try two users

1. Open [Chats](http://localhost:5173) as **asha**. All three local test accounts use **CircleDemo47!**.
2. Create a group. Click its title and copy the invitation. Open that link in a private browser window, sign in as **ravi** and choose Join group. Closing the dialog declines without joining.
3. Send a message in either window. The active chat uses WebSocket updates with a ten-second refresh as a fallback. Check both windows. The check marks mean saved, not read receipts.
4. Add a ₹10.01 expense. Expect ₹5.01 and ₹5.00. Add an event with a place, then change Ravi's RSVP. The previous answer should be replaced.
5. Sign in as **manager** in a separate browser profile and open [Admin](http://localhost:5173/admin.html). Disable expenses. The service should reject new expenses immediately after the change. Existing posts stay visible. Try saving rules as Ravi and expect access denied.
6. The owner can remove a member or transfer ownership in Group info. An owner must transfer ownership before leaving. Removal rotates the invitation. Previously viewed information cannot be recalled.

Use only local test credentials. The Keycloak console at http://localhost:8180 uses localadmin / localadmin. This is a development realm with public sample passwords and HTTP. Do not publish it or store sensitive information.

### 4. Stop

Press Ctrl+C in the frontend window. At the project root run `docker compose -f compose.yaml -f monitoring.yaml down`. It preserves the database volume.

## How the code works

Read these files in order.

1. [frontend/src/main.tsx](frontend/src/main.tsx) starts at the bottom with login. The page path chooses App or Admin. App keeps the group list, selected id, draft and active feed in React state. choose switches chats, load refreshes membership and rules, refresh gets messages, send saves a post, submit handles forms and manage changes membership. The JSX draws the navigation, chat list, message bubbles, composer and dialogs. Admin edits capacity and feature switches.
2. [frontend/src/style.css](frontend/src/style.css) defines the desktop grid and mobile layout. Under 760 pixels the list and chat occupy the same space one at a time. The background is a local SVG.
3. [frontend/src/api.ts](frontend/src/api.ts) defines the shared data types and one api function. Demo calls go to localApi. Live login uses Keycloak authorization code flow with PKCE. The adapter refreshes the access token before requests. The browser sends it in the Authorization header. Passwords go to Keycloak.
4. [frontend/vite.config.js](frontend/vite.config.js) forwards /api to APISIX during development. [infra/apisix.yaml](infra/apisix.yaml) routes Groups, Activity, Location and Calls to separate containers and limits requests per source IP. The Vite proxy can make multiple users share that limit. The gateway does not decide group permissions.
5. Each Application.java boots a separate Java process. Spring Security checks signed bearer tokens against Keycloak keys, issuer and audience. Health and Prometheus endpoints are internal. A WebSocket connection needs a one-use ticket before receiving updates. [infra/circle.json](infra/circle.json) declares the web client, audience, roles and local users.
6. [Groups.java](backend/groups/src/main/java/dev/circle/Groups.java) uses JdbcClient and parameterized SQL. GET /api/groups lists the caller's groups. POST creates a group and enrolls its owner in one transaction. Joining locks the group row while checking capacity. A UUID invite acts as a reusable link. PUT /api/groups/rules requires the circle-admin role. Reducing capacity blocks future joins and leaves existing members in place.
7. [Activity.java](backend/activity/src/main/java/dev/circle/Activity.java) forwards the user's token to Groups to check membership before reading or writing. GET /api/activity/{id} returns the latest 100 posts, votes and online IDs. Redis stores temporary presence for 15 seconds. POST validates the kind and checks feature rules. Text, pins, events and expenses share one table. A vote is unique per event and user. A pin is a permanent chat record and opens an external map when clicked.
8. [Ledger.java](backend/activity/src/main/java/dev/circle/Ledger.java) handles exact paise, percentage splits, netting and payment confirmation. Old expense messages created before the ledger are display-only.
9. Each service has a pom.xml listing dependencies, application.properties for connections and, for services using SQL, src/main/resources/db/migration. [compose.yaml](compose.yaml) connects all four services, Redis, APISIX, Keycloak and one PostgreSQL server with separate databases and logins. [backend/Dockerfile](backend/Dockerfile) compiles the selected service with Maven and copies the resulting executable JAR to a Java runtime image.

## Troubleshooting

- Docker pipe missing means the Docker engine is stopped or unavailable. Check Docker Desktop before running Compose.
- The local Maven JAVA_HOME points at a missing folder on this PC. Docker avoids that issue. For optional host tests only, set `$env:JAVA_HOME='C:\Program Files\Java\jdk-25.0.5.1'` in one PowerShell window and run `mvn.cmd -f backend/activity/pom.xml test`. The compiler targets Java 21.
- For a gateway error inspect `docker compose logs gateway groups activity location calls`. For sign-in errors check Keycloak logs, port 8180 and the exact browser address. For a 403 check membership, role and feature flags.
- A production frontend would need its own reverse proxy for /api. Vite's development proxy is only active during npm run dev.

## Scope and evidence

All four Java images built with Java 21. Flyway applied the migrations. SplitTest passed, and npm run build completed. The live Edge tests verified login, group creation and invitation, messaging at desktop and phone widths, an exact two-person expense split, event RSVP and the admin permission boundary. The mobile check uses a browser viewport. Run `npm.cmd run test:live` in frontend with the live server running to repeat these tests. Each run creates a local sample group. Use only with the supplied test realm.

See [Verification](docs/Verification.md) for the limits of the current local build. Use the live server for all new features. The offline browser demo shows only the original chat, equal splits, pin and RSVP examples.
