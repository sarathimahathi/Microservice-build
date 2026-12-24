import { useEffect, useRef, useState } from "react";
import { GroupTools } from "./Tools";
import type { Group } from "./api";
import {
  Send,
  Clock3,
  Paperclip,
  Smile,
  Mic,
  FileText,
  Images,
  Camera,
  Headphones,
  User,
  ChartBar,
  CalendarDays,
  Sticker,
  MapPin,
  X,
  Users,
} from "lucide-react";
import { api, me } from "./api";

import {
  acknowledge,
  online,
  subscribe,
  typing,
  type Message,
} from "./realtime";
import { Media } from "./Media";
import { reveal } from "./secure";
import {
  sendOrQueue,
  cancelOutgoing,
  watchOutgoing,
  type Pending,
} from "./outbox";

async function historyPage(path: string) {
  return Promise.all((await api<Message[]>(path)).map(reveal));
}

const attachments = [
  ["Document", FileText, "#7954ef"],
  ["Photos & videos", Images, "#147bf3"],
  ["Camera", Camera, "#eb266f"],
  ["Audio", Headphones, "#ff662e"],
  ["Location", MapPin, "#00a866"],
  ["Contact", User, "#049ce0"],
  ["Poll", ChartBar, "#e79910"],
  ["Event", CalendarDays, "#ed3272"],
  ["New sticker", Sticker, "#00b794"],
] as const;
function dateLabel(value: string) {
  const day = new Date(value);
  if (day.toDateString() === new Date().toDateString()) return "Today";
  return day.toLocaleDateString(undefined, {
    day: "numeric",
    month: "short",
    year: "numeric",
  });
}
export function Chat({
  g,
  pending,
  onPreview,
}: {
  g: Group;
  pending: (name: string) => void;
  onPreview: (text: string) => void;
}) {
  const id = g.id;
  const [menu, showMenu] = useState(false);
  const [map, showMap] = useState(false);
  const allowed = g.rules?.pins && g.members.length >= (g.rules.minimum || 1);
  useEffect(() => {
    const close = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        showMenu(false);
        showMap(false);
      }
    };
    document.addEventListener("keydown", close);
    return () => document.removeEventListener("keydown", close);
  }, []);

  const path = "chat/" + id + "/messages";
  const [file, attach] = useState<File>();
  const picker = useRef<HTMLInputElement>(null);
  const [writers, setWriters] = useState<Record<string, string>>({});
  const [live, setLive] = useState(online);
  const lastTyping = useRef(0);
  const stopTimer = useRef<number>(0);
  function stopTyping() {
    clearTimeout(stopTimer.current);
    if (lastTyping.current) typing(id, false);
    lastTyping.current = 0;
  }
  function change(value: string) {
    setDraft(value);
    if (!value.trim()) {
      stopTyping();
      return;
    }
    if (Date.now() - lastTyping.current > 1400) {
      typing(id, true);
      lastTyping.current = Date.now();
    }
    clearTimeout(stopTimer.current);
    stopTimer.current = window.setTimeout(stopTyping, 2300);
  }
  const [messages, setMessages] = useState<Message[]>([]);
  const [outbox, setOutbox] = useState<Pending[]>([]);
  useEffect(() => watchOutgoing(id, setOutbox), [id]);
  const [draft, setDraft] = useState("");
  const [error, warn] = useState("");
  const [busy, setBusy] = useState(false);
  const [older, setOlder] = useState(false);
  const [loaded, setLoaded] = useState(false);
  const feed = useRef<HTMLDivElement>(null);

  const latest = messages[messages.length - 1];
  useEffect(() => {
    if (latest)
      onPreview(
        (latest.sender === me.uid ? "You" : latest.name) +
          ": " +
          (latest.body || latest.filename),
      );
  }, [latest]);
  function append(batch: Message[]) {
    const box = feed.current;
    const nearBottom =
      box && box.scrollHeight - box.scrollTop - box.clientHeight < 90;
    setMessages((current) => {
      const byId = new Map(current.map((m) => [m.id, m]));
      for (const m of batch) {
        const old = byId.get(m.id);
        byId.set(
          m.id,
          old
            ? {
                ...m,
                delivered: Math.max(old.delivered, m.delivered),
                seen: Math.max(old.seen, m.seen),
              }
            : m,
        );
      }
      return [...byId.values()].sort((a, b) => a.id - b.id);
    });
    if (nearBottom)
      requestAnimationFrame(() => (box.scrollTop = box.scrollHeight));
  }

  const readIds = useRef(new Set<number>());
  const high = useRef(0);
  useEffect(() => {
    let active = true,
      initial = true;
    const timers = new Map<string, number>();
    function clear(uid: string) {
      clearTimeout(timers.get(uid));
      setWriters((prev) => {
        const updated = { ...prev };
        delete updated[uid];
        return updated;
      });
    }
    async function refresh() {
      try {
        let after = high.current;
        while (active) {
          const batch = await historyPage(
            path + (after ? "?after=" + after : ""),
          );
          if (!active) return;
          if (initial) setOlder(batch.length === 50);
          initial = false;
          if (batch.length) {
            append(batch);
            high.current = Math.max(high.current, batch[batch.length - 1].id);
            acknowledge(
              id,
              batch.filter((m) => m.sender !== me.uid).map((m) => m.id),
              false,
            ).catch(() => {});
          }
          setLoaded(true);
          if (!after || batch.length < 50) break;
          after = high.current;
        }
        if (active && after) append(await historyPage(path));
      } catch (e) {
        if (active) warn((e as Error).message);
      }
    }
    const unsubscribe = subscribe((e) => {
      if (e.type === "ready") {
        setLive(true);
        refresh();
      }
      if (e.type === "offline") setLive(false);
      if (e.type === "message" && e.message.room === id) {
        append([e.message]);
        clear(e.message.sender);
      }
      if (e.type === "receipt" && e.room === id)
        setMessages((prev) =>
          prev.map((m) =>
            m.id === e.id
              ? {
                  ...m,
                  delivered: Math.max(m.delivered, e.delivered),
                  seen: Math.max(m.seen, e.seen),
                }
              : m,
          ),
        );
      if ((e.type === "typing" || e.type === "stop") && e.room === id) {
        clear(e.uid);
        if (e.type === "typing") {
          setWriters((prev) => ({ ...prev, [e.uid]: e.name }));
          timers.set(
            e.uid,
            window.setTimeout(() => clear(e.uid), 3500),
          );
        }
      }
    });
    refresh();
    const timer = setInterval(() => {
      if (navigator.onLine && !online()) refresh();
    }, 6000);
    return () => {
      active = false;
      unsubscribe();
      clearInterval(timer);
      timers.forEach((t) => clearTimeout(t));
      stopTyping();
    };
  }, [id]);

  useEffect(() => {
    const box = feed.current;
    if (!box) return;
    let timer: number;
    function inspect() {
      if (
        !box ||
        document.visibilityState !== "visible" ||
        !document.hasFocus() ||
        !box.clientWidth ||
        document.querySelector(".overlay")
      )
        return;
      const bounds = box.getBoundingClientRect();
      const ids = [
        ...Array.from(box.querySelectorAll<HTMLElement>("[data-incoming]")),
      ]
        .filter((el) => {
          const r = el.getBoundingClientRect();
          return r.bottom > bounds.top && r.top < bounds.bottom && r.height > 0;
        })
        .map((el) => Number(el.dataset.incoming))
        .filter((i) => !readIds.current.has(i))
        .slice(0, 100);
      if (!ids.length) return;
      ids.forEach((i) => readIds.current.add(i));
      acknowledge(id, ids, true).catch(() =>
        ids.forEach((i) => readIds.current.delete(i)),
      );
    }
    const schedule = () => {
      clearTimeout(timer);
      timer = window.setTimeout(inspect, 250);
    };
    schedule();
    window.addEventListener("focus", schedule);
    document.addEventListener("visibilitychange", schedule);
    box.addEventListener("scroll", schedule);
    const tick = setInterval(inspect, 2000);
    return () => {
      clearTimeout(timer);
      clearInterval(tick);
      box.removeEventListener("scroll", schedule);
      window.removeEventListener("focus", schedule);
      document.removeEventListener("visibilitychange", schedule);
    };
  }, [messages, id]);

  async function previous() {
    try {
      const box = feed.current;
      const batch = await historyPage(path + "?before=" + messages[0].id);
      const height = box?.scrollHeight || 0;
      append(batch);
      if (box)
        requestAnimationFrame(() => {
          box.scrollTop += box.scrollHeight - height;
        });
      setOlder(batch.length === 50);
      await acknowledge(
        id,
        batch.filter((m) => m.sender !== me.uid).map((m) => m.id),
        false,
      );
    } catch (e) {
      warn((e as Error).message);
    }
  }

  async function send() {
    if ((!draft.trim() && !file) || busy) return;
    setBusy(true);
    stopTyping();
    try {
      await sendOrQueue(g, draft, file);
      attach(undefined);
      setDraft("");
      warn("");
      requestAnimationFrame(() => {
        if (feed.current) feed.current.scrollTop = feed.current.scrollHeight;
      });
    } catch (e) {
      warn((e as Error).message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <>
      <div
        className="thread"
        ref={feed}
        role="log"
        aria-label={g.direct ? "Private messages" : "Group messages"}
      >
        <div className="history">
          <div className="day privacyThread">
            New messages and attachments are end-to-end encrypted.
            {messages.some((m) => !m.encrypted) &&
              " Older messages in this chat were sent without encryption."}
          </div>
          {older && (
            <button className="day" onClick={previous}>
              Earlier messages
            </button>
          )}
          {loaded && !messages.length && (
            <div className="intro">
              <Users size={15} />
              Start the conversation in {g.name}
            </div>
          )}
          {messages.map((m, i) => (
            <div key={m.id}>
              {(!i ||
                dateLabel(m.sentAt) !== dateLabel(messages[i - 1].sentAt)) && (
                <div className="day">{dateLabel(m.sentAt)}</div>
              )}
              <div
                data-incoming={
                  m.sender !== me.uid && !m.unavailable ? m.id : undefined
                }
                className={m.sender === me.uid ? "bubble mine" : "bubble"}
              >
                {m.filename && <Media message={m} />}
                {m.sender !== me.uid && <b>{m.name}</b>}
                <span style={{ whiteSpace: "pre-wrap" }}>{m.body}</span>
                <time
                  dateTime={m.sentAt}
                  title={new Date(m.sentAt).toLocaleString()}
                >
                  {new Date(m.sentAt).toLocaleTimeString([], {
                    hour: "2-digit",
                    minute: "2-digit",
                  })}
                  {m.sender === me.uid && (
                    <span
                      className={
                        "receipt " +
                        (m.seen === m.recipients && m.recipients ? "seen" : "")
                      }
                      aria-label={
                        m.recipients && m.seen === m.recipients
                          ? "Read"
                          : m.recipients && m.delivered === m.recipients
                            ? "Delivered"
                            : "Sent"
                      }
                      title={
                        m.recipients
                          ? m.delivered +
                            " of " +
                            m.recipients +
                            " delivered · " +
                            m.seen +
                            " read"
                          : "Sent"
                      }
                    >
                      {m.recipients && m.delivered === m.recipients
                        ? "✓✓"
                        : "✓"}
                    </span>
                  )}
                </time>
              </div>
            </div>
          ))}
          {outbox.map((item) => (
            <div key={item.id}>
              <div className="bubble mine pendingMessage">
                <span style={{ whiteSpace: "pre-wrap" }}>{item.preview}</span>
                {item.status === "changed" && (
                  <small role="status">Not sent · Chat members changed</small>
                )}
                {item.status === "unconfirmed" && (
                  <small role="status">Checking delivery…</small>
                )}
                <time dateTime={new Date(item.created).toISOString()}>
                  {new Date(item.created).toLocaleTimeString([], {
                    hour: "2-digit",
                    minute: "2-digit",
                  })}
                  {item.status !== "changed" && (
                    <span
                      className="receipt pendingClock"
                      role="img"
                      aria-label="Pending"
                      title="Waiting for server confirmation"
                    >
                      <Clock3 size={14} aria-hidden="true" />
                    </span>
                  )}
                </time>
                {item.status !== "sending" && (
                  <button
                    onClick={() =>
                      cancelOutgoing(item.id).catch(() =>
                        warn("Could not remove queued message."),
                      )
                    }
                  >
                    {item.status === "queued" ? "Cancel send" : "Dismiss"}
                  </button>
                )}
              </div>
            </div>
          ))}
        </div>
      </div>
      <footer>
        <input
          ref={picker}
          hidden
          type="file"
          aria-label="Choose attachment"
          onChange={(e) => {
            const f = e.target.files?.[0];
            e.target.value = "";
            if (!f) return;
            if (f.size > 8388608 || !f.size) {
              warn("Choose a non-empty file up to 8 MB");
              return;
            }
            warn("");
            attach(f);
          }}
        />
        {(file || Object.keys(writers).length > 0 || !live) && (
          <div className="threadNotice" role="status">
            {file ? (
              <button onClick={() => attach(undefined)}>× {file.name}</button>
            ) : Object.keys(writers).length ? (
              Object.values(writers).join(", ") + " typing…"
            ) : (
              "Reconnecting…"
            )}
          </div>
        )}
        <button
          aria-label="Attach"
          title="Attach"
          aria-expanded={menu}
          className="clip"
          onClick={() => showMenu(!menu)}
        >
          {menu ? <X /> : <Paperclip />}
        </button>
        {menu && (
          <>
            <button
              className="dismiss"
              aria-label="Close attachments"
              onClick={() => showMenu(false)}
            />
            <div className="attachMenu" aria-label="Attachments">
              {attachments
                .filter(([label]) => !g.direct || label !== "Location")
                .map(([label, Icon, color]) => (
                  <button
                    key={label}
                    title={
                      label === "Location" && !allowed
                        ? "Location unavailable for this group"
                        : undefined
                    }
                    onClick={() => {
                      showMenu(false);
                      const accepts: Record<string, string> = {
                        "Photos & videos":
                          "image/jpeg,image/png,image/gif,image/webp,video/mp4",
                        Camera: "image/jpeg,image/png",
                        Document: "application/pdf",
                        Audio: "audio/mpeg,audio/ogg,audio/wav,audio/mp4",
                      };
                      if (accepts[label] && picker.current) {
                        picker.current.accept = accepts[label];
                        if (label === "Camera")
                          picker.current.setAttribute("capture", "environment");
                        else picker.current.removeAttribute("capture");
                        picker.current.click();
                      } else if (label !== "Location") pending(label);
                      else if (allowed) showMap(true);
                      else
                        warn(
                          g.rules?.pins
                            ? "Invite more members to enable location"
                            : "Location is disabled for this group",
                        );
                    }}
                  >
                    <Icon color={color} strokeWidth={2.5} />
                    {label}
                  </button>
                ))}
            </div>
          </>
        )}
        <button title="Emoji" onClick={() => pending("Emoji picker")}>
          <Smile />
        </button>
        {allowed && <GroupTools g={g} open={map} setOpen={showMap} />}

        <form
          onSubmit={(e) => {
            e.preventDefault();
            send();
          }}
        >
          <input
            aria-label="Message"
            placeholder="Type a message"
            maxLength={2000}
            value={draft}
            readOnly={busy}
            onBlur={stopTyping}
            onChange={(e) => change(e.target.value)}
          />
          {draft.trim() || file ? (
            <button
              className="sendChat"
              aria-label="Send message"
              disabled={busy}
            >
              <Send size={19} />
            </button>
          ) : (
            <button
              type="button"
              title="Voice message"
              onClick={() => pending("Voice messages")}
            >
              <Mic />
            </button>
          )}
        </form>
        {error && (
          <button className="chatWarning" role="alert" onClick={() => warn("")}>
            {error} ×
          </button>
        )}
      </footer>
    </>
  );
}
