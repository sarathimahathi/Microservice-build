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
