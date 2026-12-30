import { useState, useEffect, useRef } from "react";
import {
  Archive,
  ReceiptText,
  Images,
  Bell,
  Camera,
  Check,
  ChevronRight,
  CircleMinus,
  Copy,
  Download,
  Heart,
  ListPlus,
  LockKeyhole,
  LogOut,
  Palette,
  Pencil,
  Search,
  Share2,
  Shield,
  ThumbsDown,
  Trash2,
  UserPlus,
  Users,
  X,
} from "lucide-react";
import { api, me, type Group } from "./api";
import { invitationUrl } from "./invitations";
import { Fingerprints } from "./Unlock";
import { reveal } from "./secure";
import { visibleMessage, type Message } from "./realtime";

export type Preferences = {
  theme?: string;
  list?: string;
  quiet?: boolean;
  cleared?: number;
  callsClearedAt?: number;
};
const themes = ["Sand", "Mint", "Sky", "Lavender"];
async function crop(file: File) {
  if (!/^image\/(jpeg|png|webp)$/.test(file.type) || file.size > 8000000)
    throw Error("Choose a JPEG, PNG or WebP under 8 MB.");
  const image = await createImageBitmap(file);
  try {
    const size = Math.min(image.width, image.height);
    const c = document.createElement("canvas");
    c.width = c.height = 256;
    const ctx = c.getContext("2d")!;
    ctx.fillStyle = "#fff";
    ctx.fillRect(0, 0, 256, 256);
    ctx.drawImage(
      image,
      (image.width - size) / 2,
      (image.height - size) / 2,
      size,
      size,
      0,
      0,
      256,
      256,
    );
    return c.toDataURL("image/jpeg", 0.8);
  } finally {
    image.close();
  }
}

