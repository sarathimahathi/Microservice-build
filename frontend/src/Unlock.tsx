import { useEffect, useState } from "react";
import { LockKeyhole } from "lucide-react";
import { identity, unlock, contacts } from "./secure";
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

export function Unlock({ done }: { done: () => void }) {
  const [keys, setKeys] = useState<Awaited<ReturnType<typeof identity>>>();
  const [error, warn] = useState("");
  const [busy, working] = useState(false);
  useEffect(() => {
    identity()
      .then(setKeys)
      .catch(() => warn("Cannot reach Chat. Reload to try again."));
  }, []);
  const setup = keys && !keys.protectedKey;
  return (
    <div className="keyPanel">
      <form
        onSubmit={async (e) => {
          e.preventDefault();
          if (!keys || busy) return;
          const data = new FormData(e.currentTarget);
          const pass = String(data.get("pass"));
          if (setup && pass !== data.get("confirm")) {
            warn("Passphrases do not match");
            return;
          }
          working(true);
          try {
            await unlock(pass, keys);
            done();
          } catch (err) {
            warn(
              setup
                ? (err as Error).message
                : "Cannot unlock. Check your chat passphrase and fingerprint.",
            );
            working(false);
          }
        }}
      >
        <LockKeyhole size={26} />
        <h2>{setup ? "Set up encrypted chat" : "Unlock encrypted chat"}</h2>
        <p>
          {setup
            ? "Choose a separate passphrase of at least 16 characters. Save it securely. You’ll need it on every device and it cannot be reset."
            : "Enter your chat passphrase on this device. It stays in this tab."}
        </p>
        <p>New messages use one-time keys. Only devices enrolled when a message was sent can open it. Clearing site data removes this device’s history keys.</p>
        {keys && (
          <>
            <input
              type="password"
              name="pass"
              aria-label="Chat passphrase"
              placeholder="Chat passphrase"
              minLength={16}
              required
              autoComplete={setup ? "new-password" : "current-password"}
            />
            {setup && (
              <input
                type="password"
                name="confirm"
                aria-label="Confirm chat passphrase"
                placeholder="Confirm chat passphrase"
                required
                autoComplete="new-password"
              />
            )}
            <button disabled={busy} className="primary">
              {busy
                ? "Opening…"
                : setup
                  ? "Enable encrypted chat"
                  : "Unlock chat"}
            </button>
          </>
        )}
        {error && <p role="alert">{error}</p>}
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
