// Share the web application URL, even when APIs use a separate origin.
const configured = import.meta.env.VITE_PUBLIC_ORIGIN?.trim().replace(/\/$/, "");
const loopback = (url: URL) =>
  ["http:", "https:"].includes(url.protocol) &&
  ["localhost", "127.0.0.1", "[::1]"].includes(url.hostname);
const backend = import.meta.env.VITE_BACKEND_ORIGIN?.trim();
const publicOrigin = configured ||
  (backend && loopback(new URL(location.href)) ? new URL(backend).origin : location.origin);
type InvitationKind = "join" | "meeting" | "call";

export function invitationUrl(kind: InvitationKind, id: string) {
  const url = new URL("/", publicOrigin);
  url.searchParams.set(kind, id);
  return url.href;
}

export function readInvitation(value: string) {
  let url: URL;
  try {
    url = new URL(value);
  } catch {
    return;
  }
  // Old messages may contain a development address. Only reuse the UUID,
  // never navigate to a sender-supplied host or copy extra query parameters.
  if (url.pathname !== "/" || url.username || url.password) return;
  if (url.origin !== location.origin && url.origin !== publicOrigin && !loopback(url)) return;
  for (const kind of ["join", "meeting", "call"] as const) {
    const id = url.searchParams.get(kind);
    if (id && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(id))
      return { kind, id };
  }
}
