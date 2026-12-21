import { useState, useEffect, useRef } from "react";
import { createRoot } from "react-dom/client";
import {
  ArrowLeft,
  CalendarDays,
  CheckCheck,
  Info,
  LogOut,
  MapPin,
  MessageCircle,
  MessageSquarePlus,
  Plus,
  Receipt,
  Search,
  SendHorizontal,
  Settings,
  Smile,
  Users,
  X,
} from "lucide-react";
import {
  api,
  demo,
  login,
  logout,
  me,
  type Group,
  type Feed,
  type Rules,
  type Message,
  type Post,
} from "./api";
import { Management, Registration, Actions, Inbox } from "./Management";
import { Photo, GroupTools, Split } from "./Tools";
import { subscribe } from "./updates";
import "maplibre-gl/dist/maplibre-gl.css";
import "./style.css";

const empty: Feed = { posts: [], online: [], votes: [] };
const time = (iso: string) =>
  new Date(iso).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
const invite = new URLSearchParams(location.search).get("join");
const icons = ["🌴", "⚽", "🏡", "🎨", "🪴", "🎓", "📚"];
function Avatar({ g }: { g: Group }) {
  return (
    <span className="avatar">
      {icons[Number(g.id)] || g.name[0].toUpperCase()}
    </span>
  );
}

function Admin() {
  const [rules, set] = useState<Rules>();
  const [status, note] = useState("");
  useEffect(() => {
    api<Rules>("groups/rules")
      .then(set)
      .catch((e) => note(e.message));
  }, []);
  return (
    <main>
      <section>
        <a href="/">← Chats</a>
        <h1>CircleUp admin</h1>
        {demo && <p>Browser demo · Changes apply to this browser only</p>}
        {rules && (
          <form
            onSubmit={async (e) => {
              e.preventDefault();
              try {
                await api("groups/rules", "PUT", rules);
                note("Rules saved");
              } catch (e) {
                note(String(e));
              }
            }}
          >
            Maximum group size
            <input
              type="number"
              required
              min="2"
              max="500"
              value={rules.capacity}
              onChange={(e) =>
                set({ ...rules, capacity: Number(e.target.value) })
              }
            />
            {(["expenses", "events", "pins"] as const).map((k) => (
              <label key={k}>
                <input
                  type="checkbox"
                  checked={rules[k]}
                  onChange={() => set({ ...rules, [k]: !rules[k] })}
                />{" "}
                Enable {k}
              </label>
            ))}
            <button className="primary">Save rules</button>
          </form>
        )}
        {status}
      </section>
    </main>
  );
}

