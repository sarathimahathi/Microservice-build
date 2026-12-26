// Fixed labels only. Never pass a message, key, identifier or exception here.
type Step =
  | "Device keys verified"
  | "Message encrypted and signed"
  | "Attachment encrypted and signed"
  | "Server confirmed send"
  | "Message decrypted and verified"
  | "Attachment decrypted and scanned"
  | "History key saved locally"
  | "History key backed up"
  | "History key restored"
  | "Backup verified"
  | "Backup upload pending retry"
  | "Backup verification failed"
  | "Message unavailable";

let entries: { step: Step; time: number; id: number }[] = [];
let sequence = 0;
const listeners = new Set<() => void>();
export function activity(step: Step) {
  entries = [
    { step, time: Date.now(), id: ++sequence },
    ...entries.slice(0, 19),
  ];
  listeners.forEach((fn) => fn());
}
export const recentActivity = () => entries;
export function watchActivity(fn: () => void) {
  listeners.add(fn);
  return () => {
    listeners.delete(fn);
  };
}
