import { observeChatTime } from "./chatTime";
import { backend } from "./endpoints";
import { me } from "./api";
import { checkConnection } from "./connectivity";
import {
  credential,
  prepareDevice,
  listOutgoing,
  openOutgoing,
  storeOutgoing,
  deleteOutgoing,
  type Slot,
} from "./deviceKeys";
import {
  unlockDelivery,
  lockDelivery,
  seal,
  verifyContacts,
  AudienceChanged,
  type Draft,
  type Contact,
} from "./secure";
import { syncPrefix, ticketKey, type Session } from "./background";

type SyncEvent = Event & {
  tag: string;
  waitUntil: (work: Promise<unknown>) => void;
};
const scope = globalThis as unknown as {
  skipWaiting(): Promise<void>;
  addEventListener(name: string, listener: (e: SyncEvent) => void): void;
};
if (typeof window === "undefined") {
  scope.addEventListener("install", (e) => e.waitUntil(scope.skipWaiting()));
  scope.addEventListener("sync", (e) => {
    if (e.tag.startsWith(syncPrefix))
      e.waitUntil(runDelivery(e.tag.slice(syncPrefix.length)));
  });
}

// Also called by the bundled Android job inside the app's WebView profile.
export function runDelivery(uid: string) {
  // The crypto module holds one account at a time. Serialize separate sync tags.
  return navigator.locks.request("circle-worker", () =>
    navigator.locks.request("circle-outbox:" + uid, async () => {
      me.uid = uid;
      try {
        await deliver();
        } catch (e) {
          if(typeof window!=="undefined") console.warn("Delivery stage "+stage+" "+(e instanceof Error?e.name:"unknown"));
          throw e;
      } finally {
        lockDelivery();
        me.uid = "";
      }
    }),
  );
}

let stage="start";
type ResponseData = { sent?: boolean; people?: Contact[]; slots?: Slot[] };
async function post(session: Session, form: FormData): Promise<ResponseData> {
  if (!(await checkConnection())) throw Error("Waiting for connection");
  const current = await credential(ticketKey);
  if (!current || JSON.parse(current).token !== session.token)
    throw Error("Session ended");
  const res = await fetch(backend + "/api/chat/background", {
    method: "POST",
    body: form,
    headers: { "X-Circle-Outbox": session.token },
    redirect: "error",
    credentials: "omit",
    signal: AbortSignal.timeout(20000),
  });
  observeChatTime(res);
  if (res.status === 409) throw new AudienceChanged();
  if (!res.ok) throw Error("Background delivery unavailable");
  return res.json();
}

async function deliver() {
  stage="list";
  const items = (await listOutgoing()).filter(
    (m) => m.status === "queued" || (m.tracked && m.status !== "changed"),
  );
  if (!items.length) return;
  stage="device";
  await prepareDevice();
  const saved = await credential(ticketKey);
  if (!saved) return;
  const session: Session = JSON.parse(saved);
  if (session.expires <= Date.now()) return;
  stage="identity";
  await unlockDelivery(session);
  const pending = new Set<string>();
  for (const item of items) {
    if (pending.has(item.room)) continue;
    try {
      stage="draft";
      const draft: Draft = JSON.parse(await openOutgoing(item));
      if (draft.room !== item.room) throw new AudienceChanged();
      const form = new FormData();
      form.set("room", item.room);
      form.set("request", item.id.split(":")[2]);
      form.set("roster", draft.roster);
      form.set("action", "prepare");
      stage="prepare";
      const result = await post(session, form);
      if (!result.sent) {
        if (!result.people || !result.slots)
          throw Error("Missing recipient keys");
        stage="seal";
        const people = await verifyContacts(result.people);
        form.set("body", await seal(draft, people, result.slots));
        form.set("action", "send");
        if (item.attachment)
          form.set("file", item.attachment, "attachment.pgp");
        await storeOutgoing({ ...item, status: "unconfirmed", tracked: true });
        stage="send";
        if (!(await post(session, form)).sent)
          throw Error("Unconfirmed delivery");
      }
      await deleteOutgoing(item.id);
    } catch (error) {
      if (error instanceof AudienceChanged)
        await storeOutgoing({ ...item, status: "changed" });
      else pending.add(item.room);
    }
  }
  // A rejected sync lets the browser apply its own retry and backoff policy.
  if (pending.size) throw Error("Encrypted messages still pending");
}

