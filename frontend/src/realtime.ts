import { api, me } from "./api";
import { reveal } from "./secure";

export type Message = {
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
type Event =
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
function notify(event: Event) {
  for (const listener of listeners) listener(event);
}
let socket: WebSocket | undefined;
const pending = new Map<string, (message?: Message) => void>();
export function connect() {
  let stopped = false,
    timer: number,
    delay = 1000;
  // Recover messages that arrived while no device had an open socket.
  async function catchUp(ws: WebSocket) {
    let after = 0;
    while (!stopped && ws.readyState === WebSocket.OPEN) {
      const batch = await api<Message[]>("chat/pending?after=" + after);
      if (stopped || ws !== socket) return;
      const byRoom = new Map<string, number[]>();
      for (const message of batch) {
        notify({ type: "message", message: await reveal(message) });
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
    timer = window.setTimeout(open, delay);
    delay = Math.min(15000, delay * 2);
  }
  async function open() {
    try {
      const { ticket } = await api<{ ticket: string }>("chat/ticket", "POST");
      if (stopped) return;
      const ws = new WebSocket(
        (location.protocol === "https:" ? "wss://" : "ws://") +
          location.host +
          "/ws/chat",
        ["circle", ticket],
      );
      socket = ws;
      ws.onopen = () => {
        delay = 1000;
        notify({ type: "ready" });
        catchUp(ws).catch(() => {});
      };
      let sequence = Promise.resolve();
      ws.onmessage = ({ data }) => {
        sequence = sequence
          .then(async () => {
            const e = JSON.parse(data);
            if (e.message) e.message = await reveal(e.message);
            if (e.type === "ack" || e.type === "error") {
              pending.get(e.request)?.(e.message);
              return;
            }
            if (e.type === "message" && e.message.sender !== me.uid)
              acknowledge(e.message.room, [e.message.id], false).catch(
                () => {},
              );
            notify(e);
          })
          .catch(() => ws.close());
      };
      ws.onclose = () => {
        if (socket === ws) socket = undefined;
        for (const finish of pending.values()) finish();
        retry();
      };
    } catch {
      retry();
    }
  }
  open();
  return () => {
    stopped = true;
    clearTimeout(timer);
    socket?.close();
  };
}
export function online() {
  return socket?.readyState === WebSocket.OPEN;
}
export function typing(room: string, active: boolean) {
  if (online())
    socket!.send(JSON.stringify({ type: active ? "typing" : "stop", room }));
}
export async function acknowledge(room: string, ids: number[], read: boolean) {
  if (!ids.length) return;
  await api("chat/" + room + "/receipts", "POST", { ids, read });
  if (read) notify({ type: "read" });
}
export function sendText(room: string, body: string): Promise<Message> {
  if (!online())
    return api<Message>("chat/" + room + "/messages", "POST", { body }).then(
      reveal,
    );
  return new Promise((resolve, reject) => {
    const request = crypto.randomUUID();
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
