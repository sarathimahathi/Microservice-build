# CircleUp Development-Only Mock Group Service

Temporary local testing substitute for external Group Service authorization.
**Never use in production.** Base `compose.member2.yaml` remains fail-closed by default.

## Supported Endpoints

- `GET /api/groups/{groupId}` — Used by `media-service` (`CircleGroupServiceAuthorizationContract`). Requires valid RS256 Bearer JWT (`dev-jwt-public.pem`), canonical UUID `groupId`, and group membership.
- `POST /internal/groups/{groupId}/members/validate` — Used by `expense-service` (`RestGroupMembershipClient`). Evaluates `{ groupExists, actorAuthorized, allMembersValid }` from the same deterministic fixtures.
- `GET /health` — Docker health probe (`{"status":"UP","mode":"development-only-mock"}`).

## Sample Canonical Test Fixtures

| Group UUID | Name | Members (`uid`) | Rules | Purpose |
| :--- | :--- | :--- | :--- | :--- |
| `11111111-1111-4111-8111-111111111111` | `CircleUp Dev Shared Group` | `dev-user-alice` (owner), `dev-user-bob` | `minimum=2`, `photos=true`, `expenses=true` | Authorized multi-member Expense & Media workflows |
| `22222222-2222-4222-8222-222222222222` | `CircleUp Dev Photos Disabled Group` | `dev-user-alice` (owner), `dev-user-carol` | `minimum=1`, `photos=false`, `expenses=true` | Media `403` (`photos=false`) denial testing |
| `99999999-9999-4999-8999-999999999999` | *(absent)* | — | — | Unknown group (`404` Media / `groupExists=false` Expense) |
| — | — | `dev-user-outsider` | — | Authenticated non-member (`403` Media / `actorAuthorized=false` Expense) |

## Usage

Run unit tests inside container image:

```sh
docker build -t circleup-dev-mock-group-service ./dev-mocks/mock-group-service
docker run --rm circleup-dev-mock-group-service python -m unittest discover -s tests -v
```

Start with base Compose + development override (preserves volumes and base configuration):

```sh
docker compose -f compose.member2.yaml -f compose.dev-mocks.yaml up -d --build mock-group-service expense-service media-service
```
