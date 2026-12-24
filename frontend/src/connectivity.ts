// The local Windows client can reach Docker even while completely offline.
// Mobile devices and hosted sites use their own browser's connectivity.
const laptop =
  ["localhost", "127.0.0.1"].includes(location.hostname) &&
  location.port === "5173" &&
  /Windows NT/.test(navigator.userAgent);
let connected = navigator.onLine;
let checking: Promise<boolean> | undefined;
const listeners = new Set<() => void>();
export function isConnected() {
  return navigator.onLine && connected;
}
export function watchNetwork(update: () => void) {
  listeners.add(update);
  return () => {
    listeners.delete(update);
  };
}
function publish(next: boolean) {
  if (connected !== next) {
    connected = next;
    listeners.forEach((listener) => listener());
  }
  return next;
}
export async function checkConnection() {
  if (!navigator.onLine) return publish(false);
  if (!laptop) return publish(true);
  checking ??= fetch("/__circle/connectivity", {
    cache: "no-store",
    credentials: "omit",
    signal: AbortSignal.timeout(3500),
  })
    .then(
      async (response) =>
        response.ok && (await response.json()).online === true,
    )
    .catch(() => false)
    .finally(() => {
      checking = undefined;
    });
  return publish((await checking) && navigator.onLine);
}
export function monitorNetwork() {
  const update = () => void checkConnection();
  window.addEventListener("offline", update);
  window.addEventListener("online", update);
  window.addEventListener("focus", update);
  const timer = laptop ? window.setInterval(update, 2000) : undefined;
  update();
  return () => {
    clearInterval(timer);
    window.removeEventListener("offline", update);
    window.removeEventListener("online", update);
    window.removeEventListener("focus", update);
  };
}
