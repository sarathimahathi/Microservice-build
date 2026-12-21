import Keycloak from "keycloak-js";

export const me = { uid: "me", name: "You", email: "" };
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
  me.email = auth.idTokenParsed?.email || "";
  me.name = auth.tokenParsed!.preferred_username;
}
export function logout() {
  return auth.logout({ redirectUri: location.origin + "/" });
}
