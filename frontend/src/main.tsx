import { syncPush } from "./webPush";
import { previewOnly } from "./endpoints";
import { CallMenu } from "./CallMenu";
import { useFeatures } from "./Features";
import { useState, useEffect, useRef } from "react";
import { createRoot } from "react-dom/client";
import {
  Bookmark,
  ArrowLeft,
  CalendarDays,
  LockKeyhole,
  EllipsisVertical,
  Archive,
  Phone,
  ReceiptText,
  Moon,
  Plus,
  Camera,
  Sun,

  Images,
  MessagesSquare,
  Star,
  ChevronDown,
  LogOut,

  MessageSquarePlus,
  Search,
  Settings,
  Smartphone,
  Users,
  UserRound,
  X,
} from "lucide-react";
import { api, login, logout, me, nativeMessage, type Group } from "./api";
import { Management, Registration, Inbox, MemberPicker } from "./Management";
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
import "./group.css";
import "./appearance.css";
import "./violet.css";
import { BrandIcon } from "./GroupCard";
import { ServicePanel } from "./ServicePanel";
import {GroupInfo,type Preferences} from "./GroupInfo";

const themeKey = "circleup-appearance";
const savedTheme = localStorage.getItem(themeKey);
const initialDark = savedTheme !== "light";

function applyTheme(dark: boolean) {
  document.documentElement.dataset.appearance = dark ? "dark" : "light";
  document.querySelector('meta[name="theme-color"]')?.setAttribute(
    "content", dark ? "#1d2021" : "#05645b",
  );
}
applyTheme(initialDark);

function ThemeButton() {
  const [dark, setDark] = useState(initialDark);
  const label = dark ? "Switch to light mode" : "Switch to dark mode";
  return (
    <button
      className="themeToggle"
      title={label}
      aria-label={label}
      onClick={() => {
        applyTheme(!dark);
        setDark(!dark);
        localStorage.setItem(themeKey, dark ? "light" : "dark");
      }}
    >
      {dark ? <Sun /> : <Moon />}
      <span className="modeLabel">{dark ? "Light" : "Dark"}<span> Mode</span></span>
    </button>
  );
}

