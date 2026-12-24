# gRPC walkthrough

Both launch modes start gRPC on 127.0.0.1:9094. Port 9093 remains available for the native Kafka controller. When running without Docker you can override GRPC_PORT. The protocol file is src/main/proto/events.proto. Reflection and the standard health service are enabled.

## Try it in Postman

1. Start the Event Service. Open New → gRPC in Postman Desktop. Use 127.0.0.1:9094 with TLS disabled.
2. Use server reflection or import src/main/proto/events.proto. Choose circleup.events.v1.Events → ListEvents.
3. Under Metadata set x-user-id to sasmitha. Each event RPC requires this metadata. Enter the following message and click Invoke.

~~~json
{"groupId":"temple-trip","page":0}
~~~

An empty list is valid for a new database. Use CreateEvent with future timestamps, for example the sample below. Replace the dates if they have passed.

~~~json
{
  "groupId": "temple-trip",
  "details": {
    "title": "Team outing",
    "startsAt": "2030-10-12T09:00:00+05:30",
    "endsAt": "2030-10-12T11:00:00+05:30",
    "capacity": 2,
    "reminders": [60, 15],
    "timeZone": "Asia/Kolkata"
  }
}
~~~

4. Copy ref.eventId from the response. Use GetEvent, ListParticipants, GetReminders or GetHistory with this message after replacing the ID.

~~~json
{"groupId":"temple-trip","eventId":"PASTE-ID-HERE"}
~~~

5. Switch x-user-id to sarathi. Invoke Respond.

~~~json
{"ref":{"groupId":"temple-trip","eventId":"PASTE-ID-HERE"},"answer":"GOING"}
~~~

GOING, MAYBE, NOT_GOING and WAITLISTED are supported. Open the React app and refresh to see the same participant. For a full event use WAITLISTED explicitly. A released seat promotes the first waiting user while responses are open.

6. As sarathi try CancelEvent. Expect PERMISSION_DENIED. Switch the metadata back to sasmitha and invoke the same request. Expect CANCELLED.

~~~json
{"ref":{"groupId":"temple-trip","eventId":"PASTE-ID-HERE"},"reason":"Demo finished"}
~~~

UpdateEvent takes ref and a complete details object for a single upcoming occurrence. ListEvents accepts query, from, to, page, status and scope (ALL, CREATED or ATTENDING). Pages start at 0. Timestamps use RFC 3339.

## Contract maintenance

Java client and server classes are checked in for Windows builds. After changing events.proto, regenerate both files in src/main/java/com/circleup/events/rpc using protoc 3.25.8 with protoc-gen-grpc-java 1.75.0 on PATH. Run this from event-service.

~~~text
protoc -I src/main/proto --java_out=src/main/java --grpc-java_out=src/main/java events.proto
~~~

The five gRPC tests use a real loopback connection on an ephemeral port. They cover health, required metadata, permissions, REST interoperability, edits, cancellations, histories, reminders, participant lists, waitlist promotion, group isolation and invalid requests.
