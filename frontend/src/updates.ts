import { api, nativeMessage } from "./api";
export function subscribe(id: string, tick: () => void) {
  let closed = false,
    socket: WebSocket | undefined,
    retry: number | undefined;
  async function connect() {
    try {
      const { key } = await api<{ key: string }>(
        "activity/" + id + "/ticket",
        "POST",
      );
      if (closed) return;
      socket = new WebSocket(
        (location.protocol === "https:" ? "wss://" : "ws://") +
          location.host +
          "/api/activity/socket/connect",
      );
      socket.onopen = () => socket?.send(key);
      socket.onmessage = ({ data }) => {
        tick();
        if (data === "call" || data === "reminder")
          nativeMessage({ type: "alert", call: data === "call" });
        if (
          (data === "call" || data === "reminder") &&
          "Notification" in window &&
          Notification.permission === "granted"
        )
          new Notification(
            data === "call" ? "Incoming group call" : "Upcoming group event",
          );
      };
      socket.onclose = () => {
        if (!closed) retry = window.setTimeout(connect, 4000);
      };
    } catch {
      if (!closed) retry = window.setTimeout(connect, 8000);
    }
  }
  connect();
  return () => {
    closed = true;
    clearTimeout(retry);
    socket?.close();
  };
}
