# CircleUp implementation walkthrough

Run `.\start.ps1` from the project root in PowerShell. Docker Desktop and Node.js 22 are prerequisites. Use [CircleUp](http://localhost:5173), [Admin](http://localhost:5173/admin.html) and [Swagger](http://localhost:9080/swagger.html). The demo accounts and password are in [README](../README.md).

## 1. Startup

[Compose](../compose.yaml) starts PostgreSQL, Redis, Kafka, Keycloak, two Spring Boot applications and APISIX. The short-lived roles, location-db and kafka-init containers should exit with code zero. The roles script updates existing realms because importing a realm at startup only initializes an absent realm. Flyway applies new SQL migrations to the two application databases. The Keycloak database remains separate. PostgreSQL 5432, Kafka 9092 and Redis 6379 are internal Docker addresses.

## 2. Sign in and edit a profile

1. [api.ts](../frontend/src/api.ts) starts the authorization code flow with PKCE. Keycloak on port 8180 handles registration, passwords and login. The web and Swagger clients use separate client IDs.
2. Keycloak signs the access token with its private key. Only public verification keys are read by Spring from the realm's certs endpoint. The browser sends the access token as a Bearer header. The frontend never receives the private key.
3. Vite forwards /api and /ws to APISIX on 9080. [apisix.yaml](../backend/api-gateway/apisix.yaml) sets a request ID, allows local CORS origins and limits each REST route to 300 requests per minute per source IP. APISIX forward-auth sends the Authorization header to Groups on 8082 at GET /api/groups/authorize before proxying REST requests.
4. Spring Security checks the signature, issuer, timestamps and circle-api audience using application.properties. [Policy.java](../backend/group/src/main/java/dev/circle/Policy.java) checks expiry, member or admin role and the blocked flag. Invalid credentials return 401. A suspended account gets 403 even when its JWT is still current. The target Spring service verifies the token again. Direct localhost service ports are for development and bypass gateway rate limits.
5. New users get 428 until they POST a date of birth to /api/groups/profile. Keycloak owns credentials. Groups stores the application profile and checks age. Click your name to PUT a display name. Changing it also updates member labels. An admin manages verified phone information and suspension.

## 3. Follow a group change

In Swagger choose Groups, authorize as asha and POST /api/groups with `{"name":"Weekend"}`. Copy the id. PUT /api/groups/{id} with a new name to rename it. In Group info copy the invitation or send an inbox invitation to ravi@example.test. This delivers inside CircleUp. No external SMS or email provider is configured.

[Groups.java](../backend/group/src/main/java/dev/circle/Groups.java) checks membership and ownership. Joining locks the group row before checking age and available seats. A member can leave. The owner transfers ownership first. Removal rotates the invitation code. Each new membership gets a new UUID.

[V3](../backend/group/src/main/resources/db/migration/V3__events.sql) uses PostgreSQL triggers to insert outbox rows in the same transaction as profile, group, invitation or membership changes. Invitation answers are recorded explicitly in Groups.java. [Outbox.java](../backend/group/src/main/java/dev/circle/Outbox.java) checks pending rows every half second, publishes to circle-domain and marks them sent after acknowledgement. A retry may deliver a duplicate. Location can safely repeat a deletion.

## 4. Follow a location update

1. Open the group in two separate browser sessions. Join as ravi and grant geolocation permission. In Live map select 15 min or Pin once for 15 min.
2. [Tools.tsx](../frontend/src/Tools.tsx) requests a ticket via POST /api/location/{id}/ticket. Location on 8084 asks Groups to check membership, minimum size and policy. [LocationSocket.java](../backend/location/src/main/java/dev/circle/LocationSocket.java) accepts the ticket once within 20 seconds via the WebSocket protocol header at /ws/location. Tickets and connections belong to one Location instance.
3. [Locations.java](../backend/location/src/main/java/dev/circle/Locations.java) accepts PUT /api/location/{id} with lat, lng and until in Unix milliseconds up to eight hours ahead. Live coordinates expire in Redis. PostgreSQL holds session metadata. POST /api/location/{id}/pins stores one fixed point per membership until expiry or deletion.
4. Authorized sockets receive a changed message. The browser fetches the current map with its JWT and renders it with MapLibre. A ten-second refresh covers missed updates. The external OpenStreetMap tile server receives tile requests when viewing a map.
5. DELETE /api/location/{id} stops tracking. DELETE /api/location/{id}/pins clears the fixed point. Reads discard expired or former memberships. A scheduled cleanup runs every second. Kafka events revoke removed members, suspended accounts and disabled groups.

## 5. Verify

Docker builds run JUnit through Maven. With the app running, execute the following from the repository root.

```powershell
docker compose ps -a
Set-Location frontend
npm.cmd run build
npm.cmd run test:live -- --workers=1
```

The browser suite uses Edge and the local Docker CLI. It creates sample groups, scoped policies and a suspended test account. Use the development stack only. The timing assertion measures a local REST write to a socket notification, with a three-second test threshold. It does not measure GPS acquisition, tile download or production latency.

This setup uses local HTTP and demo credentials. Do not publish it as a production deployment.
