import { backend } from "./endpoints";
import { api, me, onLogout, nativeMessage } from "./api";
import { saveCredential, credential } from "./deviceKeys";
import { deliveryIdentity } from "./secure";

type Registration = ServiceWorkerRegistration & {
  sync?: { register: (tag: string) => Promise<void> };
};
export const ticketKey = "background-v1";
export const syncPrefix = "circle-send-v1:";
export type Session = {
  token: string;
  expires: number;
  fingerprint: string;
  protectedKey: string;
};
let registration: Registration | undefined;
let ready: Promise<void> | undefined;
let signedOut = false;
function android() {
  return (
    !!window.ReactNativeWebView &&
    /Android|CircleOutbox\/1/i.test(navigator.userAgent)
  );
}
function androidJob(cancel = false) {
  return new Promise<boolean>((resolve) => {
    const id = crypto.randomUUID();
    const timer = window.setTimeout(() => finish(false), 3500);
    function finish(ok: boolean) {
      clearTimeout(timer);
      window.removeEventListener("circle-outbox-result", result);
      resolve(ok);
    }
    function result(e: Event) {
      const detail = (e as CustomEvent).detail;
      if (detail?.id === id) finish(detail.ok === true);
    }
    window.addEventListener("circle-outbox-result", result);
    nativeMessage({ type: "outbox", id, uid: me.uid, cancel });
  });
}

async function initialize() {
  if (!deliveryIdentity || signedOut) return;
  let reg: Registration | undefined;
  if (!android()) {
    if (!("serviceWorker" in navigator)) return;
    reg = await navigator.serviceWorker.register("/outbox-worker.js", {
      scope: "/",
      updateViaCache: "none",
    });
    if (!reg.sync) return;
    await navigator.serviceWorker.ready;
  }
  await navigator.locks.request("circle-ticket:" + me.uid, async () => {
    if (signedOut) return;
    const saved = await credential(ticketKey);
    const session: Session | undefined = saved ? JSON.parse(saved) : undefined;
    if (
      !session ||
      session.fingerprint !== deliveryIdentity?.fingerprint ||
      session.expires < Date.now() + 4 * 3600000
    ) {
      const { token } = await api<{ token: string }>(
        "chat/outbox-ticket",
        "POST",
      );
      await saveCredential(
        ticketKey,
        JSON.stringify({
          ...deliveryIdentity,
          token,
          expires: Date.now() + 24 * 3600000,
        }),
      );
    }
    registration = reg;
  });
}

export function startBackgroundDelivery() {
  const refresh = () => {
    ready = initialize().catch(() => {});
  };
  refresh();
  const timer = window.setInterval(refresh, 3 * 3600000);
  onLogout(async () => {
    signedOut = true;
    if (android()) void androidJob(true);
    registration = undefined;
    window.clearInterval(timer);
    await navigator.locks.request("circle-ticket:" + me.uid, async () => {
      const saved = await credential(ticketKey);
      await saveCredential(ticketKey, "");
      if (saved) {
        const { token } = JSON.parse(saved);
        void fetch(backend + "/api/chat/background", {
          method: "POST",
          headers: { "X-Circle-Outbox": token },
          body: new URLSearchParams({ action: "revoke" }),
          keepalive: true,
          redirect: "error",
        }).catch(() => {});
      }
    });
  });
  return () => window.clearInterval(timer);
}

export async function scheduleDelivery() {
  if (!registration)
    await Promise.race([
      ready,
      new Promise((resolve) => window.setTimeout(resolve, 2500)),
    ]);
  if (signedOut) return false;
  const saved = await credential(ticketKey);
  if (!saved || JSON.parse(saved).expires <= Date.now()) return false;
  if (android()) return androidJob();
  if (!registration?.sync) return false;
  await registration.sync.register(syncPrefix + me.uid);
  return true;
}
