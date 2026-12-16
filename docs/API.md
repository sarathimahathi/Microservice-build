# API walkthrough

Use the gateway at `http://localhost:8080`. Prefer fictional data. Use a different account for the invitee.

1. Register `POST /api/v1/auth/register` with JSON like
   `{"email":"member@circleup.test","password":"a-long-local-password","dateOfBirth":"2000-01-15","displayName":"Demo Member"}`.
2. Log in: `POST /api/v1/auth/login` with email and password. Store `accessToken` privately as the Postman bearer token. `GET /api/v1/users/me` returns the authenticated profile. Refresh/logout use `POST /api/v1/auth/refresh` and `POST /api/v1/auth/logout` with `{"refreshToken":"..."}`. The refresh token is not the bearer token for domain endpoints.
3. Create a group: `POST /api/v1/groups`, body `{"name":"Saturday group"}`. Save `groupId`. Use `GET /api/v1/groups` to list your groups, or `GET /api/v1/groups/{groupId}` for one group.
4. Invite: as owner, `POST /api/v1/groups/{groupId}/invitations` with `{"channel":"LINK"}`. Treat the returned token as sensitive and pass it only to the demo invitee. As invitee, `POST /api/v1/invitations/{token}/accept` (no body) or use `/decline`. Repeat the acceptance with the same intended account to see it does not create another membership.
5. Start a live share: `POST /api/v1/groups/{groupId}/location-sessions` with `{"durationMinutes":10}`; save the returned `id`. Update it with `PUT /api/v1/location-sessions/{id}` and `{"latitude":12.3456,"longitude":76.5432}`. A current member can read `GET /api/v1/groups/{groupId}/locations` or stream snapshots from `GET /api/v1/groups/{groupId}/locations/stream`. Stop with `DELETE /api/v1/location-sessions/{id}`.
6. Drop a one-time pin: `POST /api/v1/groups/{groupId}/location-pins` with the same position shape. Delete it with `DELETE /api/v1/location-pins/{id}`. No history API is exposed.
7. Owner operations: `DELETE /api/v1/groups/{groupId}/members/{userId}` or `POST /api/v1/groups/{groupId}/transfer-ownership` with `{"newOwnerId":"..."}`. A member can use `POST /api/v1/groups/{groupId}/leave`.
8. As an explicit demo admin: `GET /api/v1/admin/policies`; create a version with `POST /api/v1/admin/policies`; publish with `POST /api/v1/admin/policies/{version}/publish`. See the [policy module](../policy-service/README.md) for exact payload, precedence and history. A non-admin is rejected; never grant admin privileges by claiming the role in a request body.
9. Administrative account status: `PATCH /api/v1/admin/users/{id}/status` with `{"status":"SUSPENDED"}` or `{"status":"ACTIVE"}`.

The server validates permissions, group sizes and configured age gates. Failed authentication differs from a valid user not allowed to view a resource. No protected data is returned merely because a client knows a group or session ID.
