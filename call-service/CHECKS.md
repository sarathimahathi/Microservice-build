# Verification of the private-call build

- Java 21 compilation and React production build passed.
- 18 JUnit tests passed using Spring Boot and PostgreSQL 17.5. They cover direct and group sessions, admission races, privacy, duplicate joins, signed tokens, expiry using a future verification clock, webhook validation and reconnect handling. LiveKit RoomService was simulated.
- The packaged JAR started with PostgreSQL and applied both Flyway migrations. Newman ran all 23 requests in CircleUp.postman_collection.json. All 25 assertions passed.
- Two Chromium sessions ran frontend/direct.mjs --api using a desktop and a phone-sized viewport. They tested creating a group, private dialing, accepting, mute, unmute, hang-up and persisted history.
- Two signed-in Chromium sessions on local HTTPS ran frontend/private-members.mjs in API-only mode. They verified registration, group invitations, decline, redial, acceptance and leaving. The member test needs a fresh test database, CIRCLEUP_FIRST, CHROME_PATH and MEMBER_ORIGIN set to the HTTPS app origin. Use TEST_LOCAL_TLS=true only with a local disposable test certificate.
- The test host prevented the local LiveKit server from opening its network interfaces. Actual audio, video, ringtone playback, LiveKit Cloud callback delivery, Windows PowerShell and the public tunnel remain unverified. Do not use production credentials or data for these checks.

For the Java suite, set TEST_DB_URL, DB_USER and DB_PASSWORD for a disposable database, then run mvn test. Without TEST_DB_URL the database tests are skipped.
