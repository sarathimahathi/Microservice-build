import { useState, useEffect, useRef } from "react";
import { createRoot } from "react-dom/client";
import {
  ArrowLeft,
  Info,
  LogOut,
  MessageCircle,
  MessageSquarePlus,
  Search,
  Settings,
  Users,
  X,
} from "lucide-react";
import { api, login, logout, me, type Group } from "./api";
import { Management, Registration, Actions, Inbox } from "./Management";
import { GroupTools } from "./Tools";
import "maplibre-gl/dist/maplibre-gl.css";
import "./style.css";

const invite = new URLSearchParams(location.search).get("join");
const icons = ["🌴", "⚽", "🏡", "🎨", "🪴", "🎓", "📚"];
function Avatar({ g }: { g: Group }) {
  return (
    <span className="avatar">
      {icons[Number(g.id)] || g.name[0].toUpperCase()}
    </span>
  );
}

function App() {
  const [groups, setGroups] = useState<Group[]>([]);
  const [id, select] = useState("");
  const [register, need] = useState(false);
  const [query, search] = useState("");
  const [panel, open] = useState(invite ? "Join group" : "");
  const [error, warn] = useState("");
  const [mobile, focus] = useState(false);
  const current = useRef("");
  const g = groups.find((item) => item.id === id);
  const ready = !!g && g.members.length >= (g.rules?.minimum || 1);
  function choose(next: string) {
    current.current = next;
    select(next);
    open("");
    focus(true);
    warn("");
  }
  async function load() {
    const list = await api<Group[]>("groups");
    setGroups(list);
    if (!list.some((item) => item.id === current.current)) {
      current.current = list[0]?.id || "";
      select(current.current);
    }
  }
  useEffect(() => {
    api<{ name: string }>("groups/profile")
      .then((p) => {
        me.name = p.name;
      })
      .catch(() => {});
    load().catch((e) =>
      e.message === "Registration required" ? need(true) : warn(e.message),
    );
    const timer = setInterval(
      () =>
        load().catch((e) => {
          setGroups([]);
          warn(e.message);
        }),
      10000,
    );
    return () => clearInterval(timer);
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
  if (register) return <Registration done={() => location.reload()} />;
  return (
    <div className={"app " + (mobile && g ? "focused" : "")}>
      <nav>
        <MessageCircle fill="#128c65" color="#128c65" size={31} />
        <button
          title="Groups"
          onClick={() => {
            focus(false);
            open("");
          }}
        >
          <MessageCircle />
        </button>
        <button title="New group" onClick={() => open("New group")}>
          <Users />
        </button>
        <a title="Admin" href="/admin.html">
          <Settings />
        </a>
        <button title="Sign out" onClick={logout}>
          <LogOut />
        </button>
        <span className="self">{me.name[0].toUpperCase()}</span>
      </nav>
      <aside>
        <Inbox reload={load} />
        <header>
          <h1>CircleUp</h1>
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
            {me.name}
          </button>
          <button title="New group" onClick={() => open("New group")}>
            <MessageSquarePlus />
          </button>
        </header>
        <div className="search">
          <Search size={18} />
          <input
            placeholder="Search groups"
            value={query}
            onChange={(e) => search(e.target.value)}
          />
        </div>
        <h3>Groups</h3>
        {groups
          .filter((item) =>
            item.name.toLowerCase().includes(query.toLowerCase()),
          )
          .map((item) => {
            return (
              <button
                key={item.id}
                className={"row " + (item === g ? "active" : "")}
                onClick={() => choose(item.id)}
              >
                <Avatar g={item} />
                <div>
                  <strong>{item.name}</strong>
                  <small>{item.members.length} members</small>
                </div>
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
          <header>
            <button className="back" onClick={() => focus(false)}>
              <ArrowLeft />
            </button>
            <Avatar g={g} />
            <button className="title" onClick={() => open("Group info")}>
              <strong>{g.name}</strong>
              <small>{g.members.map((m) => m.name).join(", ")}</small>
            </button>
            <button title="Group info" onClick={() => open("Group info")}>
              <Info />
            </button>
          </header>
          {ready && g.rules?.pins ? (
            <GroupTools key={g.id} g={g} />
          ) : (
            <div className="tools">
              {ready
                ? "Location sharing disabled"
                : "Invite more people to activate this group"}
            </div>
          )}
          <div className="thread">
            <div className="day">Group members</div>
            {g.members.map((m) => (
              <div
                key={m.uid}
                className={m.uid === me.uid ? "bubble mine" : "bubble"}
              >
                {m.name}
                {m.uid === me.uid ? " (you)" : ""}
                {m.uid === g.owner ? " · Owner" : ""}
              </div>
            ))}
          </div>
        </article>
      ) : (
        <main>Select or create a group</main>
      )}
      {panel && (
        <div className="overlay">
          <section>
            <header>
              <h2>{panel}</h2>
              <button
                onClick={() => {
                  open("");
                  if (invite) history.replaceState({}, "", "/");
                }}
              >
                <X />
              </button>
            </header>
            {panel === "Group info" && g ? (
              <>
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
      {error && (
        <button className="alert" onClick={() => warn("")}>
          {error} <X size={16} />
        </button>
      )}
    </div>
  );
}
const root = createRoot(document.getElementById("root")!);
login()
  .then(() =>
    root.render(location.pathname === "/admin.html" ? <Management /> : <App />),
  )
  .catch((e) =>
    root.render(
      <main>Sign-in failed. Check Keycloak and reload. {String(e)}</main>,
    ),
  );
