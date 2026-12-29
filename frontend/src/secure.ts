import { chatDate, messageDate } from "./chatTime";
import * as pgp from "openpgp";
import { activity } from "./chatActivity";
import { api, me, DeviceKeysPending } from "./api";
import type { Message } from "./realtime";
import { scan } from "./scan";
import {
  createRestorePasskey,
  linkedPasskeys,
  PasskeyUnavailable,
  recoverWithPasskey,
} from "./passkeys";
import {
  claim,
  pinFingerprint,
  hasOwnFingerprint,
  useWorkerIdentity,
  type Slot,
  enroll,
  openOnce,
  prepareDevice,
  prepareBackup,
  checkBackup,
  credential,
  saveCredential,
} from "./deviceKeys";

type Identity = { publicKey: string | null; protectedKey: string | null };
export type Contact = { uid: string; name: string; publicKey: string | null };
let secret: pgp.PrivateKey | undefined;
const peers = new Map<string, pgp.Key>();
const config = { maxDecompressedMessageSize: 10 * 1024 * 1024 };
export function identity() {
  return api<Identity>("chat/identity");
}
export function unlocked() {
  return !!secret;
}

async function remember(uid: string, armoredKey: string) {
  const key = await pgp.readKey({ armoredKey });
  if (key.isPrivate() || !key.getUserIDs().includes(uid))
    throw Error("Invalid chat identity");
  await pinFingerprint(uid, key.getFingerprint());
  peers.set(uid, key);
  return key;
}

export async function startEncryption(
  input?: string,
  explain?: (reason: string) => void,
) {
  if (!navigator.locks)
    throw Error("Encrypted chat requires HTTPS or localhost.");
  return navigator.locks.request("circle-login:" + me.uid, async () => {
    await prepareDevice();
    let { publicKey, protectedKey } = await identity();
    if (!protectedKey && !publicKey) {
      if (input || (await hasOwnFingerprint()))
        throw Error("Missing account identity");
      const passphrase =
        "CU-" +
        Array.from(crypto.getRandomValues(new Uint8Array(24)), (v) =>
          v.toString(16).padStart(2, "0"),
        ).join("");
      const pair = await pgp.generateKey({
        date: chatDate(),
        type: "ecc",
        curve: "curve25519Legacy",
        userIDs: [{ name: me.uid }],
        passphrase,
      });
      protectedKey = pair.privateKey;
      publicKey = pair.publicKey;
      // Persist before publishing so an interrupted response cannot strand the account.
      const key = await pgp.readKey({ armoredKey: publicKey });
      await saveCredential(key.getFingerprint(), passphrase);
      await api("chat/identity", "POST", { publicKey, protectedKey });
    }
    if (!publicKey || !protectedKey) throw Error("Incomplete identity");
    const accountKey = await remember(me.uid, publicKey);
    const fingerprint = accountKey.getFingerprint();
    const local = input ? undefined : await credential(fingerprint);
    if (!local && !input) {
      // Cancellation, missing sync and unsupported platforms leave emergency linking available.
      try {
        input = await recoverWithPasskey(accountKey);
      } catch (error) {
        explain?.(
          error instanceof PasskeyUnavailable
            ? error.message
            : error instanceof DOMException && error.name === "NotAllowedError"
              ? "Passkey verification was canceled or no matching passkey was available. Check your synced password manager."
              : "Could not verify the backup passkey. Check your connection and retry on a supported device.",
        );
        return false;
      }
    }
    if (!local && !input) return false;
    const opened = local?.startsWith("-----BEGIN PGP PRIVATE KEY BLOCK-----")
      ? await pgp.readPrivateKey({ armoredKey: local })
      : await pgp.decryptKey({
          privateKey: await pgp.readPrivateKey({ armoredKey: protectedKey }),
          passphrase: input || local!,
        });
    if (fingerprint !== opened.getFingerprint() || !opened.isDecrypted())
      throw Error("Chat key mismatch");
    const legacyCache = local?.startsWith(
      "-----BEGIN PGP PRIVATE KEY BLOCK-----",
    );
    if (
      !(await prepareBackup(
        fingerprint,
        input || (legacyCache ? undefined : local),
      ))
    )
      return false;
    if (input) {
      // Cache the unlocked identity under the device vault, never the user's original passphrase.
      await saveCredential(
        fingerprint,
        /^CU-[0-9a-f]{48}$/.test(input) ? input : opened.armor(),
      );
    }
    await enroll(opened);
    secret = opened;
    deliveryIdentity = { fingerprint, protectedKey };
    return true;
  });
}

export let deliveryIdentity:
  { fingerprint: string; protectedKey: string } | undefined;
