## Guest links and switching cameras

Follow START-HERE.txt for Windows. A private guest link grants access to one group including its history. Links and guest passes are held in memory for up to 24 hours each. Restarting team mode invalidates them. Any participant can enable or disable their own camera during a LiveKit call. The stored type records how the call began. No database migration is required.

# CircleUp · Call Service

**Calling from different devices?** Follow START-HERE.txt first. Use team.ps1 and share.ps1. The local instructions below are for same-laptop testing. The limit in both modes is 15 people per room, including the host.

Java 21 + Spring Boot, PostgreSQL, React and LiveKit. This is a standalone demo of the call service. It uses the original six REST endpoints, PostgreSQL instead of HashMap storage, and a React page served by Spring Boot. The bundled JAR includes the compiled UI. No Node, Docker or Maven installation is needed for the bundled version.

## Same-device local mode on Windows

1. Keep a backup of your original folder. Extract the ZIP outside your Git repo and open the folder containing start.ps1. Stop the old port 8081 application. Check that java -version shows Java 21 or newer (tested with 21).
2. In pgAdmin connect to your PostgreSQL server. Right-click Databases → Create → Database. Enter **circleup_calls** and save. Use the account that owns this database. Spring creates five tables on startup. No database or existing tables are dropped. The database is on your laptop. You do not need to share its password.
3. For real audio/video, download the Windows server ZIP for your architecture from https://github.com/livekit/livekit/releases and extract it. In that folder open PowerShell and run the following command. Leave it running. Local setup guide https://docs.livekit.io/transport/self-hosting/local/

    .\livekit-server.exe --dev

4. Open another PowerShell in the extracted call-service folder. For the defaults (localhost, port 5432, database circleup_calls, role postgres), just run the following and enter your PostgreSQL password when prompted.

    .\start.ps1

5. After the log says Started CallApplication, visit http://127.0.0.1:8081 in Chrome. The launcher uses LiveKit's local development credentials. Keep the server on loopback. If LiveKit is not running, uncheck **Use LiveKit media** to test PostgreSQL and room controls alone.

### Custom settings or IntelliJ

For an existing database or another port/user, set these in the same terminal before running start.ps1. Choose an empty database or check the table names first. The schema uses PostgreSQL syntax.

    $env:DB_URL = 'jdbc:postgresql://localhost:5432/circleup_calls'
    $env:DB_USER = 'postgres'

To use LiveKit Cloud instead, set LIVEKIT_URL to your wss:// project URL, LIVEKIT_API_KEY and LIVEKIT_API_SECRET in the backend environment before startup. Never place these credentials in React. The launcher only uses local defaults when LIVEKIT_URL is unset.

To run from IntelliJ or without PowerShell scripts, open pom.xml and set DB_URL, DB_USER, DB_PASSWORD, LIVEKIT_URL, LIVEKIT_API_KEY and LIVEKIT_API_SECRET in the private Run Configuration for CallApplication. For the local LiveKit dev server the last three are ws://127.0.0.1:7880, devkey and secret. Start CallApplication. Alternatively run java -jar run/call-service.jar with those variables set. Use localhost only.

## Check the call with two people

1. Open http://127.0.0.1:8081 and enter any display name. Select Continue. The server assigns a unique guest ID. Names can repeat. An unverified display name is not proof of identity.
2. Type a new group name and select Create group. Choose Audio or Video, leave Use LiveKit media enabled and click Start call. Grant device permission. Use headphones.
3. Click Open guest tab. In the new tab type a different name, select Open group and then Join call. The same localhost address works on the same laptop only. For another browser on that laptop, use Copy guest link. Anyone with this reusable link can join the group and see its call history. Keep it private.
4. Test mute, camera, leave and rejoin. End for everyone as the original host. Click My groups to make a second group or switch groups. Each group can run one independent call. Any member can start the next call.
5. Use check.sql to see database records. After updating, your old numbered calls are still in PostgreSQL. They are excluded from new groups for privacy. No manual migration is needed. Close old calls before switching versions.
6. Guest sessions use a random bearer token in sessionStorage. Reloading the same tab keeps it. Closing the tab or choosing New guest loses access to that profile. Sessions expire after 24 hours. Save the group invitation to rejoin as a new guest. Leave before closing a tab, especially in API-only mode.