function App() {
  const [groups, setGroups] = useState<Group[]>([]);
  const [id, select] = useState("");
  const [incoming, ring] = useState<string[]>([]);
  const callButton = useRef<HTMLButtonElement>(null);
  const [version, update] = useState(0);
  const [register, need] = useState(false);
  const [defaults, setRules] = useState<Rules>();
  const [feed, show] = useState(empty);
  const [query, search] = useState("");
  const [draft, type] = useState("");
  const [panel, open] = useState(invite && !demo ? "Join group" : "");
  const [error, warn] = useState("");
  const [mobile, focus] = useState(false);
  const [previews, preview] = useState<Record<string, Post>>({});
  const bottom = useRef<HTMLDivElement>(null);
  const current = useRef("");
  const g = groups.find((item) => item.id === id);
  const rules = g?.rules || defaults;
  const ready = !!g && g.members.length >= (rules?.minimum || 1);
  function choose(next: string) {
    current.current = next;
    select(next);
    if (next !== id) show(empty);
    type("");
    open("");
    focus(true);
    warn("");
  }
  async function load() {
    const list = await api<Group[]>("groups");
    setGroups(list);
    if (!demo && list.length)
      api<string[]>("activity/" + list[0].id + "/call/incoming")
        .then(ring)
        .catch(() => ring([]));
    if (!list.some((item) => item.id === current.current)) {
      current.current = list[0]?.id || "";
      select(current.current);
      show(empty);
      type("");
    }
    setRules(await api("groups/rules"));
    if (demo) {
      const data: Record<string, Post> = {};
      for (const item of list)
        data[item.id] = (await api<Feed>("activity/" + item.id)).posts.at(-1)!;
      preview(data);
    }
  }
  async function refresh(target: string) {
    const data = await api<Feed>("activity/" + target);
    if (current.current !== target) return;
    show(data);
    update((v) => v + 1);
    const last = data.posts.at(-1);
    if (last) preview((old) => ({ ...old, [target]: last }));
  }
  useEffect(() => {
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
  useEffect(() => {
    if (!id || !ready) return;
    const tick = () =>
      refresh(id).catch((e) => {
        if (current.current === id) {
          show(empty);
          warn(e.message);
        }
      });
    tick();
    const stop = demo ? () => {} : subscribe(id, tick);
    const timer = setInterval(tick, demo ? 2500 : 10000);
    return () => {
      clearInterval(timer);
      stop();
    };
  }, [id, ready]);
  useEffect(() => {
    bottom.current?.scrollIntoView();
  }, [feed.posts.at(-1)?.id, id]);

  async function send(message: Message) {
    try {
      await api("activity/" + id, "POST", message);
      if (current.current !== id) return;
      type("");
      open("");
      await refresh(id);
    } catch (e) {
      warn(String(e));
    }
  }
  async function submit(form: FormData) {
    const body = String(form.get("body") || "").trim();
    const detail = String(form.get("detail") || "");
    if (panel === "New group" || panel === "Join group") {
      const group = await api<Group>(
        panel === "New group"
          ? "groups"
          : "groups/join/" + encodeURIComponent(invite!),
        "POST",
        { name: body },
      );
      history.replaceState({}, "", "/");
      await load();
      choose(group.id);
    } else if (panel === "Add expense") {
      const mode = String(form.get("mode") || "equal");
      const parts =
        mode === "equal"
          ? undefined
          : Object.fromEntries(
              g!.members.map((m) => [m.uid, String(form.get(m.uid))]),
            );
      await send({ kind: "expense", body, detail, mode, parts });
    } else
      await send({
        kind: "event",
        body: body + " · " + form.get("place"),
        detail: new Date(detail).toISOString(),
      });
  }
  function pin() {
    navigator.geolocation.getCurrentPosition(
      ({ coords }) => {
        if (current.current === id)
          send({
            kind: "pin",
            body: "Location pin",
            detail: coords.latitude + "," + coords.longitude,
          });
      },
      () => warn("Location unavailable. Check browser permissions."),
    );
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
          title="Chats"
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
        {!demo && (
          <button title="Sign out" onClick={logout}>
            <LogOut />
          </button>
        )}
        <span className="self">{me.name[0].toUpperCase()}</span>
      </nav>
      <aside>
        {groups
          .filter((x) => incoming.includes(x.id))
          .map((x) => (
            <button className="primary" key={x.id} onClick={() => choose(x.id)}>
              Incoming call · {x.name}
            </button>
          ))}
        {!demo && <Inbox reload={load} />}
        <header>
          <h1>CircleUp</h1>
          <small>{demo ? "Local demo" : me.name}</small>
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
        <h3>Group chats</h3>
        {groups
          .filter((item) =>
            item.name.toLowerCase().includes(query.toLowerCase()),
          )
          .map((item) => {
            const p = previews[item.id];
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
                    {p
                      ? p.name + ": " + p.body
                      : item.members.length + " members"}
                  </small>
                </div>
                <small>{p && time(p.created)}</small>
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
              <small>
                {g.members.map((m) => m.name).join(", ")} · {feed.online.length}{" "}
                online
              </small>
            </button>
            {rules?.expenses && (
              <button title="Add expense" onClick={() => open("Add expense")}>
                <Receipt />
              </button>
            )}
            {rules?.events && (
              <button title="New event" onClick={() => open("New event")}>
                <CalendarDays />
              </button>
            )}
            <button title="Group info" onClick={() => open("Group info")}>
              <Info />
            </button>
          </header>
          {ready && g.rules ? (
            <GroupTools
              callButton={callButton}
              key={g.id}
              g={g}
              version={version}
            />
          ) : (
            <div>{!ready && "Invite more people to activate this group"}</div>
          )}
          <div className="thread">
            {ready &&
              feed.posts.map((p, i) => {
                const date = new Date(p.created).toDateString();
                return (
                  <div key={p.id}>
                    {(!i ||
                      date !==
                        new Date(feed.posts[i - 1].created).toDateString()) && (
                      <div className="day">
                        {date === new Date().toDateString() ? "Today" : date}
                      </div>
                    )}
                    <div
                      className={
                        "bubble " + (p.author === me.uid ? "mine" : "")
                      }
                    >
                      {p.author !== me.uid && <b>{p.name}</b>}
                      {p.kind === "expense" && (
                        <b>
                          <Receipt size={16} /> Expense · paid by {p.name}
                        </b>
                      )}
                      {p.kind === "event" && (
                        <b>
                          <CalendarDays size={16} /> Group event
                        </b>
                      )}
                      {p.kind === "photo" && rules?.photos ? (
                        <Photo path={id + "/photos/" + p.detail} />
                      ) : (
                        p.body
                      )}
                      {p.kind === "expense" && <p>{p.detail}</p>}
                      {p.kind === "pin" && (
                        <a
                          target="_blank"
                          rel="noreferrer"
                          href={
                            "https://www.google.com/maps?q=" +
                            encodeURIComponent(p.detail)
                          }
                        >
                          {" "}
                          Open map ↗
                        </a>
                      )}
                      {p.kind === "event" && (
                        <>
                          <p>{new Date(p.detail).toLocaleString()}</p>
                          {rules?.calls && rules.events && (
                            <button
                              className="vote"
                              onClick={() => callButton.current?.click()}
                            >
                              Call group
                            </button>
                          )}
                          {rules?.events &&
                            ["Yes", "Maybe", "No"].map((a) => {
                              const votes = feed.votes.filter(
                                (v) => v.post === p.id && v.answer === a,
                              );
                              return (
                                <button
                                  className={
                                    votes.some((v) => v.uid === me.uid)
                                      ? "chosen"
                                      : "vote"
                                  }
                                  key={a}
                                  onClick={() =>
                                    api(
                                      "activity/" + id + "/" + p.id + "/" + a,
                                      "PUT",
                                    )
                                      .then(() => refresh(id))
                                      .catch((e) => warn(e.message))
                                  }
                                >
                                  {a} {votes.length || ""}
                                </button>
                              );
                            })}
                        </>
                      )}
                      <time>
                        {time(p.created)}{" "}
                        {p.author === me.uid && <CheckCheck size={15} />}
                      </time>
                    </div>
                  </div>
                );
              })}
            <div ref={bottom} />
          </div>
          {ready && (
            <footer>
              <button title="Share" onClick={() => open("Share")}>
                <Plus />
              </button>
              <button title="Emoji" onClick={() => open("Emoji")}>
                <Smile />
              </button>
              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  if (draft.trim())
                    send({ kind: "text", body: draft.trim(), detail: "" });
                }}
              >
                <input
                  maxLength={2000}
                  placeholder="Type a message"
                  value={draft}
                  onChange={(e) => type(e.target.value)}
                />
                <button className="primary" title="Send">
                  <SendHorizontal />
                </button>
              </form>
            </footer>
          )}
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
                {!demo && <Actions id={g.id} owner={g.owner} />}
                {!demo && "Notification" in window && (
                  <button onClick={() => Notification.requestPermission()}>
                    Enable browser alerts
                  </button>
                )}
                {!demo && g.invite && (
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
                    {!demo && m.uid !== g.owner && g.owner === me.uid && (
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
                    {!demo && m.uid === me.uid && g.owner !== me.uid && (
                      <button
                        onClick={() => manage("members/" + m.uid, "DELETE")}
                      >
                        Leave
                      </button>
                    )}
                  </p>
                ))}
              </>
            ) : panel === "Share" ? (
              <>
                {rules?.expenses && (
                  <button onClick={() => open("Add expense")}>
                    <Receipt /> Split expense
                  </button>
                )}
                {rules?.events && (
                  <button onClick={() => open("New event")}>
                    <CalendarDays /> Plan event
                  </button>
                )}
                {rules?.pins && (
                  <button onClick={() => open("Location")}>
                    <MapPin /> Location pin
                  </button>
                )}
                {!rules?.expenses && !rules?.events && !rules?.pins && (
                  <p>Sharing tools disabled by admin</p>
                )}
              </>
            ) : panel === "Location" ? (
              <>
                <p>
                  Your current coordinates will stay in{" "}
                  {demo ? "this browser’s demo history" : "the group chat"}.
                </p>
                <button onClick={pin}>Share one-time pin</button>
              </>
            ) : panel === "Emoji" ? (
              ["🙂", "😂", "🙌", "💚", "👍", "🔥", "🎉", "🌴"].map((x) => (
                <button
                  key={x}
                  onClick={() => {
                    type(draft + x);
                    open("");
                  }}
                >
                  {x}
                </button>
              ))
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
                {panel === "New event" && (
                  <>
                    <input name="place" placeholder="Place" required />
                    <input type="datetime-local" name="detail" required />
                  </>
                )}
                {panel === "Add expense" && (
                  <input
                    name="detail"
                    required
                    type="number"
                    min="0.01"
                    step="0.01"
                    placeholder="Amount you paid (₹)"
                  />
                )}
                {panel === "Add expense" && !demo && g && <Split group={g} />}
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
    root.render(
      location.pathname === "/admin.html" ? (
        demo ? (
          <Admin />
        ) : (
          <Management />
        )
      ) : (
        <App />
      ),
    ),
  )
  .catch((e) =>
    root.render(
      <main>Sign-in failed. Check Keycloak and reload. {String(e)}</main>,
    ),
  );
