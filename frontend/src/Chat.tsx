import { useEffect, useRef, useState } from "react";
import { GroupTools } from "./Tools";
import type { Group } from "./api";
import {
  Send,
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

type Message = {
  id: number;
  sender: string;
  name: string;
  body: string;
  sentAt: string;
};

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

  const path = "groups/" + id + "/messages";
  const [messages, setMessages] = useState<Message[]>([]);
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
        (latest.sender === me.uid ? "You" : latest.name) + ": " + latest.body,
      );
  }, [latest]);
  function append(batch: Message[]) {
    const box = feed.current;
    const nearBottom =
      box && box.scrollHeight - box.scrollTop - box.clientHeight < 90;
    setMessages((current) => {
      const last = current[current.length - 1]?.id ?? 0;
      const fresh = batch.filter(
        (m) => m.id > last || !current.some((old) => old.id === m.id),
      );
      return fresh.length
        ? [...current, ...fresh].sort((a, b) => a.id - b.id)
        : current;
    });
    if (nearBottom)
      requestAnimationFrame(() => (box.scrollTop = box.scrollHeight));
  }

  useEffect(() => {
    let active = true;
    let timer: number;
    async function refresh() {
      try {
        const batch = await api<Message[]>(path);
        if (!active) return;
        append(batch);
        setLoaded(true);
        if (!feed.current?.querySelector(".bubble"))
          setOlder(batch.length === 50);
      } catch (e) {
        if (active) warn((e as Error).message);
      } finally {
        if (active) timer = window.setTimeout(refresh, 2500);
      }
    }
    refresh();
    return () => {
      active = false;
      clearTimeout(timer);
    };
  }, [path]);

  async function previous() {
    try {
      const batch = await api<Message[]>(path + "?before=" + messages[0].id);
      setMessages((current) => [
        ...batch,
        ...current.filter((m) => m.id > (batch[batch.length - 1]?.id ?? 0)),
      ]);
      setOlder(batch.length === 50);
    } catch (e) {
      warn((e as Error).message);
    }
  }

  async function send() {
    if (!draft.trim() || busy) return;
    setBusy(true);
    try {
      const message = await api<Message>(path, "POST", { body: draft });
      setMessages((current) =>
        current.some((m) => m.id === message.id)
          ? current
          : [...current, message],
      );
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
      <div className="thread" ref={feed} role="log" aria-label="Group messages">
        <div className="history">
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
              <div className={m.sender === me.uid ? "bubble mine" : "bubble"}>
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
                </time>
              </div>
            </div>
          ))}
        </div>
      </div>
      <footer>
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
              {attachments.map(([label, Icon, color]) => (
                <button
                  key={label}
                  title={
                    label === "Location" && !allowed
                      ? "Location unavailable for this group"
                      : undefined
                  }
                  onClick={() => {
                    showMenu(false);
                    if (label !== "Location") pending(label);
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
            onChange={(e) => setDraft(e.target.value)}
          />
          {draft.trim() ? (
            <button
              className="sendChat"
              aria-label="Send message"
              disabled={busy || !draft.trim()}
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