type Props = {
  service: (path: string) => void;
  g: Group;
  close: () => void;
  load: () => Promise<void>;
  manage: (action: string, method: string) => void;
  direct: (id: string) => void;
  archive: () => void;
  remove: () => void;
  starred: boolean;
  star: () => void;
  pref: Preferences;
  change: (prefs: Preferences) => void;
  ready: boolean;
};
export function GroupInfo({
  service,
  g,
  close,
  load,
  manage,
  direct,
  archive,
  remove,
  starred,
  star,
  pref,
  change,
  ready,
}: Props) {
  const own = g.owner === me.uid;
  const base = "groups/" + g.id;
  const link = g.invite ? invitationUrl("join", g.invite) : "";
  const [query, search] = useState("");
  const [status, note] = useState("");
  const [busy, wait] = useState(false);
  const [mode, panel] = useState("");
  const [history, results] = useState<Message[]>([]);
  const [term, find] = useState("");
  const file = useRef<HTMLInputElement>(null);
  const root = useRef<HTMLElement>(null);
  const members = [...g.members]
    .sort((a, b) => Number(b.uid === me.uid) - Number(a.uid === me.uid))
    .filter((m) =>
      [m.name, m.tag, m.uid === me.uid ? "You" : ""].some((t) =>
        t?.toLowerCase().includes(query.trim().toLowerCase()),
      ),
    );
  useEffect(() => {
    root.current?.focus();
  }, []);
  async function run(task: () => Promise<void>, success = "") {
    if (busy) return;
    wait(true);
    note("");
    try {
      await task();
      note(success);
    } catch (e) {
      note((e as Error).message);
    } finally {
      wait(false);
    }
  }
  async function update(path: string, body: unknown) {
    await api(base + path, "PUT", body);
    await load();
  }
  function inviteMember() {
    const contact = prompt(
      "Registered verified email or phone including country code",
    )?.trim();
    if (contact)
      void run(async () => {
        await api(base + "/invite", "POST", { contact });
      }, "Matching members receive an in-app invite.");
  }
  function copy() {
    void run(() => navigator.clipboard.writeText(link), "Invite link copied");
  }
  const path = "chat/" + g.id + "/messages";
  async function readAll() {
    const all: Message[] = [];
    let cursor = 0;
    while (true) {
      const batch = await api<Message[]>(
        path + (cursor ? "?before=" + cursor : ""),
      );
      if (!batch.length) break;
      const first = Math.min(...batch.map((m) => m.id));
      if (cursor && first >= cursor)
        throw Error("Could not load older messages.");
      const visible = batch
        .flatMap(visibleMessage)
        .filter((m) => !m.deleted && m.id > (pref.cleared || 0));
      all.unshift(...(await Promise.all(visible.map(reveal))));
      if (batch.length < 50 || first <= (pref.cleared || 0)) break;
      cursor = first;
    }
    return all;
  }
  function text(m: Message) {
    return m.unavailable
      ? "[Unavailable]"
      : [m.body, m.filename].filter(Boolean).join(" ");
  }
  function download() {
    if (
      !confirm(
        "Save readable message text and attachment names to this device? Anyone with the file can read it.",
      )
    )
      return;
    void run(async () => {
      const data = (await readAll())
        .map(
          (m) =>
            new Date(m.sentAt).toLocaleString() +
            " · " +
            m.name +
            "\n" +
            text(m),
        )
        .join("\n\n");
      if (!data) throw Error("No messages to export.");
      const a = document.createElement("a");
      a.href = URL.createObjectURL(
        new Blob([data], { type: "text/plain;charset=utf-8" }),
      );
      a.download = g.name + ".txt";
      a.click();
      setTimeout(() => URL.revokeObjectURL(a.href), 10000);
    }, "Export ready");
  }
  const matches = history.filter((m) =>
    (m.name + " " + text(m)).toLowerCase().includes(term.trim().toLowerCase()),
  );
  return (
    <section
      className="groupInfo"
      aria-label="Group info"
      ref={root}
      tabIndex={-1}
      onKeyDown={(e) => {
        if (e.key === "Escape") close();
      }}
    >
      <header>
        <button aria-label="Close panel" onClick={close}>
          <X />
        </button>
        <h2>Group info</h2>
      </header>
      {(busy || status) && (
        <div role="status">{busy ? "Working…" : status}</div>
      )}
      <div className="giHero">
        <input
          hidden
          type="file"
          ref={file}
          accept="image/jpeg,image/png,image/webp"
          aria-label="Choose group photo"
          onChange={(e) => {
            const f = e.target.files?.[0];
            e.target.value = "";
            if (f)
              void run(
                async () => update("/icon", { icon: await crop(f) }),
                "Group photo updated",
              );
          }}
        />
        <button
          className="giPhoto"
          aria-label={own ? "Change group icon" : "Group icon"}
          disabled={!own || busy}
          onClick={() => file.current?.click()}
        >
          {g.icon ? <img src={g.icon} alt="" /> : <Users size={54} />}
          {own && (
            <span>
              <Camera size={18} />
            </span>
          )}
        </button>
        {own && g.icon && (
          <button
            onClick={() => {
              if (confirm("Remove this photo for everyone?"))
                void run(
                  () => update("/icon", { icon: null }),
                  "Photo removed",
                );
            }}
          >
            Remove photo
          </button>
        )}
        <div className="giName">
          {g.name}
          {own && (
            <button
              aria-label="Rename group"
              onClick={() => {
                const name = prompt("Group name", g.name)?.trim();
                if (name) void run(() => update("", { name }), "Group renamed");
              }}
            >
              <Pencil size={17} />
            </button>
          )}
        </div>
        <small>
          Group · {g.members.length}{" "}
          {g.members.length === 1 ? "member" : "members"}
        </small>
        <div className="giQuick">
          {link && (
            <button
              onClick={() =>
                navigator.share
                  ? void run(() =>
                      navigator.share({ title: g.name, url: link }),
                    )
                  : copy()
              }
            >
              <Share2 />
              Share
            </button>
          )}
          <button
            disabled={!ready || busy}
            onClick={() => {
              if (mode === "search") {
                panel("");
                return;
              }
              panel("search");
              results([]);
              void run(async () => results((await readAll()).reverse()));
            }}
          >
            <Search />
            Search
          </button>
        </div>
        {mode === "search" && (
          <div className="giResults">
            <input
              autoFocus
              type="search"
              placeholder="Search messages or senders"
              value={term}
              onChange={(e) => find(e.target.value)}
            />
            {!busy && <small>{matches.length} results</small>}
            {matches.map((m) => (
              <p key={m.id}>
                <small>
                  {m.name} · {new Date(m.sentAt).toLocaleString()}
                </small>
                <br />
                {text(m)}
              </p>
            ))}
          </div>
        )}
      </div>
      <div className="giBlock">
        <button className="giRow" onClick={() => service("/expenses")}>
          <ReceiptText />
          Expenses and settlements
        </button>
        <button className="giRow" onClick={() => service("/media")}>
          <Images />
          Group gallery and albums
        </button>
      </div>
      <div className="giBlock">
        <input
          type="search"
          aria-label="Search members"
          placeholder={"Search " + g.members.length + " members"}
          value={query}
          onChange={(e) => search(e.target.value)}
        />
        {own && (
          <button className="giRow add" onClick={inviteMember}>
            <UserPlus />
            <span>
              Add member<small>Invite by email or phone</small>
            </span>
          </button>
        )}
        {link && (
          <div className="giLink">
            <input readOnly aria-label="Invitation" value={link} />
            <button
              aria-label="Copy invite link"
              title="Copy invite link"
              onClick={copy}
            >
              <Copy size={18} />
            </button>
          </div>
        )}
        {!members.length && <p>No matching members</p>}
        {members.map((m) => (
          <div className="giMember" key={m.uid}>
            <span className="giInitial">
              {m.name.slice(0, 1).toUpperCase()}
            </span>
            <div>
              <strong>{m.uid === me.uid ? "You" : m.name}</strong>
              {m.uid === g.owner && <em>Owner</em>}
              {m.uid === me.uid ? (
                <button
                  onClick={() => {
                    const tag = prompt(
                      "Your group tag (32 characters, blank to remove)",
                      m.tag || "",
                    )?.trim();
                    if (tag !== undefined)
                      void run(
                        () => update("/tag", { tag }),
                        "Member tag updated",
                      );
                  }}
                >
                  {m.tag || "Add member tag"} <Pencil size={12} />
                </button>
              ) : (
                <>
                  {m.tag && <small>{m.tag}</small>}
                  <button onClick={() => direct(m.uid)}>
                    Message privately
                  </button>
                  {own && (
                    <details>
                      <summary>Manage</summary>
                      <button onClick={() => manage("owner/" + m.uid, "PUT")}>
                        Make owner
                      </button>
                      <button
                        className="danger"
                        onClick={() => manage("members/" + m.uid, "DELETE")}
                      >
                        Remove
                      </button>
                    </details>
                  )}
                </>
              )}
            </div>
          </div>
        ))}
      </div>
      <div className="giBlock">
        <button
          className="giRow"
          onClick={() => change({ quiet: !pref.quiet })}
        >
          <Bell />
          <span>
            Notification settings
            <small>
              {pref.quiet ? "Muted" : "On"} · Alerts, call ringtone and unread badge on
              this device
            </small>
          </span>
          <input type="checkbox" readOnly tabIndex={-1} checked={!pref.quiet} />
        </button>
        <button
          className="giRow"
          onClick={() => panel(mode === "theme" ? "" : "theme")}
        >
          <Palette />
          <span>
            Chat theme<small>{pref.theme || "Sand"}</small>
          </span>
          <ChevronRight />
        </button>
        {mode === "theme" &&
          themes.map((t) => (
            <button key={t} data-theme={t} onClick={() => change({ theme: t })}>
              {t}
              {t === (pref.theme || "Sand") && <Check size={15} />}
            </button>
          ))}
      </div>
      <div className="giBlock">
        <button
          className="giRow"
          disabled={!own || busy}
          onClick={() =>
            void run(
              () => update("/restriction", { restricted: !g.restricted }),
              "Posting permissions updated",
            )
          }
        >
          <Shield />
          <span>
            Restricted chat
            <small>
              {g.restricted
                ? "On · Only the owner can post"
                : "Off · Everyone can post"}
            </small>
          </span>
          {own && (
            <input
              type="checkbox"
              readOnly
              tabIndex={-1}
              checked={!!g.restricted}
            />
          )}
        </button>
        <div className="giRow">
          <LockKeyhole />
          <div>
            Encryption
            <small>
              New messages and attachments are end-to-end encrypted.
            </small>
            <Fingerprints room={g.id} />
          </div>
        </div>
      </div>
      <div className="giBlock">
        <button className="giRow" onClick={star}>
          <Heart fill={starred ? "currentColor" : "none"} />
          {starred ? "Remove from favourites" : "Add to favourites"}
        </button>
        <button
          className="giRow"
          onClick={() => {
            const list = prompt(
              "List name on this device (blank to remove)",
              pref.list || "",
            )?.trim();
            if (list !== undefined) change({ list: list.slice(0, 36) });
          }}
        >
          <ListPlus />
          {pref.list ? "List · " + pref.list : "Add to list"}
        </button>
        <button className="giRow" disabled={!ready || busy} onClick={download}>
          <Download />
          Export chat
        </button>
        <button className="giRow" onClick={archive}>
          <Archive />
          Archive group
        </button>
        <button
          className="giRow danger"
          disabled={!ready || busy}
          onClick={() => {
            if (
              confirm(
                "Hide existing messages on this device? Other members and server history are unaffected.",
              )
            )
              void run(async () => {
                const rows = await api<Message[]>(path);
                change({
                  callsClearedAt: Date.now(),
                  cleared: Math.max(
                    pref.cleared || 0,
                    ...rows.map((m) => m.id),
                  ),
                });
                results([]);
                panel("");
              }, "Chat cleared on this device");
          }}
        >
          <CircleMinus />
          Clear chat
        </button>
      </div>
      <div className="giBlock">
        {own ? (
          <small>To leave, transfer ownership to another member first.</small>
        ) : (
          <button
            className="giRow danger"
            onClick={() => manage("members/" + me.uid, "DELETE")}
          >
            <LogOut />
            Leave group
          </button>
        )}
        <button
          className="giRow danger"
          onClick={() =>
            service(
              "/report?targetType=GROUP&targetId=" + encodeURIComponent(g.id),
            )
          }
        >
          <ThumbsDown />
          Report group
        </button>
        {own && (
          <button className="giRow danger" onClick={remove}>
            <Trash2 />
            Delete group
          </button>
        )}
      </div>
    </section>
  );
}
