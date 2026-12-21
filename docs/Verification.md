# Local verification and runbook

All tests here concern the local CircleUp development environment. The data is synthetic. Do not use these results as a production capacity estimate.

## Four-service build on 18 December 2026

Groups (8082), Activity (8083), Location (8084) and Calls (8085) returned HTTP 200 and UP at /actuator/health. Prometheus reported four healthy targets. The gateway returned 401 without a bearer token on all four route families. The three live Edge scenarios passed in 39.2 seconds using local accounts, simulated coordinates and simulated media. The latest audio and video call posts appeared in Activity, and the Calls database contained zero open rooms and zero queued start events after hang-up. This run added sample records. The earlier phone and restore exercises below predate the split. The updated four-database restore drill and physical device were not rerun.

## Acceptance checks

| Who and goal | Implementation | Evidence | Limit |
|---|---|---|---|
| Owner creates a group and invites Ravi | Groups and Policy | Browser test 1 joins by link, test 3 accepts an invite to a verified email | In-app inbox only. No external email or SMS was sent |
| Ravi shares a pin and a live point, then stops | Locations, Redis, MapLibre | Browser test 1 checks a synthetic pin and live count changing from one to zero | Does not benchmark GPS, tile rendering or background operation |
| A member shares photos privately | Photos, SeaweedFS and MinIO client | A synthetic PNG produced a thumbnail visible to the second member | No 4G test or 10 MB timing claim. Downloads are processed JPEGs |
| A group splits money and settles | Ledger and ledger table | Java tests cover exact amounts, percentages, invalid totals and remainder allocation. Browser test 1 checks ₹10.01, confirmation and a 40/60 split | Earlier expenses have no ledger rows. No payment provider |
| Members join a group call | LiveKit, TURN and Calls | Browser test 1 checks two participant tiles for audio and video and a visible video element with simulated devices | No actual microphone, network relay, eight-person stability or 500-call test |
| Members plan an event | Activity and Updates | Browser test 1 creates an event and verifies an RSVP | Timer and native alert need longer device testing |
| An operator changes rules and resolves a report | Management and Policy | Tests 2 and 3 check a denied member, an allowed admin, resolution and a scoped feature change visible without restart | Self-declared birth date and externally verified phone numbers. Regional scope assigned by operator |
| An operator checks availability | Prometheus and Grafana | Both Spring targets reported up. Grafana database health returned ok | Local services only |
| An operator restores PostgreSQL | restore-drill.ps1 | Three archives restored into an isolated disposable database. The drill matched 7 groups, 38 posts and 4 Keycloak user rows at backup time | Row counts are samples. No object storage or full disaster recovery drill |

## How to repeat the checks

The three browser scenarios passed in 41.4 seconds. Android Gradle assembled a local ARM64 APK with minimum SDK 24 and target SDK 36. Android build tools verified its v2 signature. See [Android setup](../mobile/README.md).

## Android follow-up on 18 December 2026

Installed dev.circle.local on a Xiaomi 24053PY09I with Android API 36. The live server now binds to 127.0.0.1 so USB forwarding works. The device showed the Keycloak login and Ravi's chat list. Xiaomi denied automated input. After sign-in, temporary integration code inside the signed-in Android WebView exercised the application's API and LiveKit client against a separate Asha desktop session. This did not test every touchscreen gesture.

The physical phone joined Android check 18 Dec, exchanged messages, uploaded a generated picture, downloaded its JPEG, posted a sample pin, set and cleared synthetic coordinates, created an event, changed RSVP, and verified equal, exact and percentage splits with settlements. Ravi created Android private test. The management endpoint denied access and the test photo was unavailable through the other group. The two-device video room showed two participants. The phone published generated audio and video and received both track types from the desktop. The temporary test code was removed afterwards.

Real camera, microphone, physical GPS, suspended alerts, background location, independent audio-only calls on the phone, and performance over mobile networks still need device testing. The two groups are local sample data.

From the project directory run the following PowerShell commands with Docker Desktop available.

```powershell
docker compose -f compose.yaml -f monitoring.yaml ps
docker compose logs --tail 40 groups activity location calls gateway
docker compose -f compose.yaml -f monitoring.yaml run --rm k6
./restore-drill.ps1
Set-Location frontend
npm.cmd run build
npm.cmd run test:live
```

The browser tests require the live app on localhost port 5173, Microsoft Edge and the seeded local realm. They add sample records to the development database. The test file is [live.spec.js](../frontend/tests/live.spec.js). The Java tests run during a fresh Docker image build. The GitHub workflow is defined locally. It has not been pushed or run on GitHub.

## Load and security checks

The k6 script ran four virtual users for 20 seconds through APISIX. All 80 calls to the protected group endpoint without credentials returned HTTP 401. The observed median was 3.49 ms and p95 was 16.15 ms, with a 199.25 ms maximum. This measures rejection time only. It does not measure real chat load. APISIX counts requests per source address, and the shared Vite proxy can exhaust the development limit. Do not attempt 5,000 clients or 500 concurrent calls on this PC.

The authenticated browser scenarios verified a manager could save rules and a regular member could not access management. A previous live API check returned 403 when Ravi attempted to save rules. The final frontend hides those controls. Full independent security testing is still outstanding.

## Design decisions and risks

The mobile TypeScript check and Expo Android export passed. The Metro adapter in mobile/metro-image converts Metro's input paths to bytes for the updated image parser. The mobile npm audit with development dependencies omitted reported 18 moderate findings, zero high and zero critical. Treat this as a local test build. The web client build succeeded with large optional map and call bundles that load when needed.

- Groups, Activity and Calls own separate PostgreSQL databases. Location uses Redis. Membership is decided in Groups, so Activity does not read the membership database. If Groups fails, protected activity reads fail closed.
- A single Kafka broker and a database outbox make retries understandable. Duplicate notifications are possible. The browser re-reads the authorized feed. The WebSocket session is limited in duration. This setup assumes one Activity instance.
- MinIO image downloads were unavailable. The installation uses an internal S3-compatible SeaweedFS service. The application streams media after checking membership. Review orphan cleanup and quotas before broader use.
- A person with a reusable invitation URL may join subject to server rules. Treat the link as private. The local test HTTP setup has no transport confidentiality outside loopback. Example passwords, signing secrets and database credentials must be replaced before exposure.
- A trusted administrator can change policies and moderate groups. Suspensions affect future API requests. Active calls are not guaranteed to disconnect immediately after membership or policy changes. Device caches and previously viewed messages cannot be recalled.
- A regular pin remains in chat. Live coordinates expire. Browser shutdown or loss of connectivity may leave the last point until its timeout. Map tile requests reveal the viewed region to the tile service.
- Keep the backups folder private. Identity dumps contain credentials in hashed form and private realm configuration. The drill never replaces the live database. A full restore would also need matching photo storage, configuration and secrets.

## Monitoring and shutdown

Open [Grafana](http://localhost:3000/d/circleup/circleup-services) with the local user admin and initial password circle-dashboard-local. The CircleUp services dashboard shows availability, request rate, server errors and heap usage. Inspect [Prometheus targets](http://localhost:9090/targets) if a panel is empty. Rates require at least two scrapes.

If a service fails, inspect its logs before restarting it. Check Kafka and Redis when live updates stall. Check objects when an album fails. Check calls and livekit when calls fail. Check location and Redis for live coordinates. If the gateway returns 502 after replacing containers, restart gateway after all four Spring applications have started.

Stop Vite with Ctrl+C in its terminal. From the project root use `docker compose -f compose.yaml -f monitoring.yaml down` to stop the containers while keeping the named volumes. Avoid removing volumes because they contain your data.