export async function unlockDelivery({
  fingerprint,
  protectedKey,
}: NonNullable<typeof deliveryIdentity>) {
  const local = await credential(fingerprint);
  if (!local) throw Error("No linked device");
  const key = local.startsWith("-----BEGIN PGP PRIVATE KEY BLOCK-----")
    ? await pgp.readPrivateKey({ armoredKey: local })
    : await pgp.decryptKey({
        privateKey: await pgp.readPrivateKey({ armoredKey: protectedKey }),
        passphrase: local,
      });
  if (
    !key.isDecrypted() ||
    key.getFingerprint() !== fingerprint ||
    !key.getUserIDs().includes(me.uid)
  )
    throw Error("Wrong outbox identity");
  await pinFingerprint(me.uid, fingerprint);
  secret = key;
  useWorkerIdentity(key);
}
export function lockDelivery() {
  secret = undefined;
  useWorkerIdentity();
  peers.clear();
}

export async function hasRestorePasskey() {
  if (!secret) throw Error("Device not linked");
  return (await linkedPasskeys(secret.toPublic())).length > 0;
}

// Exercise recovery without clearing, replacing or reading a cached recovery code.
export async function verifyRestorePasskey() {
  if (!secret) throw Error("Device not linked");
  const account = secret.toPublic();
  const phrase = await recoverWithPasskey(account);
  const { protectedKey } = await identity();
  if (!protectedKey || !phrase) throw Error("Missing identity");
  const recovered = await pgp.decryptKey({
    privateKey: await pgp.readPrivateKey({ armoredKey: protectedKey }),
    passphrase: phrase,
  });
  if (
    !recovered.isDecrypted() ||
    recovered.getFingerprint() !== account.getFingerprint()
  )
    throw Error("Chat identity mismatch");
}

export async function setupPasskey(legacy?: string) {
  if (!secret) throw Error("Device not linked");
  const code = await recoveryCode();
  if (!code) {
    if (!legacy) throw Error("Enter your original chat passphrase.");
    const { protectedKey } = await identity();
    if (!protectedKey) throw Error("Missing account key");
    const opened = await pgp.decryptKey({
      privateKey: await pgp.readPrivateKey({ armoredKey: protectedKey }),
      passphrase: legacy,
    });
    if (opened.getFingerprint() !== secret.getFingerprint())
      throw Error("Account key mismatch");
  }
  return createRestorePasskey(secret, code || legacy!);
}

export async function recoveryCode() {
  if (!secret) throw Error("Device not linked");
  const stored = await credential(secret.getFingerprint());
  return stored?.startsWith("CU-") ? stored : null;
}

export async function contacts(room: string) {
  const rows = await api<Contact[]>("chat/" + room + "/keys");
  return verifyContacts(rows);
}
export function verifyContacts(rows: Contact[]) {
  return Promise.all(
    rows.map(async (row) => ({
      ...row,
      key: row.publicKey ? await remember(row.uid, row.publicKey) : null,
    })),
  );
}

async function digest(bytes: Uint8Array) {
  return Array.from(
    new Uint8Array(
      await crypto.subtle.digest("SHA-256", new Uint8Array(bytes)),
    ),
    (v) => v.toString(16).padStart(2, "0"),
  ).join("");
}

export async function prepareMessage(
  room: string,
  people: { uid: string }[],
  body: string,
  file?: File,
) {
  if (!secret) throw Error("Chat encryption is not ready yet.");
  const roster = people
    .map((p) => p.uid)
    .sort()
    .join(",");
  if (!people.some((p) => p.uid === me.uid)) throw Error("Check membership");
  let attachment: Blob | undefined;
  let media;
  if (file) {
    const data = new Uint8Array(await file.arrayBuffer());
    const mime = await scan(data, file.name);
    const fileKey = crypto.getRandomValues(new Uint8Array(32));
    const bytes = await pgp.encrypt({
      date: chatDate(),
      message: await pgp.createMessage({ binary: data }),
      sessionKey: { algorithm: "aes256", data: fileKey },
      signingKeys: secret,
      format: "binary",
    });
    activity("Attachment encrypted and signed");
    media = {
      fileKey: Array.from(fileKey),
      name: file.name,
      mime,
      hash: await digest(bytes),
      size: file.size,
    };
    attachment = new Blob([new Uint8Array(bytes)], {
      type: "application/octet-stream",
    });
  }
  return { draft: { room, roster, body, media }, attachment };
}

export type Draft = Awaited<ReturnType<typeof prepareMessage>>["draft"];
export class AudienceChanged extends Error {}
export async function seal(
  draft: Draft,
  people: Awaited<ReturnType<typeof contacts>>,
  slots?: Slot[],
) {
  if (!secret) throw Error("Chat encryption is not ready yet.");
  const { room, roster, body, media } = draft;
  if (
    people
      .map((p) => p.uid)
      .sort()
      .join(",") !== roster
  )
    throw new AudienceChanged(
      "Members changed. Review the chat before sending again.",
    );
  if (people.some((p) => !p.key)) throw new DeviceKeysPending();
  const { keys: encryptionKeys, ids } = await claim(room, people, slots);
  activity("Device keys verified");
  const text = JSON.stringify({
    ids,
    room,
    roster,
    sender: me.uid,
    body,
    media,
    nonce: crypto.randomUUID(),
  });
  const encrypted = await pgp.encrypt({
    date: chatDate(),
    message: await pgp.createMessage({ text }),
    encryptionKeys,
    signingKeys: secret,
  });
  const payload = "cu2:" + roster + ":" + ids + ":" + encrypted;
  if (payload.length > 131072)
    throw Error("Too many recipients for this message");
  activity("Message encrypted and signed");
  return payload;
}

