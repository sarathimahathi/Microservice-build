let sample: { server: number; received: number } | undefined;

// Use the authenticated API's clock across devices. Ignore stale, missing or
// implausible timestamps and advance using elapsed time between responses.
export function observeChatTime(response: Response) {
  if (!response.ok || response.redirected) return;
  const server = Date.parse(response.headers.get("date") ?? "");
  if (!Number.isFinite(server) || Math.abs(server - Date.now()) > 300_000)
    return;
  const received = performance.now();
  // HTTP Date has whole-second precision. A slow response must not move
  // signing time backwards relative to a key generated moments earlier.
  if (
    sample &&
    server < sample.server + received - sample.received &&
    sample.server + received - sample.received - server < 5000
  )
    return;
  sample = { server, received };
}

export function chatDate() {
  if (!sample) return new Date();
  const server = sample.server + performance.now() - sample.received;
  if (Math.abs(server - Date.now()) > 300_000) return new Date();
  return new Date(server);
}

// A message can arrive over the socket before a rounded HTTP clock reaches
// its send time. Use the server receipt timestamp only within this narrow gap.
export function messageDate(sentAt: string) {
  const now = chatDate();
  const received = Date.parse(sentAt);
  const delta = received - now.getTime();
  return delta > 0 && delta <= 5000 ? new Date(received) : now;
}
