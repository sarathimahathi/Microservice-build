# Event Service V4 verification

## Quick check with no code changes

1. Start Kafka and the application as described in README.md. The bundled Kafka data folder is local to this installation.
2. Launch Test-Reminder.cmd. It should create one local event, wait for publication and print a matching ReminderDue message directly from Kafka. If a broker acknowledgement is missing, the test times out after about two minutes. An unavailable application or Java error can fail earlier.
3. In pgAdmin connect to circleup_events, open Query Tool and run Inspect.sql. Match the output messageId with the message_id column. Check the partition, offset and publication time.
4. With the same event open, refresh it after another scheduler cycle. It should still have one published row for that reminder. A new invocation of the verifier creates a different event and message ID.

## Manual exercises in the React UI

| Test | Steps | Expected result |
| --- | --- | --- |
| Multiple reminders | Create an event for 10 minutes from now, enter 15, 20 as the reminder minutes and save. Refresh after 20–40 seconds. | Both reminders are due. Two records with distinct message IDs appear for that event. |
| Permission check | Create as sasmitha in temple-trip. Switch to sarathi, then open the event. | A group member can RSVP and view participants. Only the organizer can edit or cancel. |
| Cancel before scheduling | Create an event 5 minutes ahead with a reminder 4 minutes before start. Cancel immediately. Wait until the original reminder time plus 20 seconds. | No active schedule remains for the event. No ReminderDue should be published for it. |
| Offline retry | Stop only the broker. Create an event 30 minutes ahead with a 40-minute reminder. Wait for RETRY in Inspect.sql. Restart Kafka in the same directory and refresh periodically. | The original message ID gets a published timestamp and offset. The attempts count increases. |
| Cancel during outage | While the broker is stopped, repeat the offline exercise with a fresh event. Once it shows RETRY, cancel the event before restarting Kafka. | The pending row shows SUPPRESSED and has no published timestamp. Previously accepted records cannot be withdrawn. |
| Time zone | Create a weekly series in a browser set to a time zone with daylight saving. Use dates spanning a clock change and a daytime start time. | Local start time stays constant. The absolute time between consecutive dates can be 167 or 169 hours. |

The local broker may take several seconds to start. For reproducible interruption tests, stop it before creating the event. The scheduler queues reminders only while the event is upcoming. Avoid using a start time too close to the current time.

## Postman

Import CircleUp-Events.postman_collection.json for the original 25 REST cases. These check event operations and expected rejection codes. Kafka-Reminder.postman_collection.json is a separate three-request check. Run Create first, wait 20–40 seconds, then run Status. Repeat Status if queued. Run Cancel last. To test cancellation before a reminder is due, change reminders to [1] in Create and run Cancel immediately. A published event cannot be recalled.

## Automated coverage

Use Test-Docker.cmd in Docker mode. In native Windows mode run Run-Tests.cmd with the separate test database and the local broker. The 28 tests include five gRPC tests and cover the original event lifecycle, visibility, waitlists, capacity contention, RSVP cutoff, schedule de-duplication, series, search, history, local identities, validation, permissions, India time conversion across midnight, invalid zones, both US daylight-saving transitions, cancellation before due time and during retries, rescheduling, expiration, failed acknowledgements, row locking and actual Kafka replay.

The replay test deliberately rolls back the outbox update after Kafka acknowledges the first record. It expects two Kafka records bearing one message ID and one insert in a temporary receipt table. This verifies how a consumer can deduplicate deliveries. It does not provide an exactly-once guarantee to an external service.

If running Maven manually, TEST_DB_URL enables the database tests. TEST_KAFKA_BOOTSTRAP additionally enables the real broker test, which reuses circleup.events.test.replay.v1 without deleting it. It reads a bounded offset range and filters by the current event ID. Kafka manages old records through normal retention. Set both variables and check skipped counts. Never use a production broker or database for these tests.

## Native Windows broker restart regression check

Use the same broker and data directory across both runs. Keep any old recovery backup outside version control.

1. Start Kafka, then run Run-Tests.cmd. Check that all 28 tests pass and none are skipped.
2. After the test window finishes, stop Kafka with Ctrl+C. Wait for shutdown to complete before starting it again with Start-Kafka.cmd.
3. Confirm the log says Kafka Server started. Run Run-Tests.cmd again with the same database and broker data. Expect the same test totals.
4. The directory kafka/data/circleup.events.test.replay.v1-0 is expected to remain. The test no longer requests deletion or assumes a fresh topic at offset zero. It validates the two matching records and checks the database against the actual acknowledged offset. The application topic is separate.

If a directory from an older test still causes AccessDeniedException, save the log and exact path. Never clear the whole Kafka data directory or move live partitions.
