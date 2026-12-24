import * as pgp from "openpgp";
import { api, me } from "./api";

type Entry = { credential: string; envelope: string; signature: string };
const path = "chat/restore-passkeys";
const encode = (text: string) => new TextEncoder().encode(text);
const decode = (text: string) =>
  Uint8Array.from(atob(text.replace(/-/g, "+").replace(/_/g, "/")), (c) =>
    c.charCodeAt(0),
  );
const random = () => crypto.getRandomValues(new Uint8Array(32));
const context = (key: pgp.Key) =>
  JSON.stringify([
    "circle-restore-v1",
    location.origin,
    me.uid,
    key.getFingerprint(),
  ]);
const statement = (key: pgp.Key, entry: Omit<Entry, "signature">) =>
  JSON.stringify([context(key), entry.credential, entry.envelope]);

// Authenticate the account binding before asking the OS to use a credential.
export async function linkedPasskeys(key: pgp.Key) {
  const entries = await api<Entry[]>(path);
  const valid: Entry[] = [];
  for (const entry of entries) {
    try {
      const result = await pgp.verify({
        message: await pgp.createMessage({ text: statement(key, entry) }),
        signature: await pgp.readSignature({
          armoredSignature: entry.signature,
        }),
        verificationKeys: key,
        expectSigned: true,
      });
      await result.signatures[0].verified;
      valid.push(entry);
    } catch {
      /* Ignore entries for other origins or with invalid signatures. */
    }
  }
  return valid;
}

function supported() {
  if (
    !window.isSecureContext ||
    !window.PublicKeyCredential ||
    !navigator.credentials
  )
    throw Error("Passkeys need a supported browser on HTTPS or localhost.");
}

// This is a local key derivation operation, not a server authentication assertion.
// Never serialize the credential response or send extension outputs to the server.
async function evaluate(key: pgp.Key, ids: string[]) {
  supported();
  const first = await crypto.subtle.digest("SHA-256", encode(context(key)));
  const result = await navigator.credentials.get({
    publicKey: {
      challenge: random(),
      rpId: location.hostname,
      userVerification: "required",
      timeout: 60000,
      allowCredentials: ids.map((id) => ({
        type: "public-key",
        id: decode(id),
      })),
      extensions: { prf: { eval: { first } } },
    },
  });
  if (!(result instanceof PublicKeyCredential) || !ids.includes(result.id))
    throw Error("No matching passkey.");
  const bytes = result.getClientExtensionResults().prf?.results?.first;
  if (!bytes || bytes.byteLength !== 32)
    throw Error("Choose a passkey provider with PRF support.");
  const wrappingKey = await crypto.subtle.importKey(
    "raw",
    bytes,
    "AES-GCM",
    false,
    ["encrypt", "decrypt"],
  );
  // WebAuthn authenticator flags follow the 32-byte RP ID hash. Use the
  // backup eligibility/state flags only for guidance about provider sync.
  const flags = new Uint8Array(
    (result.response as AuthenticatorAssertionResponse).authenticatorData,
  )[32];
  return { id: result.id, wrappingKey, synced: (flags & 0x18) === 0x18 };
}

export async function createRestorePasskey(
  key: pgp.PrivateKey,
  secret: string,
) {
  supported();
  const name = me.name || me.uid;
  const created = await navigator.credentials.create({
    publicKey: {
      rp: { name: "CircleUp chat backup", id: location.hostname },
      user: { id: random(), name, displayName: name + " · Chat backup" },
      challenge: random(),
      pubKeyCredParams: [
        { type: "public-key", alg: -7 },
        { type: "public-key", alg: -257 },
      ],
      authenticatorSelection: {
        residentKey: "required",
        userVerification: "required",
      },
      extensions: { prf: {} },
      timeout: 60000,
    },
  });
  if (!(created instanceof PublicKeyCredential))
    throw Error("Passkey setup canceled.");
  if (created.getClientExtensionResults().prf?.enabled === false)
    throw Error("Choose a passkey provider with PRF support.");
  const { id, wrappingKey, synced } = await evaluate(key, [created.id]);
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const data = await crypto.subtle.encrypt(
    {
      name: "AES-GCM",
      iv,
      additionalData: encode(context(key) + ":" + id),
    },
    wrappingKey,
    encode(secret),
  );
  const entry = {
    credential: id,
    envelope: btoa(String.fromCharCode(...iv, ...new Uint8Array(data))),
  };
  const signature = await pgp.sign({
    message: await pgp.createMessage({ text: statement(key, entry) }),
    signingKeys: key,
    detached: true,
  });
  await api(path, "POST", { ...entry, signature });
  const stored = await linkedPasskeys(key.toPublic());
  if (!stored.some((e) => e.credential === id && e.envelope === entry.envelope))
    throw Error("Could not confirm passkey setup.");
  return synced;
}

export async function recoverWithPasskey(key: pgp.Key) {
  const entries = await linkedPasskeys(key);
  if (!entries.length) return;
  const { id, wrappingKey } = await evaluate(
    key,
    entries.map((e) => e.credential),
  );
  const bytes = decode(entries.find((e) => e.credential === id)!.envelope);
  const clear = await crypto.subtle.decrypt(
    {
      name: "AES-GCM",
      iv: bytes.slice(0, 12),
      additionalData: encode(context(key) + ":" + id),
    },
    wrappingKey,
    bytes.slice(12),
  );
  return new TextDecoder().decode(clear);
}
