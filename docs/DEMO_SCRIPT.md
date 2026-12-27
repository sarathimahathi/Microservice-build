# CircleUp — 15–20 Minute Live Demonstration Script

Designed for academic evaluation and project viva using the independent local demo environment (`compose.member2.yaml` + `compose.dev-mocks.yaml`).

---

## Quick Reference: Demo Personas & Groups

| Account | User ID (`sub`) | Available Personas | Authorized Groups |
| --- | --- | --- | --- |
| **Alice (Dev)** | `dev-user-alice` | `USER`, `MODERATOR`, `ADMIN` | Primary Group (`OWNER`), Photos-Disabled Group (`MEMBER`) |
| **Bob (Dev)** | `dev-user-bob` | `USER`, `MODERATOR` | Primary Group (`MEMBER`) |
| **Carol (Dev)** | `dev-user-carol` | `USER`, `MODERATOR`, `ADMIN` | Photos-Disabled Group (`OWNER`) |
| **Outsider (Dev)** | `dev-user-outsider` | `USER` | None (`0` groups; used to demo `403` isolation) |

- **Primary Demo Group ID:** `11111111-1111-4111-8111-111111111111` (`CircleUp Dev Shared Group`, `photos=true`, `expenses=true`)
- **Photos-Disabled Group ID:** `22222222-2222-4222-8222-222222222222` (`CircleUp Dev Photos Disabled Group`, `photos=false`, `expenses=true`)

---

## Step-by-Step Timing & Execution Plan

### Part 1 — Introduction & Architecture (Minutes 0:00–3:00)
1. **Problem Statement:** CircleUp solves fragmented group coordination by unifying shared expense splitting, private malware-scanned photo sharing, and community moderation inside a single group workspace.
2. **Microservices Architecture:** Walk through [ARCHITECTURE.md](ARCHITECTURE.md) — React 19 UI -> Apache APISIX Gateway (`:9088`) -> Expense (`:8081`), Media (`:8082`), and Admin (`:8083`) Spring Boot services, each owning a separate PostgreSQL schema (`expense_db`, `media_db`, `admin_db`), communicating asynchronously via Kafka transactional outbox, with MinIO + ClamAV for media security.

### Part 2 — Start Independent Local Environment (Minutes 3:00–5:00)
3. **Verify / Start Stack (PowerShell):**
   ```powershell
   Set-Location 'C:\Project\CircleUp\Member2-Integration'
   docker compose -f compose.member2.yaml -f compose.dev-mocks.yaml up -d
   docker compose -f compose.member2.yaml -f compose.dev-mocks.yaml ps -a
   ```
   Show the 10 healthy services (`postgres`, `kafka`, `minio`, `clamav`, `expense-service`, `media-service`, `admin-service`, `apisix`, `mock-group-service`, `dev-auth-issuer`) and completed `demo-seed` job. Start the frontend (`cd member2-frontend; npm run dev`) and open `http://localhost:5173`.

### Part 3 — Login, Group Auto-Discovery & Dashboard (Minutes 5:00–7:00)
4. **Log In:** On `/login`, point out the **Demo Accounts & Group Access** card, select **`dev-user-alice`** with persona **`USER`**, and click **Sign In (Dev Token)** (`POST /api/v1/dev-auth/token`).
5. **Open Demo Group & Dashboard:** Show that **`CircleUp Dev Shared Group`** opens automatically without typing any UUID. Point out the WhatsApp-inspired 3-pane layout, Right Info Panel roster (`Alice (Dev) OWNER`, `Bob (Dev) MEMBER`), chronological activity timeline (3 seeded expenses, `$15.00` settlement, both MinIO PNG thumbnails), and initial net balance (**Bob owes Alice USD 35.00**).

