import Keycloak from "keycloak-js";

export type Rules = {
  capacity: number;
  pins: boolean;
  minimum?: number;
  registerMin?: number;
  registerMax?: number;
  joinMin?: number;
  joinMax?: number;
};
export type Member = { uid: string; name: string };
export type Group = {
  direct?: boolean;
  id: string;
  name: string;
  owner: string;
  invite: string | null;
  members: Member[];
  rules?: Rules;
};
export const me = { uid: "me", name: "You" };
let auth: Keycloak;
export async function login() {
  auth = new Keycloak({
  url:
    location.protocol === "https:" ? location.origin : "http://localhost:8180",
  realm: "circle",
  clientId: "circle-web",
  });
  if (
    !(await auth.init({
      onLoad: "login-required",
      pkceMethod: "S256",
      checkLoginIframe: false,
    }))
  )
    throw Error("Sign in required");
  me.uid = auth.subject!;
  me.name = auth.tokenParsed!.preferred_username;
}
declare global {
  interface Window {
    ReactNativeWebView?: { postMessage: (data: string) => void };
  }
}
export function nativeMessage(data: object) {
  window.ReactNativeWebView?.postMessage(JSON.stringify(data));
}
export async function startBackground(group: string, until: number) {
  if (!window.ReactNativeWebView) return;
  await auth.updateToken(30);
  nativeMessage({ type: "start", group, until, token: auth.token });
}
let stopDelivery: (()=>Promise<void>)|undefined;
export function onLogout(stop:()=>Promise<void>) { stopDelivery=stop; }
export async function logout() {
  await stopDelivery?.();
  return auth.logout({ redirectUri: location.origin + "/" });
}

export class DeviceKeysPending extends Error {}

export async function api<T>(
  path: string,
  method = "GET",
  body?: unknown,
): Promise<T> {
  await auth.updateToken(30);
  const response = await fetch("/api/" + path, {
    method,
    headers: {
      Authorization: "Bearer " + auth.token,
      ...(body instanceof FormData
        ? {}
        : { "Content-Type": "application/json" }),
    },
    body: body instanceof FormData ? body : JSON.stringify(body),
  });
  if (response.status === 428 && path.endsWith("/claim"))
    throw new DeviceKeysPending();
  if (!response.ok)
    throw Error(
      (
        {
          403: "Access denied or feature disabled",
          409: path==="chat/identity"?"Chat keys already exist. Reload to unlock.":"Group is full",
          428: "Registration required",
          404: "Invite not found",
          400: "Check your input",
          413: "Files must be 8 MB or smaller",
          415: "Unsupported file. Choose an image, MP4, audio file or PDF.",
        } as Record<number, string>
      )[response.status] || "Request failed (" + response.status + ")",
    );
  const text = await response.text();
  if (text) return JSON.parse(text);
  return undefined as T;
}

export async function attachment(path: string, signal: AbortSignal) {
  await auth.updateToken(30);
  const response = await fetch("/api/" + path, {
    headers: { Authorization: "Bearer " + auth.token },
    signal,
  });
  if (!response.ok) throw Error("Attachment unavailable");
  return response.blob();
}