async function author(m: Message) {
  if (peers.has(m.sender)) return peers.get(m.sender)!;
  const { publicKey } = await api<{ publicKey: string }>(
    "chat/" + m.room + "/author/" + encodeURIComponent(m.sender),
  );
  return remember(m.sender, publicKey);
}

export async function reveal(m: Message): Promise<Message> {
  if (m.deleted || !m.encrypted) return m;
  try {
    if (!secret) throw Error();
    const match =
      /^cu1:([^:]+):/.exec(m.body) ||
      /^cu2:([^:]+):([a-f0-9,-]+):/.exec(m.body);
    if (!match) throw Error();
    const ids = match[2];
    const armoredMessage = m.body.slice(match[0].length);
    const signingKey = await author(m);
    const unlockedKey = secret;
    async function verify(sessionKeys?: pgp.SessionKey): Promise<Message> {
      const result = await pgp.decrypt({
        date: messageDate(m.sentAt),
        message: await pgp.readMessage({ armoredMessage }),
        verificationKeys: signingKey,
        ...(sessionKeys ? { sessionKeys } : { decryptionKeys: unlockedKey }),
        expectSigned: true,
        config,
      });
      await result.signatures[0].verified;
      const data = JSON.parse(result.data);
      if (
        data.room !== m.room ||
        data.sender !== m.sender ||
        data.roster !== match![1] ||
        data.ids !== ids ||
        !data.roster.split(",").includes(me.uid) ||
        typeof data.body !== "string" ||
        data.body.length > 2000 ||
        !!data.media !== !!m.filename ||
        (data.media &&
          (typeof data.media.name !== "string" ||
            typeof data.media.hash !== "string"))
      )
        throw Error();
      activity("Message decrypted and verified");
      return {
        ...m,
        body: data.body,
        filename: data.media?.name,
        mime: data.media?.mime,
        bytes: data.media?.size,
        hash: data.media?.hash,
        fileKey: ids ? data.media?.fileKey : undefined,
      };
    }
    if (!ids) return await verify();
    return await openOnce(
      ids,
      await digest(new TextEncoder().encode(m.body)),
      armoredMessage,
      verify,
    );
  } catch {
    activity("Message unavailable");
    return {
      ...m,
      filename: undefined,
      unavailable: true,
      body: "Message key unavailable on this device or verification failed",
    };
  }
}

export async function backupChats(
  progress?: (checked: number, issues: number) => void,
) {
  const lists = await Promise.all(
    ["groups", "groups/archived", "chat/direct"].map((path) =>
      api<{ id: string }[]>(path),
    ),
  );
  const rooms = new Set(lists.flat().map((room) => room.id));
  let unavailable = 0;
  let failed = 0;
  let checked = 0;
  for (const room of rooms) {
    let before = "";
    while (true) {
      const page = await api<Message[]>("chat/" + room + "/messages" + before);
      for (const m of page) {
        if (
          !m.body.startsWith("cu2:") ||
          !m.body.split(":", 2)[1].split(",").includes(me.uid)
        )
          continue;
        checked++;
        if ((await reveal(m)).unavailable) unavailable++;
        else {
          try {
            await checkBackup(await digest(new TextEncoder().encode(m.body)));
          } catch {
            failed++;
            activity("Backup verification failed");
          }
        }
        progress?.(checked, unavailable + failed);
      }
      if (page.length < 50) break;
      before = "?before=" + Math.min(...page.map((m) => m.id));
    }
  }
  return { checked, unavailable, failed };
}

export async function verifiedBlob(m: Message, blob: Blob) {
  let bytes: Uint8Array = new Uint8Array(await blob.arrayBuffer());
  if (m.encrypted) {
    if (!secret || !m.hash || (await digest(bytes)) !== m.hash)
      throw Error("Attachment verification failed");
    const result = await pgp.decrypt({
      date: messageDate(m.sentAt),
      message: await pgp.readMessage({ binaryMessage: bytes }),
      verificationKeys: await author(m),
      ...(m.fileKey
        ? {
            sessionKeys: {
              algorithm: "aes256" as const,
              data: new Uint8Array(m.fileKey),
            },
          }
        : { decryptionKeys: secret }),
      expectSigned: true,
      format: "binary",
      config,
    });
    await result.signatures[0].verified;
    bytes = result.data;
  }
  const mime = await scan(bytes, m.filename!);
  if (mime !== m.mime) throw Error("Attachment type mismatch");
  if (m.encrypted) activity("Attachment decrypted and scanned");
  return new Blob([new Uint8Array(bytes)], { type: mime });
}
