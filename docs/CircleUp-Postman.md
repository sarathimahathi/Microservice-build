# CircleUp · Postman testing guide

This is a practice lab for the local Docker stack. Use the full **CircleUp.postman_collection.json**. You do not need the earlier four-request starter collection. The requests go to **http://localhost:9080** through APISIX. The tables below show the rest of each URL, the account, the expected HTTP code and the exact check for each numbered request. The collection already contains the headers, sample bodies and assertions.

## Start with one request

1. Open Docker Desktop. From the folder containing CircleUp’s root compose.yaml, run the commands below. If the frontend is already on port 5173, skip the last two lines.
   
```powershell
docker compose up -d
docker compose ps
Set-Location frontend
npm.cmd run dev
```

2. Open [Postman Desktop](https://www.postman.com/downloads/) in a private workspace. Click **Import**, select **CircleUp.postman_collection.json**, and open **CircleUp · Local microservices**. Use the desktop app because the APIs are on your own laptop. [Postman import guide](https://learning.postman.com/docs/getting-started/importing-and-exporting/importing-data/).
3. Select **00.01 Discover Keycloak → Send**. Look for **200 OK** and the issuer ending in `/realms/circle`. Open **Test Results** to see the assertions.
4. Send **00.02 Anonymous groups**. A green test with **401 Unauthorized** means a stranger was correctly refused. Run the rest of folder 00 the same way. No login is needed.
5. For each request, inspect **Authorization** to see who is calling, **Params** for filters, **Body** for data being sent, and **Scripts → Post-response** for the checks. GET reads, POST sends an action or creates, PUT sets or updates, PATCH changes part of a record and DELETE removes.

## Sign in with two disposable accounts

1. In Chrome or Edge, open [local CircleUp](http://localhost:5173) in a normal window for A and a separate private window for B. Create two new test accounts with different email addresses. Finish profile registration and wait for chat encryption to be ready. Do not use personal accounts, existing contacts or a production server. Keep the two windows open.
2. In A’s window press F12, select **Network → Fetch/XHR**, reload and select a successful **GET /api/groups**. Under **Headers → Request Headers → Authorization**, copy just the characters after `Bearer `. This is the short-lived CircleUp access token. Do not use a password, ID token, Google client secret or refresh token.
3. Open Postman **Vault**, create a local secret called **circleup-owner**, and paste A’s token. Repeat for B using **circleup-member**. If you configure allowed domains for these secrets, allow only localhost. Keep tokens, invite URLs and sensitive responses private. Do not paste them in chat, shared collection variables or source code. [Postman Vault references](https://learning.postman.com/docs/use/postman-vault/use-vault-secrets/).
4. Send 01.01 and 01.02 to check A. In the Runner, 01.02 and 01.03 compare the two user IDs. If an authenticated request returns 401, reload the website and update the appropriate Vault entry. Admin credentials are not needed for folders 00–08.

## Run the complete automated workflow

1. In **Collections**, select the collection itself and open **Variables**. Change the local value of `runWorkflow` from `NO` to `YES` in capital letters. Leave `manualStep` empty. Save. Do not select an unrelated environment. Use fresh tokens for both accounts.
2. Choose **Run collection → Run manually**. Select folders **00 through 08** in their original order. Set **1 iteration** and **0 ms delay**. Use the local desktop runner. Do not save response bodies or persist variable changes. Run all nine folders together. [Postman runner instructions](https://learning.postman.com/docs/collections/running-collections/intro-to-collection-runs/).
3. IDs, invitation codes, event dates and test markers are held only during the run with `pm.variables`. Sending 02–08 one at a time or running one of those folders alone will skip dependent steps. The collection guards the generated group and will not use a manually entered gid for the automated workflow.
4. Expect **110 requests** with a possible repeat of 06.04 while waiting for Kafka. Some 400, 401, 403, 404 and 409 responses are intentional. Compare each with the expected column. A green status check means the service returned the specified response.
5. Verify **08.05** returns **204**, then set `runWorkflow` back to `NO`. If interrupted, check A and B for the group named **PM** followed by this run’s unique tag shown in 02.02. End any test calls, cancel any remaining test event, then have the current owner delete only that generated group via Group info. Test accounts, direct chat, call history and some alerts remain. Do not erase your database to clean up.
6. To test reminders separately, create another test event in the browser at least five minutes ahead, set the reminder to one minute, and have B choose Going. Keep notifications enabled. Leave the event open until the reminder is due and check the bell and 01.10 for A. The Runner cancels its test event before the reminder time.

## Optional requests and manual setup

Folders **09–11** are excluded from the normal run. For one of these tests, leave `runWorkflow` at `NO`, set `manualStep` to that request’s exact number, for example `09.07`, save, and click **Send** on that request. Clear `manualStep` when finished. Never run the entire collection with a manual step enabled.

- Create a separate disposable group as A. Set the collection variable `gid` to its id from 01.05. For contact invitations leave B outside the group. Set `contact` to B’s verified email or registered phone, then send **09.03 → 09.07 → 09.04**. If B has no verified contact, use the normal join link from the website. The invite ticket differs from the group join code.
- Set `memberUid` to B’s uid from 01.03. To test administration use a separate authorized test administrator and the Vault secret `circleup-admin`. Do not give yourself administrative permission to make a test pass. If no test administrator is available, skip 10. Set `reportId` from the reports array in 10.01.
- For chat, use a test group containing only A and B. Send a harmless message and a small test attachment in the actual web app. Read message IDs from the response to GET `/api/chat/<gid>/messages` in the browser Network tab. Set `messageId` and `mediaId` to the respective numeric IDs. Use a browser-generated device ID or backup hash only for the matching test account.
- Keep the original request bodies unchanged for rejection tests. The manual encrypted message templates deliberately contain placeholders. Successful encryption depends on the application. See the browser steps after the tables.

## 00 · Start here · Gateway and JWT

No login needed. A 401 is a passing result on protected routes. All requests use the local APISIX gateway.

| Step | Account | Request | Expect | What to check |
|---|---|---|---|---|
| 00.01 Discover Keycloak | — | `GET /realms/circle/.well-known/openid-configuration` | 200 | Check issuer and authorization endpoints. |
| 00.02 Anonymous groups | — | `GET /api/groups` | 401 | Missing bearer token is refused. |
| 00.03 Anonymous chat | — | `GET /api/chat/unread` | 401 | Missing bearer token is refused. |
| 00.04 Anonymous location | — | `GET /api/location/00000000-0000-0000-0000-000000000000` | 401 | Missing bearer token is refused. |
| 00.05 Anonymous events | — | `GET /api/events/00000000-0000-0000-0000-000000000000` | 401 | Missing bearer token is refused. |
| 00.06 Anonymous calls | — | `GET /api/calls/rooms/00000000-0000-0000-0000-000000000000` | 401 | Missing bearer token is refused. |
| 00.07 Anonymous notifications | — | `GET /api/notifications` | 401 | Missing bearer token is refused. |

## 01 · Accounts · Read only

Use separate, fully registered test accounts A and B. Run these before the write steps in the same iteration.

| Step | Account | Request | Expect | What to check |
|---|---|---|---|---|
| 01.01 Check bearer access | A | `GET /api/groups/authorize` | 200 | Member or administrator role required. |
| 01.02 Identify owner | A | `GET /api/groups/profile` | 200 | Save ownerUid from the authenticated profile. |
| 01.03 Identify member | B | `GET /api/groups/profile` | 200 | Save memberUid from the authenticated profile. |
| 01.04 My rules | A | `GET /api/groups/rules` | 200 | Check membership limits and enabled features. |
| 01.05 My groups | A | `GET /api/groups` | 200 | An empty list is valid. |
| 01.06 Archived groups | A | `GET /api/groups/archived` | 200 | An empty list is valid. |
| 01.07 Pending invitations | A | `GET /api/groups/inbox` | 200 | An empty list is valid. |
| 01.08 Direct chats | A | `GET /api/chat/direct` | 200 | An empty list is valid. |
| 01.09 Unread chats | A | `GET /api/chat/unread` | 200 | An empty list is valid. |
| 01.10 My notifications | A | `GET /api/notifications?limit=20&offset=0` | 200 | An empty list is valid. |
| 01.11 Incoming calls | A | `GET /api/notifications/rings` | 200 | An empty list is valid. |
| 01.12 Admin permission boundary | A | `GET /api/groups/manage` | 403 | Use an ordinary member, not an administrator. |

## 02 · Groups · Create a test room

Begin the disposable workflow. Use a single Runner iteration. A creates a uniquely named group, then B joins using its invite.

| Step | Account | Request | Expect | What to check |
|---|---|---|---|---|
| 02.01 Reject an empty group name | A | `POST /api/groups` | 400 | Invalid input should be rejected. |
| 02.02 Create group | A | `POST /api/groups` | 200 | Save gid and invite for this run only. |
| 02.03 Read group | A | `GET /api/groups/{{gid}}` | 200 | Owner sees the invite. |
| 02.04 Rename group | A | `PUT /api/groups/{{gid}}` | 200 | Name changes on this test group only. |
| 02.05 Deny outsider calendar | B | `GET /api/events/{{gid}}` | 403 | B is still outside this group. |
| 02.06 Deny outsider calls | B | `GET /api/calls/rooms/{{gid}}` | 403 | B cannot read call history yet. |
| 02.07 Join by link | B | `POST /api/groups/join/{{invite}}` | 200 | B becomes the second member. |
| 02.08 Reject non-owner rename | B | `PUT /api/groups/{{gid}}` | 403 | Group permissions prevent a member renaming it. |
| 02.09 Archive | B | `PUT /api/groups/{{gid}}/archive/true` | 200 | Hide this group for B. |
| 02.10 Verify archive | B | `GET /api/groups/archived` | 200 | Find the test group in B’s archive. |
| 02.11 Restore | B | `PUT /api/groups/{{gid}}/archive/false` | 200 | Return the group to B’s chat list. |

## 03 · Chat · Membership and encryption

Chat membership updates asynchronously after a group join. No private keys or plaintext messages are uploaded. The two legacy routes should redirect without following the redirect.

| Step | Account | Request | Expect | What to check |
|---|---|---|---|---|
| 03.01 Room membership | B | `GET /api/chat/{{gid}}/access` | 200 | Wait briefly for Kafka to propagate membership. |
| 03.02 Start direct chat | A | `POST /api/chat/direct/{{memberUid}}` | 200 | Creates or reuses a direct room between A and B. |
| 03.03 Block direct-chat events | A | `GET /api/events/{{directId}}` | 403 | Events are limited to groups. |
| 03.04 Chat socket ticket | A | `POST /api/chat/ticket` | 200 | A one-use WebSocket ticket, not a JWT. |
| 03.05 Pending delivery | A | `GET /api/chat/pending?after=0` | 200 | Pending encrypted messages since cursor 0. |
| 03.06 Message deletions | A | `GET /api/chat/deletions` | 200 | Deletion markers for A. |
| 03.07 Group history | A | `GET /api/chat/{{gid}}/messages?after=0` | 200 | Messages may be empty. |
| 03.08 Request lookup | A | `GET /api/chat/{{gid}}/sent/{{$guid}}` | 200 | New request ID should have no result. |
| 03.09 Group public keys | A | `GET /api/chat/{{gid}}/keys` | 200 | Both test users must finish chat setup. |
| 03.10 Restore credentials | A | `GET /api/chat/restore-passkeys` | 200 | Private test account only. Do not share responses. |
| 03.11 Get my identity | A | `GET /api/chat/identity` | 200 | Contains a protected key envelope. Never export this response. |
| 03.12 Look up author | A | `GET /api/chat/{{gid}}/author/{{memberUid}}` | 404 | B has not sent a message in this new group yet. |
| 03.13 Check an unused device | A | `GET /api/chat/devices/{{$guid}}` | 200 | A new device ID has zero available keys. |
| 03.14 Legacy redirect GET | A | `GET /api/groups/{{gid}}/messages` | 307 | Redirect to the encrypted chat route. Auto-follow is disabled. |
| 03.15 Legacy redirect POST | A | `POST /api/groups/{{gid}}/messages` | 307 | Redirect to the encrypted chat route. Auto-follow is disabled. |
| 03.16 Reject plaintext | A | `POST /api/chat/{{gid}}/messages` | 400 | Deliberately invalid payload. A passing test rejects it. |
| 03.17 Reject empty receipts | A | `POST /api/chat/{{gid}}/receipts` | 400 | Deliberately invalid payload. A passing test rejects it. |
| 03.18 Reject invalid identity | A | `POST /api/chat/identity` | 400 | Deliberately invalid payload. A passing test rejects it. |
| 03.19 Reject invalid key upload | A | `POST /api/chat/devices/{{$guid}}` | 400 | Deliberately invalid payload. A passing test rejects it. |
| 03.20 Reject invalid passkey | A | `POST /api/chat/restore-passkeys` | 400 | Deliberately invalid payload. A passing test rejects it. |
| 03.21 Reject invalid backup | A | `POST /api/chat/backups` | 400 | Deliberately invalid payload. A passing test rejects it. |
| 03.22 Missing history backup | A | `GET /api/chat/backups/0000000000000000000000000000000000000000000000000000000000000000` | 200 | No backup exists for this test hash. |
| 03.23 Reject missing file | A | `POST /api/chat/{{gid}}/media` | 400 | Tests missing multipart file validation. |
| 03.24 Issue outbox token | A | `POST /api/chat/outbox-ticket` | 200 | Temporary outbox credential. Revoke immediately in the next step. |
| 03.25 Revoke outbox token | Outbox | `POST /api/chat/background?action=revoke` | 200 | Uses only X-Circle-Outbox. No bearer token. |

## 04 · Location · Synthetic coordinates

Uses fictional test coordinates, never your GPS. Locations expire after five minutes. Both are removed here.

| Step | Account | Request | Expect | What to check |
|---|---|---|---|---|
| 04.01 Reject invalid latitude | A | `PUT /api/location/{{gid}}` | 400 | Latitude must be between -90 and 90. |
| 04.02 Share location | A | `PUT /api/location/{{gid}}` | 200 | Use epoch milliseconds for until. |
| 04.03 Read shared positions | B | `GET /api/location/{{gid}}` | 200 | B sees A’s sample coordinates. |
| 04.04 Location socket ticket | A | `POST /api/location/{{gid}}/ticket` | 200 | Use within 20 seconds for a live connection. |
| 04.05 Drop test pin | A | `POST /api/location/{{gid}}/pins` | 200 | Save a temporary pin. |
| 04.06 Remove test pin | A | `DELETE /api/location/{{gid}}/pins` | 200 | Clear A’s test pin. |
| 04.07 Stop sharing | A | `DELETE /api/location/{{gid}}` | 200 | Clear A’s live share. |

## 05 · Events · RSVP and updates

An event starts tomorrow in UTC. B joins, checks the roster and attempts a forbidden edit. A then edits and cancels the event.

| Step | Account | Request | Expect | What to check |
|---|---|---|---|---|
| 05.01 Create event | A | `POST /api/events/{{gid}}` | 201 | Host occupies one seat. Save eventId. |
| 05.02 Group calendar | B | `GET /api/events/{{gid}}?status=UPCOMING&page=0` | 200 | B can see upcoming events. |
| 05.03 My hosted events | A | `GET /api/events/{{gid}}/mine/created` | 200 | A’s calendar should include the new event. |
| 05.04 Read event | B | `GET /api/events/{{gid}}/{{eventId}}` | 200 | Check title and time zone. |
| 05.05 RSVP going | B | `PUT /api/events/{{gid}}/{{eventId}}/rsvp` | 200 | Other options are MAYBE, NOT_GOING or WAITLISTED when full. |
| 05.06 My attended events | B | `GET /api/events/{{gid}}/mine/attending` | 200 | B’s attending list. |
| 05.07 Participants | A | `GET /api/events/{{gid}}/{{eventId}}/participants` | 200 | Two Going responses. |
| 05.08 Reminder schedule | A | `GET /api/events/{{gid}}/{{eventId}}/reminders` | 200 | Scheduled times do not prove delivery. |
| 05.09 Member cannot edit | B | `PUT /api/events/{{gid}}/{{eventId}}` | 403 | Only A may edit. |
| 05.10 Edit event | A | `PUT /api/events/{{gid}}/{{eventId}}` | 200 | Change venue to Library. |
| 05.11 Change history | A | `GET /api/events/{{gid}}/{{eventId}}/history` | 200 | Check creation and edit entries. |
| 05.12 Cancel event | A | `POST /api/events/{{gid}}/{{eventId}}/cancel` | 200 | Only cancel this run’s event. |
| 05.13 Closed RSVP | B | `PUT /api/events/{{gid}}/{{eventId}}/rsvp` | 409 | Cancelled events reject further RSVP changes. |

## 06 · Notifications · Delivery

Wait for the asynchronous event notification. Only a notice whose body contains this run’s unique tag is marked read or deleted. Use a fresh B with notifications enabled.

| Step | Account | Request | Expect | What to check |
|---|---|---|---|---|
| 06.01 Get event preferences | B | `GET /api/notifications/preferences/EVENT` | 200 | Save the existing setting for the next request. |
| 06.02 Round-trip preferences | B | `PUT /api/notifications/preferences/EVENT` | 200 | Write the same values back to B. |
| 06.03 Socket ticket | B | `POST /api/notifications/ticket` | 200 | Request a fresh notification ticket. |
| 06.04 Find event notice | B | `GET /api/notifications?limit=50&offset=0` | 200 | Retry for about 11 seconds while Kafka delivers. Save noticeId. |
| 06.05 Notification privacy | A | `GET /api/notifications/{{noticeId}}` | 404 | A cannot read B’s notification. |
| 06.06 Read notice | B | `GET /api/notifications/{{noticeId}}` | 200 | B sees its own event notification. |
| 06.07 Mark one read | B | `PATCH /api/notifications/{{noticeId}}/read` | 200 | Only this test alert changes. |
| 06.08 Unread count | B | `GET /api/notifications/unread-count` | 200 | Count may include other event changes. |
| 06.09 Delete test alert | B | `DELETE /api/notifications/{{noticeId}}` | 204 | Remove only the matched alert. |
| 06.10 Register mock device | B | `POST /api/notifications/devices` | 204 | Temporary test ID. This does not exercise push delivery. |
| 06.11 Remove mock device | B | `DELETE /api/notifications/devices` | 204 | Temporary test ID. This does not exercise push delivery. |
| 06.12 Block member notice creation | A | `POST /api/notifications` | 403 | Publishing requires a service identity. |
| 06.13 Block member event publishing | A | `POST /api/notifications/events` | 403 | Publishing requires a service identity. |

## 07 · Calls · Voice, video and links

Requires LiveKit and two test accounts. Run continuously so calls do not expire. These requests may ring B. No microphone or camera is turned on.

| Step | Account | Request | Expect | What to check |
|---|---|---|---|---|
| 07.01 Start group voice | A | `POST /api/calls/rooms/{{gid}}` | 200 | Save the callId. |
| 07.02 Call details | A | `GET /api/calls/{{callId}}` | 200 | Check participant map and group. |
| 07.03 Reject token before joining | B | `POST /api/calls/{{callId}}/token` | 403 | Invitation alone does not grant media access. |
| 07.04 Heartbeat | A | `POST /api/calls/{{callId}}/heartbeat` | 200 | A is still connected. |
| 07.05 Join voice | B | `POST /api/calls/{{callId}}/join` | 200 | B answers the call. |
| 07.06 Get LiveKit access | B | `POST /api/calls/{{callId}}/token` | 200 | Returns sensitive media credentials. Do not share. |
| 07.07 Mute participant | B | `PATCH /api/calls/{{callId}}/mute` | 200 | B changes its own mute state. |
| 07.08 Member cannot end for everyone | B | `POST /api/calls/{{callId}}/end` | 403 | Host-only permission check. |
| 07.09 Member leaves | B | `POST /api/calls/{{callId}}/leave` | 200 | A remains. |
| 07.10 End voice | A | `POST /api/calls/{{callId}}/end` | 200 | A ends the group call. |
| 07.11 Call history | A | `GET /api/calls/rooms/{{gid}}` | 200 | Group call is recorded. |
| 07.12 Start direct video | A | `POST /api/calls/rooms/{{directId}}` | 200 | B may hear a video ringtone. |
| 07.13 Decline direct video | B | `POST /api/calls/{{callId}}/decline` | 200 | Only a direct recipient can decline. |
| 07.14 Create video link | A | `POST /api/calls/rooms/{{gid}}/links` | 200 | Omit startsAt for an instant link. Do not share the link. |
| 07.15 Preview link | B | `GET /api/calls/links/{{linkId}}` | 200 | B can inspect the group link. |
| 07.16 Start link meeting | A | `POST /api/calls/links/{{linkId}}/join` | 200 | First entrant becomes the host. |
| 07.17 End link meeting | A | `POST /api/calls/{{callId}}/end` | 200 | Close the meeting opened by A. |

## 08 · Groups · Ownership and cleanup

This is the default final folder. It will act only on the generated group. Test profiles, direct chat, call history and other notifications can remain.

| Step | Account | Request | Expect | What to check |
|---|---|---|---|---|
| 08.01 Transfer to B | A | `PUT /api/groups/{{gid}}/owner/{{memberUid}}` | 200 | Assign B as owner. |
| 08.02 Return ownership | B | `PUT /api/groups/{{gid}}/owner/{{ownerUid}}` | 200 | B transfers ownership back to A. |
| 08.03 Remove B | A | `DELETE /api/groups/{{gid}}/members/{{memberUid}}` | 200 | A removes the test member. |
| 08.04 Verify revoked access | B | `GET /api/groups/{{gid}}` | 403 | B no longer has group access. |
| 08.05 Delete disposable group | A | `DELETE /api/groups/{{gid}}` | 204 | A deletes the generated group only. |

## 09 · Optional · Profiles, invitations and inbox

Manual only. Use a separate disposable group and set gid yourself. Enter exactly one step number in manualStep before clicking Send. Clear manualStep afterward.

| Step | Account | Request | Expect | What to check |
|---|---|---|---|---|
| 09.01 Complete profile | A | `POST /api/groups/profile` | 200 | Only for a new test user requiring onboarding. Sample date for a fictional adult. |
| 09.02 Rename profile | A | `PUT /api/groups/profile` | 200 | Changes A’s display name. Save the previous name to restore it. |
| 09.03 Invite by contact | A | `POST /api/groups/{{gid}}/invite` | 200 | Use B’s verified email or registered phone before B joins. HTTP 200 does not confirm a match. |
| 09.04 Answer invite | B | `POST /api/groups/inbox/{{inviteTicket}}/true` | 200 | Set inviteTicket from the matching inbox ID in B’s 09.07 response. Change true to false to decline. |
| 09.05 Report test group | B | `POST /api/groups/{{gid}}/report` | 200 | B must be a member. Creates a moderation report. |
| 09.06 Read all notifications | B | `PATCH /api/notifications/read-all` | 200 | Marks every notification of B as read. Use a dedicated test account. |
| 09.07 Read my invite inbox as B | B | `GET /api/groups/inbox` | 200 | Run after 09.03 and before 09.04. Copy the invitation ID, not the group ID. |

## 10 · Optional · Administration

Admin token only. These change policy and user data. Never use real accounts. Use a disposable scope and restore old settings afterward.

| Step | Account | Request | Expect | What to check |
|---|---|---|---|---|
| 10.01 Dashboard | Admin | `GET /api/groups/manage` | 200 | View people, groups and reports. Keep response private. |
| 10.02 Read scoped rules | Admin | `GET /api/groups/rules?scope=postmanQA` | 200 | Inspect policy first. The default can be returned for a new scope. |
| 10.03 Save test policy | Admin | `PUT /api/groups/rules?scope=postmanQA` | 200 | Writes only the postmanQA scope. |
| 10.04 Assign test profile | Admin | `PUT /api/groups/manage/users/{{memberUid}}` | 200 | Set memberUid to B’s UID. This example clears the phone field. |
| 10.05 Assign test group | Admin | `PUT /api/groups/manage/groups/{{gid}}` | 200 | Changes the test group scope and enables the group. |
| 10.06 Resolve report | Admin | `PUT /api/groups/manage/reports/{{reportId}}` | 200 | Set reportId to the numeric ID of the test report from 10.01. |

## 11 · Optional · Encrypted chat

Run on an isolated test room only. Check the guide below before any writes. Never paste private keys, JWTs, passkey data or real chat history into collection variables.

| Step | Account | Request | Expect | What to check |
|---|---|---|---|---|
| 11.01 Reserve device keys | A | `POST /api/chat/{{gid}}/claim` | 200 | Consumes one-time keys. Every member needs an active browser device. A missing device can return 428. |
| 11.02 Send sealed text | A | `POST /api/chat/{{gid}}/messages` | 200 | Use fresh app-generated encrypted test content. Expect 400 for this placeholder. |
| 11.03 Acknowledge a message | B | `POST /api/chat/{{gid}}/receipts` | 200 | B acknowledges a test message sent by A. Use its numeric messageId. |
| 11.04 Upload encrypted media | A | `POST /api/chat/{{gid}}/media` | 200 | Attach app-encrypted bytes and matching fresh envelope. An ordinary image is invalid. |
| 11.05 Download encrypted media | A | `GET /api/chat/{{gid}}/media/{{mediaId}}` | 200 | Use the media message ID. Expect binary ciphertext. |
| 11.06 Message author | A | `GET /api/chat/{{gid}}/author/{{memberUid}}` | 200 | B must have sent a message in this room. |
| 11.07 Delete test message | A | `DELETE /api/chat/{{gid}}/messages/{{messageId}}?scope=me` | 200 | Hides the message for A. Only the sender can use scope=everyone. |
| 11.08 Check device stock | A | `GET /api/chat/devices/{{deviceId}}` | 200 | Use A’s browser device UUID to see its remaining key count. |
| 11.09 Read backup | A | `GET /api/chat/backups/{{backupHash}}` | 200 | Use a test history hash of 64 lowercase hex characters. Missing entries return an empty object. |

## Encrypted chat and real-time checks

1. To check real delivery, sign in as A and B on separate browser profiles with DevTools Network open. Open the same disposable room. Send a message and a file. Expect readable content in B’s window, encrypted content in the network request and no plaintext in the API history. Refresh both browsers and check that delivery and read indicators survive.
2. The client creates its own identity, registers devices, publishes signed keys and claims one-time keys before sending. A real encrypted send needs an unused claim for the current room and matching device roster. Previously sent payloads cannot be reused as new messages. Use the browser for valid message, media, identity, device, backup and passkey writes. In Postman, 03.16–03.23 test rejection and missing data. Manual steps 11.02 and 11.04 describe the transport shape, not an encryption implementation.
3. For those browser-only successes, check **POST /api/chat/identity** on first registration, **POST /api/chat/devices/{device}** during key publication, and **POST /api/chat/{room}/claim** before sending. Expect 200 for successful writes. Missing device setup may return 428. Where a supported test passkey is configured, inspect **POST /api/chat/restore-passkeys** when enabling recovery and **POST /api/chat/backups** after sending. Never export the response bodies or send private key material through Postman.
4. The background worker uses a separate token instead of the account bearer. 03.24 and 03.25 issue then revoke a test token. For prepare/send success queue an offline message in the browser and reconnect. Check the worker’s **POST /api/chat/background** actions and verify exactly one message reaches B.
5. For WebSockets, use the browser **Network → WS** view alongside Postman. An open connection should show HTTP 101. Chat uses `/ws/chat` and location uses `/ws/location`, each with a fresh ticket in the `circle` subprotocol negotiation. Notifications use `/ws/notifications?ticket=…`. Tickets are single-use and short-lived. The HTTP collection checks their issuance, not the socket stream.
6. To watch notifications in Postman Desktop, set the B Vault token, send a separate POST to `http://localhost:9080/api/notifications/ticket` with Bearer `{{vault:circleup-member}}`, then immediately open **New → WebSocket** and connect to `ws://localhost:9080/ws/notifications?ticket=PASTE_FRESH_TICKET`. Have A create an event in B’s group. Confirm the EVENT frame and B’s bell, disconnect and discard the URL. If the client rejects the handshake, use the browser’s authenticated connection and check its origin.
7. For calls, use A and B in separate browser profiles with camera and microphone permission. Start voice, answer, mute and hang up. Repeat for video, checking both live previews and audio. The API test verifies signaling, permissions and LiveKit token issuance. It cannot verify a real microphone or camera.

## Scope and troubleshooting

The inventory covers the integrated controllers exposed through APISIX. Keycloak discovery is public. The web app handles OAuth login with PKCE. Direct password grants are disabled. Do not use the production Vercel URL for this local practice collection.

The gateway exposes the group and location API specifications at `/docs/groups` and `/docs/location`. The integrated website uses `/api/events/{group}` and `/api/calls`. The separate demo routes under `/api/local`, `/api/v1`, the older events alias, LiveKit webhooks, private gRPC services, Kafka topics, databases and health probes are outside the browser REST contract. No new ports or privileged service credentials are required.

| Symptom | What to do |
|---|---|
| Connection refused | Check Docker Desktop and `docker compose ps`. Use port 9080 for Postman. |
| Skipped steps | Check runWorkflow, the two distinct profile responses, 02.02 and the selected folders. Leave manualStep blank except during a single optional test. |
| Unexpected 401 or 403 | Refresh the correct Vault token. Check the user role, current group membership and the step order. |
| 428 | Complete the profile or initialize encrypted chat for both accounts. |
| 307 followed by a 200 | Disable automatic redirects for the two legacy requests 03.14 and 03.15. |
| 409 during calls | End any active test call, allow stale calls to expire, then retry with fresh tokens. |
| Event missing | Verify EVENT notifications are enabled for B. Inspect Kafka, event-service and notification-service logs locally. |
| 429 or 502 | Wait for rate limits or service startup. Avoid tight retry loops. |
| No matching notification | Only alerts containing this run’s tag are selected. Never replace the ID with a personal notification. |

## Local validation

The last Newman run used two newly registered disposable accounts and supplied their short-lived tokens in memory in place of Desktop Vault references. It completed 110 requests and 173 passing assertions with no failures, including the final 204 group deletion. The optional examples, desktop Vault setup, live hardware and production deployment were not exercised in that run.
