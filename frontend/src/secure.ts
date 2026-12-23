import * as pgp from "openpgp";
import { api, me } from "./api";
import type { Message } from "./realtime";
import { scan } from "./scan";
import { claim, enroll, openOnce } from "./deviceKeys";

type Identity = { publicKey: string | null; protectedKey: string | null };
type Contact = { uid: string; name: string; publicKey: string | null };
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
  const pin = "circle-key:" + me.uid + ":" + uid;
  const previous = localStorage.getItem(pin);
  if (previous && previous !== key.getFingerprint())
    throw Error("Chat fingerprint changed. Verify with your contact.");
  localStorage.setItem(pin, key.getFingerprint());
  peers.set(uid, key);
  return key;
}

export async function unlock(passphrase: string, existing: Identity) {
  let { publicKey, protectedKey } = existing;
  if (!protectedKey) {
    if (passphrase.length < 16) throw Error("Use at least 16 characters");
    const pair = await pgp.generateKey({
      type: "ecc",
      curve: "curve25519Legacy",
      userIDs: [{ name: me.uid }],
      passphrase,
    });
    protectedKey = pair.privateKey;
    publicKey = pair.publicKey;
    await api("chat/identity", "POST", { publicKey, protectedKey });
  }
  const locked = await pgp.readPrivateKey({ armoredKey: protectedKey });
  const opened = await pgp.decryptKey({ privateKey: locked, passphrase });
  if (
    !publicKey ||
    (await remember(me.uid, publicKey)).getFingerprint() !==
      opened.getFingerprint()
  )
    throw Error("Chat key mismatch");
  await enroll(opened);
  secret = opened;
}

export async function contacts(room: string) {
  const rows = await api<Contact[]>("chat/" + room + "/keys");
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

export async function seal(room: string, body: string, file?: File) {
  if (!secret) throw Error("Unlock encrypted chat first");
  const people = await contacts(room);
  const missing = people.filter((p) => !p.key);
  if (missing.length)
    throw Error(
      "Waiting for encrypted chat setup: " +
        missing.map((p) => p.name).join(", "),
    );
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
      message: await pgp.createMessage({ binary: data }),
      sessionKey: { algorithm: "aes256", data: fileKey },
      signingKeys: secret,
      format: "binary",
    });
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
  const { keys: encryptionKeys, ids } = await claim(room, people);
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
    message: await pgp.createMessage({ text }),
    encryptionKeys,
    signingKeys: secret,
  });
  const payload = "cu2:" + roster + ":" + ids + ":" + encrypted;
  if (payload.length > 131072)
    throw Error("Too many recipients for this message");
  return { payload, attachment };
}

async function author(m: Message) {
  if (peers.has(m.sender)) return peers.get(m.sender)!;
  const { publicKey } = await api<{ publicKey: string }>(
    "chat/" + m.room + "/author/" + encodeURIComponent(m.sender),
  );
  return remember(m.sender, publicKey);
}

export async function reveal(m: Message): Promise<Message> {
  if (!m.encrypted) return m;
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
    return {
      ...m,
      filename: undefined,
      unavailable: true,
      body: "Message key unavailable on this device or verification failed",
    };
  }
}

export async function verifiedBlob(m: Message, blob: Blob) {
  let bytes: Uint8Array = new Uint8Array(await blob.arrayBuffer());
  if (m.encrypted) {
    if (!secret || !m.hash || (await digest(bytes)) !== m.hash)
      throw Error("Attachment verification failed");
    const result = await pgp.decrypt({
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
  return new Blob([new Uint8Array(bytes)], { type: mime });
}
