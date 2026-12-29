# Expenses, group media and moderation

Use the main [LooPzyy frontend](../frontend). The original [member2 frontend](../member2-frontend) remains separate for comparison. Its feature components and typed API clients were adapted to use LooPzyy's existing Keycloak login, group selection and theme. Only the main frontend needs to run.

| Open in LooPzyy | Frontend code | Backend |
|---|---|---|
| Expenses in the sidebar or Group info | [Expenses](../frontend/src/workspace/features/expenses) and [settlements](../frontend/src/workspace/features/settlements) | [Expense service](../expense-service) |
| Media in the sidebar or the group gallery | [Media and albums](../frontend/src/workspace/features/media) | [Media service](../media-service), MinIO and ClamAV |
| Report group, report an expense or report a photo | [Report form](../frontend/src/workspace/features/admin/SubmitReportPage.tsx) | [Admin service](../admin-service) |
| Admin portal → Moderation and audit logs | [Moderation queue](../frontend/src/workspace/features/admin) | [Admin service](../admin-service) |
| Admin portal → scope rules, members and earlier group reports | [Management](../frontend/src/Management.tsx) | [Group service](../backend/group) |

The [service panel](../frontend/src/workspace/Workspace.tsx) shares the current group with the feature screens. Private conversations are excluded. The [API clients](../frontend/src/workspace/services/api) use the [gateway address](../frontend/src/endpoints.ts) and the signed-in user's refreshed access token. [APISIX](../backend/api-gateway/apisix.yaml) routes service requests under `/api/v1/` and signed object transfers under `/circleup-media`.

Group gallery photos are scanned on the server and available to group members. Use encrypted chat attachments for private files. Recording a settlement updates balances without transferring money.

## Run locally

With Docker Desktop running, use PowerShell from the project root.

```powershell
docker compose up -d --build
docker compose ps -a
Set-Location frontend
npm.cmd ci
npm.cmd run live
```

The root Compose file starts all three services by default. Allow time for ClamAV to download signatures on its first start. Check that the services, MinIO and ClamAV are healthy. The database and topic setup jobs should exit successfully.

Open [LooPzyy](http://localhost:5173) with Keycloak on port 8180 and the gateway on port 9080. For local use, keep the default `MINIO_PUBLIC_ENDPOINT=http://localhost:9080`. For a separate deployment, provision the services and storage first, expose both gateway paths over HTTPS and set the public endpoint to the browser-facing gateway origin. Preserve the signed host, path and query string when proxying object transfers.

## Repeat the checks

Use two test members in separate browser profiles and a demo manager in a third. Use a disposable group and a non-sensitive image. Service history can remain after group deletion.

1. Create a group with both members. In Expenses, record ₹24 paid by one member and split equally. Check that their balances are +₹12 and −₹12. Record a ₹12 settlement from the debtor to the payer and verify both balances return to zero.
2. Cancel the settlement and verify the original balances return. Adjust the expense and check the new total, then cancel the expense.
3. Open Media and upload a photo. Wait for the scan to finish. Check the thumbnail and download from the second account. Update the caption, add the photo to an album, verify it from the second account, then remove it and delete the test album and photo.
4. From Group info, submit a report with a unique test reason. In the [admin portal](http://localhost:5173/admin.html), open Moderation and audit logs as the manager. Claim and dismiss the test report. Check its history and the audit log. A regular member should receive HTTP 403 from the admin reports endpoint.
5. Delete the disposable group as its owner.