## Automated checks for development

Install JDK 21, Maven 3.9 and Node.js 22.12+ for rebuilding. From the project folder, set DB_USER and DB_PASSWORD in the terminal or IDE first. TEST_DB_URL should point to a development database on which your account may create a schema. Tests create and remove their own randomly named schema. Without TEST_DB_URL the integration suite is skipped.

    $env:TEST_DB_URL = 'jdbc:postgresql://localhost:5432/circleup_calls'
    cd frontend
    npm ci
    npm run build
    cd ..
    mvn clean package

The build writes React assets into src/main/resources/static. The launcher prefers target/call-service-0.1.0.jar when present. Rebuild after changes. For hot reload, run npm run dev inside frontend while the backend is running and use the Vite URL. Keep source and package-lock.json in Git. Exclude runtime binaries and credentials.

In local mode with the app running, Node dependencies installed and Google Chrome installed, run these separately from the project folder.

    node frontend/check.mjs --api
    node frontend/check.mjs

The second check requires LiveKit. It uses two browser pages with synthetic camera and microphone streams, checks playback and camera toggling, then exercises mute, unmute and end. CHROME_PATH can override Chrome's executable. Both checks write test calls to your selected database. For a basic PowerShell REST test use .\demo.ps1 in a new group.

## API reference

Prefix /api/v1. GET /api/v1/setup returns the capacity and team mode. In team mode the host sends X-Team-Code. A guest can POST /demo/enter without this code and then use the returned bearer token for the invited group only. Start with POST /demo/guests. On all subsequent requests send Authorization: Bearer <token> using the returned guest token. The old X-User-Id header is ignored. This is separate from the LiveKit media token. Use Content-Type application/json for JSON bodies.

| Method | Route | Body or result |
|---|---|---|
| POST | /demo/guests | {"name":"Riya"} → id, name, token |
| POST | /demo/groups | {"name":"Study"} → id, name, invite |
| POST | /demo/groups/{group}/link | Returns a temporary link key for a team member |
| POST | /demo/enter | {"link":"UUID from #guest=","name":"Arjun"} → guest and group |
| POST | /demo/groups/join | {"invite":"UUID from the creator"} |
| GET | /demo/groups | Current guest’s groups |
| GET | /demo/groups/{groupId}/members | Member IDs and names |
| POST | /groups/{groupId}/calls | {"type":"VIDEO"} or {"type":"AUDIO"} |
| GET | /groups/{groupId}/calls | Latest rooms, newest first |
| GET | /calls/{id} | Call details |
| POST | /calls/{id}/join | Join or return existing session |
| POST | /calls/{id}/token | Participant-only LiveKit URL and two-minute join token |
| POST | /calls/{id}/heartbeat | Refresh browser presence, 204 |
| PATCH | /calls/{id}/mute | {"muted":true} or {"muted":false} |
| POST | /calls/{id}/leave | Remove self |
| POST | /calls/{id}/end | Host closes room |

## Troubleshooting and limits

- Database refused or password error → check PostgreSQL service, port, role and password. Use the PostgreSQL role password, not the pgAdmin master password.
- 409 → a room is already active or full. Join it, or switch to the original host to close it.
- 424/503 → check LiveKit and environment variables. Restore LiveKit before retrying leave/end. Browser media sessions expire after about 3 minutes without a heartbeat, checked every 30 seconds. API-only participants must leave or be ended manually. A suspended browser can time out. Cleanup retries when LiveKit returns.
- Room and session data are persisted. No audio or video is recorded. Media flows directly between React and LiveKit. The backend uses signed grants and the LiveKit RoomService HTTP API. Muting in Postman changes the saved flag only. Use React for actual device control.
- Demo only. The demo directory stores guest profiles and group membership in PostgreSQL, independently of the future team services. Replace DemoDirectory with shared Identity and Group integrations before deployment. Add revocation and rate limiting, real authentication, policy and media session reconciliation. Postman mute changes metadata. Use React for microphone controls. Team mode adds an HTTPS tunnel and LiveKit Cloud. Incoming calls appear visually while the group lobby is open. No background ringing.
