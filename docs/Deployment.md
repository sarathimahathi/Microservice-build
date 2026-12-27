# CircleUp deployment and PostgreSQL

## Android passkeys

Build the release APK for the same permanent HTTPS origin as the website. For the server preparation command below, set the environment variable `CIRCLE_ANDROID_CERT_SHA256` to the colon-separated SHA-256 fingerprint of the **app signing certificate** for `dev.circle.groups`. Use the certificate that signs the installed app, including the Play app signing certificate for Play distribution. Never upload the signing key. The preparation script generates a public `generated/assetlinks.json` for Caddy. Recreate the web container on first adoption and verify `https://your-domain/.well-known/assetlinks.json` returns the correct JSON with HTTP 200 and no redirect. If no fingerprint was supplied, new deployments start with no associated apps. Re-running preparation preserves any previous association unless a new fingerprint is supplied.

Check **Chat backup → Verify passkey restore** using a synced provider supporting WebAuthn PRF. Confirm a separate profile can recover a message and attachment before relying on this path. A localhost passkey cannot move to the production domain. Retain an unlocked profile and emergency recovery material until you have enrolled a passkey at the new origin.

This setup runs one shared installation on a Linux host with Docker Compose, Python 3 and a DNS name. The Windows and Android clients need internet access. No user installs PostgreSQL. A single host is a single point of failure. Plan for recovery and measure capacity before inviting a large audience.

## Calls, events and notifications

The root Compose stack uses a local development LiveKit server on loopback. Both test browsers must run on that machine. Grant microphone and camera access to localhost. Open the camera dropdown in a conversation to start a voice or video call. Select people limits a group call to the chosen members. Calls lists recent calls and lets members rejoin active sessions.

**Invitation links** require sign-in and current conversation membership. The link contains a random ID, and the backend issues media credentials only after checking access. Send call link queues an encrypted chat message or copies a link. The first join starts the call and rings the conversation. An unused link expires after 24 hours. A scheduled link accepts joins for one hour from the selected time. Scheduled group calls also create calendar events. Direct calls use a scheduled chat invitation. Once a linked call ends, its link cannot start a new session. In-call links refer to the current call only. Keep the public frontend origin consistent for everyone receiving links.

Open Attach → Event in a group for the calendar. The bell opens recent notifications.

For **deploy/compose.yaml**, including a rehearsal, run `prepare.py` with the deployment domain and then add these values to `deploy/.env` before validating Compose.

- `LIVEKIT_URL` is the public `wss://` origin without a path. It must be reachable from every browser.
- `LIVEKIT_API_KEY` and `LIVEKIT_API_SECRET` must match that server. Keep them on the backend.
- Optional `LIVEKIT_INTERNAL_URL` overrides the RoomService HTTP(S) origin when the container uses a private address. Otherwise the service derives it from the public URL. For an external provider with the root Compose file, explicitly override the local internal URL too.

Rerun preparation on existing installations to generate the three database passwords and refresh APISIX routes. Include the separate calls, events and notifications PostgreSQL volumes in backups. The services share Kafka at `kafka:9092`. Keep their HTTP and gRPC ports private.

| Gateway path | Destination |
| --- | --- |
| `/api/calls/rooms/{chatId}`, `/api/calls/{callId}` and actions | `call-service:8081` |
| `/api/events/{groupId}` and child resources | `event-service:8083` |
| `/api/notifications` and child resources | `notification-service:8083` |
| `/ws/notifications` | Same notification instance with a single-use 20-second ticket from authenticated POST `/api/notifications/ticket` |

The new HTTP routes use the existing circle realm, circle-api audience and group authorization check. Calls and events also validate membership against Chat using the bearer token. The notification service delivers Kafka updates to connected browsers. Its tickets and sockets are local to one instance. Device push requires separate Firebase configuration. Calendar entries and notification text are server-readable. LiveKit media uses its own transport and does not use chat message encryption.

Run `npx playwright test features.spec.js` in frontend with the root Compose stack and Vite running. This creates disposable local accounts and exercises both media directions with simulated devices.

## 1. Start a fresh server

For an optional local rehearsal use a separate clean checkout with no deploy/.env. With Docker Desktop, Edge and frontend dependencies installed, run these commands from the project root. This test uses a local certificate and creates sample accounts in its own persistent volumes. Do not run it in the public deployment directory.

```powershell
Set-Location deploy
python prepare.py circle.localhost
# Add the LiveKit settings described above to .env before continuing.
docker compose -p circle-rehearsal -f compose.yaml -f smoke.yaml up -d --build
# Wait for Keycloak to finish importing the realm and the services to start.
docker compose -p circle-rehearsal -f compose.yaml -f smoke.yaml logs --tail 10 keycloak
node ../frontend/check-deployment.mjs
docker compose -p circle-rehearsal -f compose.yaml -f smoke.yaml down
```

For the public server follow these steps.

