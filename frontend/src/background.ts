import { api, me, onLogout } from "./api";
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

async function initialize() {
  if (!("serviceWorker" in navigator) || !deliveryIdentity || signedOut) return;
  const reg: Registration = await navigator.serviceWorker.register(
    "/outbox-worker.js",
    { scope: "/", updateViaCache: "none" },
  );
  if (!reg.sync) return;
  await navigator.serviceWorker.ready;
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
    registration = undefined;
    window.clearInterval(timer);
    await navigator.locks.request("circle-ticket:" + me.uid, async () => {
      const saved = await credential(ticketKey);
      await saveCredential(ticketKey, "");
      if (saved) {
        const { token } = JSON.parse(saved);
        void fetch("/api/chat/background", {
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
  await ready;
  if (signedOut || !registration?.sync) return false;
  await registration.sync.register(syncPrefix + me.uid);
  return true;
}
