import { chatDate } from "./chatTime";
import * as pgp from "openpgp";
import { activity } from "./chatActivity";
import { api, me } from "./api";

export type Slot = {
  id: string;
  device: string;
  uid: string;
  expires: number;
  publicKey: string;
  signature: string;
};
type Device = { id: string; vault: CryptoKey };
type Wrapped = { iv: Uint8Array; bytes: ArrayBuffer };
let device: Device;
let identity: pgp.PrivateKey;
const enc = new TextEncoder();
const db = new Promise<IDBDatabase>((resolve, reject) => {
  const req = indexedDB.open("circle-device-keys", 1);
  req.onupgradeneeded = () => req.result.createObjectStore("keys");
  req.onsuccess = () => resolve(req.result);
  req.onerror = () => reject(req.error);
});

async function read<T>(key: string) {
  const tx = (await db).transaction("keys");
  return new Promise<T | undefined>((ok, fail) => {
    const r = tx.objectStore("keys").get(me.uid + ":" + key);
    r.onsuccess = () => ok(r.result);
    r.onerror = () => fail(r.error);
  });
}
async function save(key: string, value: unknown, remove?: string) {
  const tx = (await db).transaction("keys", "readwrite");
  const store = tx.objectStore("keys");
  store.put(value, me.uid + ":" + key);
  if (remove) store.delete(me.uid + ":" + remove);
  return new Promise<void>((ok, fail) => {
    tx.oncomplete = () => ok();
    tx.onabort = () => fail(tx.error);
  });
}

// Two independent requirements for local history: the unlocked identity and
// this profile's non-exportable AES key. Neither local record goes to the API.
async function wrap(label: string, text: string): Promise<Wrapped> {
  const ciphertext = await pgp.encrypt({
    date: chatDate(),
    message: await pgp.createMessage({ text }),
    encryptionKeys: identity.toPublic(),
    format: "binary",
  });
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const bytes = await crypto.subtle.encrypt(
    { name: "AES-GCM", iv, additionalData: enc.encode(label) },
    device.vault,
    new Uint8Array(ciphertext),
  );
  return { iv, bytes };
}
async function unwrap(label: string, value: Wrapped) {
  const data = await crypto.subtle.decrypt(
    {
      name: "AES-GCM",
      iv: new Uint8Array(value.iv),
      additionalData: enc.encode(label),
    },
    device.vault,
    value.bytes,
  );
  return (
    await pgp.decrypt({
      date: chatDate(),
      message: await pgp.readMessage({ binaryMessage: new Uint8Array(data) }),
      decryptionKeys: identity,
    })
  ).data;
}

// The attachment is already ciphertext. Wrap its key and the message together.
export type Outgoing = {
  tracked?: boolean;
  id: string;
  room: string;
  content: Wrapped;
  attachment?: Blob;
  status: "queued" | "sending" | "changed" | "unconfirmed";
};
export async function queueMessage(
  room: string,
  text: string,
  attachment?: Blob,
) {
  const id = "outbox:" + Date.now() + ":" + crypto.randomUUID();
  const content = await wrap(id, text);
  await storeOutgoing({ id, room, content, attachment, status: "queued" });
  return id;
}
export function storeOutgoing(item: Outgoing) {
  return save(item.id, item);
}
export function openOutgoing(item: Outgoing) {
  return unwrap(item.id, item.content);
}
export async function listOutgoing() {
  const prefix = me.uid + ":outbox:";
  const tx = (await db).transaction("keys");
  return new Promise<Outgoing[]>((resolve, reject) => {
    const req = tx
      .objectStore("keys")
      .getAll(IDBKeyRange.bound(prefix, prefix + "\uffff"));
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error);
  });
}
export async function deleteOutgoing(id: string) {
  if (!id.startsWith("outbox:")) throw Error("Invalid outbox ID");
  const tx = (await db).transaction("keys", "readwrite");
  tx.objectStore("keys").delete(me.uid + ":" + id);
  return new Promise<void>((resolve, reject) => {
    tx.oncomplete = () => resolve();
    tx.onabort = () => reject(tx.error);
  });
}

