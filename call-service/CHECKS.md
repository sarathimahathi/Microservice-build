# Verification notes

The Maven package build and the Vite production build passed. Nine integration tests passed with Java 21 and PostgreSQL 17.5 in a temporary database on the build machine.

- Host and guest lifecycle including duplicate joins, mute, unauthorized end and closed-call rejection
- Last participant leaving and group reuse
- Fifteen-person limit, rejection of guest 16 and reuse of a free seat
- Invalid requests, unknown call and participant checks
- Signed tokens and simulated LiveKit room administration
- Provider HTTP 401, 429 and 502 with HTML bodies return safe, actionable JSON errors
- Expired media session cleanup and video grants
- Two users competing for the last place
- Guest registration, new groups, membership isolation and invite-based joining

Chromium checks passed using separate desktop and mobile-sized browser contexts through a local HTTPS test proxy in team mode. Checked denied requests with missing and incorrect team codes, valid registration and invite, participant names, mute/unmute, end, history and group separation in API-only mode. The certificate was generated for the test proxy.

LiveKit administration used a local HTTP test double with actual JWT signing and verification and a check on the requested 15-person room limit. There were no live cloud credentials or physical phones available. Real LiveKit Cloud media, Cloudflare connectivity, Windows startup and a simultaneous 15-device media load test remain to be verified on your equipment.

All five scripts passed PowerShell 7 syntax parsing. The check-capacity.ps1 script passed all three checks against the packaged local app using PowerShell 7 on Linux. No live tunnel was opened.

check-start.ps1 was tested on PowerShell 7 with simulated success and failure replies. The script writes separate test records through the local API. It does not require or display API keys.

## Connection recovery update

This build replaces the React assets in the bundled Spring Boot JAR. It keeps the previous Java backend and database schema. The recovery test uses a real local Spring Boot instance and PostgreSQL with a simulated media connection, token and heartbeat replies. Run node frontend/recovery.mjs after installing the frontend dependencies while running the app in local mode. It creates a test group and call. A real public Cloudflare link, phone and Windows tunnel launcher still require a test on your network.
