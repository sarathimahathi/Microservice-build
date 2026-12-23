# CircleUp one-to-one calls

Follow START-HERE.txt for Windows setup. Group calls remain available. Direct calls use the same group membership and a separate two-person room. A group call and multiple independent private calls can run in the same group.

## API

All routes below use /api/v1. In local mode send Authorization with Bearer and the guest token. For the member application use the same-origin browser session and X-Circle-App set to 1.

| Method | Path | Action |
| --- | --- | --- |
| POST | /groups/{groupId}/calls | Send `{"type":"AUDIO","recipientId":2}` or VIDEO. Omit recipientId for a group call. |
| GET | /groups/{groupId}/calls | Visible active and recent calls, up to 20 |
| GET | /calls/{id} | Inspect one call |
| POST | /calls/{id}/join | Accept or rejoin |
| POST | /calls/{id}/decline | Reject a pending invitation |
| POST | /calls/{id}/token | Create the LiveKit room on first use and return a 120-second participant token |
| POST | /calls/{id}/heartbeat | Refresh presence |
| PATCH | /calls/{id}/mute | Send `{"muted":true}` or false. The browser controls the actual microphone. |
| POST | /calls/{id}/leave | Leave a group call or close a private call |
| POST | /calls/{id}/end | Host cancels or ends the room |
| POST | /livekit/webhook | Provider callback with signed JWT and body digest |

The Postman collection uses guest mode. To test a real token, pause after Answer and POST the token route with the caller or recipient session. Keep credentials and generated tokens out of logs.

## Persistence and integration

Use a dedicated PostgreSQL database. Flyway baselines the previous unversioned schema at 0, runs the compatible V1 setup and applies V2 for private calls. Always stop the old app and back up first. Do not share the schema with another Flyway application.

Both user IDs are reserved in ascending order in one transaction. The pending recipient cannot get a token until accepting. A conflict rolls back the new room. Membership uses the included directory. Group-specific rules live in call_policy. Missing rows allow calls with a group limit of 15. For example, run the following in pgAdmin for existing group 10 to allow only group calls with up to eight members.

```sql
INSERT INTO call_policy(group_id, enabled, allow_direct, participant_limit)
VALUES (10,true,false,8)
ON CONFLICT(group_id) DO UPDATE SET enabled=true,allow_direct=false,participant_limit=8;
```

CallStarted, CallRinging and CallEnded are saved in call_events with each state change. LISTEN circleup_calls receives the event ID on commit. Read the matching row by event_id and deduplicate at the consumer. Reconcile from stored rows after any listener downtime. Treat direct call payloads as private. The included member UI polls the incoming list. A separate push service or external broker is not configured.

LiveKit reconnects automatically during transient network loss. Signed participant_left events start a 45-second grace period. A subsequent participant_joined clears it. Events are deduplicated, and stale leaves from an earlier connection are ignored by participant SID. A room_finished event closes the call. Without webhooks the heartbeat timeout is three minutes. Failed provider disconnects can delay release until a retry succeeds. Token expiration limits initial admission and does not time out connected calls. Audio and video are starting modes, so a member may enable a camera later.

For physical testing use two devices, the HTTPS member app and your own LiveKit project. Verify microphone audio in both directions, camera changes, ringtone, reconnect after a brief network loss and room deletion after hang-up.

## Member setup

Start with START-HERE.txt. Use team.ps1 for the member version, then share.ps1.
The former shared code is retired. Team mode requires a personal account.
The first account is created via the operator's private setup URL. A group member
can send a registration link to other people. Keep the link private.

## Architecture

- Spring Boot, Java 21, PostgreSQL and React. LiveKit handles the media.
- Accounts.java provides invitation-based registration, sign-in, sign-out and the incoming call list. Usernames are case insensitive. Passwords use salted PBKDF2 with HMAC-SHA256. Browser sessions use a Secure, HttpOnly, SameSite=Strict cookie with a seven-day lifetime.
- TeamAccess gates routes in member mode. Requests send X-Circle-App and use same-origin cookies. DemoDirectory maps a valid session to the member ID. CallController checks group membership, and CallService checks participation and host privileges.
- Members.jsx polls GET /api/v1/account/incoming every three seconds while idle, including on the groups screen and in other lobbies. Accept joins the exact pending call with the microphone. Decline dismisses group prompts locally and ends private calls on the server. There is no native push or background worker. People who already joined can rejoin from the group.
- The call creator is the host for that call. A different member can host the next one. Only the host can end for everyone. The final participant leaving also closes the call. Call history retains the original mode. Camera changes leave the room and timer intact.
- This temporary account directory is separate from the future Identity and Group services. It does not issue CircleUp JWTs. The backend still issues LiveKit tokens.
- This demo has a shared login rate limit, no account recovery, no administrator dashboard and no invitation revocation UI. Avoid sensitive data. It is intended for a small trusted team.

## Build and tests

A runnable JAR is included. For a source build run npm ci and npm run build in frontend, then mvn clean package from the project root. Set TEST_DB_URL to a separate PostgreSQL test database before Maven tests. The test role must be able to create schemas. The scripts prefer a local target JAR when one exists.

Standalone start.ps1 runs the previous localhost-only guest demo. Stop sharing first. Its check-capacity.ps1, check-start.ps1, demo.ps1, frontend/check.mjs and frontend/recovery.mjs exercise that local mode only. Do not tunnel it. The member browser test requires an empty disposable database, member mode, a disposable CIRCLEUP_FIRST value and CHROME_PATH. It creates real test accounts and calls in that database.

## One active group call per account

The partial unique index one_open_call_per_user enforces one open session per user ID across all rooms. Concurrent start and join requests use the same transactional insert. A conflicting insert returns HTTP 409 and rolls back any new room. Rejoining the original room remains idempotent. Incoming call queries exclude accounts busy elsewhere.

LiveKit and API-only sessions send heartbeats. A session with no media token or heartbeat is also eligible for cleanup after three minutes, checked every five seconds. Existing duplicates are reconciled during the initial migration by latest media heartbeat, presence heartbeat or join time, with session ID as tie breaker. Stop old instances and active calls before upgrading. Database cleanup does not disconnect old media clients during migration.