type AlertClient = {
  url: string;
  focus(): Promise<unknown>;
  postMessage(data: unknown): void;
};
type AlertClick = Event & {
  notification: Notification;
  waitUntil(work: Promise<unknown>): void;
};
if (typeof window === "undefined") {
  const worker = globalThis as unknown as {
    registration: ServiceWorkerRegistration;
    addEventListener(name: "push", listener: (event: Event & { data?: {text():string}; waitUntil(work:Promise<unknown>):void }) => void):void;
    clients: {
      matchAll(options: { type: "window"; includeUncontrolled: true }): Promise<AlertClient[]>;
      openWindow(url: string): Promise<unknown>;
    };
    addEventListener(name: "notificationclick", listener: (event: AlertClick) => void): void;
  };
  const noticeId = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
  async function pushAlert(payload?: string) {
    if (payload?.startsWith("{")) {
      const { kind, reminder, startsAt } = JSON.parse(payload);
      const start = Date.parse(startsAt);
      if (noticeId.test(reminder) && Number.isFinite(start) &&
          (kind === "scheduled-video" || kind === "scheduled-voice")) {
        const remaining = start - Date.now();
        const type = kind === "scheduled-video" ? "Video call" : "Voice call";
        const time = new Date(start).toLocaleTimeString([], {hour:"2-digit", minute:"2-digit"});
        const title = remaining <= 0 ? type + " has started"
          : remaining <= 61000 ? type + (remaining < 30000 ? " starts soon" : " starts in 1 minute")
          : type + " reminder";
        return worker.registration.showNotification(title, {
          body: "LooPzyy · " + time + " · Tap to open the scheduled call",
          icon: "/circle-192.png", tag: "meeting-" + reminder,
          requireInteraction: true, data: {reminder},
        });
      }
    }
    let kind = "notice";
    try {
      const sub = await worker.registration.pushManager.getSubscription();
      if (sub) {
        const response = await fetch("/api/webpush", {
          method: "POST",
          credentials: "omit",
          redirect: "error",
          signal: AbortSignal.timeout(4000),
          headers: {"Content-Type":"application/json","X-Loopzyy-Alert":"current"},
          body: JSON.stringify(sub.toJSON()),
        });
        if (response.ok) kind = (await response.json()).kind;
      }
    } catch { /* A generic alert still works if the site is reconnecting. */ }
    const call = ["voice","video","ring"].includes(kind);
    const tag = call ? "loopzyy-ring" : kind === "chat" ? "loopzyy-inbox" : "loopzyy-notice";
    const body = kind === "voice" ? "Incoming voice call" :
      kind === "video" ? "Incoming video call" : call ? "Incoming call" :
      kind === "chat" ? "You have a new message." : "You have a new notification.";
    const existing = await worker.registration.getNotifications({tag});
    const live = existing.find(n=>n.body===body && n.data?.liveAt && Date.now()-n.data.liveAt<12000);
    // Replace the foreground socket alert quietly when its matching push follows.
    const options = {
      body, icon: "/circle-192.png", tag, renotify: !live,
      silent: !!live, requireInteraction: call,
      data: live?.data || {inbox: !call, call},
    };
    await worker.registration.showNotification("LooPzyy",options);
  }
  worker.addEventListener("push", (event) => event.waitUntil(pushAlert(event.data?.text())));
  worker.addEventListener("notificationclick", (event) => {
    event.notification.close();
    const { uid, room, inbox, reminder } = event.notification.data || {};
    event.waitUntil((async () => {
      const tabs = await worker.clients.matchAll({ type: "window", includeUncontrolled: true });
      const app = tabs.find(tab => new URL(tab.url).pathname === "/");
      if (noticeId.test(reminder)) {
        const target = "/?reminder=" + reminder;
        if (!app) return worker.clients.openWindow(target);
        await app.focus();
        app.postMessage({type:"loopzyy-notice", reminder});
        return;
      }
      if (!app) return worker.clients.openWindow(inbox ? "/?inbox=1" : "/");
      await app.focus();
      if (event.notification.data?.call) return;
      app.postMessage({ type: "loopzyy-notice", uid, room, inbox });
    })());
  });
}
