import { api, me } from "./api";
import { reveal } from "./secure";
import { forgetHistory } from "./deviceKeys";
import { isConnected, monitorNetwork, watchNetwork } from "./connectivity";

export type Message = {
  deleted?: boolean;
  fileKey?: number[];
  encrypted: boolean;
  unavailable?: boolean;
  hash?: string;
  id: number;
  room: string;
  sender: string;
  name: string;
  body: string;
  sentAt: string;
  recipients: number;
  delivered: number;
  seen: number;
  filename?: string;
  mime?: string;
  bytes?: number;
};
export type Deletion = {
  type: "deleted";
  room: string;
  id: number;
  everyone: boolean;
  hash?: string;
};
const removed = new Map<number, boolean>();
export function visibleMessage(m: Message): Message[] {
  if (removed.get(m.id) === false) return [];
  if (!m.deleted && !removed.has(m.id)) return [m];
  return [
    {
      id: m.id,
      room: m.room,
      sender: m.sender,
      name: m.name,
      sentAt: m.sentAt,
      encrypted: m.encrypted,
      deleted: true,
      recipients: 0,
      delivered: 0,
      seen: 0,
      body:
        m.sender === me.uid
          ? "You deleted this message"
          : "This message was deleted",
    },
  ];
}
type Event =
  | Deletion
  | { type: "message"; message: Message }
  | { type: "typing" | "stop"; room: string; uid: string; name: string }
  | {
      type: "receipt";
      room: string;
      id: number;
      delivered: number;
      seen: number;
    }
  | { type: "direct" | "ready" | "offline" | "read" };
const listeners = new Set<(event: Event) => void>();
export function subscribe(listener: (event: Event) => void) {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}
export function notify(event: Event) {
  if (event.type === "deleted") {
    // A later broadcast must never bring back a privately hidden message.
    if (
      removed.get(event.id) === false ||
      removed.get(event.id) === event.everyone
    )
      return;
    removed.set(event.id, event.everyone);
    if (event.hash) void forgetHistory(event.hash).catch(() => {});
  }
  if (event.type === "message") {
    const [message] = visibleMessage(event.message);
    if (!message) return;
    event = { type: "message", message };
  }
  for (const listener of listeners) listener(event);
}
let socket: WebSocket | undefined;
const pending = new Map<string, (message?: Message) => void>();
export function connect() {
  let stopped = false,
    timer: number,
    generation = 0,
    delay = 1000;
  // Recover messages that arrived while no device had an open socket.
  async function catchUp(ws: WebSocket) {
    const changes = await api<Deletion[]>("chat/deletions");
    if (stopped || ws !== socket) return;
    for (const change of changes) notify(change);
    let after = 0;
    while (!stopped && ws === socket && online()) {
      const batch = await api<Message[]>("chat/pending?after=" + after);
      if (stopped || ws !== socket) return;
      const byRoom = new Map<string, number[]>();
      for (const message of batch) {
        const opened = await reveal(message);
        if (ws !== socket || !online()) return;
        notify({ type: "message", message: opened });
        const ids = byRoom.get(message.room) || [];
        ids.push(message.id);
        byRoom.set(message.room, ids);
        after = message.id;
      }
      for (const [room, ids] of byRoom) await acknowledge(room, ids, false);
      if (batch.length < 100) return;
    }
  }
  function retry() {
    if (stopped) return;
    notify({ type: "offline" });
    if (!isConnected()) return;
    clearTimeout(timer);
    timer = window.setTimeout(open, delay);
    delay = Math.min(15000, delay * 2);
  }
  async function open() {
    if (stopped || !isConnected() || socket) return;
    clearTimeout(timer);
    const attempt = ++generation;
    try {
      const { ticket } = await api<{ ticket: string }>("chat/ticket", "POST");
      if (stopped || attempt !== generation || !isConnected()) return;
      const ws = new WebSocket(
        (location.protocol === "https:" ? "wss://" : "ws://") +
          location.host +
          "/ws/chat",
        ["circle", ticket],
      );
      socket = ws;
      ws.onopen = () => {
        if (ws !== socket || !isConnected()) return ws.close();
        delay = 1000;
        notify({ type: "ready" });
        catchUp(ws).catch(() => ws.close());
      };
      let sequence = Promise.resolve();
      ws.onmessage = ({ data }) => {
        sequence = sequence
          .then(async () => {
            if (ws !== socket || !online()) return;
            const e = JSON.parse(data);
            if (e.message) e.message = await reveal(e.message);
            if (ws !== socket || !online()) return;
            if (e.type === "ack" || e.type === "error") {
              pending.get(e.request)?.(e.message);
              return;
            }
            if (e.type === "message" && e.message.sender !== me.uid)
              acknowledge(e.message.room, [e.message.id], false).catch(() =>
                ws.close(),
              );
            notify(e);
          })
          .catch(() => ws.close());
      };
      ws.onclose = () => {
        if (socket !== ws) return;
        socket = undefined;
        for (const finish of pending.values()) finish();
        retry();
      };
    } catch {
      if (attempt === generation) retry();
    }
  }
  // A loopback WebSocket can survive loss of Wi-Fi. Stop it explicitly so
  // an offline device cannot acknowledge messages via the local server.
  function disconnect() {
    generation++;
    clearTimeout(timer);
    const previous = socket;
    socket = undefined;
    previous?.close();
    for (const finish of pending.values()) finish();
    if (!stopped) notify({ type: "offline" });
  }
  const unsubscribe = watchNetwork(() =>
    isConnected() ? void open() : disconnect(),
  );
  const stopMonitoring = monitorNetwork();
  open();
  return () => {
    stopped = true;
    unsubscribe();
    stopMonitoring();
    disconnect();
  };
}
export function online() {
  return isConnected() && socket?.readyState === WebSocket.OPEN;
}
export function typing(room: string, active: boolean) {
  if (online())
    socket!.send(JSON.stringify({ type: active ? "typing" : "stop", room }));
}
export async function acknowledge(room: string, ids: number[], read: boolean) {
  if (!ids.length) return;
  if (!isConnected()) throw Error("Receipts paused while offline");
  await api("chat/" + room + "/receipts", "POST", { ids, read });
  if (read) notify({ type: "read" });
}
export function sendText(
  room: string,
  body: string,
  request: string,
): Promise<Message> {
  if (!isConnected()) return Promise.reject(Error("Waiting for connection"));
  if (!online())
    return api<Message>("chat/" + room + "/messages", "POST", {
      body,
      request,
    }).then(reveal);
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => pending.get(request)?.(), 12000);
    pending.set(request, (message) => {
      clearTimeout(timer);
      pending.delete(request);
      if (message) resolve(message);
      else
        reject(
          Error("Send not confirmed. Check the conversation before retrying."),
        );
    });
    socket!.send(JSON.stringify({ type: "send", room, body, request }));
  });
}
