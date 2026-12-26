import { useEffect, useState, useSyncExternalStore } from "react";
import { ShieldCheck, CloudUpload, Activity } from "lucide-react";
import { backupStats } from "./deviceKeys";
import { isConnected, watchNetwork } from "./connectivity";
import { recentActivity, watchActivity } from "./chatActivity";
import { LockKeyhole } from "lucide-react";
import {
  backupChats,
  recoveryCode,
  contacts,
  setupPasskey,
  verifyRestorePasskey,
} from "./secure";
import { PasskeyUnavailable } from "./passkeys";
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

// Keep the running check and its result across panel close/reopen in this tab.
let check = { running: false, status: "", issue: false };
const watchers = new Set<() => void>();
function watchCheck(fn: () => void) {
  watchers.add(fn);
  return () => {
    watchers.delete(fn);
  };
}
function report(running: boolean, status: string, issue = false) {
  check = { running, status, issue };
  watchers.forEach((fn) => fn());
}
async function backup() {
  if (check.running) return;
  report(true, "Checking conversations… Keep this page open.");
  try {
    const result = await backupChats((count, issues) =>
      report(
        true,
        `Checking conversations… ${count} checked · ${issues} issues`,
      ),
    );
    const { checked, unavailable, failed } = result;
    const time = new Date().toLocaleString();
    if (unavailable || failed)
      report(
        false,
        `Incomplete backup. ${unavailable} messages unavailable, ${failed} backups unverified. Try again on the original device. · ${time}`,
        true,
      );
    else
      report(
        false,
        `Backup complete. ${checked} encrypted messages checked. · ${time}`,
      );
  } catch {
    report(
      false,
      "Backup interrupted. Check your connection and try again.",
      true,
    );
  }
}

function LiveBackup({ linked, busy }: { linked?: boolean; busy: boolean }) {
  const events = useSyncExternalStore(watchActivity, recentActivity);
  const [stats, setStats] = useState<Awaited<ReturnType<typeof backupStats>>>();
  const [error, setError] = useState(false);
  const online = useSyncExternalStore(watchNetwork, isConnected);
  useEffect(() => {
    let active = true;
    let reading = false;
    let dirty = false;
    async function refresh() {
      if (reading) {
        dirty = true;
        return;
      }
      reading = true;
      try {
        const next = await backupStats();
        if (active) {
          setStats(next);
          setError(false);
        }
      } catch {
        if (active) setError(true);
      } finally {
        reading = false;
        if (dirty && active) {
          dirty = false;
          void refresh();
        }
      }
    }
    void refresh();
    const stop = watchActivity(refresh);
    const poll = window.setInterval(refresh, 5000);
    return () => {
      active = false;
      stop();
      clearInterval(poll);
    };
  }, []);
  const pending = stats ? stats.total - stats.backed : 0;
  return (
    <div className="liveBackup">
      <div className="securitySummary">
        <strong>
          <ShieldCheck />
          End-to-end encryption <span>Active</span>
        </strong>
        <div>
          Automatic backup <b>{online ? "Enabled" : "Offline"}</b>
        </div>
        <div>
          Backup passkey{" "}
          <b>
            {linked === undefined
              ? "Unknown"
              : linked
                ? "Registered"
                : "Not set up"}
          </b>
        </div>
      </div>
      <h3>Encrypted backup</h3>
      {error ? (
        <p role="alert">Cannot read local backup counts.</p>
      ) : stats ? (
        <>
          <div className="backupCounts">
            <div>
              <b>{stats.backed}</b>Backed up
            </div>
            <div>
              <b>{pending}</b>Pending
            </div>
            <div>
              <b>{stats.total}</b>Local keys
            </div>
          </div>
          <progress
            aria-label="Local history keys backed up"
            value={stats.backed}
            max={stats.total || 1}
          />
          <small>
            Last upload from this browser ·{" "}
            {stats.last
              ? new Date(stats.last).toLocaleString()
              : "None recorded"}
          </small>
        </>
      ) : (
        <p>Reading local history…</p>
      )}
      <p>
        Counts cover message keys saved in this browser. Run a full check to
        verify accessible conversations before switching devices.
      </p>
      <button className="checkBackup" disabled={busy} onClick={backup}>
        <CloudUpload />
        {busy ? "Backing up…" : "Back up now"}
      </button>
      {check.status && (
        <p
          className={check.issue ? "backupIssue" : "backupResult"}
          role="status"
        >
          {check.status}
        </p>
      )}
      <h3>
        <Activity /> Recent activity <small>This tab</small>
      </h3>
      {events.length ? (
        <ol aria-label="Recent encryption activity">
          {events.map(({ step, time, id }) => (
            <li key={id}>
              <span>{step}</span>
              <time>{new Date(time).toLocaleTimeString()}</time>
            </li>
          ))}
        </ol>
      ) : (
        <p>Send or open an encrypted message to see the steps here.</p>
      )}
    </div>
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
  const [checkingKey, setCheckingKey] = useState(false);
  const [keyResult, setKeyResult] = useState("");
  async function verifyPasskey() {
    setCheckingKey(true);
    setKeyResult("");
    try {
      await verifyRestorePasskey();
      setKeyResult(
        "Passkey verified. It unlocked your chat identity. Use Back up now to check history.",
      );
    } catch (error) {
      setKeyResult(
        error instanceof PasskeyUnavailable
          ? error.message
          : "Passkey check did not finish. Check your password manager and connection. Your current keys are unchanged.",
      );
    } finally {
      setCheckingKey(false);
    }
  }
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
  const [settingUp, setRunning] = useState(false);
  const current = useSyncExternalStore(watchCheck, () => check);
  const running = settingUp || current.running;
  return (
    <>
      {linked && (
        <button disabled={running || checkingKey} onClick={verifyPasskey}>
          {checkingKey ? "Checking passkey…" : "Verify passkey restore"}
        </button>
      )}
      {keyResult && <p role="status">{keyResult}</p>}
      <LiveBackup linked={linked} busy={running} />
      <h3>
        {linked
          ? "Backup passkey registered"
          : "Automatic restore with a passkey"}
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
        <button disabled={running || checkingKey} onClick={() => setup()}>
          {linked ? "Add another passkey" : "Create backup passkey"}
        </button>
      )}
      {setupStatus && <p role="status">{setupStatus}</p>}
      <p>
        New messages and attachments are encrypted automatically. Location
        sharing is separate. Clearing site data can remove keys still awaiting
        backup. Keep your recovery code private.
      </p>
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
          You’re signed in. Unlock your chat history once on this device. Your
          backup passkey is in the password manager you chose during setup.
        </p>
        <button
          type="button"
          className="primary"
          disabled={busy}
          onClick={() => link()}
        >
          {busy ? "Checking passkey…" : "Restore with passkey"}
        </button>
        {error && <p role="alert">{error}</p>}
        <details>
          <summary>Emergency recovery</summary>
          <p>
            On the original device, go to Chats → End-to-end encrypted →
            Emergency recovery → Show recovery code. Enter it only here. Older
            accounts may use the original chat passphrase.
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
