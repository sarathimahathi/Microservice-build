import * as pgp from "openpgp";
import { api, me } from "./api";

type Slot = {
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
      message: await pgp.readMessage({ binaryMessage: new Uint8Array(data) }),
      decryptionKeys: identity,
    })
  ).data;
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
const now = () => Math.floor(Date.now() / 1000);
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

export async function enroll(key: pgp.PrivateKey) {
  identity = key;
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
  await refill(true);
  clearInterval(timer);
  timer = window.setInterval(() => refill(true).catch(() => {}), 60000);
}

export async function claim(
  room: string,
  people: { uid: string; key: pgp.Key | null }[],
) {
  await refill();
  const slots = await api<Slot[]>("chat/" + room + "/claim", "POST");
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
    throw Error("Device key missing. Unlock chat again.");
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
      refill().catch(() => {});
      return result;
    }
    throw Error("No key on this device");
  });
}
