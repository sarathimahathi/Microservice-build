# Group service

Develops group lifecycle and membership independently. It owns the `circleup_group` database and validates access JWTs (issuer, audience, expiry and signature), then verifies the caller's current Identity account state and security epoch. Group owner rights come from the group's stored membership, not from a request field or a platform role.

The default development scope is global. Approved region/organization assignment is still a product decision; this service does not accept either field from public requests. The current Policy service rule is checked synchronously for create, group detail, invite, accept and transfer. Group detail reports `forming` and the minimum from the current policy. Creation starts with the owner; the minimum is an operational target during group formation, while the maximum is strictly enforced. Leaving and removing are never blocked by the minimum. A database row lock serializes size changes. The owner must transfer ownership before leaving. Automatic group archival/deletion is out of scope.

Public API:

| Method | Path (prefix /api/v1) | Body |
| --- | --- | --- |
| POST | `/groups` | `{"name":"Weekend runners"}` |
| GET | `/groups?page=0&size=20` | none |
| GET | `/groups/{groupId}` | none |
| POST | `/groups/{groupId}/invitations` | `{"channel":"LINK"}`, `{"channel":"EMAIL","email":"member@example.test"}`, or `{"channel":"PHONE","phone":"+15550000001"}` |
| POST | `/invitations/{token}/accept` | none |
| POST | `/invitations/{token}/decline` | none |
| DELETE | `/groups/{groupId}/members/{userId}` | none |
| POST | `/groups/{groupId}/leave` | none |
| POST | `/groups/{groupId}/transfer-ownership` | `{"newOwnerId":"<member UUID>"}` |

The invitation token is returned at creation only, kept hashed at rest, and must be treated like a password. LINK is single-use; EMAIL and PHONE bind it to one existing account found through Identity, but do not verify control of the contact or send messages. For a local demo, pass tokens privately to the test account. Before real-world use, add verified contacts, notification delivery, service-to-service TLS, rate limiting and log redaction for token paths. Tokens expire after 24 hours by default, configurable from a positive duration up to 7 days. Ownership transfer makes previous pending invitations unusable. A repeat decision by the same invitee does not create another row; a consumed invitation cannot restore a removed membership. A former member cannot rejoin using any token issued before their removal or departure.

`GET /internal/groups/{groupId}/memberships/{userId}` and `GET /internal/groups/{groupId}/memberships` require `X-Internal-Key`. The latter returns active membership snapshots with `userId`, `membershipId`, `active`, `region` and `organization`. Rejoining gives a new membership ID so earlier location shares do not reappear. Other services must independently check current user status before returning sensitive data.

Run the focused tests from the parent checkout with `mvn -pl group-service test`. Tests use H2 and local synthetic HTTP services to exercise the API, expiry, caller status, policy failures and concurrent acceptance. Production latency and handoff to Notifications have not been proven by these tests.
