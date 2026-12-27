# CircleUp Development-Only JWT Token Issuer

Temporary local RS256 token issuer for CircleUp development testing.
**NOT FOR PRODUCTION USE.** Never mount `dev-jwt-private.pem` into backend services or frontend containers, and never enable this service in base `compose.member2.yaml`.

## Endpoint

- `POST /api/v1/dev-auth/token` (exposed exclusively via APISIX development route config `dev-mocks/apisix/apisix.dev-mocks.yaml`)
- Body: `{"userId": "dev-user-alice", "persona": "USER"}`
- Response (`Cache-Control: no-store`): `{"accessToken": "...", "tokenType": "Bearer", "expiresIn": 300, "user": {"sub": "dev-user-alice", "roles": ["USER"]}}`

## Constrained Synthetic Personas & Users

- `dev-user-alice`: `USER`, `MODERATOR`, `ADMIN`
- `dev-user-bob`: `USER`, `MODERATOR`
- `dev-user-carol`: `USER`, `MODERATOR`, `ADMIN`
- `dev-user-outsider`: `USER` only (`MODERATOR`/`ADMIN` rejected with `HTTP 400`)

Unknown users, unknown personas, arbitrary payload fields, and invalid combinations are rejected.

## Tests

```sh
docker build -t circleup-local-dev-auth-issuer ./dev-mocks/dev-auth-issuer
docker run --rm circleup-local-dev-auth-issuer python -m unittest discover -s tests -v
```
