# Branch verification

The web production build and mobile TypeScript check passed. Both Java images built, with six containers running including infrastructure. Five Edge tests passed with the local realm. They cover group creation, invitation and acceptance, simulated coordinates visible to a second member and stopping location sharing, role checks, reporting, scoped location controls, Swagger documents, unauthenticated rejection and OAuth sign-in through the shared Swagger UI.

Run **npm.cmd run build** and **npm.cmd run test:live** in frontend with the live server running and Edge installed. Tests create local sample records and edit test rules. Run **npm.cmd run check** in mobile. No new APK or physical GPS test is part of this verification.

Inspect **docker compose logs --tail 40 groups location gateway keycloak** locally if requests fail. The restore drill covers Groups and Identity databases. It was adapted but not rerun for this branch. Keep database backups private.
