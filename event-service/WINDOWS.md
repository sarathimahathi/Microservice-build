# CircleUp Event Service 4.0 · Windows setup

This package includes the Spring Boot JAR, React UI, Java and React source, Flyway migrations, Postman collection, a local Apache Kafka 3.9.2 broker, and a Kafka verification tool. PostgreSQL and a full JDK are the only prerequisites for the demo. No Docker, Node, cloud account, separate ZooKeeper server, or other CircleUp service is needed. The local user selector is for development. Keep all listeners on loopback.

## 1. Prepare your laptop

1. Stop the old Event Service with Ctrl+C. Extract the entire ZIP to a short writable path such as D:\CircleUpV3. Open the event-service folder that contains pom.xml. Do not run from inside the ZIP or overwrite V2.
2. Open PowerShell in this folder and run the following commands. A full JDK includes both java and javac. Java 21 was used for verification. If you use Java 25, keep java and javac on the same JDK.

~~~powershell
java -version
javac -version
Get-ChildItem *.cmd
~~~

3. Start PostgreSQL 17. In pgAdmin expand Servers → PostgreSQL 17 → Databases. If you have circleup_events already, right-click it and use Backup before upgrading. Flyway applies any missing migrations automatically. Existing active V2 reminders that were locally queued without a publication record are requeued for Kafka. Stale local entries stay in the outbox as history. Do not run V2 against the updated schema.
4. For a new installation right-click Databases → Create → Database. Enter circleup_events, owner postgres, then Save. Create a separate circleup_events_test database the same way if you want to run the automated suite. Do not manually execute the migration files.

## 2. Start Kafka, then the Event Service

1. Double-click Start-Kafka.cmd. On the first run it initializes its own kafka/data directory. Wait for **Kafka Server started**. Leave this window open. The local broker uses ports 9092 and 9093. If those ports are occupied, stop your own previous instance before starting a new one.
2. Double-click Start-Events.cmd. Enter the postgres role password when prompted. Password characters are hidden. Leave this second window open. Wait for **Started EventApplication**. The app uses port 8083 and gRPC port 9094. Run Test-gRPC.cmd after startup. The included React build loads from the same process.
3. Visit http://127.0.0.1:8083/actuator/health and look for UP. Then open http://127.0.0.1:8083/ . Health alone does not prove Kafka delivery.

## 3. Prove that a real Kafka record arrived

1. Double-click Test-Reminder.cmd with the first two windows open. This creates a test event for sasmitha in temple-trip starting in 10 minutes with a reminder 15 minutes before the start. The offset makes it due immediately.
2. Allow up to two minutes. The tool polls the API, then reads the exact Kafka partition and offset and checks the event ID, message ID, record key and type. Look for **PASS - ReminderDue read from** and a JSON payload. The test creates one event per run and leaves it available for inspection.
3. In the UI select sasmitha → temple-trip. Search for Kafka check, open the event and click Refresh. Under Reminders look for Published and an offset. In pgAdmin select circleup_events → Query Tool. Open Inspect.sql and execute it. The newest matching row should have a publication timestamp, partition and offset. Offset zero is valid.
4. A successful publication means Kafka stored a ReminderDue record. This build does not place calls, send email or notify phones.

## 4. Run the full test suite

1. Keep Kafka running. The Event Service window can be stopped. Make sure circleup_events_test exists on localhost port 5432 under the postgres role. Tests insert data into this disposable database. They do not require your main database.
2. Double-click Run-Tests.cmd. Enter your PostgreSQL password. Maven Wrapper downloads build dependencies on the first run, so internet is needed for this step. The broker test reuses circleup.events.test.replay.v1 without deleting it. It reads a bounded offset range and filters by the current event ID. Kafka manages old records through normal retention.
3. Look for **Tests run: 28, Failures: 0, Errors: 0, Skipped: 0** and **BUILD SUCCESS**. A skipped broker test does not verify Kafka. Check target/surefire-reports for details. See TESTING.md for manual checks.

## 5. Stop or troubleshoot

Stop the Event Service first, then Kafka, with Ctrl+C. Wait for shutdown before restarting. Leave kafka/data in place to retain records. Never commit that directory or passwords.

- If Windows cannot find java or javac, correct the JDK PATH and reopen PowerShell.
- If the service cannot connect, verify the database name, postgres password and port. The pgAdmin master password can differ from the database password.
- If publication stays pending, check the Kafka window and Inspect.sql. Wait for the next retry. After repeated failures this can take up to five minutes. Refresh the details view. An event that has started no longer publishes overdue reminders.
- The default database URL is jdbc:postgresql://localhost:5432/circleup_events. For custom values set DB_URL and DB_USER in PowerShell, then launch .\Start-Events.cmd from the same terminal. If you change SERVER_PORT, also set EVENT_URL for Test-Reminder.cmd. See kafka/README.md for Kafka configuration.
- If Windows blocks scripts, open PowerShell in event-service and use the following direct commands in separate windows. Run the format command only on the first start. The bundled cluster ID is for this isolated local broker only.

~~~powershell
Set-Location kafka
if (-not (Test-Path .\data\meta.properties)) {
    java -cp ".;lib/*" kafka.tools.StorageTool format -t CO4iqgyURZiE2lSpKMhy0g -c server.properties
}
java -Xmx384m -cp ".;lib/*" kafka.Kafka server.properties
~~~