export async function forgetHistory(hash: string) {
  if (!/^[a-f0-9]{64}$/.test(hash)) return;
  const tx = (await db).transaction("keys", "readwrite");
  for (const kind of ["history:", "backed:"])
    tx.objectStore("keys").delete(me.uid + ":" + kind + hash);
  await new Promise<void>((resolve, reject) => {
    tx.oncomplete = () => resolve();
    tx.onabort = () => reject(tx.error);
  });
}

function statement(k: Omit<Slot, "signature">) {
  return JSON.stringify([
    "circle-prekey-v2",
    k.uid,
    k.device,
    k.id,
    k.expires,
    k.publicKey,
  ]);
}
const now = () => Math.floor(chatDate().getTime() / 1000);
let lastCheck = 0;
let timer: number | undefined;
async function refill(force = false) {
  if (!force && Date.now() - lastCheck < 3000) return;
  await navigator.locks.request("circle-refill:" + me.uid, async () => {
    const path = "chat/devices/" + device.id;
    const count = await api<number>(path);
    const batch: Slot[] = [];
    if (count < 16) {
      for (let i = count; i < 32; i++) {
        const id = crypto.randomUUID();
        const pair = await pgp.generateKey({
          date: chatDate(),
          type: "ecc",
          curve: "curve25519Legacy",
          userIDs: [{ name: id }],
        });
        const key = {
          id,
          device: device.id,
          uid: me.uid,
          expires: now() + 7 * 86400,
          publicKey: pair.publicKey,
        };
        const signature = await pgp.sign({
          date: chatDate(),
          message: await pgp.createMessage({ text: statement(key) }),
          signingKeys: identity,
          detached: true,
        });
        await save(id, await wrap(id, pair.privateKey));
        batch.push({ ...key, signature });
      }
    }
    if (force || batch.length) await api(path, "POST", batch);
    lastCheck = Date.now();
  });
}

export async function prepareDevice() {
  if (!navigator.locks || !indexedDB)
    throw Error("Encrypted chat requires device storage and Web Locks");
  await navigator.locks.request("circle-device:" + me.uid, async () => {
    const saved = await read<Device>("device");
    if (saved) {
      device = saved;
      return;
    }
    device = {
      id: crypto.randomUUID(),
      vault: await crypto.subtle.generateKey(
        { name: "AES-GCM", length: 256 },
        false,
        ["encrypt", "decrypt"],
      ),
    };
    await save("device", device);
  });
}

// The browser keeps a non-exportable wrapping key. The account and fingerprint
// bind each local credential to precisely one server-side identity.
export async function saveCredential(fingerprint: string, value: string) {
  const label = "login:" + fingerprint;
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const bytes = await crypto.subtle.encrypt(
    { name: "AES-GCM", iv, additionalData: enc.encode(me.uid + ":" + label) },
    device.vault,
    enc.encode(value),
  );
  await save(label, { iv, bytes });
}

export async function credential(fingerprint: string) {
  const label = "login:" + fingerprint;
  const saved = await read<Wrapped>(label);
  if (!saved) return;
  const clear = await crypto.subtle.decrypt(
    {
      name: "AES-GCM",
      iv: new Uint8Array(saved.iv),
      additionalData: enc.encode(me.uid + ":" + label),
    },
    device.vault,
    saved.bytes,
  );
  return new TextDecoder().decode(clear);
}

export async function hasOwnFingerprint() {
  return !!(
    localStorage.getItem("circle-key:" + me.uid + ":" + me.uid) ||
    (await read<string>("pin:" + me.uid))
  );
}

// A service worker has no localStorage. Keep the same trust-on-first-use
// decision across tabs and the worker, including pre-existing browser pins.
export async function pinFingerprint(uid: string, fingerprint: string) {
  const label = "pin:" + uid;
  const pin = "circle-key:" + me.uid + ":" + uid;
  await navigator.locks.request(pin, async () => {
    const previous = await read<string>(label);
    const old =
      typeof localStorage === "undefined" ? null : localStorage.getItem(pin);
    if ((previous && previous !== fingerprint) || (old && old !== fingerprint))
      throw Error("Chat fingerprint changed. Verify with your contact.");
    if (!previous) await save(label, fingerprint);
    if (typeof localStorage !== "undefined")
      localStorage.setItem(pin, fingerprint);
  });
}