const invite = new URLSearchParams(location.search).get("join");
function Avatar({ g }: { g: Group }) {
  const colors = ["violet", "peach", "rose", "blue", "mint"];
  return (
    <span
      className={
        "avatar " + colors[parseInt(g.id.slice(0, 4), 16) % colors.length]
      }
    >
      {g.icon ? <img src={g.icon} alt=""/> : g.direct ? <UserRound size={23} /> : <Users size={23} />}
    </span>
  );
}
function App() {
  const picker = useRef<HTMLInputElement>(null);
  const [service, setService] = useState("");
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
  const [stars, star] = useState<string[]>(() => {
    try {
      const value = JSON.parse(localStorage.getItem(key) || "[]");
      return Array.isArray(value) ? value : [];
    } catch { return []; }
  });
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
    void syncPush().catch(()=>{});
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
  const prefKey="circle-preferences-"+me.uid;
  const [prefs,setPrefs]=useState<Record<string,Preferences>>(() => {
    try {
      const value = JSON.parse(localStorage.getItem(prefKey) || "{}");
      return value && typeof value === "object" && !Array.isArray(value) ? value : {};
    } catch { return {}; }
  });
  const pref=prefs[id]||{};
  function change(patch:Preferences){
    const next={...prefs,[id]:{...pref,...patch}};
    localStorage.setItem(prefKey,JSON.stringify(next));
    setPrefs(next);
    void syncPush().catch(()=>warn("Could not update push settings. Please retry."));
    if(patch.list!==undefined)filterBy("All");
  }
  const lists=[...new Set(rooms.map(r=>prefs[r.id]?.list).filter(Boolean))];
  const features = useFeatures(registered, groups, g, show, choose, prefs, unread, stars, (group) => {
    setGroups(old => [group, ...old.filter(item => item.id !== group.id)]);
    search("");
    choose(group.id);
  });
  const visible = groups.filter(
    (item) =>
      (filter === "All" ||
        (filter === "Unread"
          ? unread[item.id] > 0
          : filter==="Favourites"?stars.includes(item.id): filter==="list:"+prefs[item.id]?.list)) &&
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
      if (current.current) {
        open(old => old === "Group info" ? "" : old);
        focus(false);
      }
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
  const [savingGroup, setSavingGroup] = useState(false);
  const [groupError, setGroupError] = useState("");
  function newGroup() {
    more(false);
    setGroupError("");
    open("New group");
  }
  async function deleteGroup(group: Group) {
    if (savingGroup || !confirm(
      'Delete "' + group.name + '" for everyone? All members will lose access and invite links will stop working. This cannot be undone.',
    )) return;
    setSavingGroup(true);
    try {
      await api("groups/" + group.id, "DELETE");
      setGroups(old => old.filter(item => item.id !== group.id));
      if (stars.includes(group.id)) toggleStar(group.id);
      current.current = "";
      select("");
      focus(false);
      open("");
      show("Group deleted");
    } catch (e) {
      warn((e as Error).message);
    } finally {
      setSavingGroup(false);
    }
  }
  async function submit(form: FormData) {
    if (savingGroup) return;
    const name = String(form.get("body") || "").trim();
    if (panel === "New group" && !name) {
      setGroupError("Enter a group name.");
      return;
    }
    const invitees = form.getAll("invitees").map(String);
    const contacts = [...new Set(String(form.get("contacts") || "")
      .split(/[,;\n]/)
      .map(value => value.trim().toLowerCase())
      .filter(Boolean))];
    if (contacts.some(value => value.length > 254 || !/^(?:[+]\d{7,15}|[^@\s,;]+@[^@\s,;]+[.][^@\s,;]+)$/.test(value))) {
      setGroupError("Use an email or a phone number with country code, such as +919876543210.");
      return;
    }
    setGroupError("");
    setSavingGroup(true);
    try {
      const group = await api<Group>(
        panel === "New group"
          ? "groups"
          : "groups/join/" + encodeURIComponent(invite!),
        "POST",
        panel === "New group" ? { name, invitees, contacts } : { name },
      );
      history.replaceState({}, "", "/");
      // Use the committed response immediately, even if the next list refresh fails.
      setGroups(old => [group, ...old.filter(item => item.id !== group.id)]);
      search("");
      choose(group.id);
      show(invitees.length || contacts.length
        ? "Group created. Matching members will receive invitations."
        : panel === "New group" ? "Group created" : "Group joined");
    } catch (e) {
      setGroupError((e as Error).message);
    } finally {
      setSavingGroup(false);
    }
  }
  function manage(action: string, method: string) {
    const uid=action.split("/")[1];
    const member=g?.members.find(m=>m.uid===uid)?.name;
    const question=method==="PUT"?"Transfer ownership to "+member+"? You will lose owner controls.":uid===me.uid?"Leave this group?":"Remove "+member+" from this group?";
    if (!confirm(question)) return;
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
      {features.overlay}
      {service && <ServicePanel preferences={prefs} initial={service} groups={rooms} selected={!g?.direct ? g?.id : undefined} close={()=>setService("")}/>}

      <nav>
        <h1 className="wordmark">
          <BrandIcon />
          <span>LooPzyy</span>
        </h1>
        <div className="tabs">
          <button
            title="Chats"
            aria-pressed={filter !== "Favourites" && panel !== "Groups" && !service}
            onClick={() => {
              focus(false);
              open("");
              filterBy("All");
              search("");
            }}
          >
            <MessagesSquare />
            Chat
          </button>
          <button title="Calls" onClick={features.history}>
            <Phone />
            Calls
          </button>
          <button
            title="Groups"
            aria-pressed={panel === "Groups"}
            onClick={() => {
              more(false);
              open("Groups");
              focus(false);
              filterBy("All");
              search("");
            }}
          >
            <Users />
            Groups
          </button>
          <button title="Media" onClick={() => setService("/media")}>
            <Images />
            Media
          </button>
          <button
            title="Favourites"
            aria-pressed={filter === "Favourites"}
            onClick={() => {
              focus(false);
              open("");
              search("");
              filterBy("Favourites");
            }}
          >
            <Bookmark />
            Saved
          </button>
          <ThemeButton />
          <button title="Settings" aria-expanded={menu} onClick={() => more(!menu)}>
            <Settings />
            Settings
          </button>
        </div>
        <div className="account">
          {features.bell}
          <button title="New private chat" onClick={() => open("New private chat")}>
            <UserRound />
          </button>
          <button className="createChat" title="New group" onClick={newGroup}>
            <Plus />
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
            <span className="self">{me.name?.[0]?.toUpperCase() || "?"}</span>
          </button>
        </div>
        {menu && (
          <>
            <button
              className="dismiss"
              aria-label="Close options"
              onClick={() => more(false)}
            />
            <div className="options">
              <button
                onClick={() => {
                  more(false);
                  setService("/expenses");
                }}
              >
                <ReceiptText />
                Expenses
              </button>
              <a href="/admin.html">
                <Settings />
                Admin
              </a>
              {!window.matchMedia("(display-mode: standalone)").matches && (
                <button onClick={() => window.location.assign("/install.html")}>
                  <Smartphone />
                  Install LooPzyy
                </button>
              )}
              <button onClick={newGroup}>
                <MessageSquarePlus />
                New group
              </button>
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
      </nav>
      <aside>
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
        <Inbox reload={load} />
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
        {!!lists.length&&<select aria-label="Custom chat list" value={filter.startsWith("list:")?filter:"All"} onChange={e=>filterBy(e.target.value)}>
        <option value="All">All lists</option>{lists.map(l=><option key={l} value={"list:"+l}>{l}</option>)}</select>}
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
                {!item.direct && item === g && previews[item.id]?.id > (prefs[item.id]?.cleared || 0) &&
                  <small className="rowMembers">{item.members.map(m => m.uid === me.uid ? "You" : m.name).join(", ")}</small>}
                <small>
                  {(previews[item.id]?.id>(prefs[item.id]?.cleared||0)&&previews[item.id]?.text) ||
                    item.members
                      .map((m) => (m.uid === me.uid ? "You" : m.name))
                      .join(", ")}
                </small>
              </div>
              {!prefs[item.id]?.quiet && !!unread[item.id] && (
                <span className="chatCount">{unread[item.id]}</span>
              )}
              {stars.includes(item.id) && (
                <Star size={15} fill="currentColor" />
              )}
            </button>
          );
        })}
        {!groups.length && (
          <button className="primary" onClick={newGroup}>
            Create your first group
          </button>
        )}
      </aside>
      {g ? (
        <article data-theme={pref.theme}>
          <Wallpaper />
          <header>
            <button className="back" onClick={() => focus(false)}>
              <ArrowLeft />
            </button>
            <button
              className="chatPhoto"
              aria-label={g.direct ? "Open private chat details" : "Open group info from photo"}
              onClick={() => open(g.direct ? "Private chat" : "Group info")}
            >
              <Avatar g={g} />
            </button>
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
            <CallMenu key={g.id} group={g} start={features.start} ready={ready} show={show}/>
            {!g.direct && (
              <button title="Group events" onClick={() => features.calendar()}>
                <CalendarDays size={21} />
              </button>
            )}
            {ready && (!g.restricted || g.owner === me.uid) && (
              <button title="Take a photo" className="quickCamera" onClick={() => {
                if (!picker.current) return;
                picker.current.accept = "image/jpeg,image/png";
                picker.current.setAttribute("capture", "environment");
                picker.current.click();
              }}><Camera size={19}/></button>
            )}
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
              picker={picker}
              cleared={pref.cleared||0}
              callsClearedAt={pref.callsClearedAt||0}
              visit={features.visit}
              key={g.id}
              g={g}
              pending={(name) => {
                if (name === "Event") features.calendar(true);
                else if (name === "Expenses") setService("/expenses");
                else if (name === "Group gallery") setService("/media");
                else pending(name);
              }}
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
      {panel==="Group info"&&g&&!g.direct ? <GroupInfo service={setService} key={id} g={g} close={()=>open("")} load={load} manage={manage} direct={startDirect} archive={()=>archive(id,true)} remove={()=>deleteGroup(g)} starred={stars.includes(id)} star={()=>toggleStar(id)} pref={pref} change={change} ready={ready}/> : panel && (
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
                disabled={savingGroup}
                onClick={() => {
                  open("");
                  if (invite) history.replaceState({}, "", "/");
                }}
              >
                <X />
              </button>
            </header>
            {panel === "Groups" ? (
              <>
                <button className="primary" onClick={newGroup}>
                  <MessageSquarePlus /> New group
                </button>
                {rooms.map(group => (
                  <button key={group.id} className="row" onClick={() => choose(group.id)}>
                    <Avatar g={group} />
                    {group.name}
                  </button>
                ))}
              </>
            ) : panel === "Chat encryption" ? (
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
            ) : (
              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  void submit(new FormData(e.currentTarget));
                }}
              >
                {panel !== "Join group" && (
                  <input
                    autoFocus
                    aria-label="Group name"
                    disabled={savingGroup}
                    onChange={() => setGroupError("")}
                    name="body"
                    placeholder={panel === "New group" ? "Group name" : "Title"}
                    maxLength={60}
                  />
                )}
                {panel === "New group" && (
                  <MemberPicker people={contacts} disabled={savingGroup} />
                )}
                {groupError && <div role="alert">{groupError}</div>}
                <button className="primary" type="submit" disabled={savingGroup}>
                  {savingGroup ? "Saving…" : panel === "New group" ? "Create group" : panel}
                </button>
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
  const container = document.getElementById("root")!;
  const root = createRoot(container, {
    onUncaughtError(error) {
      console.error(error);
      // React clears the failed tree. Keep recovery outside that tree.
      const recovery = document.createElement("main");
      const retry = document.createElement("a");
      retry.href = "/?retry=" + Date.now();
      retry.textContent = "LooPzyy couldn’t open. Tap to retry.";
      recovery.append(retry);
      container.replaceChildren(recovery);
    },
  });
  if (previewOnly) {
    root.render(
      <div className="circlePreview">
        <div>
          <span className="previewLogo" aria-hidden="true" />
          <h1>Welcome to LooPzyy</h1>
          <p>This preview is waiting for the LooPzyy server. Sign-in and notifications are unavailable.</p>
        </div>
      </div>,
    );
  } else login()
    .then(() =>
      root.render(
        location.pathname === "/admin.html" ? <Management /> : <App />,
      ),
    )
    .catch((e) =>
      root.render(
          <main><div>Sign-in failed. Check your connection and <a href="/">try again</a>.</div></main>,
      ),
    );
}
