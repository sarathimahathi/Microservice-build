# CircleUp Call Service

A local Spring Boot prototype for group call rooms. It tracks participation and mute status in memory. Restarting clears all rooms. LiveKit audio, video, device control and ringing are future steps.

## Run

Install JDK 21 and Maven 3.9. Open the folder containing pom.xml in a terminal. The first run downloads dependencies.

```sh
mvn test
mvn spring-boot:run
```

Alternatively, open pom.xml as a Maven project in IntelliJ, choose JDK 21 and run CallApplication.

In a second PowerShell window in the same folder, run `.\demo.ps1`. Watch mutedByUser change from one user to two, then back to one. The last response should have active set to false.

## Try it in Postman

Use http://127.0.0.1:8081/api/v1 as the base URL. Add the X-User-Id header to every request. Use raw JSON for bodies. Start as user 1 and copy the returned id into the remaining URLs in place of {id}.

| Action | Method | Path | User | JSON body |
| --- | --- | --- | --- | --- |
| Start | POST | /groups/10/calls | 1 | {"type":"AUDIO"} |
| Join | POST | /calls/{id}/join | 2 | |
| Mute | PATCH | /calls/{id}/mute | 2 | {"muted":true} |
| Check room | GET | /calls/{id} | 1 | |
| Leave | POST | /calls/{id}/leave | 2 | |
| End | POST | /calls/{id}/end | 1 | |

Use VIDEO for a video room or false to unmute. The host joins automatically. Each group can have one active room with up to eight people. Rejoining preserves mute status. Only the original host can end the room for everyone, even after leaving. The last person leaving closes it automatically.

A 400 response means invalid input, 403 means the action requires a participant or host, 404 means an unknown call, and 409 means the room is full, already running or closed.

## Where to start reading

CallController maps HTTP requests to Java methods. CallService applies the rules. Call holds a snapshot of the room. CallApiTest runs HTTP requests on a temporary port.

Keep this demo on localhost. Anyone can supply a user ID. Before deployment, replace the header with verified identity, check Group and Policy permissions, persist rooms and handle expired sessions. The demo retains ended rooms until restart.
