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
  id: string;
  name: string;
  owner: string;
  invite: string | null;
  members: Member[];
  rules?: Rules;
};
export const me = { uid: "me", name: "You" };
const auth = new Keycloak({
  url: "http://localhost:8180",
  realm: "circle",
  clientId: "circle-web",
});

export async function login() {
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
export function logout() {
  return auth.logout({ redirectUri: location.origin + "/" });
}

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
      "Content-Type": "application/json",
    },
    body: JSON.stringify(body),
  });
  if (!response.ok)
    throw Error(
      (
        {
          403: "Access denied or feature disabled",
          409: "Group is full",
          428: "Registration required",
          404: "Invite not found",
          400: "Check your input",
        } as Record<number, string>
      )[response.status] || "Request failed (" + response.status + ")",
    );
  const text = await response.text();
  if (text) return JSON.parse(text);
  return undefined as T;
}
