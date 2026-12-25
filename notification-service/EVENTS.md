# Event contracts

Only trusted services should be able to publish. Validate membership and resolve authorized recipients in the source service. Restrict Kafka writes by topic and restrict DLT reads as they can contain private data. Use real Keycloak sub values in the same realm. The test broker is isolated and uses plaintext. For a team broker, set KAFKA_ENABLED=true and KAFKA_SERVERS to reachable advertised listeners in the container environment and omit -Kafka. Configure broker security for your network. Pre-create the following topics and a matching .DLT topic per source if auto-creation is disabled.

| Kafka topic | Accepted type |
|---|---|
| circleup.group.v1 | GROUP_INVITATION |
| circleup.chat.v1 | CHAT_MESSAGE |
| circleup.expense.v1 | EXPENSE_ADDED |
| circleup.media.v1 | MEDIA_SHARED |
| circleup.event.v1 | EVENT_REMINDER |
| circleup.call.v1 | CALL_RINGING, CALL_ANSWERED, CALL_REJECTED, CALL_CANCELLED, CALL_ENDED, CALL_MISSED |
| circleup.events.reminder-due.v1 | ReminderDue version 1 |
| circleup.notifications.v1 | Existing generic message with category, title and body |

Use UTF-8 JSON. Domain topics and POST /api/notifications/events accept the same per-recipient format. The REST writer needs notifications.write. Native ReminderDue goes directly to its Kafka topic. Generic messages use the original POST /api/notifications contract.

```json
{"eventId":"chat-301","recipient":"KEYCLOAK_SUB","type":"CHAT_MESSAGE","body":"Hello"}
```

Each regular event requires a nonblank body up to 1000 characters. Use globally unique eventId values up to 150 characters, unchanged across retries. Keep the missed: prefix reserved. Send separate messages per recipient, with the same key for a given recipient and call to preserve order. Recipient and callId have a maximum of 128 characters.

```json
{"eventId":"ring-301","recipient":"KEYCLOAK_SUB","type":"CALL_RINGING","callId":"call-301","expiresAt":"2030-01-01T10:00:30Z"}
```

Replace the example timestamp with an absolute UTC deadline at most 120 seconds ahead. Never reset it on replay. Terminal events use the same callId and a fresh eventId. They do not require expiresAt. A closed call cannot be reopened with the same ID. Expired and missed calls use missed:<callId> for one inbox notification per recipient, subject to preferences. Reconcile active rings on reconnect. An in-flight provider request can still arrive after a stop.

```json
{"type":"ReminderDue","version":1,"messageId":"job-42","eventId":"trip-42","title":"Temple Trip","startsAt":"2030-01-01T10:00:00Z","attendeeIds":["KEYCLOAK_SUB"]}
```

Each distinct attendee gets a notification keyed by messageId. Different reminder times for the same event should use different message IDs.

## Team integration

The included test broker receives generated fixtures. Connecting other services requires them to publish on a common broker and use matching identities. The reviewed Call Service writes its own outbox. Its publisher must translate CallRinging into CALL_RINGING for each intended recipient, map recipientId to their Keycloak subject, carry the original deadline and publish the matching terminal events. A CallStarted event alone cannot identify every recipient. This package does not modify another service or read its database. For multi-replica deployments add a shared WebSocket fan-out layer. Live sessions are held in memory on one instance.
