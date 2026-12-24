# CircleUp Admin Service — Phase 4 API Specification

Base port: `8083`  
Authentication: Bearer JWT verified by Spring Security OAuth2 Resource Server (fail-closed; arbitrary identity headers are ignored).  
Error format: [`ApiErrorResponse`](src/main/java/com/circleup/admin_service/exception/ApiErrorResponse.java) (`timestamp`, `status`, `error`, `code`, `message`, `path`, `correlationId`, `details`).  
Pagination limits: `page >= 0`, `1 <= size <= 100` (default `page=0`, `size=20`).

---

## 1. Submit Report
- **Endpoint:** `POST /api/v1/reports`
- **Authentication:** Required (valid Bearer JWT)
- **Required Role:** Any authenticated user (`reporterUserId` is resolved exclusively from the JWT)
- **Request DTO (`CreateReportRequest`):**
  - `targetType` (`TargetType`, required: `USER | GROUP | EXPENSE | MEDIA | COMMENT`)
  - `targetId` (`String`, required, max 64)
  - `targetOwnerId` (`String`, optional, max 64)
  - `category` (`ReportCategory`, required: `SPAM | HARASSMENT | FRAUD | INAPPROPRIATE_CONTENT | MISUSE_OF_EXPENSE | IMPERSONATION | OTHER`)
  - `reason` (`String`, required, 5–2000 non-whitespace chars)
  - `evidenceSnapshot` (`Map<String, Object>`, optional, max 20 keys)
- **Priority Policy:**
  - `FRAUD` -> `URGENT` for `EXPENSE` / `USER`, otherwise `HIGH`
  - `HARASSMENT`, `IMPERSONATION` -> `HIGH`
  - `INAPPROPRIATE_CONTENT`, `MISUSE_OF_EXPENSE` -> `NORMAL`
  - `SPAM`, `OTHER` -> `LOW`
- **Response DTO (`ReportCreatedResponse`, `201 Created` + `Location`):**
  - `id`, `targetType`, `targetId`, `category`, `status` (`PENDING`), `priority`, `createdAt`
- **Error Responses:** `400 VALIDATION_FAILED` / `INVALID_REQUEST`, `401 AUTHENTICATION_REQUIRED` / `INVALID_TOKEN`, `409 DUPLICATE_ACTIVE_REPORT`

---

## 2. List Reports
- **Endpoint:** `GET /api/v1/admin/reports`
- **Authentication:** Required (valid Bearer JWT)
- **Required Role:** `ROLE_ADMIN` or `ROLE_MODERATOR`
- **Query Params:** `status`, `category`, `priority`, `targetType`, `targetId`, `assignedAdminId`, `createdFrom`, `createdTo`, `page` (`0`), `size` (`20`), `sortBy` (`createdAt | updatedAt | priority | status`), `direction` (`ASC | DESC`)
- **Response DTO:** `PageResponse<ReportSummaryResponse>` (`200 OK`), deterministically tie-broken by `id`.
- **Error Responses:** `400 INVALID_REQUEST`, `401`, `403 ACCESS_DENIED`

---

## 3. Pending Moderation Queue
- **Endpoint:** `GET /api/v1/admin/reports/pending`
- **Authentication:** Required (valid Bearer JWT)
- **Required Role:** `ROLE_ADMIN` or `ROLE_MODERATOR`
- **Query Params:** `page` (`0`), `size` (`20`)
- **Ordering Rule:** `status = PENDING` ordered deterministically by semantic priority (`URGENT` > `HIGH` > `NORMAL` > `LOW`), then `createdAt ASC`, then `id ASC`.
- **Response DTO:** `PageResponse<ReportSummaryResponse>` (`200 OK`)
- **Error Responses:** `400 INVALID_REQUEST`, `401`, `403 ACCESS_DENIED`

---

## 4. Retrieve Report Details
- **Endpoint:** `GET /api/v1/admin/reports/{reportId}`
- **Authentication:** Required (valid Bearer JWT)
- **Required Role:** `ROLE_ADMIN` or `ROLE_MODERATOR`
- **Response DTO (`ReportDetailResponse`, `200 OK`):**
  - `id`, `reporterUserId`, `targetType`, `targetId`, `targetOwnerId`, `category`, `reason`, `evidenceSnapshot`, `status`, `priority`, `assignedAdminId`, `resolvedByAdminId`, `resolvedAt`, `version`, `createdAt`, `updatedAt`
