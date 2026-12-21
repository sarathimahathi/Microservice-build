# CircleUp from the inside

A guided reading of the local Windows build, 18 December 2026. Start with one text message. Then follow a login, a live update and a call. All paths below are relative to the project root unless linked. Use Ctrl+P in VS Code to open a file and Ctrl+G for a line number. Method names remain useful when lines move.

[Run it](#1-run-it) · [Ports](#2-ports) · [Gateway](#3-gateway) · [Login](#4-login) · [Send](#5-send) · [Delivery](#6-delivery) · [API](#7-api) · [Features](#8-features) · [Files](#9-files) · [Practice](#10-practice)

## 1. Run it

There are **four independently built Spring Boot applications**, Groups, Activity, Location and Calls. Each has its own Maven project, port and process. Location uses Redis. The other three own separate PostgreSQL databases. Photos, group events and expenses stay together in Activity. The admin screen uses Groups. Keycloak is an identity server. APISIX is the API gateway. Docker runs these and the supporting infrastructure. React runs on Windows through Vite.

```text
Android WebView ─ USB TCP ─┐
Desktop browser ───────────┴─ localhost:5173 (Vite, React files)
                               └─ /api/* → 127.0.0.1:9080 APISIX
                                            ├─ /api/groups…   → groups:8082 → postgres/groups
                                            ├─ /api/activity… → activity:8083 → postgres/activity
                                                                  ├─ HTTP → groups:8082
                                                                  ├─ Redis, Kafka, SeaweedFS
                                                                  └─ Call history from Kafka
                                            ├─ …/locations → location:8084 → Redis
                                            └─ …/call… → calls:8085 → LiveKit + postgres/calls
Browser ↔ localhost:8180 Keycloak → postgres/identity
Browser ↔ localhost:7880 LiveKit signaling + separate WebRTC media
Grafana → Prometheus → Groups and Activity metrics
```

### First run on Windows

1. On a fresh PC install [Docker Desktop](https://docs.docker.com/desktop/setup/install/windows-install/) with Linux containers and [Node.js LTS](https://nodejs.org/en/download) with npm. Start Docker Desktop. Android Studio with SDK platform tools is needed for USB and building an APK. The web stack runs without a phone.
2. Open PowerShell in the folder containing [compose.yaml](../compose.yaml). Check each command below. Both Client and Server should appear for Docker.
3. Use the existing projects. Spring Initializr generates a new skeleton. Here the four `pom.xml` files and Java sources already exist. Docker supplies Java 21 and Maven during the build. No separate Windows install of PostgreSQL, APISIX, NGINX, Keycloak, Kafka or Redis is necessary.
4. Run the startup script once and keep that terminal open. Use another PowerShell window for the exercises.

```powershell
Set-Location 'C:\Users\ASUS\Desktop\test whatsapp build'
docker version
docker compose version
node --version
npm.cmd --version
.\start.ps1
```

Open [member web](http://localhost:5173/) or [admin](http://localhost:5173/admin.html). Use the local accounts in [README](../README.md). Try Asha in a normal window and Ravi in a private window to keep their Keycloak sessions separate. Use manager for admin. Use **localhost** in the browser because the redirect and origin settings use that exact name. Keep the seeded credentials and HTTP endpoints on this machine.

### What the script does

[Start script](../start.ps1) starts Docker Desktop and runs the first command below. To do the work manually use these commands **instead of** running the script. Wait for the services before signing in.

```powershell
docker compose -f compose.yaml -f monitoring.yaml up --build -d
docker compose -f compose.yaml -f monitoring.yaml ps -a
Set-Location frontend
npm.cmd ci
npm.cmd run live
```

- The Docker CLI asks the running Engine to create networks, volumes and containers. An image is a packaged filesystem and startup instructions. A container is a running or stopped instance. Compose combines the two YAML files. `--build` builds the Java images, `-d` leaves the containers running in the background. Prebuilt images are downloaded when needed. See [Docker architecture](https://docs.docker.com/get-started/docker-overview/).
- [Dockerfile](../backend/Dockerfile) runs once per service, including `SERVICE=groups` and `SERVICE=activity`. The builder uses Maven to package the chosen source and run its tests. The runtime stage needs the JRE and packaged JAR. User 10001 runs `java -jar`. Spring Boot starts its embedded HTTP server and discovers annotated classes.
- PostgreSQL runs [init.sql](../infra/init.sql) on first initialization of an empty database volume. Each application connects using its own login. Flyway checks schema history and applies missing migrations in version order. Add a V3 migration for a new change. Editing V1 after it has already run can produce a checksum error. Keycloak imports [circle.json](../infra/circle.json) on first creation of the realm. Restarting with a changed import normally skips an existing realm.
- `kafka-init` prepares ownership of the events volume and exits. Exit code 0 is expected. `depends_on` with `service_started` orders launches, while `service_healthy` waits for a health check. The script polls Keycloak for 200 and four health endpoints for 200 and four protected paths for 401. This tests reachability and authentication filters.
- The script installs frontend dependencies when Vite is missing. If 5173 is already busy it leaves that listener alone. `npm.cmd run dev` uses browser demo data. `npm.cmd run live` loads [.env.live](../frontend/.env.live) and calls the backend. If there is no login or API traffic, check this first.
- Stop Vite with Ctrl+C in its terminal. In the **root** run `docker compose -f compose.yaml -f monitoring.yaml down`. Keep the named volumes `db`, `events` and `photos`. Avoid `down -v` because it deletes them. Redis here is temporary.

## 2. Ports

Read `127.0.0.1:8180:8080` as “accept connections on this PC's loopback port 8180 and forward to port 8080 inside that container.” Each container has a different network address. Docker DNS resolves the Compose service name. This is why `groups:8082`, `activity:8083` and `keycloak:8080` can coexist. Inside Activity, `localhost` means Activity itself. See [Compose networking](https://docs.docker.com/compose/how-tos/networking/).

| Component | Windows port | Docker destination | Who connects and why |
|---|---|---|---|
| Vite | 5173 TCP | Host process | Browser and WebView load both portals and send relative API requests |
| gateway | 9080 TCP | gateway:9080 | Vite forwards HTTP and socket upgrades to APISIX |
| keycloak | 8180 TCP | keycloak:8080 | Browser login, Spring fetches public keys internally |
| groups | 8082 TCP | groups:8082 | APISIX, Activity, Calls, Location and Prometheus |
| activity | 8083 TCP | activity:8083 | APISIX and Prometheus |
| location | 8084 TCP | location:8084 | Live coordinates |
| calls | 8085 TCP | calls:8085 | Rooms and tokens |
| postgres | internal only | postgres:5432 | JDBC connections to groups, activity, calls and identity databases |
| redis | internal only | redis:6379 | Activity presence and tickets, Location live coordinates |
| kafka | internal only | kafka:9092, 9093 | Activity, Calls and Location use 9092. Single broker KRaft controller uses 9093 |
| kafka-init | none | one-shot process | Prepares volume permissions |
| objects | internal only | objects:8333 | Activity accesses the S3 interface of SeaweedFS |
| livekit | 7880 TCP | livekit:7880 | Client signaling and server room-management HTTP |
| livekit | 7881 TCP, 7882 UDP, 3478 UDP | same port numbers | WebRTC TCP fallback, UDP media and TURN relay respectively |
| prometheus | 9090 TCP | prometheus:9090 | Metrics queries and [target status](http://localhost:9090/targets) |
| grafana | 3000 TCP | grafana:3000 | [Dashboard](http://localhost:3000/d/circleup/circleup-services) |
| k6 | none | test profile | Runs HTTP checks on demand and exits |

SeaweedFS also runs internal components including its master on 9333, master gRPC on 19333, volume server on 8080 and filer on 8888. CircleUp uses 8333. Docker's list of image-exposed ports can be longer than the list of published Windows ports.

**Do I connect each port separately?** Open 5173. The frontend code makes the login and call connections. Vite and Docker handle the API routing. For a database shell run `docker compose exec postgres psql -U groups -d groups` and enter `\dt` to list tables and `\q` to leave. This avoids publishing a database port. To see published ports use `docker compose port keycloak 8080`. For a direct health check open http://127.0.0.1:8082/actuator/health and repeat with 8083, 8084 and 8085. Direct calls bypass gateway limits and still require JWTs on protected endpoints.

## 3. Gateway

**APISIX is the gateway software.** The Compose service called `gateway` runs `apache/apisix:3.12.0-debian`. There is no separate NGINX service and no Spring Cloud Gateway project. Vite's development proxy lets the UI use relative paths. APISIX chooses the Spring destination and enforces request limits.

Compose mounts two files into `/usr/local/apisix/conf/` with `:ro` so the container reads them without editing the originals. YAML is a human-readable configuration format. Indentation groups fields, `-` starts a list item and `[ ]` holds a short list. APISIX supplies the executable routing code. These files supply its settings.

| [config.yaml](../infra/config.yaml) | Meaning |
|---|---|
| 1 `deployment` | Start deployment settings |
| 2 `role: data_plane` | This instance handles traffic |
| 3 `role_data_plane` | Settings for that role |
| 4 `config_provider: yaml` | Read standalone route definitions from YAML. No etcd service in Compose |

| [apisix.yaml](../infra/apisix.yaml) lines | Effect |
|---|---|
| 1, 2, 15 | `routes` contains four entries. IDs 1 and 2 handle Groups and Activity. Routes 3 and 4 have priority 10. Their URI patterns match locations and call paths before the generic Activity route |
| 3, 17 | `uris` matches the base path and its children. No rewrite is configured |
| 16 | `enable_websocket: true` permits upgrading the Activity connection |
| 4–5, 18–19 | `plugins` enables `limit-count` on each route |
| 6–7, 20–21 | Count 300 requests per 60-second window |
| 8, 22 | `remote_addr` keys the limit by the address APISIX sees. Vite can make several users share that address |
| 9, 23 | `local` stores counts on this gateway instance |
| 10, 24 | Return HTTP 429 when the limit is exceeded |
| 11–14, 25–28 | `upstream` identifies the destination pool. `roundrobin` selects among nodes. Each has one server with weight 1 |
| `#END` | Standalone file completion marker. Keep it at the end |

There is no JWT validation plugin in these routes. APISIX passes the Authorization header on. All four Spring services verify it independently. For configuration details see [APISIX standalone mode](https://apisix.apache.org/docs/apisix/3.12/deployment-modes/) and [limit-count](https://apisix.apache.org/docs/apisix/3.12/plugins/limit-count/).

## 4. Login

Open [api.ts](../frontend/src/api.ts) around lines 50–68 and [the realm import](../infra/circle.json). A realm is the Keycloak namespace containing users, roles, clients and signing keys. The client `circle-web` represents the UI. The expected API audience is `circle-api`. The two names have different jobs.

1. `login()` calls `auth.init` with `login-required`. The browser adapter generates a temporary random verifier and derives an S256 challenge. It redirects the browser to Keycloak's authorization endpoint with that challenge, client ID and redirect address.
2. The user signs in on Keycloak's page. Keycloak redirects to the registered localhost URL with a short-lived authorization code. React does not collect the password. Direct password grants are disabled.
3. The adapter exchanges the code and original verifier at the token endpoint. Keycloak checks the verifier against the challenge. This is authorization code flow with PKCE. A public browser client cannot keep a client secret.
4. The adapter holds tokens in memory. The **access token** goes to the API. The **ID token** describes the login to the client. The **refresh token** goes to Keycloak when the adapter needs a fresh access token. `auth.updateToken(30)` refreshes when validity is low, roughly under 30 seconds. It does not refresh every 30 seconds. See [Keycloak JavaScript adapter](https://www.keycloak.org/securing-apps/javascript-adapter).
5. `auth.subject` becomes the UI user ID. `preferred_username` is displayed. `api<T>()` at line 103 sets `Authorization: Bearer …` on JSON requests. `media()` does the same for file transfers. `startBackground()` can also pass the current access token to the Android native task. That copy can expire. `logout()` returns through Keycloak to the app.

All four paths below follow `http://localhost:8180/realms/circle/protocol/openid-connect`. Inspect [discovery metadata](http://localhost:8180/realms/circle/.well-known/openid-configuration) for the full URLs. See [Keycloak endpoints](https://www.keycloak.org/securing-apps/oidc-layers).

| Path | Caller | Purpose |
|---|---|---|
| `/auth` | Browser GET | Begin sign-in |
| `/token` | Adapter POST | Exchange code or refresh |
| `/certs` | Spring GET via internal hostname | Fetch JSON Web Key Set (JWKS) |
| `/logout` | Browser via adapter | End the login session |

### What a signature proves

Imagine a simplified access token. The three sections are base64url-encoded and separated by dots. The values below are teaching examples, with timestamps omitted. No working token is included.

```text
header    {"alg":"RS256","kid":"example-key"}
payload   {"iss":"http://localhost:8180/realms/circle","aud":"circle-api",
           "sub":"user-uuid","preferred_username":"asha","roles":[]}
signature RSA signature over encodedHeader + "." + encodedPayload
```

- **Private key** belongs to the Keycloak realm. Keycloak signs the access token. You do not generate a key pair in React or put the private key in Spring. The realm import configures the realm. Treat Keycloak storage and its backups as sensitive.
- **Public key** is published in the realm's JWKS. A verifier uses `kid` to select the matching signing key and verifies the signature against the transmitted header and payload. A changed role breaks the signature. The public key cannot sign a replacement. The local key list showed a signing key marked `sig / RSA / RS256` and a separate encryption key. That check inspected public metadata only.
- Signed JWT contents are readable. The signature protects integrity. Anyone holding a usable bearer token can present it. Keep it out of URLs, chat, logs and online decoders. This local HTTP setup provides no end-to-end encryption for messages. Use HTTPS for a network deployment.
- [Groups settings](../backend/groups/src/main/resources/application.properties) and [Activity settings](../backend/activity/src/main/resources/application.properties) distinguish `issuer-uri=http://localhost:8180/realms/circle` from `jwk-set-uri=http://keycloak:8080/realms/circle/protocol/openid-connect/certs`. The first matches the exact `iss` string. The second is the reachable Docker address for keys. Both refer to one realm.
- Spring's resource server checks signature, issuer, audience `circle-api` and time claims such as `exp` and `nbf`. Public keys can be cached and refreshed on key rotation. A successful API call need not send the token back to Keycloak. See [Spring JWT verification](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html).
- In all four `Application.java` files, `STATELESS` means each protected HTTP request needs its own credentials. CSRF is disabled for this bearer-token API. The Keycloak login session is separate. Spring places the verified JWT in `@AuthenticationPrincipal Jwt user`. `user.getSubject()` supplies the identity. `Policy.admin` checks the mapped `roles` claim for `circle-admin`. A valid member can still get 403 on admin actions.

## 5. Send

Suppose Asha and Ravi already belong to one group. Replace `{id}` with its real UUID from `GET /api/groups`. The invite code, member ID, numeric post ID and group ID are different values.

```http
POST /api/activity/{id} HTTP/1.1
Host: localhost:5173
Authorization: Bearer <access-token>
Content-Type: application/json

{"kind":"text","body":"Hello Ravi","detail":""}
```

1. **React.** [main.tsx](../frontend/src/main.tsx) `submit` reads the form. `send` around line 201 calls `await api("activity/" + id, "POST", message)`. [api.ts](../frontend/src/api.ts) prepends `/api/`, checks token lifetime, serializes the object with `JSON.stringify` and calls `fetch`. In demo mode `localApi` returns early and everything below is skipped.
2. **Vite.** The browser sees the same origin on 5173. [vite.config.js](../frontend/vite.config.js) proxies `/api` to 9080. You normally see 5173 in DevTools. The next hop is server-side.
3. **APISIX.** Route 2 matches. It checks the counter and sends the same method, path, body and bearer header to `http://activity:8083/api/activity/{id}`.
4. **Spring Security.** [Activity Application](../backend/activity/src/main/java/dev/circle/Application.java) validates the JWT before running the controller. Missing credentials yield 401. [Activity.java](../backend/activity/src/main/java/dev/circle/Activity.java) combines class-level `@RequestMapping("/api/activity/{id}")` with method-level `@PostMapping`. Spring converts the path into `UUID id` and JSON into the `Input` record.
5. **Membership.** `check` around line 37 builds `GET http://groups:8082/api/groups/{id}`, using `h.setBearerAuth(user.getTokenValue())`. This internal HTTP call goes directly to Groups. Groups verifies the same JWT and [Groups.java](../backend/groups/src/main/java/dev/circle/Groups.java) loads authorized membership and rules. Activity maps Groups client errors to 403 and also checks the minimum size. Activity has no need to query the Groups database. Losing Groups can therefore prevent chat access.
6. **Business rules.** `send` around line 66 rejects blank bodies, over 2,000 characters, missing kind, missing detail or detail over 100 characters. Text needs an empty detail string. Other kinds take their own branch. The server derives author and name from the JWT. Typing someone else's ID into the body cannot select the author.
7. **Storage.** `post` executes `insert into posts(gid,author,name,kind,body,detail) values (?,?,?,?,?,?) returning id`. `.params(...)` binds values separately from SQL. `signal` inserts the group and event type into `outbox`. For this send, `@Transactional` commits both inserts together or rolls them back on a runtime failure. It does not create a transaction across Groups, Redis and Kafka.
8. **Response.** The controller returns `void`, normally HTTP 200 with an empty body. The response travels through APISIX and Vite back to React. The helper returns `undefined` for an empty response. `send` checks whether the user switched groups, clears the composer and calls `refresh(id)`.
9. **Read.** `GET /api/activity/{id}` runs `feed`. It checks access again, sets a Redis presence key for 15 seconds, reads online members and fetches the newest 100 posts plus their votes. `posts.reversed()` puts them in chronological order. The returned object has `posts`, `votes` and `online`. React updates the displayed conversation.

## 6. Delivery

Asha's HTTP response and Ravi's notification travel independently. A successful write does not prove another person saw it.

1. When Ravi opens the group, [updates.ts](../frontend/src/updates.ts) calls the authenticated `POST /api/activity/{id}/ticket`. [Updates.java](../backend/activity/src/main/java/dev/circle/Updates.java) checks membership and stores `ticket:<random UUID> → group ID` in Redis for 20 seconds.
2. The browser opens `ws://localhost:5173/api/activity/socket/connect`. Vite forwards the upgrade and APISIX route 2 permits WebSockets. Spring permits the handshake, restricts the browser origin and expects the ticket in the first frame. `getAndDelete` consumes it once. A bad or reused ticket closes the session. Success sends `ready`. Authorized sockets have a four-minute deadline checked every ten seconds.
3. Activity's `publish()` waits 300 ms between runs, reads up to 100 outbox rows in order and sends to Kafka topic `circle`. The group UUID is the key and `groupId:text` is an example value. It waits for acknowledgement before deleting each row. If it crashes after acknowledgement and before deletion a duplicate can occur.
4. `@KafkaListener` in the same service uses consumer group `circle-web`. It finds sockets for that group and sends only the kind, e.g. `text`. Ravi's `tick()` triggers another authorized read. The message body stays in PostgreSQL. An expired or removed member must still pass the read checks.
5. Socket closure schedules a reconnect after four seconds. Connection setup errors retry after eight seconds. The live UI also polls periodically. If the sender sees a post but the receiver updates late, inspect Kafka, Redis, the socket and the follow-up GET separately.

The local design assumes one Activity instance. Its socket map lives in that process. Multiple replicas sharing one Kafka consumer group would need a way to reach clients connected to other replicas.

## 7. API

In live mode prepend `http://localhost:5173` to a full API path. For a direct gateway test use `http://localhost:9080`. Both require the same access token on protected endpoints. Curly braces mean substitute a real value. GET reads, POST submits, PUT updates and DELETE removes. The table groups repeated paths by method.

### Groups

Every suffix below follows `/api/groups`. For instance, the inbox is `GET /api/groups/inbox`. The empty suffix means the base itself.

| Method and suffix | Java method | Input and effect |
|---|---|---|
| GET | Groups.list | Active groups for the caller |
| POST | Groups.create | `{"name":"Weekend"}` creates a group and joins its owner |
| GET `/{id}` | Groups.group | Member list and effective rules. Only the owner sees the invitation code |
| POST `/join/{code}` | Groups.join | Join by invitation UUID. Locks the group before checking capacity |
| DELETE `/{id}/members/{uid}` | Groups.remove | Owner removes another member or non-owner leaves. Rotates invite |
| PUT `/{id}/owner/{uid}` | Groups.transfer | Owner transfers to a member and rotates invite |
| GET `/inbox` | Groups.inbox | Pending in-app invitations |
| POST `/{id}/invite` | Groups.invite | Owner submits `{"contact":"ravi@example.test"}`. Matches an eligible profile by email or phone. An empty response does not guarantee a match |
| POST `/inbox/{ticket}/{answer}` | Groups.respond | Boolean true accepts, false declines. This ticket belongs to the invitation |
| GET `/profile` | Policy.profile | Caller profile, with seeded defaults for the three test accounts |
| POST `/profile` | Policy.register | `{"dob":"2000-01-01"}` registers an app profile after sign-in |
| GET `/rules` | Policy.rules | Profile scope by default. Explicit `?scope=global` requires admin |
| PUT `/rules?scope=global` | Policy.update | Admin sends the entire Rules object, then server validates limits and saves |
| GET `/manage` | Policy.dashboard | Admin gets people, groups and reports |
| PUT `/manage/users/{uid}` | Policy.user | Admin sets scope, blocked and phone. Omitting phone clears it |
| PUT `/manage/groups/{id}` | Policy.group | Admin sets scope and blocked, which maps to disabled |
| PUT `/manage/reports/{id}` | Policy.resolve | Admin resolves numeric report ID |
| POST `/{id}/report` | Policy.report | Member submits `{"reason":"Example concern"}` |

[Groups.java](../backend/groups/src/main/java/dev/circle/Groups.java) lines 55–99 show membership, creation and joining. `SELECT … FOR UPDATE` makes simultaneous joins wait for the same group row so two people cannot both take the final place. [Policy.java](../backend/groups/src/main/java/dev/circle/Policy.java) reads a matching scope first, then global settings, then defaults. A group can have a different scope from its members. Registration uses the global age range. Joining uses the group's age range. A manager signs in through the same Keycloak client. Opening `admin.html` alone grants no privileges.

### Activity

The existing /api/activity/{id} prefix is preserved. APISIX sends /locations to Location on 8084, /call and /call/incoming to Calls on 8085, and other Activity paths to 8083. Each new service has an Application.java security configuration and a GroupsClient.java membership client. Location sends refresh hints on Kafka. Calls uses infra/calls-db.sql for database setup and V1__calls.sql for its tables. CallEvents.java publishes call-started and Activity’s CallHistory.java stores the chat entry. V3__call_history.sql prevents duplicate entries. The previous Activity calls table is retained for compatibility and no longer used.

Every suffix below follows `/api/activity/{id}`, with a group UUID in place of `{id}`. The socket path is listed separately.

| Method and suffix | Handler | Input and effect |
|---|---|---|
| GET | Activity.feed | Posts, votes, online IDs |
| POST | Activity.send | Text, event, expense or pin |
| PUT `/{post}/{answer}` | Activity.vote | Numeric event post ID and Yes, No or Maybe. Upserts one answer per member |
| POST `/ticket` | Updates.ticket | Returns one-use socket key |
| GET `/balances` | Ledger.list | Calculated debts |
| POST `/balances` | Ledger.settle | Creditor sends an unchanged Debt from GET with from, to, debtor, creditor and paise |
| GET `/photos` | Photos | Newest image UUIDs first |
| POST `/photos` | Photos | Multipart form field `file` |
| GET `/photos/{image}?thumb=true` | Photos.get | JPEG thumbnail. Omit query to download processed full image |
| GET `/locations` | Locations.list | Active member points by name |
| PUT `/locations` | Locations.update | Numeric lat, lng and until in Unix milliseconds, up to eight hours ahead |
| DELETE `/locations` | Locations.stop | Delete caller's own point |
| GET `/call/incoming` | Calls.incoming | Checks eligible groups across the caller's memberships even though a group ID appears in the path |
| GET `/call` | Calls.status | Current room if available |
| POST `/call?video=true` | Calls.enter | Create or join, false requests audio. An existing room keeps its original mode |
| DELETE `/call` | Calls.end | Host closes room |

The single WebSocket URL is `/api/activity/socket/connect`. The initial frame chooses the group through the ticket. All four Spring applications also expose loopback `GET /actuator/health` and `GET /actuator/prometheus`. Neither path has a public gateway route.

## 8. Features

### Expenses and events

Follow [Tools.tsx](../frontend/src/Tools.tsx) and [main.tsx](../frontend/src/main.tsx) into [Ledger.java](../backend/activity/src/main/java/dev/circle/Ledger.java). Each example below is a separate possible POST body for the Activity base path.

```json
{"kind":"expense","body":"Lunch","detail":"10.01","mode":"equal"}
```
```json
{"kind":"expense","body":"Travel","detail":"100.00","mode":"percent","parts":{"uidA":"40","uidB":"60"}}
```
```json
{"kind":"event","body":"Meet at the park","detail":"2030-01-01T10:00:00Z"}
```
```json
{"kind":"pin","body":"Meeting point","detail":"12.97,77.59"}
```

- Replace uidA and uidB with actual subjects for a two-member group. `amount` mode accepts exact amounts instead of percentages. `units` converts decimal rupees into integer paise. ₹10.01 becomes 1,001 paise. For two equal shares the result is 501 and 500. The remainder algorithm preserves the total. `record` credits the payer and deducts each member's share. `calculate` matches debtors and creditors. `settle` takes a PostgreSQL transaction lock, recomputes the debt and accepts confirmation only from the creditor. A stale balance returns 409. No money moves through a bank.
- Future events insert a reminder due 900 seconds before the event. `Updates.reminders` checks every 15 seconds, removes due rows and writes system posts in a transaction. A member changing RSVP updates the existing vote. The frontend can show a notice when active.

### Photos and maps

- [Photos.java](../backend/activity/src/main/java/dev/circle/Photos.java) checks membership, feature rules, file and album limits. It processes JPEG or PNG inputs into JPEGs with a smaller preview. Image metadata lives in PostgreSQL. The MinIO Java SDK talks to **SeaweedFS** at `objects:8333` using S3 requests. The browser retrieves bytes through Activity after group checks. The storage server is private. SQL and object storage have independent failure modes.
- A pin remains in the posts table. [Locations.java](../backend/location/src/main/java/dev/circle/Locations.java) instead stores `location:<group>:<subject>` with Redis expiry for live sharing. It validates latitude, longitude and end time. Stopping deletes that user's key. Closing an app unexpectedly can leave the last point until expiry. MapLibre draws the map. External map tile requests can disclose the viewed area.

### Calls, JWT number two and gRPC

1. [Tools.tsx](../frontend/src/Tools.tsx) asks Calls for a call entry using the **Keycloak access token**. [Calls.java](../backend/calls/src/main/java/dev/circle/Calls.java) checks policy and takes a group lock to avoid creating two rooms concurrently.
2. For a new room, `rpc` sends HTTP POST to `http://livekit:7880/twirp/livekit.RoomService/CreateRoom`. Calls signs a short-lived management token with `roomCreate`. It stores room ID, host and deadline in PostgreSQL and queues a call-started Kafka event. Activity records one chat post per room using a unique index.
3. `token` uses Nimbus `MACSigner` with `LIVEKIT_SECRET` and HS256. LiveKit has the matching shared secret in [livekit.yaml](../infra/livekit.yaml). The browser receives a room-specific **join token** for up to 60 seconds with allowed publishing sources. It never receives the signing secret. That time limits entry. The room uses a separate deadline.
4. [Room.tsx](../frontend/src/Room.tsx) connects to LiveKit at `ws://localhost:7880`. WebRTC transports media separately from the REST gateway. TURN is configured for relay when needed. Host hang-up or the expiration task triggers `DeleteRoom`, database cleanup and a notification. See [LiveKit room management](https://docs.livekit.io/home/server/managing-rooms/).
5. A third credential, the random Redis socket ticket, is neither of these JWTs. It only authorizes a chat subscription. The Android APK signing keystore serves yet another purpose, verifying app packages.

**Where is gRPC?** CircleUp's Java services use Spring `RestClient` over HTTP with JSON. LiveKit room management uses **Twirp**, another remote procedure call protocol. The method name `rpc` alone does not imply gRPC. SeaweedFS runs an internal gRPC listener. The application contains no gRPC service definitions, generated stubs or gRPC client call. A typical [gRPC](https://grpc.io/docs/what-is-grpc/introduction/) implementation would define a contract in a `.proto` file and generate client and server code. No gRPC install is needed here.

## 9. Files

This map covers project source, configuration, build scripts, test files and assets. Repeated Android resources are grouped by pattern. Installed dependencies, caches, private backups, logs and generated build directories are omitted.

### Root and infrastructure

| File | Why it exists |
|---|---|
| [README.md](../README.md), [docs/Guide.md](Guide.md), [docs/Verification.md](Verification.md) | Getting started and test users, feature guide, prior test evidence and limits |
| [chat.png](chat.png), [mobile.png](mobile.png) | Reference screenshots |
| [start.ps1](../start.ps1), [compose.yaml](../compose.yaml), [monitoring.yaml](../monitoring.yaml) | Windows startup, app infrastructure and build arguments, additional monitoring and test services |
| [restore-drill.ps1](../restore-drill.ps1) | Dumps and restores databases into a disposable environment to compare sample counts. Archives contain sensitive data. Object storage needs separate backup |
| [.gitignore](../.gitignore), [build.yml](../.github/workflows/build.yml) | Files excluded from Git and GitHub Actions build steps on push or pull request. Workflow checks web build, mobile types, Compose, Java images and frontend audit |
| [config.yaml](../infra/config.yaml), [apisix.yaml](../infra/apisix.yaml) | APISIX deployment settings and routing rules |
| [circle.json](../infra/circle.json), [init.sql](../infra/init.sql) | Keycloak realm configuration and PostgreSQL database users. These contain local test settings |
| [s3.json](../infra/s3.json), [livekit.yaml](../infra/livekit.yaml) | Local S3 permissions and LiveKit keys, transport and relay configuration |
| [prometheus.yml](../infra/prometheus.yml) | Scrapes all four Java services every ten seconds |
| [source.yaml](../infra/grafana/datasources/source.yaml), [dashboard.yaml](../infra/grafana/dashboards/dashboard.yaml), [dashboard JSON](../infra/dashboards/circle.json) | Grafana data source, dashboard directory provider, chart definitions. This circle.json describes panels, unlike the Keycloak realm file |
| [load.js](../infra/load.js) | k6 workload for unauthenticated requests. Its results only describe the rejection path |

### Java

All four applications follow Maven conventions. `src/main/java/dev/circle` contains Java code. `src/main/resources` contains settings and migration scripts packaged into the JAR. `src/test/java/dev/circle` contains test code. Each class below is linked to its own copy.

| File | What to look for |
|---|---|
| [backend/Dockerfile](../backend/Dockerfile) | Reusable build and JRE stages |
| [Groups pom.xml](../backend/groups/pom.xml), [Activity pom.xml](../backend/activity/pom.xml) | Spring Boot version, Java level, Maven plugins and dependencies. Activity also needs messaging, sockets, Redis and S3 client libraries |
| [Groups Application.java](../backend/groups/src/main/java/dev/circle/Application.java), [Activity Application.java](../backend/activity/src/main/java/dev/circle/Application.java) | Each `main` starts one JVM application. Each `SecurityFilterChain` sets HTTP rules. Activity and Calls also enable scheduled tasks |
| [Groups properties](../backend/groups/src/main/resources/application.properties), [Activity properties](../backend/activity/src/main/resources/application.properties) | Service names, database URLs, password environment variables, JWT settings and monitoring. Activity adds scheduling, Redis, Kafka and upload limits |
| [Groups.java](../backend/groups/src/main/java/dev/circle/Groups.java), [Policy.java](../backend/groups/src/main/java/dev/circle/Policy.java) | Group actions, membership and invites. Profile registration, scoped rules, admin access and moderation |
| [V1__groups.sql](../backend/groups/src/main/resources/db/migration/V1__groups.sql), [V2__profiles.sql](../backend/groups/src/main/resources/db/migration/V2__profiles.sql) | Initial circles, members and rules. Then profile, moderation, policy and invitation state |
| [Activity.java](../backend/activity/src/main/java/dev/circle/Activity.java), [Updates.java](../backend/activity/src/main/java/dev/circle/Updates.java) | Membership client, feed, posts and votes. Socket lifecycle, Kafka publication and consumption, reminders |
| [Ledger.java](../backend/activity/src/main/java/dev/circle/Ledger.java), [Photos.java](../backend/activity/src/main/java/dev/circle/Photos.java) | Financial arithmetic and settlement, image processing and S3 access |
| [Locations.java](../backend/location/src/main/java/dev/circle/Locations.java), [Calls.java](../backend/calls/src/main/java/dev/circle/Calls.java) | Expiring locations, call lifecycle, LiveKit grants and room management |
| [V1__activity.sql](../backend/activity/src/main/resources/db/migration/V1__activity.sql), [V2__features.sql](../backend/activity/src/main/resources/db/migration/V2__features.sql) | Posts with timeline index and votes. Then ledger, images, calls, reminders and outbox |
| [SplitTest.java](../backend/activity/src/test/java/dev/circle/SplitTest.java), [LedgerTest.java](../backend/activity/src/test/java/dev/circle/LedgerTest.java) | JUnit checks paise precision, remainders, exact amounts and percentages |

**How to read Spring code.** A constructor like `Activity(JdbcClient db, StringRedisTemplate redis)` asks Spring to inject configured objects. `@RestController` makes methods HTTP handlers returning response data. `@PathVariable` reads a path part, `@RequestParam` reads a query parameter and `@RequestBody` parses JSON. A Java `record` holds named data. `JdbcClient` executes explicit SQL. `ResponseStatusException` selects an HTTP error. Controllers here contain much of the business logic and SQL directly. You will not find a separate repository class for each table.

### Web

| File in frontend | What it does |
|---|---|
| [index.html](../frontend/index.html), [admin.html](../frontend/admin.html) | Two HTML entry points for member and admin views |
| [package.json](../frontend/package.json), [package-lock.json](../frontend/package-lock.json), [tsconfig.json](../frontend/tsconfig.json) | Scripts and dependencies, reproducible npm versions, TypeScript checks |
| [.env.live](../frontend/.env.live), [vite.config.js](../frontend/vite.config.js) | Select live mode, configure proxy, strict port and two build inputs. Vite client variables are visible to the browser |
| [src/main.tsx](../frontend/src/main.tsx) | `App` owns the selected group and UI state. `choose` switches groups, `load` fetches groups and rules, `refresh` fetches the feed, `submit` dispatches form actions. Also contains demo UI |
| [src/api.ts](../frontend/src/api.ts) | Shared data types, login, bearer requests, media, native bridge and separate local demo store |
| [src/Management.tsx](../frontend/src/Management.tsx) | Registration, admin dashboard, inbox and member actions |
| [src/Tools.tsx](../frontend/src/Tools.tsx) | Split form, balances, album, photo display, map and group call controls |
| [src/Room.tsx](../frontend/src/Room.tsx), [src/updates.ts](../frontend/src/updates.ts) | LiveKit room UI loaded when needed, and a separate chat socket client with reconnect and notices |
| [src/style.css](../frontend/src/style.css), [public/doodles.svg](../frontend/public/doodles.svg) | Responsive layout, bubbles, panels and chat wallpaper |
| [playwright.config.js](../frontend/playwright.config.js), [tests/live.spec.js](../frontend/tests/live.spec.js) | Edge test setup with simulated devices and multi-user browser scenarios. Running these adds test data |

### Android

[mobile/README.md](../mobile/README.md) explains the phone setup. The APK contains a React Native shell. [App.tsx](../mobile/App.tsx) loads the same live React page in WebView, handles native permissions, local notifications and background location. The phone needs the PC web server. Web UI edits appear on reload. Native shell changes require rebuilding the installed package.

| File or pattern | Purpose |
|---|---|
| [android-connect.ps1](../android-connect.ps1) | Checks for one authorized device. `adb reverse` maps phone TCP 5173, 8180, 7880, 7881 and 8081 back to Windows. 8081 supports Metro development. 9080 is reached through Vite. USB reverse does not forward UDP |
| [build-android.ps1](../build-android.ps1), `CircleUp-local.apk` | Finds Android Studio's Java runtime and SDK, checks TypeScript, runs Gradle and copies the ARM64 test package |
| [mobile/app.json](../mobile/app.json), [package.json](../mobile/package.json), [package-lock.json](../mobile/package-lock.json), [tsconfig.json](../mobile/tsconfig.json) | Expo configuration, scripts and packages, exact versions, type rules |
| [metro-image/package.json](../mobile/metro-image/package.json), [index.js](../mobile/metro-image/index.js) | Local compatibility package that reads file bytes for the image parser |
| [android/settings.gradle](../mobile/android/settings.gradle), [build.gradle](../mobile/android/build.gradle), [gradle.properties](../mobile/android/gradle.properties), `.gitignore` | Native project and module discovery, root build plugins, build switches and ignored Android outputs |
| `gradlew.bat`, `gradlew`, `gradle/wrapper/gradle-wrapper.jar` and `gradle-wrapper.properties` | Windows and Unix launchers, bootstrap code and pinned Gradle distribution |
| [app/build.gradle](../mobile/android/app/build.gradle), `app/proguard-rules.pro`, `app/debug.keystore` | APK build configuration, shrinker rules and local test signing key. Keep test signing separate from store signing |
| [main manifest](../mobile/android/app/src/main/AndroidManifest.xml), `src/debug/AndroidManifest.xml`, `src/debugOptimized/AndroidManifest.xml` | Base components and permissions plus variant-specific overrides |
| [MainApplication.kt](../mobile/android/app/src/main/java/dev/circle/local/MainApplication.kt), [MainActivity.kt](../mobile/android/app/src/main/java/dev/circle/local/MainActivity.kt) | Android process initializes React Native and launches the screen that hosts the React component |
| [circle_network.xml](../mobile/android/app/src/main/res/xml/circle_network.xml) | Local HTTP network policy for this test build |
| `res/values/{strings,colors,styles}.xml` and `values-night/colors.xml` | App text, theme, daytime and night colors |
| `drawable/rn_edit_text_material.xml`, `drawable/ic_launcher_background.xml`, `drawable-*/splashscreen_logo.png` and `mipmap-*/ic_launcher*.webp` | Text field styling, launcher background, splash and launcher assets at different screen densities |

## 10. Practice

Run from a second PowerShell terminal in the project root. These inspection commands avoid printing passwords, private keys, message bodies or access tokens.

```powershell
docker compose -f compose.yaml -f monitoring.yaml ps -a
docker compose port keycloak 8080
curl.exe -s -o NUL -w "%{http_code}" http://localhost:5173/
curl.exe -s -o NUL -w "%{http_code}" http://localhost:5173/api/groups
curl.exe -s -o NUL -w "%{http_code}" http://localhost:9080/api/groups
$realm = 'http://localhost:8180/realms/circle'
$metadata = Invoke-RestMethod "$realm/.well-known/openid-configuration"
$metadata | Select-Object issuer, authorization_endpoint, token_endpoint, jwks_uri
(Invoke-RestMethod $metadata.jwks_uri).keys | Select-Object use, kty, alg
docker compose exec redis redis-cli ping
docker compose exec postgres psql -U groups -d groups -c "SELECT count(*) FROM circles"
docker compose exec postgres psql -U activity -d activity -c "SELECT count(*) FROM posts"
docker compose exec postgres psql -U activity -d activity -c "SELECT count(*) FROM outbox"
docker compose exec kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092 --list
```

**Expected observations.** The page returns 200. Both unauthenticated group requests return 401. The Vite response alone cannot tell you whether the UI is in demo mode. Redis answers PONG. Kafka includes `circle`. Outbox count can be zero even immediately after sending because the publisher works quickly.

**Observe a real request.** Sign in first. Open F12 → Network → Fetch/XHR and select a group. Look at the method, URL and status. Keep authorization headers private. Switch to WS and inspect `connect` for status 101. In an existing group, watch for the next incoming update. For an optional write exercise, send a test message from a second session. Expect a `text` frame followed by a feed GET. Check the posts count again. Other group activity can change the count too.

**Read a failure by layer.**

| Observation | First place to check |
|---|---|
| No API calls | Demo mode or another process on 5173 |
| Login loops | Exact localhost origin, Keycloak availability and client redirect |
| 400 or 413 | Required JSON fields, ranges or image limits |
| 401 | Missing, invalid or expired token, issuer or audience |
| 403 | Membership, minimum size, disabled feature, suspension or admin role |
| 404 or 409 | Missing invite/event, full group or changed debt |
| 428 | Sign-in succeeded but app registration is required |
| 429 | APISIX limit. Wait for the next window |
| 502 or connection refused | Check Vite, APISIX, service startup and Docker DNS |
| Delayed updates | Redis ticket, socket connection, Kafka and outbox backlog |
| Blank monitoring charts | Check Prometheus targets and allow two scrape intervals |

For local troubleshooting use `docker compose logs --tail 30 groups activity location calls gateway`. Review output privately before sharing. After reconnecting an already installed Android device, run `.\android-connect.ps1` and keep USB connected. For a fresh installation or rebuilding follow [mobile setup](../mobile/README.md).

### Work progress and limits

The live inspection for this guide found 13 running containers plus the Kafka and Calls database setup jobs, Vite responding, protected routes returning 401 without credentials, public signing metadata, Redis responding, the Kafka topic present and all four Prometheus targets up. These checks do not prove every authenticated feature works.

[Earlier verification](Verification.md) records three browser scenarios, Java arithmetic tests and an Android integration exercise on a Xiaomi device with synthetic media and coordinates. The phone exercise used temporary test code that was removed. It did not cover every gesture or physical sensor. Real camera, microphone, GPS, background behavior, cellular call quality, iOS, production push/email/SMS, large-scale performance and external deployment remain unverified or outside this local build. A k6 check of unauthorized calls measures rejection speed only. The project has no WhatsApp-style end-to-end message encryption. Keep it local.
