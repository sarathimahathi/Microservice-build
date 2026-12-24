# Chat in CircleUp

Run the local stack with docker compose up -d --build from the project root. Start Vite with npm.cmd run live from frontend. Open http://localhost:5173 in separate browser profiles for two different users.

## Keys and privacy

New private and group messages and attachments are end-to-end encrypted automatically. The app shows a notice at startup and the encryption status under **Chats**. There is no switch or separate encryption registration. Each account creates its keys locally on first sign-in.

The clock beside the timestamp means the app is waiting for server confirmation. Offline messages and messages waiting for a device key stay encrypted in this browser's outbox. Use **Cancel send** to remove a queued message. The app retries on reconnect and resumes on opening the same browser profile. If the app closes before sending, reopen it while online. A changed recipient list blocks automatic sending. Clearing browser data can permanently remove unsent messages. Queued messages are excluded from history backups until sent.

One tick means the chat service stored the message. The sender can close the app and the recipient can fetch it later. Two gray ticks indicate delivery to all recipients and two blue ticks indicate all recipients have read it. Disconnecting does not remove existing ticks. Each new message uses a stable request ID across retries. After a connection loss the client checks for a committed message before trying again. Deploy Flyway V6 and update every chat instance before deploying this client.

Passkeys are optional for backup recovery. On a trusted browser, choose **End-to-end encrypted → Create backup passkey**. For emergencies, open **End-to-end encrypted → Emergency recovery → Show recovery code** and save the code privately somewhere you can access if you lose your passkey. Older accounts use the original chat passphrase as their emergency secret. A login password reset cannot recover either secret.

