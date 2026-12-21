# Checks for guest links and in-call video

The Java 21 compiler and Vite production build passed. The included Spring Boot JAR contains the updated classes and React assets. The database schema is unchanged.

All 10 integration tests passed using PostgreSQL. They cover joining, muting, ending calls, database history, concurrent joins, rejecting participant 16, guest registration, group isolation, invalid guest links, restricted guest permissions, provider errors and media session cleanup. Tokens for both starting modes were verified to allow the microphone and camera. Room administration was simulated.

Chromium ran against the packaged application in team mode on loopback. The desktop and phone-sized pages tested host login, a guest entering with a link and name, the incoming call prompt, joining, muting, ending, history and separate groups. This test used API-only mode.

The recovery test simulated a dropped heartbeat and a media connection. It checked that the warning cleared and video could switch on and off with one call start and one token request.

Real LiveKit Cloud playback, device permissions, Windows scripts, a public Cloudflare tunnel and 15 simultaneous media streams still need testing on your setup. Follow START-HERE.txt.
