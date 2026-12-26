import { api, me, type Group } from "./api";
import { scheduleDelivery, startBackgroundDelivery } from "./background";
import { activity } from "./chatActivity";
import { checkConnection, isConnected, watchNetwork } from "./connectivity";
import {
  listOutgoing,
  deleteOutgoing,
  openOutgoing,
  queueMessage,
  storeOutgoing,
  type Outgoing,
} from "./deviceKeys";
import { notify, sendText, type Message } from "./realtime";
import {
  AudienceChanged,
  contacts,
  prepareMessage,
  reveal,
  seal,
  type Draft,
} from "./secure";

const lock = () => "circle-outbox:" + me.uid;
const updates = new EventTarget();
const foregroundOnly = new Set<string>();
const changed = () => updates.dispatchEvent(new Event("change"));

async function transmit(
  room: string,
  payload: string,
  request: string,
  attachment?: Blob,
) {
  if (!attachment) return sendText(room, payload, request);
  const form = new FormData();
  form.append("file", attachment, "attachment.pgp");
  form.append("body", payload);
  form.append("request", request);
  return reveal(await api<Message>("chat/" + room + "/media", "POST", form));
}

export async function sendOrQueue(group: Group, body: string, file?: File) {
  // The group list is polled and may lag a recent join. Snapshot membership
  // at Send, falling back to the displayed roster when offline. Retries must match it.
  let members: { uid: string }[] = group.members;
  if ((await checkConnection()) && !group.direct) {
    const current = await Promise.race([
      api<{ uid: string }[]>("chat/" + group.id + "/keys").catch(
        () => undefined,
      ),
      new Promise<undefined>((resolve) =>
        window.setTimeout(() => resolve(undefined), 1200),
      ),
    ]);
    if (current) members = current;
  }
  const { draft, attachment } = await prepareMessage(
    group.id,
    members,
    body,
    file,
  );
  const id = await queueMessage(group.id, JSON.stringify(draft), attachment);
  if (!isConnected() && !(await scheduleDelivery().catch(() => false)))
    foregroundOnly.add(id);
  changed();
  updates.dispatchEvent(new Event("send"));
}

export function cancelOutgoing(id: string) {
  return navigator.locks.request(lock(), async () => {
    await deleteOutgoing(id);
    changed();
  });
}

export type Pending = Pick<Outgoing, "id" | "status"> & {
  preview: string;
  foregroundOnly: boolean;
  created: number;
};
export function watchOutgoing(
  room: string,
  display: (rows: Pending[]) => void,
) {
  let version = 0;
  async function refresh() {
    const current = ++version;
    const items = (await listOutgoing()).filter((item) => item.room === room);
    const rows = await Promise.all(
      items.map(async (item) => {
        const draft: Draft = JSON.parse(await openOutgoing(item));
        return {
          id: item.id,
          foregroundOnly: foregroundOnly.has(item.id),
          created: Number(item.id.split(":")[1]),
          status: item.status,
          preview: draft.body || draft.media?.name || "Attachment",
        };
      }),
    );
    if (current === version) display(rows);
  }
  const update = () => void refresh().catch(() => {});
  updates.addEventListener("change", update);
  update();
  return () => {
    version++;
    updates.removeEventListener("change", update);
  };
}

// Reuse the same request ID across transports. Check for a committed message
// after a dropped acknowledgement or a tab closing during transmission.
export function startOutbox() {
  const stopBackground = startBackgroundDelivery();
  let stopped = false;
  let snapshot = "";
  async function flush() {
    const items = await listOutgoing();
    const state = items.map((m) => m.id + m.status).join();
    const updated = state !== snapshot;
    if (updated) {
      snapshot = state;
      changed();
    }
    const waiting = new Set<string>();
    let networkFailure = false;
    for (const item of items) {
      if (stopped || !isConnected()) return;
      if (item.status === "changed" || waiting.has(item.room)) continue;
      const request = item.id.split(":")[2];
      let payload: string;
      try {
        if (item.status !== "queued") {
          if (!item.tracked) continue;
          const [sent] = await api<Message[]>(
            "chat/" + item.room + "/sent/" + request,
          );
          if (sent) {
            const message = await reveal(sent);
            await deleteOutgoing(item.id);
            changed();
            notify({ type: "message", message });
            continue;
          }
        }
        const draft: Draft = JSON.parse(await openOutgoing(item));
        if (draft.room !== item.room) throw new AudienceChanged();
        payload = await seal(draft, await contacts(item.room));
      } catch (e) {
        // A missing key or a trust check must not start a second, parallel
        // attempt. The open app continues polling for recipient enrollment.
        if (e instanceof TypeError || !isConnected()) networkFailure = true;
        if (e instanceof AudienceChanged) {
          await storeOutgoing({ ...item, status: "changed" });
          changed();
        }
        waiting.add(item.room);
        continue;
      }
      if (stopped || !(await checkConnection())) return;
      await storeOutgoing({ ...item, tracked: true, status: "sending" });
      changed();
      try {
        if (!isConnected()) throw Error("Waiting for connection");
        const message = await transmit(
          item.room,
          payload,
          request,
          item.attachment,
        );
        activity("Server confirmed send");
        await deleteOutgoing(item.id);
        notify({ type: "message", message });
      } catch {
        networkFailure = true;
        await storeOutgoing({ ...item, tracked: true, status: "unconfirmed" });
        waiting.add(item.room);
      }
      changed();
    }
    if (updated && networkFailure) void scheduleDelivery().catch(() => false);
  }
  const tick = () =>
    void navigator.locks
      .request(lock(), { ifAvailable: true }, (guard) =>
        guard ? flush() : undefined,
      )
      .catch(() => {});
  tick();
  const unsubscribe = watchNetwork(() => {
    if (isConnected()) tick();
  });
  updates.addEventListener("send", tick);
  const timer = window.setInterval(tick, 5000);
  return () => {
    stopped = true;
    stopBackground();
    unsubscribe();
    updates.removeEventListener("send", tick);
    clearInterval(timer);
  };
}
