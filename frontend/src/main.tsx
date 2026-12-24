import { useState, useEffect, useRef } from "react";
import { createRoot } from "react-dom/client";
import {
  ArrowLeft,
  LockKeyhole,
  EllipsisVertical,
  Archive,
  Phone,
  Video,
  CircleDashed,
  Images,
  MessagesSquare,
  Star,
  ChevronDown,
  LogOut,
  MessageCircle,
  MessageSquarePlus,
  Search,
  Settings,
  Users,
  UserRound,
  X,
} from "lucide-react";
import { api, login, logout, me, nativeMessage, type Group } from "./api";
import { Management, Registration, Actions, Inbox } from "./Management";
import { Wallpaper } from "./Wallpaper";
import { connect, subscribe } from "./realtime";
import { startOutbox } from "./outbox";
import { Chat } from "./Chat";
import {
  Recovery,
  EncryptionInfo,
  Fingerprints,
  LockedLocation,
} from "./Unlock";
import { startEncryption, hasRestorePasskey } from "./secure";

import "maplibre-gl/dist/maplibre-gl.css";
import "./style.css";
import "./messenger.css";

const invite = new URLSearchParams(location.search).get("join");
function Avatar({ g }: { g: Group }) {
  const colors = ["violet", "peach", "rose", "blue", "mint"];
  return (
    <span
      className={
        "avatar " + colors[parseInt(g.id.slice(0, 4), 16) % colors.length]
      }
    >
      {g.direct ? <UserRound size={23} /> : <Users size={23} />}
    </span>
  );
}
function App() {
  const [ready, unlocked] = useState(false);
  const [registered, setRegistered] = useState(false);
  const [linkNeeded, requireLink] = useState(false);
  const [keyError, keyWarning] = useState("");
  const [busy, working] = useState(false);
  const preparing = useRef(false);
  const [passkey, setPasskey] = useState<boolean>();
  async function prepare(code?: string) {
    if (preparing.current) return;
    preparing.current = true;
    working(true);
    keyWarning("");
    try {
      let reason = "";
      const ok = await startEncryption(code, (message) => {
        reason = message;
      });
      requireLink(!ok);
      unlocked(ok);
      if (ok)
        void hasRestorePasskey()
          .then(setPasskey)
          .catch(() => {});
      else if (!code)
        keyWarning(
          reason ||
            "This device needs your original chat passphrase. Open emergency recovery below.",
        );
      if (ok) open((old) => (old === "Link device" ? "" : old));
    } catch {
      keyWarning(
        code
          ? "Could not link this device. Check your code or passphrase."
          : "Encrypted chat unavailable. Check the connection and browser storage.",
      );
    } finally {
      preparing.current = false;
      working(false);
    }
  }
  useEffect(() => {
    if (registered) void prepare();
  }, [registered]);
  // Retry interrupted enrollment without prompting repeatedly on a new device
  // that needs the owner's existing passkey or emergency secret.
  useEffect(() => {
    if (!registered || ready || busy || linkNeeded || !keyError) return;
    const retry = () => {
      if (navigator.onLine && document.visibilityState === "visible")
        void prepare();
    };
    const timer = window.setInterval(retry, 15000);
    window.addEventListener("online", retry);
    document.addEventListener("visibilitychange", retry);
    return () => {
      window.clearInterval(timer);
      window.removeEventListener("online", retry);
      document.removeEventListener("visibilitychange", retry);
    };
  }, [registered, ready, busy, linkNeeded, keyError]);
  const [notice, show] = useState("");
  const [filter, filterBy] = useState("All");
  const [menu, more] = useState(false);
  const [previews, preview] = useState<
    Record<string, { id: number; text: string }>
  >({});
  const key = "circle-stars-" + me.uid;
  const [stars, star] = useState<string[]>(() =>
    JSON.parse(localStorage.getItem(key) || "[]"),
  );
  function toggleStar(id: string) {
    const next = stars.includes(id)
      ? stars.filter((x) => x !== id)
      : [...stars, id];
    star(next);
    localStorage.setItem(key, JSON.stringify(next));
  }
  function pending(name: string) {
    show(name + " is coming soon");
  }
  useEffect(() => {
    if (!notice) return;
    const timer = setTimeout(() => show(""), 2200);
    return () => clearTimeout(timer);
  }, [notice]);
  function archived() {
    more(false);
    api<{ id: string; name: string }[]>("groups/archived")
      .then(setArchives)
      .catch((e) => warn(e.message));
  }

  const [rooms, setGroups] = useState<Group[]>([]);
  const [directs, setDirects] = useState<Group[]>([]);
  const [unread, setUnread] = useState<Record<string, number>>({});
  const groups = [...directs, ...rooms];
  const contacts = [
    ...new Map(
      rooms
        .flatMap((r) => r.members)
        .filter((m) => m.uid !== me.uid)
        .map((m) => [m.uid, m]),
    ).values(),
  ];
  async function loadDirect() {
    const peers =
      await api<{ id: string; uid: string; name: string }[]>("chat/direct");
    setDirects(
      peers.map((p) => ({
        id: p.id,
        name: p.name,
        direct: true,
        owner: "",
        invite: null,
        members: [{ uid: p.uid, name: p.name }, me],
      })),
    );
  }
  async function startDirect(uid: string) {
    try {
      const { id } = await api<{ id: string }>(
        "chat/direct/" + encodeURIComponent(uid),
        "POST",
      );
      await loadDirect();
      search("");
      choose(id);
    } catch (e) {
      warn((e as Error).message);
    }
  }
  const directIds = useRef(new Set<string>());
  directIds.current = new Set(directs.map((d) => d.id));
  useEffect(() => {
    if (!ready) return;
    let timer: number;
    function counts() {
      clearTimeout(timer);
      timer = window.setTimeout(
        () =>
          api<{ room: string; total: number }[]>("chat/unread")
            .then((rows) =>
              setUnread(Object.fromEntries(rows.map((x) => [x.room, x.total]))),
            )
            .catch(() => {}),
        180,
      );
    }
    const stop = subscribe((e) => {
      if (e.type === "direct" || e.type === "ready")
        loadDirect().catch(() => {});
      if (e.type === "message") {
        const m = e.message;
        preview((old) => ({
          ...old,
          [m.room]: {
            id: m.id,
            text:
              (m.sender === me.uid ? "You" : m.name) +
              ": " +
              (m.body || m.filename),
          },
        }));
      }
      if (e.type === "deleted")
        preview((old) => {
          if (old[e.room]?.id !== e.id) return old;
          const next = { ...old };
          delete next[e.room];
          return next;
        });
      if (
        e.type === "deleted" ||
        e.type === "read" ||
        e.type === "message" ||
        e.type === "ready"
      )
        counts();
    });
    loadDirect().catch(() => {});
    counts();
    const disconnect = connect();
    const stopOutbox = startOutbox();
    return () => {
      stopOutbox();
      stop();
      disconnect();
      clearTimeout(timer);
    };
  }, [ready]);
  const [id, select] = useState("");
  const [register, need] = useState(false);
  const [archives, setArchives] = useState<
    { id: string; name: string }[] | null
  >(null);
  async function archive(groupId: string, hide: boolean) {
    try {
      await api("groups/" + groupId + "/archive/" + hide, "PUT");
      setArchives(null);
      await load();
      if (hide) {
        open("");
        focus(false);
      } else choose(groupId);
    } catch (e) {
      warn((e as Error).message);
    }
  }
  const [query, search] = useState("");
  const [panel, open] = useState(invite ? "Join group" : "");
  useEffect(() => {
    if (!window.ReactNativeWebView) return;
    function showBackup() {
      if (ready && !panel) open("Chat encryption");
    }
    window.addEventListener("circle-open-backup", showBackup);
    nativeMessage({ type: "chat-dashboard", ready: ready && !panel });
    return () => window.removeEventListener("circle-open-backup", showBackup);
  }, [ready, panel]);
  const [error, warn] = useState("");
  const [mobile, focus] = useState(false);
  const current = useRef("");
  const g = groups.find((item) => item.id === id);
  const visible = groups.filter(
    (item) =>
      (filter === "All" ||
        (filter === "Unread"
          ? unread[item.id] > 0
          : stars.includes(item.id))) &&
      item.name.toLowerCase().includes(query.toLowerCase()),
  );
  function choose(next: string) {
    filterBy("All");
    current.current = next;
    select(next);
    open("");
    focus(true);
    warn("");
  }
  async function load() {
    const list = await api<Group[]>("groups");
    setGroups(list);
    setRegistered(true);
    if (
      !directIds.current.has(current.current) &&
      !list.some((item) => item.id === current.current)
    ) {
      current.current = list[0]?.id || "";
      select(current.current);
    }
  }
  useEffect(() => {
    api<{ name: string }>("groups/profile")
      .then((p) => {
        me.name = p.name;
        setRegistered(true);
      })
      .catch(() => {});
    load().catch((e) =>
      e.message === "Registration required" ? need(true) : warn(e.message),
    );
    function refreshGroups() {
      if (!navigator.onLine) return;
      void load().catch((e) => {
        if (e instanceof TypeError || !navigator.onLine) return;
        setGroups([]);
        warn(e.message);
      });
    }
    const timer = setInterval(refreshGroups, 10000);
    window.addEventListener("online", refreshGroups);
    return () => {
      clearInterval(timer);
      window.removeEventListener("online", refreshGroups);
    };
  }, []);
  async function submit(form: FormData) {
    const group = await api<Group>(
      panel === "New group"
        ? "groups"
        : "groups/join/" + encodeURIComponent(invite!),
      "POST",
      { name: String(form.get("body") || "").trim() },
    );
    history.replaceState({}, "", "/");
    await load();
    choose(group.id);
  }
  function manage(action: string, method: string) {
    if (!confirm("Confirm this membership change?")) return;
    api("groups/" + id + "/" + action, method)
      .then(load)
      .then(() => open(""))
      .catch((e) => warn(e.message));
  }
  if (register)
    return (
      <Registration
        done={(name) => {
          me.name = name;
          setRegistered(true);
          need(false);
          void load().catch((e) => warn(e.message));
        }}
      />
    );
  return (
    <div className={"app " + (mobile && g ? "focused" : "")}>
      <div className="brand">
        <MessageCircle size={21} />
        CircleUp
      </div>
      <nav>
        <button
          title="Chats"
          onClick={() => {
            focus(false);
            open("");
            filterBy("All");
            search("");
          }}
        >
          <MessagesSquare />
        </button>
        <button title="Calls" onClick={() => pending("Calls")}>
          <Phone />
        </button>
        <button title="Status" onClick={() => pending("Status")}>
          <CircleDashed />
        </button>
        <button
          title="Groups"
          onClick={() => {
            focus(false);
            filterBy("All");
            search("");
          }}
        >
          <Users />
        </button>
        <hr />
        <button title="Archived" onClick={archived}>
          <Archive />
        </button>
        <a title="Admin" href="/admin.html">
          <Settings />
        </a>
        <button title="Media" onClick={() => pending("Media")}>
          <Images />
        </button>
        <button title="Sign out" onClick={logout}>
          <LogOut />
        </button>
        <button
          title="Edit display name"
          onClick={async () => {
            const name = prompt("Display name", me.name)?.trim();
            if (!name) return;
            try {
              await api("groups/profile", "PUT", { name });
              me.name = name;
              await load();
            } catch (e) {
              warn((e as Error).message);
            }
          }}
        >
          <span className="self">{me.name[0].toUpperCase()}</span>
        </button>
      </nav>
      <aside>
        <Inbox reload={load} />
        <header>
          <h1>Chats</h1>
          <button
            title="New private chat"
            onClick={() => open("New private chat")}
          >
            <UserRound />
          </button>
          <button
            title="Chat options"
            aria-expanded={menu}
            onClick={() => more(!menu)}
          >
            <EllipsisVertical />
          </button>
          {menu && (
            <>
              <button
                className="dismiss"
                aria-label="Close options"
                onClick={() => more(false)}
              />
              <div className="options">
                <button onClick={archived}>
                  <Archive />
                  Archived
                </button>
                <button onClick={logout}>
                  <LogOut />
                  Sign out
                </button>
              </div>
            </>
          )}
          <button
            className="createChat"
            title="New group"
            onClick={() => open("New group")}
          >
            <MessageSquarePlus />
          </button>
        </header>
        <button
          className="privacyNotice"
          title="Chat encryption"
          disabled={!ready && !linkNeeded && !keyError}
          onClick={() =>
            ready
              ? open("Chat encryption")
              : linkNeeded
                ? open("Link device")
                : prepare()
          }
        >
          <LockKeyhole size={15} />
          {ready
            ? "End-to-end encrypted"
            : linkNeeded
              ? "End-to-end encrypted · Link device"
              : keyError
                ? "Encryption unavailable · Retry"
                : "Preparing end-to-end encryption…"}
        </button>
        <div className="search">
          <Search size={18} />
          <input
            placeholder="Search chats"
            aria-label="Search chats"
            value={query}
            onChange={(e) => search(e.target.value)}
          />
        </div>
        <div className="filters">
          <button
            aria-pressed={filter === "All"}
            onClick={() => filterBy("All")}
          >
            All
          </button>
          <button
            aria-pressed={filter === "Unread"}
            onClick={() => filterBy("Unread")}
          >
            Unread
          </button>
          <button
            aria-pressed={filter === "Favourites"}
            onClick={() => filterBy("Favourites")}
          >
            Favourites
          </button>
          <button title="View archived groups" onClick={archived}>
            <ChevronDown size={16} />
          </button>
        </div>
        {archives && (
          <div className="overlay">
            <section>
              <header>
                <h2>Archived groups</h2>
                <button onClick={() => setArchives(null)}>Close</button>
              </header>
              {!archives.length && <p>No archived groups</p>}
              {archives.map((a) => (
                <button
                  key={a.id}
                  className="row"
                  onClick={() => archive(a.id, false)}
                >
                  Restore {a.name}
                </button>
              ))}
            </section>
          </div>
        )}
        {!visible.length && !!groups.length && (
          <p className="noResults">
            {query
              ? "No matching chats"
              : filter === "Unread"
                ? "No unread chats"
                : "Add favourites from Group info"}
          </p>
        )}
        {visible.map((item) => {
          return (
            <button
              key={item.id}
              className={"row " + (item === g ? "active" : "")}
              onClick={() => choose(item.id)}
            >
              <Avatar g={item} />
              <div>
                <strong>{item.name}</strong>
                <small>
                  {previews[item.id]?.text ||
                    item.members
                      .map((m) => (m.uid === me.uid ? "You" : m.name))
                      .join(", ")}
                </small>
              </div>
              {!!unread[item.id] && (
                <span className="chatCount">{unread[item.id]}</span>
              )}
              {stars.includes(item.id) && (
                <Star size={15} fill="currentColor" />
              )}
            </button>
          );
        })}
        {!groups.length && (
          <button className="primary" onClick={() => open("New group")}>
            Create your first group
          </button>
        )}
      </aside>
      {g ? (
        <article>
          <Wallpaper />
          <header>
            <button className="back" onClick={() => focus(false)}>
              <ArrowLeft />
            </button>
            <Avatar g={g} />
            <button
              className="title"
              onClick={() => open(g.direct ? "Private chat" : "Group info")}
            >
              <strong>{g.name}</strong>
              <small>
                {g.direct
                  ? "Private chat"
                  : g.members.map((m) => m.name).join(", ")}
              </small>
            </button>
            <button title="Video call" onClick={() => pending("Video calling")}>
              <Video />
            </button>
            <button title="Voice call" onClick={() => pending("Voice calling")}>
              <Phone />
            </button>
            <button
              title={g.direct ? "Private chat info" : "Group info"}
              onClick={() => open(g.direct ? "Private chat" : "Group info")}
            >
              <EllipsisVertical />
            </button>
          </header>
          {!ready ? (
            <>
              {linkNeeded ? (
                <Recovery link={prepare} error={keyError} busy={busy} />
              ) : (
                <div className="keyPanel">
                  {keyError ? (
                    <button onClick={() => prepare()}>{keyError} Retry</button>
                  ) : (
                    <p>Preparing end-to-end encryption…</p>
                  )}
                </div>
              )}
              {!g.direct && <LockedLocation g={g} key={g.id} />}
            </>
          ) : (
            <Chat
              key={g.id}
              g={g}
              pending={pending}
              onPreview={(id, text) =>
                preview((old) =>
                  old[g.id]?.id === id && old[g.id]?.text === text
                    ? old
                    : { ...old, [g.id]: { id, text } },
                )
              }
            />
          )}
        </article>
      ) : (
        <main>Select or create a group</main>
      )}
      {panel && (
        <div
          className={
            panel === "Chat encryption" ? "overlay encryptionPanel" : "overlay"
          }
        >
          <section>
            <header>
              <h2>{panel}</h2>
              <button
                aria-label="Close panel"
                onClick={() => {
                  open("");
                  if (invite) history.replaceState({}, "", "/");
                }}
              >
                <X />
              </button>
            </header>
            {panel === "Chat encryption" ? (
              <EncryptionInfo
                linked={passkey}
                onLinked={() => setPasskey(true)}
              />
            ) : panel === "Link device" ? (
              <Recovery link={prepare} error={keyError} busy={busy} />
            ) : panel === "New private chat" ? (
              <>
                <p>Choose someone from a shared group.</p>
                {!contacts.length && (
                  <p>Join a group or invite a member first.</p>
                )}
                {contacts.map((m) => (
                  <button
                    className="row"
                    key={m.uid}
                    onClick={() => startDirect(m.uid)}
                  >
                    <UserRound /> {m.name}
                  </button>
                ))}
              </>
            ) : panel === "Private chat" && g ? (
              <>
                <p>Only you and {g.name} can open this conversation.</p>
                <Fingerprints room={g.id} />
                <button onClick={() => toggleStar(g.id)}>
                  {stars.includes(g.id)
                    ? "Remove from favourites"
                    : "Add to favourites"}
                </button>
              </>
            ) : panel === "Group info" && g ? (
              <>
                <Fingerprints room={g.id} />
                {g.owner === me.uid && (
                  <button
                    onClick={async () => {
                      const name = prompt("Group name", g.name)?.trim();
                      if (!name) return;
                      try {
                        await api("groups/" + g.id, "PUT", { name });
                        await load();
                      } catch (e) {
                        warn((e as Error).message);
                      }
                    }}
                  >
                    Rename group
                  </button>
                )}
                <button onClick={() => toggleStar(g.id)}>
                  <Star />
                  {stars.includes(g.id)
                    ? "Remove from favourites"
                    : "Add to favourites"}
                </button>
                <button onClick={() => archive(g.id, true)}>
                  Archive group
                </button>
                <Actions id={g.id} owner={g.owner} />
                {g.invite && (
                  <>
                    <input
                      aria-label="Invitation"
                      readOnly
                      value={location.origin + "/?join=" + g.invite}
                    />
                    <button
                      onClick={() =>
                        navigator.clipboard
                          .writeText(location.origin + "/?join=" + g.invite)
                          .then(() => warn("Invite link copied"))
                          .catch((e) => warn(e.message))
                      }
                    >
                      Copy invite link
                    </button>
                  </>
                )}
                {g.members.map((m) => (
                  <p key={m.uid}>
                    {m.name} {m.uid === g.owner ? "· Owner" : ""}
                    {m.uid !== me.uid && (
                      <button onClick={() => startDirect(m.uid)}>
                        Message privately
                      </button>
                    )}
                    {m.uid !== g.owner && g.owner === me.uid && (
                      <>
                        <button onClick={() => manage("owner/" + m.uid, "PUT")}>
                          Make owner
                        </button>
                        <button
                          onClick={() => manage("members/" + m.uid, "DELETE")}
                        >
                          Remove
                        </button>
                      </>
                    )}
                    {m.uid === me.uid && g.owner !== me.uid && (
                      <button
                        onClick={() => manage("members/" + m.uid, "DELETE")}
                      >
                        Leave
                      </button>
                    )}
                  </p>
                ))}
              </>
            ) : (
              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  submit(new FormData(e.currentTarget)).catch((e) =>
                    warn(e.message),
                  );
                }}
              >
                {panel !== "Join group" && (
                  <input
                    required
                    pattern=".*\S.*"
                    name="body"
                    placeholder={panel === "New group" ? "Group name" : "Title"}
                    maxLength={60}
                  />
                )}
                <button className="primary">{panel}</button>
              </form>
            )}
          </section>
        </div>
      )}
      {notice && (
        <div role="status" className="coming">
          {notice}
        </div>
      )}
      {error && (
        <button className="alert" onClick={() => warn("")}>
          {error} <X size={16} />
        </button>
      )}
    </div>
  );
}
// Start Keycloak on its registered origin, including for admin and invite links.
if (location.origin === "http://127.0.0.1:5173") {
  const url = new URL(location.href);
  url.hostname = "localhost";
  location.replace(url.href);
} else {
  const root = createRoot(document.getElementById("root")!);
  login()
    .then(() =>
      root.render(
        location.pathname === "/admin.html" ? <Management /> : <App />,
      ),
    )
    .catch((e) =>
      root.render(
        <main>Sign-in failed. Check Keycloak and reload. {String(e)}</main>,
      ),
    );
}
