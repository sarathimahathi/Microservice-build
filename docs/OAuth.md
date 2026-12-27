# CircleUp Google sign-in

Google is the only social provider. Both password and Google sign-in use the same Keycloak realm and PKCE flow.

1. In [Google Auth Platform](https://console.cloud.google.com/auth/clients), open the Web application client for CircleUp. Configure the consent screen and add testers if needed.
2. Register the exact local redirect URI `http://localhost:8180/realms/circle/broker/google/endpoint`. For production use `https://YOUR-BACKEND-HOST/realms/circle/broker/google/endpoint`.
3. Put `GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET` in the ignored .env beside the active compose.yaml. For local use this is the repository root. For the server use deploy/.env. Never put the secret in frontend variables.
4. Start Keycloak with `docker compose up -d keycloak` and run `docker compose run --rm oauth` in the same directory. Repeat the setup job after rotating credentials. Missing variables leave existing provider settings unchanged.
5. Open CircleUp in a private window. Click Continue with Google on Login or Sign up. Complete any missing profile fields or account linking prompts. Verify a returning login opens the same account.

Google only displays the full secret at creation. If lost, follow [Google's secret rotation instructions](https://support.google.com/cloud/answer/15549257). Keep old secrets active until all clients have been migrated.
