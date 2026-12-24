# Local Kafka runtime

This directory contains a single-node Apache Kafka 3.9.2 KRaft development broker assembled from Maven Central artifacts. It listens only on 127.0.0.1. The controller uses 9093 and clients use 9092. The local test broker allows topic auto-creation and keeps data under kafka/data. Its log retention target is 24 hours. Stop it with Ctrl+C before moving the directory. Keep it private. This configuration has no network authentication, TLS or replicas.

All broker libraries are separate from the Spring application. The application includes the Kafka client. No broker library is loaded in the service process. The files in lib retain their upstream notices and licenses. See ARTIFACTS.txt for SHA-256 hashes. The Java source-file command in Test-Reminder.cmd needs a full JDK. It uses a direct partition assignment and never commits any consumer offsets.

## Delivery contract

Topic circleup.events.reminder-due.v1 uses event UUID as a string key and a UTF-8 JSON value. Fields are messageId (stable UUID for one reminder), type (ReminderDue), version (1), eventId, groupId, organizer, title, dueAt, startsAt and attendeeIds. Times include a UTC offset. The list contains GOING users when the job queued the message. It is a snapshot. It can change after queuing. The payload remains unchanged across retries.

The scheduler scans up to 100 due jobs every 15 seconds. PostgreSQL row locks and one transaction protect the queued flag and the outbox insert. A separate worker processes batches of up to 25 with a 2-second delay. It locks the event and outbox row for the bounded Kafka send, which can briefly delay changes to the same event during an outage. It uses acks=all and producer idempotence. The broker uses one replica. An acknowledged send records the topic, partition, offset and publication timestamp. A failed send waits 5, 10, 20, 40, 80, 160 then 300 seconds between attempts while the event remains upcoming. Expired jobs are suppressed when the worker revisits them. Cancellation and schedule removal suppress unacknowledged rows. They cannot retract a message already accepted by Kafka.

Delivery is at least once. The same message can reappear after an ambiguous acknowledgement or after a crash before PostgreSQL commits. A future consumer should record messageId under a unique constraint in the same transaction as its business action, then commit the Kafka offset. The real-broker test demonstrates this with a temporary PostgreSQL receipt table. There is no connected notification consumer. Other event types remain local.

For a custom broker set KAFKA_BOOTSTRAP_SERVERS and KAFKA_TOPIC for both service and verifier. Pre-create the topic if the broker disables auto-creation. This local build expects PLAINTEXT. Set KAFKA_ENABLED=false to pause publishing while leaving local scheduling active. The verifier accepts EVENT_URL if the API uses a different base address.
