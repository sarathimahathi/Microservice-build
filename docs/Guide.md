# Location API

Swagger uses the circle-swagger client. Authorize with Keycloak and use a Keycloak subject UUID as id. The browser uses circle-web. Spring verifies issuer, audience, expiry and signature. APISIX forwards /api/location/* to location:8084.

- PUT /api/location/{id} writes a point from the signed-in user to the recipient identified by id. Supply numeric lat, lng and until (Unix milliseconds no more than eight hours ahead).
- GET /api/location/{id} shows the caller's outgoing point and any incoming point from this contact. For your own ID only your private point is visible.
- DELETE /api/location/{id} removes only the caller's outgoing point for that recipient.

The server takes the sender exclusively from the verified JWT subject. Redis stores each direction under a separate key with an expiry. The client refreshes the selected pair every five seconds. Existing group-based Redis entries are never read here.
