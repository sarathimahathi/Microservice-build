import { useEffect, useState } from "react";
import { disablePush, enablePush, pushActive, pushSupported } from "./webPush";
import { me } from "./api";

const setting = () => "loopzyy-alerts:" + me.uid;
function permission() {
  return window.isSecureContext &&
    "Notification" in window &&
    "serviceWorker" in navigator &&
    "showNotification" in ServiceWorkerRegistration.prototype
    ? Notification.permission
    : "unsupported";
}

async function display(body: string, tag: string, room?: string, reminder?: string) {
  await navigator.serviceWorker.register("/outbox-worker.js", {
    scope: "/",
    updateViaCache: "none",
  });
  const reg = await navigator.serviceWorker.ready;
  const call = tag.startsWith("call-");
  const key = call
    ? "loopzyy-ring"
    : tag.startsWith("chat-")
      ? "loopzyy-inbox"
      : me.uid + ":" + tag;
  const options = {
    body,
    icon: "/circle-192.png",
    tag: key,
    renotify: true,
    requireInteraction: call,
    data: { uid: me.uid, room, call, reminder, liveAt: Date.now() },
  };
  await reg.showNotification("LooPzyy", options);
}

export function alertUser(body: string, tag: string, room?: string, reminder?: string) {
  if (pushActive() && tag.startsWith("notice-")) return;
  if (permission() !== "granted" || localStorage.getItem(setting()) !== "on")
    return;
  void display(body, tag, room, reminder).catch(() =>
    console.warn("Browser notification unavailable"),
  );
}

export function BrowserAlerts() {
  const [status, setStatus] = useState(permission);
  const [on, setOn] = useState(() => localStorage.getItem(setting()) === "on");
  const [subscribed, setSubscribed] = useState(pushActive);
  const [pushError, setPushError] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(false);
  useEffect(() => {
    const refresh = () => {
      setSubscribed(pushActive());
      setStatus(permission());
      setOn(localStorage.getItem(setting()) === "on");
    };
    window.addEventListener("focus", refresh);
    window.addEventListener("storage", refresh);
    return () => {
      window.removeEventListener("focus", refresh);
      window.removeEventListener("storage", refresh);
    };
  }, []);
  const active = status === "granted" && on;
  async function toggle() {
    setError(false);
    if (active) {
      try {
        await disablePush();
      } catch {
        setPushError(
          "Could not turn off push alerts. Check your connection or block notifications in site settings.",
        );
        return;
      }
      setSubscribed(false);
      setPushError("");
      localStorage.removeItem(setting());
      setOn(false);
      return;
    }
    setBusy(true);
    try {
      const result = await Notification.requestPermission();
      setStatus(result);
      if (result !== "granted") return;
      await display("Browser notifications are on.", "test");
      localStorage.setItem(setting(), "on");
      setOn(true);
      if (pushSupported()) {
        try {
          await enablePush();
          setSubscribed(true);
          setPushError("");
        } catch {
          setPushError("Alerts work while open. Closed-app delivery failed. Retry below in a regular browser or installed web app.");
        }
      }
    } catch {
      setError(true);
    } finally {
      setBusy(false);
    }
  }
  return (
    <div>
      <strong>Browser notifications</strong>
      {status === "unsupported" ? (
        <p>For background alerts, install LooPzyy from your browser and open it from the home screen.</p>
      ) : status === "denied" ? (
        <p>
          Notifications are blocked. Open site settings, allow notifications and
          reload.
        </p>
      ) : (
        <>
          <p>
            Enable notifications on each laptop and phone. Scheduled call alerts open the invitation when tapped.
          </p>
          <button disabled={busy} onClick={toggle}>
            {busy
              ? "Enabling…"
              : active
                ? "Turn off notifications"
                : "Enable notifications"}
          </button>
          {active && (
            <button
              onClick={() =>
                void display("Test notification from LooPzyy.", "test").catch(
                  () => setError(true),
                )
              }
            >
              Send test notification
            </button>
          )}
          {active && !pushSupported() && <p>This browser supports open-tab alerts only.</p>}
          {active && pushSupported() && (
            <>
              <p>
                {subscribed
                  ? "Alerts are enabled even when all LooPzyy tabs are closed."
                  : "Enable background delivery to receive alerts when the app is closed."}
              </p>
              <button
                disabled={busy}
                onClick={async () => {
                  setBusy(true);
                  setPushError("");
                  try {
                    if (subscribed) await disablePush();
                    else await enablePush();
                    setSubscribed(pushActive());
                  } catch (e) {
                    setPushError(
                      e instanceof DOMException && e.name === "AbortError"
                        ? "The browser push service is unavailable. Retry in a regular browser window."
                        : "Could not change push alerts. Check site permissions and retry.",
                    );
                  } finally {
                    setBusy(false);
                  }
                }}
              >
                {subscribed
                  ? "Disable closed-tab alerts"
                  : "Enable closed-tab alerts"}
              </button>
            </>
          )}
          {pushError && <p role="alert">{pushError}</p>}
          {error && (
            <p role="alert">
              Could not start browser alerts. Reload and try again.
            </p>
          )}
        </>
      )}
    </div>
  );
}
