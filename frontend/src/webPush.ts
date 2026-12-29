import { api, me } from "./api";

const ownerKey = "loopzyy-push-owner";
export const pushActive = () =>
  !!me.uid && localStorage.getItem(ownerKey) === me.uid;
export const pushSupported = () =>
  "PushManager" in window && "serviceWorker" in navigator;

async function save(subscription: PushSubscription) {
  const prefs = JSON.parse(
    localStorage.getItem("circle-preferences-" + me.uid) || "{}",
  );
  const muted = Object.keys(prefs).filter((id) => prefs[id]?.quiet);
  await api("webpush", "POST", { ...subscription.toJSON(), muted });
}

export async function enablePush() {
  if (!pushSupported() || Notification.permission !== "granted")
    throw Error("Permission needed");
  const { publicKey } = await api<{ publicKey: string }>("webpush");
  const key = Uint8Array.from(
    atob(publicKey.replace(/-/g, "+").replace(/_/g, "/")),
    (c) => c.charCodeAt(0),
  );
  await navigator.serviceWorker.register("/outbox-worker.js", {
    scope: "/",
    updateViaCache: "none",
  });
  const reg = await navigator.serviceWorker.ready;
  let sub = await reg.pushManager.getSubscription();
  if (sub && !pushActive()) {
    await sub.unsubscribe();
    sub = null;
  }
  sub ??= await reg.pushManager.subscribe({
    userVisibleOnly: true,
    applicationServerKey: key,
  });
  try {
    await save(sub);
    localStorage.setItem(ownerKey, me.uid);
  } catch (error) {
    if (!pushActive()) await sub.unsubscribe().catch(() => {});
    throw error;
  }
}

export async function syncPush() {
  if (!pushActive() || !pushSupported()) return;
  const reg = await navigator.serviceWorker.getRegistration("/");
  const sub = await reg?.pushManager.getSubscription();
  if (sub && Notification.permission === "granted") await save(sub);
  else localStorage.removeItem(ownerKey);
}

export async function disablePush() {
  if (!pushActive()) return;
  const reg = await navigator.serviceWorker.getRegistration("/");
  const sub = await reg?.pushManager.getSubscription();
  if (sub) {
    const [server, browser] = await Promise.allSettled([
      api("webpush", "DELETE", { endpoint: sub.endpoint }),
      sub.unsubscribe(),
    ]);
    if (
      server.status === "rejected" &&
      (browser.status === "rejected" || !browser.value)
    )
      throw Error(
        "Could not disable notifications. Block notifications in site settings.",
      );
  }
  localStorage.removeItem(ownerKey);
}