### Part 4 — Expense Splitting, Balances & Settlement (Minutes 7:00–10:30)
6. **Create & Adjust Expense:** Navigate to **Expenses** (`/expenses`), click **New Expense**, enter description `Team lunch`, amount `1200` minor units (`USD 12.00`), `EQUAL` split between `dev-user-alice` and `dev-user-bob`, payer `dev-user-alice`, and submit (`Idempotency-Key` attached automatically). Open its detail view and add a `+200` minor-unit (`USD 2.00`) adjustment (`+100` each) -> highlight **Effective Total = USD 14.00** while original `USD 12.00` remains auditable.
7. **Balances & Settlement:** Switch to **Balances / Settlements** (`/settlements`). Notice net balance updated to **USD 42.00** (`35 + 7`) and the disabled suggestion guard (`Only dev-user-bob can record`). Sign out cleanly via Sidebar and sign in as **`dev-user-bob`** (`USER`). On `/settlements`, click **Use in Form**, adjust amount to `700` minor units (`USD 7.00`), and record payment -> highlight balance returns cleanly to **USD 35.00**.

### Part 5 — Media Upload, ClamAV Scanning, Thumbnails & Albums (Minutes 10:30–14:00)
8. **Upload & ClamAV Scanning:** Sign in as **`dev-user-alice`** (`USER`), navigate to **Media** (`/media`), noting baseline quota (`6.6 KB / 2 active assets`). Upload a sample `.png` via **+ Upload Photo**; explain the 3-step flow: presigned MinIO `POST` (no JWT sent to MinIO) -> `/complete` -> async ClamAV TCP `zINSTREAM` scan transitioning the open dialog banner live to **`READY` / `Scan: CLEAN`**.
9. **Thumbnails & Albums:** Refresh gallery, open the uploaded photo to show generated `SMALL` / `MEDIUM` / `LARGE` thumbnails (`HTTP 200` presigned MinIO URLs) and increased quota. Switch to **Albums**, create a short demo album or open `[Demo] Weekend Trip Highlights`, and add the uploaded photo.

### Part 6 — Moderation, Audit Logs, Kafka Takedown & Denied Access (Minutes 14:00–18:30)
10. **Submit Report:** From the uploaded photo's detail view, click **Report Photo** (`/report`), choose `INAPPROPRIATE_CONTENT`, enter reason `Demo moderation test`, and submit (`201 PENDING`).
11. **Moderator Review:** Sign in as **`dev-user-bob`** (`MODERATOR`). Mention why Alice (`MODERATOR`) cannot moderate her own report (self-moderation prohibited). Open the new report on `/admin`, click **Claim for Review** (`PENDING -> UNDER_REVIEW`, `v0 -> v1`), then **Approve** with enforcement instruction **`CONTENT_REMOVAL_REQUESTED`** (`v2`).
12. **Admin Audit Logs:** Sign in as **`dev-user-alice`** (`ADMIN`), open `/admin` -> **Audit Logs (ADMIN)** tab (unavailable to `MODERATOR`), and show immutable before/after audit rows (`REPORT_SUBMITTED`, `REPORT_STATUS_CHANGED`, `MODERATION_DECISION_RECORDED`).
13. **Explain Kafka Enforcement:** Sign in or switch to `/media` -> show the reported photo has automatically disappeared from the gallery and storage quota dropped back by its exact byte size because Admin Service published `ADMIN_ENFORCEMENT_REQUESTED` via outbox to Kafka (`circleup.admin.enforcement.v1`) and Media Service executed idempotent takedown (`MODERATED_REMOVED`, MinIO delete, album cleanup, and `MEDIA_DELETED` outbox event).
14. **Demonstrate Authorization Denial:** Sign in as **`dev-user-outsider`** (`USER`) -> `/groups` displays **0 Groups / No Group Memberships**; direct URL navigation to `/media?groupId=11111111-1111-4111-8111-111111111111` returns fail-closed **HTTP 403 Access Denied**. *(Optional: sign in as `dev-user-carol` on Group `22222222-...` to show `Expenses = 200`, `Photos = 403` policy enforcement.)*

### Part 7 — Wrap-Up & Safe Post-Demo Reset (Minutes 18:30–20:00)
15. **Summary:** Recap independent database boundaries, fail-closed RS256 security, and clean integration swap path (replacing `compose.dev-mocks.yaml` endpoints with teammate Identity & Group services without code rewrites). Reset demo records anytime via `demo-seed --reset` + `demo-seed`.
