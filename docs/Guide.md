# Follow one location share

1. Start the stack as described in the [README](../README.md). Open the member page as asha. Keycloak signs the access token for the circle-api audience. The browser uses the circle-web client. Each Spring service validates the token.
2. Create a group. Groups stores it and its owner membership in PostgreSQL. Copy the invitation from Group info and open it in a private window as ravi. Accept the invitation.
3. Select Live map and choose 15, 60 or 480 minutes. Grant location permission only if you intend to share real coordinates. Map tiles come from OpenStreetMap. Other members can see your location.
4. React sends PUT /api/location/{id} through Vite on 5173 and APISIX on 9080. Location on 8084 calls GET http://groups:8082/api/groups/{id} with the same access token. Groups checks membership. Location verifies the group minimum size and pins rule.
5. Redis stores latitude, longitude and expiry under a group and user key. The selected group refreshes every five seconds. Stop sharing sends DELETE. If the device disconnects, the last location may remain until expiry.
6. Change location permissions for a scope in the admin portal. The existing Groups rules object retains legacy fields for database compatibility. The admin UI edits only group and location settings.

## Swagger exercise

Open [Swagger](http://localhost:9080/swagger.html), select Groups and Authorize as a local test member. Leave the client secret empty. Execute GET /api/groups and copy one group id. Select Location and authorize again if prompted. Use GET /api/location/{id} with that ID. An empty object means nobody is currently sharing or location is disabled.

For synthetic testing only, use PUT on the same endpoint with numeric lat, lng and until. Use 15.49 and 73.82 for example coordinates and generate until in PowerShell with **[DateTimeOffset]::UtcNow.AddMinutes(15).ToUnixTimeMilliseconds()**. Verify the point with GET and clear your own point with DELETE. These operations affect the local group.

Identity uses [Keycloak discovery](http://localhost:8180/realms/circle/.well-known/openid-configuration). The two Spring APIs expose /v3/api-docs. [APISIX](../backend/api-gateway/apisix.yaml) serves them as /docs/groups and /docs/location. Direct requests to 8082 and 8084 bypass gateway rate limits.
