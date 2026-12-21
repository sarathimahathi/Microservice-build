import Keycloak from "keycloak-js";

export type Rules = {
  capacity: number;
  expenses: boolean;
  events: boolean;
  pins: boolean;
  photos?: boolean;
  calls?: boolean;
  minimum?: number;
  registerMin?: number;
  registerMax?: number;
  joinMin?: number;
  joinMax?: number;
  imageMb?: number;
  storageMb?: number;
  participants?: number;
  minutes?: number;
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
export type Kind = "text" | "event" | "expense" | "pin" | "photo" | "call";
export type Message = {
  kind: Kind;
  body: string;
  detail: string;
  mode?: string;
  parts?: Record<string, string>;
};
export type Post = Message & {
  id: number;
  name: string;
  author: string;
  created: string;
};
export type Feed = {
  posts: Post[];
  online: string[];
  votes: { uid: string; post: number; answer: string }[];
};
export const demo = import.meta.env.VITE_LIVE !== "true";
export const me = { uid: "me", name: "You" };
const auth = new Keycloak({
  url: "http://localhost:8180",
  realm: "circle",
  clientId: "circle-web",
});

export async function login() {
  if (demo) return;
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
export async function media(path: string, file?: File) {
  await auth.updateToken(30);
  const data = new FormData();
  if (file) data.append("file", file);
  const response = await fetch("/api/activity/" + path, {
    method: file ? "POST" : "GET",
    headers: { Authorization: "Bearer " + auth.token },
    body: file ? data : undefined,
  });
  if (!response.ok)
    throw Error(
      response.status === 413
        ? "Image or album size limit reached"
        : "Photo unavailable. Check permissions and file type.",
    );
  return response.blob();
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
  if (demo) return localApi(path, method, body) as T;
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
          409: "Group is full or balance changed",
          428: "Registration required",
          404: "Invite or event not found",
          400: "Check your input",
        } as Record<number, string>
      )[response.status] || "Request failed (" + response.status + ")",
    );
  const text = await response.text();
  if (text) return JSON.parse(text);
  return undefined as T;
}

// Demo data lives in this browser only. Live mode never uses this store.
type Store = { groups: Group[]; rules: Rules; feeds: Record<string, Feed> };
function seed(): Store {
  const people = [
    me,
    ...["Maya", "Arjun", "Nisha", "Kabir"].map((name) => ({ uid: name, name })),
  ];
  const groups = [
    "Goa getaway",
    "Weekend football",
    "Family circle",
    "Design club",
    "Flatmates",
    "College friends",
    "Book club",
  ].map((name, i) => ({
    id: String(i),
    name,
    owner: "me",
    invite: String(i),
    members: people.slice(0, 5 - (i % 3)),
  }));
  const feeds: Store["feeds"] = {};
  const previews = [
    "",
    "Turf booked for 7 ⚽",
    "Dinner at home tonight?",
    "Love the new colours!",
    "I paid the electricity bill",
    "Saturday works for me",
    "Just finished chapter 6",
  ];
  for (const g of groups) {
    const posts: Post[] = [];
    function add(i: number, body: string, kind: Kind = "text", detail = "") {
      const p = g.members[i];
      posts.push({
        id: posts.length + 1,
        body,
        kind,
        detail,
        name: p.name,
        author: p.uid,
        created: new Date(
          Date.now() - (12 - posts.length + Number(g.id) * 30) * 60000,
        ).toISOString(),
      });
    }
    if (g.id === "0") {
      add(1, "Goa is finally happening! 🌴");
      add(2, "Have we decided where to meet?");
      add(0, "Let’s meet at the café near the station.");
      add(
        1,
        "Breakfast at Blue Café · Panjim",
        "event",
        new Date(Date.now() + 86400000).toISOString(),
      );
      add(0, "Perfect, I’ll bring the camera 📸");
      add(3, "I booked the cab for all five of us.");
      add(3, "Airport cab", "expense", "₹1,250 · ₹250 each");
    } else add(1, previews[Number(g.id)]);
    feeds[g.id] = { posts, online: ["me", "Maya"], votes: [] };
  }
  return {
    groups,
    feeds,
    rules: { capacity: 20, events: true, pins: true, expenses: true },
  };
}
function localApi(path: string, method: string, data: unknown) {
  const key = "circle-demo-v1";
  const state: Store =
    JSON.parse(localStorage.getItem(key) || "null") || seed();
  const [service, id, action, value] = path.split("/");
  let result: unknown;
  if (id === "rules") {
    if (method === "PUT") state.rules = data as Rules;
    result = state.rules;
  } else if (service === "groups") {
    if (method === "POST") {
      const gid = crypto.randomUUID();
      const group = {
        id: gid,
        name: (data as { name: string }).name,
        owner: "me",
        invite: null,
        members: [me],
      };
      state.groups.unshift(group);
      state.feeds[gid] = { posts: [], votes: [], online: ["me"] };
      result = group;
    } else result = state.groups;
  } else {
    const feed = state.feeds[id];
    if (method === "POST") {
      const msg = { ...(data as Message) };
      if (msg.kind === "expense") {
        const n = state.groups.find((g) => g.id === id)!.members.length;
        const total = Math.round(Number(msg.detail) * 100);
        msg.detail =
          "₹" +
          (total / 100).toFixed(2) +
          " · " +
          n +
          " shares from ₹" +
          (Math.floor(total / n) / 100).toFixed(2);
      }
      feed.posts.push({
        ...msg,
        author: "me",
        name: "You",
        created: new Date().toISOString(),
        id: Date.now(),
      });
    }
    if (method === "PUT") {
      feed.votes = feed.votes.filter((v) => v.post !== Number(action));
      feed.votes.push({ uid: "me", post: Number(action), answer: value });
    }
    result = feed;
  }
  if (method !== "GET" || !localStorage.getItem(key))
    localStorage.setItem(key, JSON.stringify(state));
  return result;
}
