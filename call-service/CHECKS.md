# Verification notes

The Maven package build and the Vite production build passed. Eight integration tests passed with Java 21 and PostgreSQL 17.5 in a temporary database on the build machine.

- Host and guest lifecycle including duplicate joins, mute, unauthorized end and closed-call rejection
- Last participant leaving and group reuse
- Eight-person limit
- Invalid requests, unknown call and participant checks
- Signed tokens and simulated LiveKit room administration
- Expired media session cleanup and video grants
- Two users competing for the last place
- Guest registration, new groups, membership isolation and invite-based joining

Chromium checks passed for two identities using the React UI with API-only mode. A failed media connection was also tested with LiveKit offline. The test also reloaded the tab and opened a second group with separate history.

The LiveKit server binary could not enumerate network interfaces in the build environment. The automated backend tests use a local HTTP test double for LiveKit administration, with actual JWT signing and verification. No successful WebRTC audio/video call is claimed. Run node frontend/check.mjs against your own LiveKit server as described in README.md. The Windows launcher, your database credentials, physical microphone, camera and speakers require local verification.
