# Sign-in flow

1. React initializes keycloak-js for the circle realm on localhost:8180.
2. Keycloak handles credentials and returns an authorization code to localhost:5173.
3. The adapter exchanges the code using PKCE. Tokens stay in memory.
4. The interface displays account claims. Sign out ends the login session and returns to the protected home page.

Docker runs only keycloak and postgres. Check with **docker compose ps**. PostgreSQL stays internal. The separate feature/identity-location branch contains direct location sharing.
