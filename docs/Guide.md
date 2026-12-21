# CircleUp walkthrough

## 1. Run and sign in

Run `./start.ps1` in PowerShell in the project directory. Docker starts PostgreSQL, Redis, Kafka, object storage, LiveKit, Keycloak, four Spring Boot services, APISIX and monitoring. The script waits for the authentication server and protected API routes, then starts Vite on port 5173. The frontend runs separately from the backend.

Use three browser profiles. Sign in as **asha** in [Chats](http://localhost:5173), **ravi** in a private window and **manager** in [Admin](http://localhost:5173/admin.html). The sample password is **CircleDemo47!**. The users and development credentials are local fixtures. Do not expose this stack to the internet.

Keycloak verifies the password. The React client receives an access token. APISIX routes requests. Spring Security verifies the signature, issuer and audience in each Java service. Groups reads the user ID from that token. Activity passes the same token to Groups before letting someone read group content or write a message.

## 2. Create a group

Click New group and enter a name. Click the chat title to copy an invite link. Open it as Ravi and join. Alternatively invite ravi@example.test after Ravi has first signed in. This puts an invitation in Ravi's CircleUp inbox with Accept and Decline. Phone matching uses a number the operator has verified separately and entered in Admin. It does not send SMS or email.

[Groups.java](../backend/groups/src/main/java/dev/circle/Groups.java) uses a database transaction for creating a group and adding its owner. When someone joins, it locks the group row, checks the current age and capacity rules and then adds one membership row. An owner can transfer ownership or remove a member. Removing a member changes the reusable invitation link.

## 3. Send a message

[main.tsx](../frontend/src/main.tsx) contains the list of groups, the selected group, the message composer and dialogs. [api.ts](../frontend/src/api.ts) sends the access token and converts server errors into messages.

[Activity.java](../backend/activity/src/main/java/dev/circle/Activity.java) writes the message to PostgreSQL. The same transaction adds a small record to the outbox table. [Updates.java](../backend/activity/src/main/java/dev/circle/Updates.java) publishes pending records to Kafka, then deletes acknowledged outbox entries. A consumer tells connected browsers to fetch fresh data. The socket carries a change type, without message text or coordinates. The browser obtains a single-use ticket from an authenticated endpoint. Redis keeps that ticket for 20 seconds and presence for 15 seconds. Each feed request checks membership again. The client also refreshes periodically in case a notification was missed.

## 4. Share photos and locations

Select Album to upload JPEG or PNG. The service checks membership, feature flags, file size, pixel count and total stored bytes. [Photos.java](../backend/activity/src/main/java/dev/circle/Photos.java) converts the image into a JPEG and a smaller thumbnail. PostgreSQL stores their group reference. The MinIO Java client writes to a private SeaweedFS S3 endpoint inside Docker. Click a thumbnail for the processed JPEG. The original bytes and EXIF metadata are not preserved.

Use + and Location pin to leave a permanent point in the chat. Open Live map for a timed share of 15 minutes, one hour or eight hours. Allow location when prompted. Choose Stop sharing to clear it. [Locations.java](../backend/location/src/main/java/dev/circle/Locations.java) writes a Redis entry using the remaining time, so an update never extends the original end time. Coordinates disappear at expiry. Browser sharing needs the selected group open. If a device goes offline, the last point can remain until expiry. MapLibre requests OpenStreetMap tiles when the map opens. The tile provider sees the requested area.

## 5. Split and settle

Asha pays ₹100 for dinner. Select Add expense and choose percentages. Enter 40 for Asha and 60 for Ravi. Open Balances to see Ravi owes Asha ₹60. If Ravi pays ₹20 for a cab split equally, Asha's ₹10 share offsets part of Ravi's debt. The new amount is ₹50. Asha confirms only after receiving the money outside CircleUp.

[Ledger.java](../backend/activity/src/main/java/dev/circle/Ledger.java) stores integer paise. Exact amounts must sum to the bill. Percentages must total 100.00. The largest fractional remainders get leftover paise. The payer gets a positive credit and everyone gets their negative share. The total is zero. Matching the largest positive and negative balances simplifies transfers. A settlement is accepted only from the creditor and only if the displayed amount still matches the ledger. It records a payment without moving money.

## 6. Events and calls

Create an event with a place and local date and time. The browser sends a UTC timestamp. RSVP writes one answer per user per event. A scheduled job adds a reminder to the chat about 15 minutes beforehand. Select Call group in an event, or the phone or camera icon above the chat. The other member can join the active room. Use the LiveKit controls to mute, enable the camera or leave. The host's Leave call button ends the room.

[Calls.java](../backend/calls/src/main/java/dev/circle/Calls.java) creates a room with a participant cap. It signs short-lived room tokens with the server's development secret. LiveKit handles WebRTC. A scheduled job closes expired rooms. [Room.tsx](../frontend/src/Room.tsx) loads the call interface when needed. Browser notification permission is optional in Group info. Native notifications use the mobile shell. An open client is required for these alerts.

## 7. Admin rules

[Policy.java](../backend/groups/src/main/java/dev/circle/Policy.java) controls profile registration, age checks, group sizes, feature switches, upload limits and call limits. Keycloak accounts are separate from CircleUp registration. New users submit a birthday to register their CircleUp profile. Local demo users have a sample birthday of January 1, 2000. Dates are self-declared. Global rules apply at registration. A group uses its assigned region or organization at join and when features are used.

To isolate a change, open Admin, enter a scope such as college, press Load scope, change a setting and save. Assign that scope to a group and press Update. A group below the minimum size stays in setup mode. A lower maximum blocks new joins. Existing members can still leave. New operations read current settings from the server. The browser normally refreshes controls within ten seconds. Active rooms keep their creation limits. Report a group through Group info and resolve it from the operator screen.

## 8. Android

Read [the Android setup](../mobile/README.md). The React Native shell wraps the responsive member app and uses native APIs for permissions, local notifications and optional location updates. This is a hybrid client. It shares the web login and needs the local services running.