1. Point the DNS A record for your app to the server. Only set AAAA if IPv6 works. Allow inbound TCP 80 and 443 and restrict SSH to trusted administrators. Keep port 5432 private.
2. Run `python deploy/package.py` from the full project root with Python 3.9 or newer. Transfer `dist/CircleUp-server.tar.gz` privately to an empty directory on the server. Run `tar -xzf CircleUp-server.tar.gz` and then `cd circleup`. This server bundle excludes local accounts, chat history, media, credentials and mobile build tools. Keep the full project on your development computer for building the APK. If you need existing accounts and chats, plan the migration before switching clients to the new address.
3. Run the following from the extracted project root on the server. Replace app.example.com with your real domain throughout.

```sh
cd deploy
python3 prepare.py app.example.com
# Add the LiveKit settings described above to .env before continuing.
docker compose config --quiet
docker compose up -d --build
docker compose ps -a
docker compose logs --tail 30 postgres keycloak groups location gateway web
```

The first startup can take several minutes. kafka-init should exit successfully. Caddy obtains HTTPS certificates automatically. Only Caddy publishes ports. Keycloak admin routes and Swagger stay internal. The identity service accepts public registration, with no seeded demo users. New users receive circle-member. Review sign-up abuse protections, mail verification and password recovery before public signups. Until email is verified use invitation links.

The setup generates random credentials once in deploy/.env. Store a protected backup outside the server. Avoid printing the full Compose configuration. Re-running prepare.py with the same domain preserves passwords. Existing database passwords and Keycloak realms do not change when you edit these files. Review database migrations before updating. This starts fresh and does not import development data.

Check from outside the server with a normal browser and valid HTTPS.

```sh
curl -fsS https://app.example.com/realms/circle/.well-known/openid-configuration
curl -i https://app.example.com/api/groups
```

Check that the issuer matches https://app.example.com/realms/circle and the second response is 401 without a token. Open two different browser profiles, register separate accounts, complete the dates of birth, create a group, copy the invitation to the second user, send a message and test sharing and stopping location. Test real phones separately.

## 2. Connect to PostgreSQL

From deploy on the server, run one command at a time. For the original development stack run these from the project root after starting that stack. The same service names work in both projects. The commands use the container's local socket. Do not publish PostgreSQL to use them.

```sh
docker compose exec postgres psql -U groups -d groups
```

At the psql prompt try these commands. SQL statements end with a semicolon. Backslash commands are psql shortcuts.

```sql
\conninfo
\l
\dt
\d circles
SELECT count(*) AS users FROM profiles;
SELECT id, name FROM circles ORDER BY name LIMIT 10;
SELECT gid, count(*) AS members FROM members GROUP BY gid;
SELECT version, description, success FROM flyway_schema_history ORDER BY installed_rank;
\q
```

For the other services use one of these connections. Exit each with \q. Let Keycloak manage all identity records. Use the application APIs to modify real data so permission checks, events and related records stay consistent.

```sh
docker compose exec postgres psql -U location -d location
docker compose exec postgres psql -U identity -d identity
```

| Database and login | Internal JDBC URL | Contents |
| --- | --- | --- |
| groups | jdbc:postgresql://postgres:5432/groups | profiles, circles, members, invitations, policies, reports, rules, outbox and legacy group_messages |
| groups with circle_chat login | jdbc:postgresql://postgres:5432/groups?currentSchema=chat | [Chat service](Chat.md) messages, receipts, private threads and attachments |
| location | jdbc:postgresql://postgres:5432/location | sessions and pins. Redis keeps temporary live coordinates |
| identity | jdbc:postgresql://postgres:5432/identity | Keycloak accounts, roles and clients |

Docker resolves the hostname postgres inside its network. The two Spring Boot services read DB_PASSWORD from Compose and use the URL and login in their application.properties files. Keycloak uses KC_DB_URL, KC_DB_USERNAME and KC_DB_PASSWORD. The website calls /api through the gateway with an access token. Database passwords never belong in the browser or APK.

## 3. Practice creating and using a table

Connect to groups with psql. This temporary table lasts only for your current connection. It leaves the app schema untouched.

```sql
CREATE TEMP TABLE practice (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    title text NOT NULL
);
INSERT INTO practice (title) VALUES ('Hello') RETURNING *;
SELECT * FROM practice;
UPDATE practice SET title = 'First group' WHERE id = 1;
SELECT * FROM practice;
DELETE FROM practice WHERE id = 1;
\q
```

For a permanent application table, deploy/init.sql creates the databases and roles on a new volume. Flyway creates application tables at service startup. See [Groups migrations](../backend/group/src/main/resources/db/migration) and [Location migrations](../backend/location/src/main/resources/db/migration). Add a new numbered file such as V5__group_notes.sql if V4 is still the last Groups migration. Never edit already applied migrations. An example for a new feature follows. It is not required for setup.