export function useWorkerIdentity(key?: pgp.PrivateKey) {
  identity = key!;
}

let backupKey: CryptoKey;
let scope: string;
// A signing key alone must not grant access to server-side history.
export async function prepareBackup(fingerprint: string, passphrase?: string) {
  scope = "circle-backup-v1:" + me.uid + ":" + fingerprint + ":";
  const saved = await read<CryptoKey>(scope);
  if (saved) {
    backupKey = saved;
    return true;
  }
  if (!passphrase) return false;
  const material = await crypto.subtle.importKey(
    "raw",
    enc.encode(passphrase),
    "PBKDF2",
    false,
    ["deriveKey"],
  );
  backupKey = await crypto.subtle.deriveKey(
    {
      name: "PBKDF2",
      salt: enc.encode(scope),
      iterations: 600000,
      hash: "SHA-256",
    },
    material,
    { name: "AES-GCM", length: 256 },
    false,
    ["encrypt", "decrypt"],
  );
  await save(scope, backupKey);
  return true;
}

// Only count key names. The dashboard never reads the protected values.
export async function backupStats() {
  const store = (await db).transaction("keys").objectStore("keys");
  const prefix = me.uid + ":";
  function count(kind: string) {
    const key = prefix + kind + ":";
    return store.count(IDBKeyRange.bound(key, key + "\uffff"));
  }
  const total = count("history");
  const backed = count("backed");
  const last = store.get(prefix + "lastUpload");
  return new Promise<{ total: number; backed: number; last?: number }>(
    (resolve, reject) => {
      store.transaction.oncomplete = () =>
        resolve({
          total: total.result,
          backed: backed.result,
          last: last.result,
        });
      store.transaction.onabort = () => reject(store.transaction.error);
    },
  );
}

async function upload(hash: string, force = false) {
  if (!force && (await read("backed:" + hash))) return;
  const label = "history:" + hash;
  const wrapped = await read<Wrapped>(label);
  if (!wrapped) throw Error("Missing local history");
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const data = await crypto.subtle.encrypt(
    { name: "AES-GCM", iv, additionalData: enc.encode(scope + hash) },
    backupKey,
    enc.encode(await unwrap(label, wrapped)),
  );
  const envelope = btoa(String.fromCharCode(...iv, ...new Uint8Array(data)));
  await api("chat/backups", "POST", { hash, envelope });
  await save("backed:" + hash, true);
  await save("lastUpload", Date.now()).catch(() => {});
  activity("History key backed up");
}

async function restore(hash: string) {
  const { envelope } = await api<{ envelope?: string }>("chat/backups/" + hash);
  if (!envelope) return;
  if (envelope.length > 1024) throw Error("Invalid backup");
  const bytes = Uint8Array.from(atob(envelope), (c) => c.charCodeAt(0));
  const data = await crypto.subtle.decrypt(
    {
      name: "AES-GCM",
      iv: bytes.slice(0, 12),
      additionalData: enc.encode(scope + hash),
    },
    backupKey,
    bytes.slice(12),
  );
  return new TextDecoder().decode(data);
}

export async function checkBackup(hash: string) {
  const label = "history:" + hash;
  const wrapped = await read<Wrapped>(label);
  if (!wrapped) throw Error("Missing local history");
  let text = await restore(hash);
  if (!text) {
    await upload(hash, true);
    text = await restore(hash);
  }
  if (!text || text !== (await unwrap(label, wrapped)))
    throw Error("Backup verification failed");
  await save("backed:" + hash, true);
  activity("Backup verified");
}

// A history record without an acknowledgement is a durable pending upload.
export async function syncHistory() {
  return navigator.locks.request("circle-backup:" + me.uid, async () => {
    const tx = (await db).transaction("keys");
    const prefix = me.uid + ":";
    const keys = await new Promise<IDBValidKey[]>((resolve, reject) => {
      const req = tx
        .objectStore("keys")
        .getAllKeys(IDBKeyRange.bound(prefix, prefix + "\uffff"));
      req.onsuccess = () => resolve(req.result);
      req.onerror = () => reject(req.error);
    });
    const known = new Set(keys);
    const pending = keys
      .map(String)
      .filter((k) => k.startsWith(prefix + "history:"))
      .map((k) => k.slice(prefix.length + 8))
      .filter((hash) => !known.has(prefix + "backed:" + hash));
    let failed = 0;
    for (let i = 0; i < pending.length; i += 4) {
      const results = await Promise.allSettled(
        pending.slice(i, i + 4).map((hash) => upload(hash)),
      );
      failed += results.filter((r) => r.status === "rejected").length;
    }
    if (failed) activity("Backup upload pending retry");
    return failed;
  });
}

