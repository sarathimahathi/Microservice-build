# LooPzyy · Identity, Groups, Chat and Location

[LooPzyy sign-in and social provider setup](docs/OAuth.md)

### Verify email for new accounts

Use a dedicated sender mailbox. For Gmail, enable [2-Step Verification](https://myaccount.google.com/signinoptions/two-step-verification), then create an [app password](https://myaccount.google.com/apppasswords) named LooPzyy. In the untracked root `.env`, set `CIRCLE_SMTP_USER` to the full sender address and `CIRCLE_SMTP_PASSWORD` to the app password without spaces. Keep Google OAuth credentials separate. Other authenticated STARTTLS providers can override `CIRCLE_SMTP_HOST` and `CIRCLE_SMTP_PORT`.

With the local stack running, apply the settings from the project root with `docker compose run --rm --no-deps oauth`. Register with an inbox you control, check that access waits for confirmation, and open the emailed link on the computer running LooPzyy. Localhost links only work on that computer.

Keycloak assigns the Verify Email required action to new accounts. Existing accounts keep their previous status. Without sender credentials the setup script leaves the realm unchanged. Removing credentials from the file later does not erase stored Keycloak settings. For deployment, configure the sender separately on the server and use the public HTTPS login address.

[Expenses, group media and moderation — integration map and local checks](docs/IntegratedServices.md)

See [database and Redis failover](docs/HighAvailability.md) for the separate HA deployment and migration requirements.

See [Chat setup and usage](docs/Chat.md) for group and private messages, file sharing, receipts and the PostgreSQL chat schema.

For a shared HTTPS server, PostgreSQL commands, Windows installation and Android release signing, see the [deployment guide](docs/Deployment.md). The root Compose file below is for local development.

This branch keeps the React member and admin screens and the Android WebView shell. Select a group to see its members and open the live map. The app uses live data. The full implementation remains on the Location branch.

| Service | Local port | Responsibility |
|---|---|---|
| Identity (Keycloak) | 8180 | Login, OAuth code flow with PKCE, signed JWTs and roles |
| Groups (Spring Boot) | 8082 | Membership, invitations, registration, reports and scoped rules |
| Chat (Spring Boot) | 8086 internal | Group and private messages, media, receipts and typing over the gateway |
| Location (Spring Boot) | 8084 | Read, update and stop time-limited location sharing |

Docker also runs PostgreSQL for Identity, Groups and Location, Redis for expiring coordinates, Kafka for events and APISIX on 9080 for authorization and routing. See the [implementation walkthrough](docs/Workflow.md) for the current branch and test steps. The [realm configuration](backend/identity/circle.json) defines Identity. It needs no Java wrapper. [Compose](compose.yaml) binds published ports to the local machine.

## Run on Windows

Install Docker Desktop with Linux containers and Node.js 22. From the project root run the following in PowerShell.

```powershell
.\start.ps1
```

Normal startup reuses installed images and builds missing ones. After pulling backend changes, run `.\start.ps1 -Rebuild` to rebuild the services.

For manual startup run **docker compose up -d --build** and then **npm.cmd ci** and **npm.cmd run live** inside frontend. After changing branches, reinstall the frontend dependencies with npm ci. Run **docker compose ps** from the root to check containers.

Open [LooPzyy](http://localhost:5173/) as asha or ravi. The [admin portal](http://localhost:5173/admin.html) uses manager. These seeded local accounts use CircleDemo47! for development only. Keep the stack private. Use the exact localhost origin for login.

- [Step-by-step guide](docs/Guide.md)
- [Verification and test commands](docs/Verification.md)
- [Android setup](mobile/README.md)
- [Swagger](http://localhost:9080/swagger.html)

Stop Vite with Ctrl+C and use **docker compose down** from the root to stop the stack while preserving volumes. The PostgreSQL initialization script runs on new volumes only. Existing full-build data is left intact. If switching back to the full build, rebuild the images and reinstall the corresponding frontend dependencies.

## Backend folders

- [Identity](backend/identity) contains Keycloak realm configuration, default roles and database initialization.
- [API Gateway](backend/api-gateway) contains APISIX configuration and routes on port 9080.
- [Location](backend/location) contains the Spring Boot location API on port 8084.
- [Group](backend/group) contains the Spring Boot groups, profile and membership APIs on port 8082. The Docker service name remains groups.