```sql
CREATE TABLE group_notes (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    gid uuid NOT NULL REFERENCES circles(id),
    body text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX group_notes_gid ON group_notes(gid);
```

Test on staging first. Rebuild the corresponding service with docker compose up -d --build groups from deploy. Check its logs and use \dt and \d group_notes. A table does not automatically create an API. Add membership checks to any new endpoints.

## 4. Install the clients

**Windows** — Open your HTTPS site in Microsoft Edge. Sign in, use the app installation icon or the Apps menu and choose to install CircleUp. Launch it from Start. It uses a standalone window and requires the server to be online. There is no separate Windows executable. Android Chrome also supports installation from the browser.

**Android ARM64** — Use the project on Windows with Android Studio, SDK, Node and JDK keytool available. Create a private release key once outside the repository. Choose a strong password and keep the key and password backed up separately. Reuse the same key for updates. The script expects the circleup alias and matching store and key passwords.

```powershell
keytool -genkeypair -storetype PKCS12 -keystore "$HOME\circleup.p12" -alias circleup -keyalg RSA -keysize 3072 -validity 10000
.\build-android.ps1 -Domain app.example.com -Keystore "$HOME\circleup.p12" -VersionCode 1
```

Use CircleUp-release.apk. Increase VersionCode on each release. The application ID is dev.circle.groups. Confirm it before publishing. CircleUp-local.apk is for local testing. A browser-installed app and a signed APK are different installation options. Test permissions, logout, background sharing and token expiry on a physical phone. The shell holds only a short-lived access token in memory. Continuous background updates after token expiry are not guaranteed.

## 5. Operations before going live

- Review supported, patched image versions and dependencies. This deployment reuses project image versions. Keep internal HTTP traffic confined to the private Docker network. Configure host updates, monitoring, disk alerts, sign-up controls, privacy and location retention policies, and an appropriate map tile provider.
- Use Keycloak administration from the private host. Create a permanent administrator with MFA and retire the temporary bootstrap administrator. Grant circle-admin only to a verified operator for /admin.html. Never give a normal app user a Keycloak management role.
- Schedule encrypted off-host backups and rehearse restores on a separate server. The following Linux shell commands make one set of database dumps from deploy. For a coordinated snapshot pause writes during a maintenance window. Secure .env separately. Dumps contain personal information.

```sh
set -e
umask 077
dest="$HOME/circle-backups/$(date -u +%Y%m%dT%H%M%SZ)"
mkdir -p "$dest"
for db in identity groups location; do
  docker compose exec -T postgres pg_dump -U postgres -Fc "$db" > "$dest/$db.dump"
  docker compose exec -T postgres pg_restore -l < "$dest/$db.dump" > /dev/null
done
```

Listing an archive checks readability only. Restore into empty test databases with the same roles using pg_restore and verify login, membership and history. Avoid docker compose down -v because it removes volumes.

See [PostgreSQL psql](https://www.postgresql.org/docs/16/app-psql.html), [creating tables](https://www.postgresql.org/docs/16/tutorial-table.html), [pg_dump](https://www.postgresql.org/docs/16/app-pgdump.html), [Keycloak reverse proxy](https://www.keycloak.org/server/reverseproxy), [Caddy HTTPS](https://caddyserver.com/docs/automatic-https), [Edge installation](https://learn.microsoft.com/en-us/microsoft-edge/progressive-web-apps/ux) and [Android signing](https://developer.android.com/studio/publish/app-signing).
## Optional Vercel frontend

For Git builds of the existing microservice-build project, select `frontend` as the root directory and Vite as the framework. Use the build command in frontend/vercel.json and output directory `dist`. A direct static upload uses the prebuilt output and does not change Git build settings.

With no public backend, a Vercel-mode build displays a welcome screen only. Keep the local development server for the complete app until the following steps are complete.

1. Deploy the Docker stack on a server with a public HTTPS domain as described above. Configure LiveKit separately for calls.
2. After the first prepare.py run, put `FRONTEND_ORIGIN=https://app.example.com` in deploy/.env, replacing the example with the exact stable Vercel frontend origin. Rerun prepare.py with the backend domain before first startup. Recreate the gateway, chat replicas, location and notification services when changing origins.
3. For an existing Keycloak realm, also add the frontend origin to circle-web Web Origins, its URL ending in /* to Valid Redirect URIs, and its URL ending in / to Valid Post Logout Redirect URIs. Keep provider callbacks on the backend domain. Never allow every vercel.app subdomain.
4. Set `VITE_BACKEND_ORIGIN=https://api.example.com` in Vercel with your actual backend origin and rebuild. Use only a public origin. Keep OAuth secrets and database credentials on the backend. For static uploads, set the variable locally before running `npm run build -- --mode vercel` in frontend and upload the rebuilt dist directory.
5. Verify sign-in, a chat message and a group event notification with two accounts. A preview using a different origin requires that specific origin to be authorized as well. Browser alerts with the website closed need separate Web Push support.