The browser uses [OpenPGP.js](https://docs.openpgpjs.org/) to generate one signing and encryption identity per account. The server stores a public key and passphrase-encrypted private key. The browser encrypts the generated recovery code or legacy private key with a non-exportable local key in IndexedDB so chat opens automatically after sign-in. Use only trusted profiles. Signing out leaves this encrypted material on the device. There is no automatic fallback to plaintext. A new member cannot decrypt messages that predate their inclusion. Removing someone cannot take back data already received. Existing private chats survive group membership changes.

Use **Group info** or **Private chat info → Verify encryption fingerprints**. Compare each person's full fingerprint through a separate trusted channel before sharing sensitive content. The browser remembers the first key for each peer and rejects changes. First contact and a fresh browser depend on the key directory until you verify. The code served to the browser and the device must be trustworthy. The account signing identity remains stable. Losing its passphrase cannot be remedied by a server reset. It has not been independently audited.

New message bodies, captions, filenames, original media types and attachment contents are encrypted and signed on the device. The signed message binds the author, room, recipient list and encrypted attachment digest. Older unencrypted messages retain their original storage. A single note at the top of the chat identifies conversations containing those messages. Membership, display names, approximate file sizes, timestamps, receipts and typing events remain visible to the service. Location sharing is a separate service outside this encryption boundary.

## One-time device keys and history

The cu2 format rotates encryption keys on every message. Each unlocked browser profile publishes up to 32 short-lived public OpenPGP keys signed by the account identity. The sender claims one per recently active device, checks the signatures, includes the sender devices, and encrypts to that set. PostgreSQL reserves each public key once and rejects reuse. File encryption uses a fresh random session key inside the signed encrypted body. The signing identity remains pinned for verification. The service cannot fall back to cu1 for new sends.

After verification the client removes its one-time private key from IndexedDB in the same transaction that saves the individual history session key. History keys are encrypted with both the account identity and a non-exportable browser-local key. This provides forward secrecy against later disclosure of the account key alone. It does not protect local history from a compromised unlocked device, guarantee forensic erasure or implement Signal double-ratchet post-compromise recovery. Treat this implementation as requiring independent review.

Devices expire from new sends after seven days without refresh. Keys expire for sending after seven days with a one-hour safety margin. The open client refills below 16 on periodic checks and use. If an offline device exhausts its keys, sending waits for replenishment or device expiry. Avoid testing with disposable browsers on real accounts.

## Encrypted backup and restore

1. On the original device, open **Chats → End-to-end encrypted → Create backup passkey**. Choose a synced password manager supporting the WebAuthn PRF extension. Confirm the system prompts to create and use the passkey. Older accounts may need their original chat passphrase for setup. Confirm the provider synced the passkey. A device-bound credential may only work with its original authenticator.
2. Setup starts a full backup check. Keep the page open until **Backup complete** appears. The app checks accessible private, group and archived conversations, including older pages, and verifies the stored keys against local history. Use **Back up now** to repeat this check on any device that can read missing messages.
3. Sign in on the new device at the same app address. Approve the automatic passkey prompt with your device PIN, face or fingerprint. Open each chat to restore its messages. Select an attachment to download, verify, decrypt and scan it. If the prompt was canceled, use **Link device → Restore with passkey**. If the provider or browser lacks the passkey or PRF support, use **Link device → Emergency recovery** and enter the recovery code or original chat passphrase.
4. Check your history on the new device before clearing the original browser. Unbacked messages require a device that still has their keys. Older cu1 messages continue to use the account key. Pre-encryption records retain their original storage and label.

### Passkey deployment

Use one stable HTTPS origin across devices. Localhost credentials are for development only. Re-enroll after changing the origin. Apply Flyway migrations V4 and V5 before deploying the client. Test the intended browser, password manager and embedded app separately. WebAuthn alone does not guarantee PRF support or cross-device sync.

Keycloak still handles account sign-in. The browser uses a fresh WebAuthn challenge and requires user verification for local [PRF evaluation](https://www.w3.org/TR/webauthn-3/#prf-extension). The PRF output stays on the client and wraps the recovery secret with AES-256-GCM. The account signs the credential ID and encrypted envelope with the origin, user ID and identity fingerprint. The client verifies the signature before prompting and checks the restored identity before enrollment. PostgreSQL stores up to ten immutable credential records per account in chat.restore_passkeys. A passkey provider with access to synced credentials becomes part of the recovery trust model. Keep the provider account secure. Existing trusted browsers still use their encrypted local vault.

Automatic backup runs after successful cu2 decryption. At sign-in and every minute the open app retries pending uploads and imports existing local history. Unread messages may still need an original device to process them. Backup never uploads unused one-time private keys.

The browser derives a non-exportable AES-256-GCM key from the recovery secret with PBKDF2-SHA256 (600,000 iterations) and an account and fingerprint specific salt. Each entry uses a fresh 96-bit IV and binds the version, account, identity fingerprint and ciphertext hash as authenticated data. Anyone with the recovery secret and access to the encrypted records can recover backed-up history, even after one-time keys are erased. Protect the code like a full history export.

PostgreSQL stores these encrypted session keys in chat.history_backups. The signed messages already contain the media keys. Restore depends on the original messages, encrypted attachments and room permissions. This feature does not recover deleted content or replace independent database backups. Include the entire chat schema and associated account and group data in disaster recovery plans.

## Use it

- Group messages appear in the existing group conversation.
- Use the person icon titled **New private chat** beside Chats to choose someone from your current groups. Alternatively open Group info and select **Message privately**. The same pair always opens the same thread, even across groups. Existing private conversations remain accessible to the two people after leaving the group. No public user search is exposed.
- The paperclip offers photos, video, camera, audio and PDF. Choose a file, add an optional caption and send. Recipients select Open to fetch it and can download it in the browser. The per-file limit is 8 MiB. Supported containers include JPEG, PNG, GIF, WebP, MP4, MP3, M4A, WAV, Ogg and PDF. Playback depends on browser codecs.
- One check means the service stored the message. Two gray checks mean every recipient acknowledged receiving it. Two blue checks mean every recipient acknowledged viewing it. Hover over the checks for counts. The recipient list is captured when sent. Older imported messages have no historical receipt data.
- A read requires a visible message bubble in the focused conversation. It does not imply someone opened an attachment. The client acknowledges incoming messages even when another thread is open. Unread counts come from PostgreSQL. Typing expires automatically and is never stored.

## Architecture

APISIX routes /api/chat/* and /ws/chat to the Spring Boot chat container on internal port 8086. Groups redirects earlier GET and POST requests for /api/groups/{id}/messages to the new path. REST checks use Keycloak JWTs and gateway authorization. A client requests a single-use, 20-second socket ticket from POST /api/chat/ticket and presents it in the WebSocket subprotocol. The socket expires with the JWT. Text and typing travel over the socket. REST handles paginated history, binary attachments, receipt batches, direct conversation creation and offline catch-up. The client falls back to HTTP for text when disconnected.

The service owns the chat schema in the existing groups database. Its circle_chat database login has limited read grants on Groups data to validate membership, profile status and disabled groups. The chat-db setup job waits for the Groups migrations. Chat Flyway migration V1 copies public.group_messages and preserves its IDs. The original table is a historical copy after migration. Keep the chat schema and circle_chat role in backups and restore plans. For a deployment upgrade, pause writes during the first cutover, back up groups, rerun deploy/prepare.py with the same domain, rebuild the services and reload the gateway.

## pgAdmin

Refresh **CircleUp Docker → Databases → groups → Schemas → chat → Tables**. Look for messages, directs and receipts. Open Query Tool on groups to inspect metadata without downloading file bytes.

```sql
SELECT id, room, name, encrypted, sent_at, mime, bytes, recipients, delivered, seen
FROM chat.timeline ORDER BY id DESC LIMIT 25;

SELECT message, recipient, delivered_at, read_at
FROM chat.receipts ORDER BY message DESC LIMIT 25;
```

## Tests and limits

With the development stack running, use npm.cmd run test:live -- chat.spec.js --workers=1 from frontend. The test creates fresh local accounts, conversations and attachments. See [deployment rehearsal](Deployment.md) for a two-instance HTTPS test that creates new accounts, requires different socket nodes, checks delivery, blocks a harmless test marker and reopens encrypted history.

### Attachment scanning

[YARA-X](https://virustotal.github.io/yara-x/docs/intro/getting-started/) runs in a local WebAssembly worker before encryption and again before displaying or downloading decrypted files. A scan error or timeout blocks the attachment. The bundled rules in frontend/src/scan.worker.ts cover an antivirus test marker, suspicious PDF features, executable indicators, scripts and embedded ZIP data. This limited rule set can miss threats or block legitimate files. Maintain the rules and update the scanner. There is no cloud sample submission, automatic signature feed or guarantee of safety. A modified sender can bypass local checks, so recipient scanning is essential.

### Replicas

APISIX distributes both WebSocket and REST traffic between chat and chat2. Both share the chat schema and a private Redis instance. Tickets expire after 20 seconds and are consumed atomically. [Redis Pub/Sub](https://redis.io/docs/latest/develop/pubsub/) distributes events. PostgreSQL remains the durable record. Live notifications can be lost during a broker outage. Reconnect or reload to refresh history and pending deliveries. The default development stack has one Redis and PostgreSQL instance each. See [High availability](HighAvailability.md) for the optional failover stack. For additional instances update both gateway upstream lists, redeploy and test. Before exposing this publicly, use HTTPS, monitor connection limits, enforce storage quotas and arrange a security review.