~~~powershell
$env:DB_PASSWORD = [System.Net.NetworkCredential]::new('',(Read-Host 'PostgreSQL password' -AsSecureString)).Password
java -jar .\dist\event-service.jar
Remove-Item Env:DB_PASSWORD
~~~

~~~powershell
Set-Location kafka
java --class-path ".;lib/*" VerifyReminder.java
~~~

## First walkthrough

- Select sasmitha and temple-trip. Create an event for tomorrow with capacity one, two reminders and weekly repetition for three dates. Each date has its own roster. The organizer initially takes a seat.
- Switch to sarathi, open the first event, and join the waitlist. Repeat as padmanaban. Switch back to sasmitha and choose Maybe. Sarathi takes the released seat. Check Attending as sarathi or inspect Responses. Refresh after changes in another tab.
- As sasmitha, increase capacity to two. Padmanaban gets the second seat. Change the venue, inspect History, then cancel one occurrence with a reason. Other dates remain unchanged.
- Add user creates and selects a new local identity. Use New group as that person, then Add member. To add someone to temple-trip switch back to sasmitha, its owner. Local IDs use letters, digits, underscores and hyphens. The person selector is for testing only. Anyone on this computer can select any identity. Keep the server on loopback. Do not expose this app to the internet.
- Use the tabs inside a group to find events created by you and those you are attending. Search ignores title case. The UI includes both selected calendar dates in your device time zone. The API uses an exclusive upper bound. Cancelled dates remain in history and are excluded from Attending.

## Rules

- The host edits and cancels upcoming occurrences individually. Series have 2–52 daily, weekly or monthly dates. They use the browser time zone to keep local start times, with the same elapsed duration and deadline offset. The last valid day is used for shorter months. Creation is atomic. There is no bulk series edit.
- Responses close at the RSVP deadline or start time, whichever comes first. A past cutoff closes responses immediately. The waitlist is opt-in. While responses are open, releasing a seat or raising capacity promotes members in join order. Choose Maybe or Not going to leave the queue. Repeating a response never duplicates an entry.
- Enter up to ten distinct reminder offsets of 1–43200 minutes. An empty field disables reminders. A scheduled job runs every 15 seconds while the server is running. Overdue reminders for upcoming events enter event_outbox on the next scan. Check the event details with Refresh. Queued for Kafka means persisted in PostgreSQL. Published indicates an acknowledgement. No phone, email or push delivery is attempted.
- History shows snapshots of creation, edits and cancellation. Imported events start with an import snapshot. Earlier revisions cannot be reconstructed. Existing custom group membership outside the old event and participant records must be added locally.

## APIs and testing

Import CircleUp-Events.postman_collection.json into Postman. Run the 25 requests sequentially using the desktop app. The tests create data including two future occurrences. Expected 403 and 409 responses verify permission and capacity rules. The collection sets future times and IDs automatically.

Use X-User-Id for local actions. GET /api/local returns the directory. POST /api/local/users, /api/local/groups and /api/local/groups/{group}/members take {"id":"alex"} with a user or group ID as appropriate.

Use /api/groups/{group}/events as the base for these routes.

| Method | Suffix | Purpose |
| --- | --- | --- |
| GET | empty, /mine/created, /mine/attending | Filter with q, from, to, status and page. 50 results per page starting at 0. Use ISO timestamps with offsets. |
| POST | empty | Create one event or a series. Returns the first occurrence. |
| GET or PUT | /{id} | Read or replace one occurrence. Omit frequency and occurrences on edit. |
| PUT | /{id}/rsvp | Send response as GOING, MAYBE, NOT_GOING or WAITLISTED |
| GET | /{id}/participants | Current responses in waitlist order first |
| GET | /{id}/history | Newest version first. Parse snapshot as JSON. |
| GET | /{id}/reminders | Due, queued and published times, attempts and Kafka offsets |
| POST | /{id}/cancel | Optional JSON body with reason. The UI requests a reason. |

Set reminders as an array of minutes. The older reminderMinutes field also works. Validation errors include status and detail. For SQL inspection open the pgAdmin query tool on circleup_events.

~~~sql
SELECT * FROM events ORDER BY created_at DESC;
SELECT * FROM event_participants ORDER BY ticket;
SELECT * FROM event_history ORDER BY revision DESC;
SELECT * FROM event_reminders ORDER BY due_at;
SELECT * FROM event_outbox ORDER BY created_at DESC;
~~~

## Source builds

The launcher prefers the included JAR. To use your edits, rebuild and run target as below. Compiled React assets are already included. Only frontend edits require Node and npm. Rebuilding from source needs internet on the first build. Do not commit credentials, node_modules, target or dist.

~~~powershell
Set-Location frontend
npm ci
npm run build
Set-Location ..
$env:DB_PASSWORD = [System.Net.NetworkCredential]::new('',(Read-Host 'PostgreSQL password' -AsSecureString)).Password
$env:TEST_DB_URL='jdbc:postgresql://localhost:5432/circleup_events_test'
$env:TEST_KAFKA_BOOTSTRAP='127.0.0.1:9092'
.\mvnw.cmd clean package
java -jar .\target\event-service-4.0.0.jar
~~~

Create the disposable circleup_events_test database first with the same role. The integration suite writes test data and runs only if TEST_DB_URL is set. Never point it at the main database. To update the launcher after a successful build copy the new JAR to dist/event-service.jar.