- **Error Responses:** `400 INVALID_REQUEST`, `401`, `403 ACCESS_DENIED`, `404 REPORT_NOT_FOUND`

---

## 5. Update Report Status
- **Endpoint:** `PATCH /api/v1/admin/reports/{reportId}/status`
- **Authentication:** Required (valid Bearer JWT)
- **Required Role:** `ROLE_ADMIN` or `ROLE_MODERATOR` (blocked if actor is reporter or target owner)
- **Lifecycle Rules:**
  - `PENDING -> UNDER_REVIEW | APPROVED | DISMISSED`
  - `UNDER_REVIEW -> APPROVED | DISMISSED | PENDING`
  - `APPROVED` and `DISMISSED` are terminal states.
- **Request DTO (`UpdateReportStatusRequest`):**
  - `targetStatus` (`ReportStatus`, required)
  - `reason` (`String`, max 255; required when transitioning to `PENDING`, `APPROVED`, or `DISMISSED`)
  - `expectedVersion` (`Long`, optional optimistic concurrency check)
- **Response DTO:** `ReportDetailResponse` (`200 OK`)
- **Error Responses:** `400`, `401`, `403 ACCESS_DENIED` / `SELF_MODERATION_NOT_ALLOWED`, `404 REPORT_NOT_FOUND`, `409 INVALID_REPORT_TRANSITION` / `CONCURRENT_MODIFICATION`

---

## 6. Record Moderation Decision
- **Endpoint:** `POST /api/v1/admin/reports/{reportId}/decisions`
- **Authentication:** Required (valid Bearer JWT)
- **Required Role:** `ROLE_ADMIN` or `ROLE_MODERATOR` (blocked if actor is reporter or target owner)
- **Request DTO (`ModerationDecisionRequest`):**
  - `decision` (`ModerationDecisionType`, required: `APPROVE | DISMISS`)
  - `reason` (`String`, required, 3–255 non-whitespace chars)
  - `rationale` (`String`, optional, max 2000)
  - `enforcementInstruction` (`EnforcementInstruction`, optional, defaults to `NONE`; must be `NONE` when `DISMISS`)
  - `expectedVersion` (`Long`, optional optimistic concurrency check)
- **Behavior:** Atomically updates `Report` (with `@Version`), inserts `ModerationAction`, writes `AdminAuditLog`, and logs the recorded `EnforcementInstruction` to `EnforcementDispatchPort` (no external service calls in Phase 4).
- **Response DTO:** `ModerationDecisionResponse` (`200 OK`)
- **Error Responses:** `400`, `401`, `403 ACCESS_DENIED` / `SELF_MODERATION_NOT_ALLOWED`, `404 REPORT_NOT_FOUND`, `409 INVALID_REPORT_TRANSITION` / `CONCURRENT_MODIFICATION`

---

## 7. View Moderation History
- **Endpoint:** `GET /api/v1/admin/reports/{reportId}/history`
- **Authentication:** Required (valid Bearer JWT)
- **Required Role:** `ROLE_ADMIN` or `ROLE_MODERATOR`
- **Query Params:** `page` (`0`), `size` (`20`)
- **Ordering:** Chronological (`createdAt ASC, id ASC`), read-only.
- **Response DTO:** `PageResponse<ModerationActionResponse>` (`200 OK`)
- **Error Responses:** `400 INVALID_REQUEST`, `401`, `403 ACCESS_DENIED`, `404 REPORT_NOT_FOUND`

---

## 8. Query Admin Audit Logs
- **Endpoint:** `GET /api/v1/admin/audit-logs`
- **Authentication:** Required (valid Bearer JWT)
- **Required Role:** `ROLE_ADMIN` only
- **Query Params:** `actorId`, `eventType`, `entityType`, `entityId`, `createdFrom`, `createdTo`, `page` (`0`), `size` (`20`)
- **Ordering:** Reverse chronological (`createdAt DESC, id DESC`), read-only.
- **Response DTO:** `PageResponse<AdminAuditLogResponse>` (`200 OK`)
- **Error Responses:** `400 INVALID_REQUEST`, `401`, `403 ACCESS_DENIED`