export async function enroll(key: pgp.PrivateKey) {
  identity = key;
  await refill(true);
  clearInterval(timer);
  void syncHistory().catch(() => {});
  timer = window.setInterval(() => {
    refill(true).catch(() => {});
    void syncHistory().catch(() => {});
  }, 60000);
}

export async function claim(
  room: string,
  people: { uid: string; key: pgp.Key | null }[],
  supplied?: Slot[],
) {
  if (!supplied) await refill();
  const slots =
    supplied ?? (await api<Slot[]>("chat/" + room + "/claim", "POST"));
  const expected = new Map(people.map((p) => [p.uid, p.key]));
  const devices = new Set<string>();
  const keys: pgp.Key[] = [];
  for (const k of slots) {
    const signer = expected.get(k.uid);
    if (
      !signer ||
      devices.has(k.device) ||
      k.expires <= now() ||
      k.expires > now() + 8 * 86400
    )
      throw Error("Invalid device key");
    devices.add(k.device);
    const result = await pgp.verify({
      date: chatDate(),
      message: await pgp.createMessage({ text: statement(k) }),
      signature: await pgp.readSignature({ armoredSignature: k.signature }),
      verificationKeys: signer,
      expectSigned: true,
    });
    await result.signatures[0].verified;
    const pub = await pgp.readKey({ armoredKey: k.publicKey });
    if (pub.isPrivate() || !pub.getUserIDs().includes(k.id))
      throw Error("Device signature mismatch");
    keys.push(pub);
  }
  if (
    !devices.has(device.id) ||
    people.some((p) => !slots.some((k) => k.uid === p.uid))
  )
    throw Error("Device key missing. Reopen the app on the original device.");
  return { keys, ids: slots.map((k) => k.id).join(",") };
}

export async function openOnce<T>(
  ids: string,
  hash: string,
  armoredMessage: string,
  verify: (key: pgp.SessionKey) => Promise<T>,
) {
  const history = "history:" + hash;
  return navigator.locks.request("circle-open:" + hash, async () => {
    const cached = await read<Wrapped>(history);
    if (cached) {
      const k = JSON.parse(await unwrap(history, cached));
      return verify({ algorithm: k.algorithm, data: new Uint8Array(k.data) });
    }
    for (const id of ids.split(",")) {
      if (!/^[a-f0-9-]{36}$/.test(id)) throw Error("Invalid key identifier");
      const value = await read<Wrapped>(id);
      if (!value) continue;
      const privateKey = await pgp.readPrivateKey({
        armoredKey: await unwrap(id, value),
      });
      const [key] = await pgp.decryptSessionKeys({
        date: chatDate(),
        message: await pgp.readMessage({ armoredMessage }),
        decryptionKeys: privateKey,
      });
      if (!key?.algorithm) throw Error("Missing session key");
      const result = await verify({ algorithm: key.algorithm, data: key.data });
      const archive = await wrap(
        history,
        JSON.stringify({
          algorithm: key.algorithm,
          data: Array.from(key.data),
        }),
      );
      // Commit the history key and delete the one-time private key together.
      await save(history, archive, id);
      key.data.fill(0);
      activity("History key saved locally");
      void upload(hash).catch(() => activity("Backup upload pending retry"));
      refill().catch(() => {});
      return result;
    }
    const text = await restore(hash);
    if (!text) throw Error("No backup available");
    const k = JSON.parse(text);
    const result = await verify({
      algorithm: k.algorithm,
      data: new Uint8Array(k.data),
    });
    await save(history, await wrap(history, text));
    await save("backed:" + hash, true);
    activity("History key restored");
    return result;
  });
}
