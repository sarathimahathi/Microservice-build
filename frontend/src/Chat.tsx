import {CallCard,useChatCalls} from "./CallHistory";
import { useEffect, useMemo, useRef, useState, useSyncExternalStore } from "react";
import { CallMessage } from "./CallMenu";
import { GroupTools } from "./Tools";
import type { Group } from "./api";
import {
  Send,
  LockKeyhole,
  Clock3,
  Check,
  CheckCheck,
  Trash2,
  Ban,
  Paperclip,
  Smile,
  Mic,
  FileText,
  Images,
  Camera,
  Headphones,
  User,
  ChartBar,
  ReceiptText,
  CalendarDays,
  Sticker,
  MapPin,
  X,
  Users,
} from "lucide-react";
import { api, me } from "./api";

import {
  acknowledge,
  notify,
  visibleMessage,
  type Deletion,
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

import { isConnected, watchNetwork } from "./connectivity";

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
  ["Expenses", ReceiptText, "#128468"],
  ["Group gallery", Images, "#008c91"],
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
  picker,
  cleared,
  callsClearedAt,
  visit,
  g,
  pending,
  onPreview,
}: {
  picker: React.RefObject<HTMLInputElement | null>;
  g: Group;
  cleared:number;
  callsClearedAt:number;
  visit:(url:string)=>void;
  pending: (name: string) => void;
  onPreview: (id: number, text: string) => void;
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

  const [writers, setWriters] = useState<Record<string, string>>({});
  const [live, setLive] = useState(online);
  // Socket negotiation and encryption can still be running while online.
  const connected = useSyncExternalStore(watchNetwork, isConnected);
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
  // A receipt from another chat instance can beat the send acknowledgement,
  // especially during attachment upload. Keep recent counts until the bubble arrives.
  const receipts = useRef(
    new Map<number, { delivered: number; seen: number }>(),
  );
  const [outbox, setOutbox] = useState<Pending[]>([]);
  useEffect(() => watchOutgoing(id, setOutbox), [id]);
  const [draft, setDraft] = useState("");
  const [error, warn] = useState("");
  const [busy, setBusy] = useState(false);
  const [older, setOlder] = useState(false);
  const [loaded, setLoaded] = useState(false);
  const feed = useRef<HTMLDivElement>(null);
  const dialog = useRef<HTMLDialogElement>(null);
  const [selected, selectMessage] = useState<number>();
  const chosen = messages.find((m) => m.id === selected);
  const [deleting, setDeleting] = useState(false);
  const [deleteError, setDeleteError] = useState("");
  const hold = useRef<{ x: number; y: number; timer: number } | null>(null);
  function stopHold() {
    clearTimeout(hold.current?.timer);
    hold.current = null;
  }
  useEffect(() => stopHold, []);
  function options(id: number) {
    stopHold();
    setDeleteError("");
    selectMessage(id);
  }
  useEffect(() => {
    if (selected !== undefined && chosen) {
      dialog.current?.showModal();
      dialog.current?.querySelector<HTMLButtonElement>("button:last-child")?.focus();
    }
    else dialog.current?.close();
  }, [selected, !!chosen]);
  async function remove(scope: "everyone" | "me") {
    if (!chosen || deleting) return;
    setDeleting(true);
    try {
      const change = await api<Deletion>(
        path + "/" + chosen.id + "?scope=" + scope,
        "DELETE",
      );
      notify(change);
      selectMessage(undefined);
    } catch {
      setDeleteError(
        "Could not delete the message. Check your connection and try again.",
      );
    } finally {
      setDeleting(false);
    }
  }

  const shown = useMemo(() => messages.filter(m => m.id > cleared), [messages, cleared]);
  const calls = useChatCalls(id, feed);
  const timeline = useMemo(() => {
    const oldest = older && messages.length ? Date.parse(messages[0].sentAt) : 0;
    const records = calls
      .filter(c => Date.parse(c.endedAt!) > callsClearedAt && Date.parse(c.endedAt!) >= oldest)
      .map(call => ({ id: call.id, sentAt: call.endedAt!, call }));
    return [...shown, ...records].sort((a, b) => Date.parse(a.sentAt) - Date.parse(b.sentAt));
  }, [shown, calls, messages, older, callsClearedAt]);
  const latest = shown[shown.length - 1];
  useEffect(() => {
    if (latest)
      onPreview(
        latest.id,
        (latest.sender === me.uid ? "You" : latest.name) +
          ": " +
          (latest.body || latest.filename),
      );
  }, [latest]);
  function append(batch: Message[]) {
    const incoming = batch.flatMap(visibleMessage).map((m) => {
      const receipt = receipts.current.get(m.id);
      return receipt
        ? {
            ...m,
            delivered: Math.max(m.delivered, receipt.delivered),
            seen: Math.max(m.seen, receipt.seen),
          }
        : m;
    });
    const box = feed.current;
    const nearBottom =
      box && box.scrollHeight - box.scrollTop - box.clientHeight < 90;
    setMessages((current) => {
      const byId = new Map(current.map((m) => [m.id, m]));
      for (const m of incoming) {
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
      if (!isConnected()) return;
      try {
        let after = high.current;
        while (active) {
          const batch = await historyPage(
            path + (after ? "?after=" + after : ""),
          );
          if (!active || !isConnected()) return;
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
        if (active && after && isConnected()) append(await historyPage(path));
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
      if (e.type === "deleted" && e.room === id) {
        setMessages((prev) =>
          prev.flatMap((m) => (m.id === e.id ? visibleMessage(m) : [m])),
        );
        selectMessage((old) => (old === e.id ? undefined : old));
      }
      if (e.type === "message" && e.message.room === id) {
        append([e.message]);
        clear(e.message.sender);
      }
      if (e.type === "receipt" && e.room === id) {
        const recent = receipts.current;
        const previous = recent.get(e.id);
        recent.set(e.id, {
          delivered: Math.max(previous?.delivered ?? 0, e.delivered),
          seen: Math.max(previous?.seen ?? 0, e.seen),
        });
        if (recent.size > 100) recent.delete(recent.keys().next().value!);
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
      }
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
      if (isConnected() && !online()) refresh();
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
        !isConnected() ||
        document.visibilityState !== "visible" ||
        !document.hasFocus() ||
        !box.clientWidth ||
        document.querySelector(".overlay, .deleteDialog[open]")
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
          {messages.some((m) => !m.encrypted && !m.deleted) && <div className="day privacyThread">
            <LockKeyhole size={13} /> New messages and attachments are end-to-end encrypted.
            Older messages in this chat were sent without encryption.
          </div>}
          {older && messages.length > 0 && messages[0].id>cleared && (
            <button className="day" onClick={previous}>
              Earlier messages
            </button>
          )}
          {loaded && !timeline.length && (
            <div className="intro">
              <Users size={15} />
              Start the conversation in {g.name}
            </div>
          )}
          {timeline.map((m, i) => (
            <div key={m.id}>
              {(!i ||
                dateLabel(m.sentAt) !== dateLabel(timeline[i - 1].sentAt)) && (
                <div className="day">{dateLabel(m.sentAt)}</div>
              )}
              {"call" in m ? <CallCard call={m.call}/> : <div
                tabIndex={0}
                aria-haspopup="dialog"
                onContextMenu={(e) => {
                  e.preventDefault();
                  options(m.id);
                }}
                onKeyDown={(e) => {
                  if (
                    e.target === e.currentTarget &&
                    (e.key === "Enter" || e.key === "Delete")
                  ) {
                    e.preventDefault();
                    options(m.id);
                  }
                }}
                onPointerDown={(e) => {
                  stopHold();
                  if (!e.isPrimary || e.button !== 0) return;
                  hold.current = {
                    x: e.clientX,
                    y: e.clientY,
                    timer: window.setTimeout(() => options(m.id), 500),
                  };
                }}
                onPointerMove={(e) => {
                  const h = hold.current;
                  if (h && Math.hypot(e.clientX - h.x, e.clientY - h.y) > 10)
                    stopHold();
                }}
                onPointerCancel={stopHold}
                onPointerLeave={stopHold}
                onPointerUp={stopHold}
                onClickCapture={(e) => {
                  if (dialog.current?.open) {
                    e.preventDefault();
                    e.stopPropagation();
                  }
                }}
                data-incoming={
                  m.sender !== me.uid && !m.unavailable && !m.deleted
                    ? m.id
                    : undefined
                }
                className={m.sender === me.uid ? "bubble mine" : "bubble"}
              >
                {m.sender !== me.uid && <b>{m.name}</b>}
                {m.filename && <Media message={m} />}
                {m.deleted ? (
                  <em className="deletedText">
                    <Ban aria-hidden="true" />
                    {m.body}
                  </em>
                ) : (
                  <CallMessage body={m.body||""} visit={visit}/>
                )}
                <time
                  dateTime={m.sentAt}
                  title={new Date(m.sentAt).toLocaleString()}
                >
                  {new Date(m.sentAt).toLocaleTimeString([], {
                    hour: "2-digit",
                    minute: "2-digit",
                  })}
                  {!m.deleted && m.sender === me.uid && (
                    <span
                      role="img"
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
                      {m.recipients && m.delivered === m.recipients ? (
                        <CheckCheck aria-hidden="true" />
                      ) : (
                        <Check aria-hidden="true" />
                      )}
                    </span>
                  )}
                </time>
              </div>}
            </div>
          ))}
          {outbox.map((item) => (
            <div key={item.id}>
              <div className="bubble mine pendingMessage">
                <span style={{ whiteSpace: "pre-wrap" }}>{item.preview}</span>
                {!connected &&
                  item.foregroundOnly &&
                  item.status === "queued" && (
                    <small role="status">
                      Background sync unavailable. Keep this app open or reopen
                      it when online.
                    </small>
                  )}
                {item.status === "changed" && (
                  <small role="status">Not sent · Chat members changed</small>
                )}
                <time dateTime={new Date(item.created).toISOString()}>
                  {new Date(item.created).toLocaleTimeString([], {
                    hour: "2-digit",
                    minute: "2-digit",
                  })}
                  {item.status !== "changed" && (
                    <span
                      className={connected ? "receipt" : "receipt pendingClock"}
                      role="img"
                      aria-label={connected ? "Sending" : "Pending"}
                      title={
                        connected
                          ? "Sending · waiting for server confirmation"
                          : "Offline · waiting for connection"
                      }
                    >
                      {connected ? (
                        <Check aria-hidden="true" />
                      ) : (
                        <Clock3 size={14} aria-hidden="true" />
                      )}
                    </span>
                  )}
                </time>
                {item.status === "changed" && (
                  <button
                    onClick={() =>
                      cancelOutgoing(item.id).catch(() =>
                        warn("Could not remove queued message."),
                      )
                    }
                  >
                    Dismiss
                  </button>
                )}
              </div>
            </div>
          ))}
        </div>
      </div>
      <dialog
        ref={dialog}
        className="deleteDialog"
        aria-labelledby="delete-title"
        onCancel={(e) => {
          e.preventDefault();
          if (!deleting) selectMessage(undefined);
        }}
      >
        <h2 id="delete-title">Delete message?</h2>
        <button
          disabled={deleting || chosen?.sender !== me.uid || chosen?.deleted}
          onClick={() => remove("everyone")}
        >
          <Trash2 aria-hidden="true" />
          Delete for everyone
        </button>
        <button disabled={deleting} onClick={() => remove("me")}>
          <Trash2 aria-hidden="true" />
          Delete for me
        </button>
        {deleteError && <p role="alert">{deleteError}</p>}
        <button
          disabled={deleting}
          onClick={() => selectMessage(undefined)}
        >
          Cancel
        </button>
      </dialog>
      {g.restricted&&g.owner!==me.uid?<footer>Only the group owner can post messages.</footer>:<footer>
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
                .filter(([label]) => !g.direct || !["Location","Event","Expenses","Group gallery"].includes(label))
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
          {!draft.trim() && !file && <button type="button" className="idleSend" title="Type a message to send" disabled><Send size={18}/></button>}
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
      </footer>}
    </>
  );
}
