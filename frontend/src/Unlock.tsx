import { useState } from "react";
import { LockKeyhole } from "lucide-react";
import { backupChats, recoveryCode, contacts, setupPasskey } from "./secure";
import { GroupTools } from "./Tools";
import type { Group } from "./api";
import { Paperclip, MapPin } from "lucide-react";

// Location is a separate service and can be stopped without unlocking chat.
export function LockedLocation({ g }: { g: Group }) {
  const [menu, toggle] = useState(false);
  const [map, open] = useState(false);
  const allowed = g.rules?.pins && g.members.length >= (g.rules.minimum || 1);
  return (
    <footer>
      <button
        aria-label="Attach"
        title="Attach"
        className="clip"
        onClick={() => toggle(!menu)}
      >
        <Paperclip />
      </button>
      {menu && (
        <div className="attachMenu">
          <button
            disabled={!allowed}
            title={!allowed ? "Location unavailable for this group" : undefined}
            onClick={() => {
              toggle(false);
              open(true);
            }}
          >
            <MapPin />
            Location
          </button>
        </div>
      )}
      {allowed && <GroupTools g={g} open={map} setOpen={open} />}
      <small>Location is separate from encrypted chat</small>
    </footer>
  );
}

export function EncryptionInfo({
  linked,
  onLinked,
}: {
  linked?: boolean;
  onLinked: () => void;
}) {
  const [legacy, askLegacy] = useState(false);
  const [setupStatus, setSetupStatus] = useState("");
  async function setup(passphrase?: string) {
    setRunning(true);
    setSetupStatus("");
    try {
      if (!passphrase && !(await recoveryCode())) {
        askLegacy(true);
        return;
      }
      const synced = await setupPasskey(passphrase);
      askLegacy(false);
      onLinked();
      setSetupStatus(
        synced
          ? "Passkey saved. Use the same synced passkey on your next device."
          : "Passkey saved, but sync is unconfirmed. Check your password manager or add a synced passkey before switching devices.",
      );
      await backup();
    } catch (e) {
      setSetupStatus(
        e instanceof Error && e.message.includes("PRF support")
          ? e.message
          : "Passkey setup did not finish. Check your provider supports synced passkeys with PRF and try again.",
      );
    } finally {
      setRunning(false);
    }
  }
  const [code, show] = useState<string | null>();
  const [running, setRunning] = useState(false);
  const [status, setStatus] = useState("");
  async function backup() {
    setRunning(true);
    setStatus("Checking conversations… Keep this page open.");
    try {
      const { checked, unavailable, failed } = await backupChats();
      setStatus(
        unavailable || failed
          ? `Incomplete backup. ${unavailable} messages unavailable, ${failed} backups unverified. Try again on the original device.`
          : `Backup complete. ${checked} encrypted messages checked.`,
      );
    } catch {
      setStatus("Backup interrupted. Check your connection and try again.");
    } finally {
      setRunning(false);
    }
  }
  return (
    <>
      <p>
        New messages and attachments are end-to-end encrypted automatically.
        Only participating devices can read them. Location sharing is separate.
      </p>
      <p>
        This browser remembers your keys after sign-in. Only use a trusted
        browser. Clearing site data removes local keys for any messages still
        awaiting backup.
      </p>
      <h3>
        {linked ? "Passkey restore ready" : "Automatic restore with a passkey"}
      </h3>
      <p>
        Save a passkey in a synced password manager that supports PRF. After
        sign-in on a new device, verify with your fingerprint, face or PIN to
        restore chats.
      </p>
      {legacy ? (
        <form
          onSubmit={(e) => {
            e.preventDefault();
            const value = String(new FormData(e.currentTarget).get("legacy"));
            e.currentTarget.reset();
            void setup(value);
          }}
        >
          <input
            required
            type="password"
            name="legacy"
            autoComplete="off"
            placeholder="Original chat passphrase"
            aria-label="Original chat passphrase"
          />
          <button disabled={running}>Confirm and create passkey</button>
        </form>
      ) : (
        <button disabled={running} onClick={() => setup()}>
          {linked ? "Add another passkey" : "Create backup passkey"}
        </button>
      )}
      {setupStatus && <p role="status">{setupStatus}</p>}
      <h3>Encrypted backup</h3>
      <p>
        Messages and media are backed up as this browser decrypts them. Before
        switching devices, check that backup completed. Keep your recovery code
        private for emergencies.
      </p>
      <button disabled={running} onClick={backup}>
        {running ? "Backing up…" : "Back up now"}
      </button>
      {status && <p role="status">{status}</p>}
      <details
        onToggle={(e) => {
          if (!e.currentTarget.open) show(undefined);
        }}
      >
        <summary>Emergency recovery</summary>
        {code === undefined ? (
          <button
            onClick={async () => {
              try {
                show(await recoveryCode());
              } catch {
                show("Unable to read the code on this device.");
              }
            }}
          >
            Show recovery code
          </button>
        ) : code ? (
          <code className="recoveryCode">{code}</code>
        ) : (
          <p>
            This account uses your original chat passphrase instead of a
            recovery code.
          </p>
        )}
      </details>
    </>
  );
}

export function Recovery({
  link,
  error,
  busy,
}: {
  link: (code?: string) => void;
  error: string;
  busy: boolean;
}) {
  return (
    <div className="keyPanel">
      <form
        onSubmit={(e) => {
          e.preventDefault();
          link(String(new FormData(e.currentTarget).get("code")));
        }}
      >
        <LockKeyhole size={24} />
        <h2>Link this device</h2>
        <p>
          Use the synced passkey you saved on your original device. This browser
          will remember your keys and restore messages and media as you open
          chats.
        </p>
        <button
          type="button"
          className="primary"
          disabled={busy}
          onClick={() => link()}
        >
          Restore with passkey
        </button>
        {error && <p role="alert">{error}</p>}
        <details>
          <summary>Emergency recovery</summary>
          <p>
            Use your recovery code or original chat passphrase if the passkey is
            unavailable.
          </p>
          <input
            type="password"
            required
            autoComplete="off"
            name="code"
            aria-label="Recovery code or passphrase"
            placeholder="Recovery code or passphrase"
          />
          <button disabled={busy}>{busy ? "Linking…" : "Link device"}</button>
        </details>
      </form>
    </div>
  );
}
export function Fingerprints({ room }: { room: string }) {
  const [rows, display] = useState<string[]>([]);
  return (
    <details
      onToggle={(e) => {
        if (e.currentTarget.open)
          contacts(room)
            .then((list) =>
              display(
                list.map(
                  (p) =>
                    p.name +
                    " · " +
                    (p.key
                      ?.getFingerprint()
                      .toUpperCase()
                      .match(/.{1,4}/g)
                      ?.join(" ") || "Awaiting setup"),
                ),
              ),
            )
            .catch((e) => display([e.message]));
      }}
    >
      <summary>Verify encryption fingerprints</summary>
      <p>Compare these numbers with each person over a trusted channel.</p>
      {rows.map((r, i) => (
        <p key={i}>
          <code>{r}</code>
        </p>
      ))}
    </details>
  );
}
