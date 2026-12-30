import { useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import {
  Phone,
  Video,
  ChevronDown,
  UserCheck,
  CalendarDays,
  Link2,
  X,
  Send,
  Copy,
} from "lucide-react";
import { api, me, type Group } from "./api";
import { sendOrQueue } from "./outbox";
import { invitationUrl, readInvitation } from "./invitations";
import type { Kind } from "./Features";
import "./calls.css";

export type MeetingLink = {
  id: string;
  room: string;
  type: Kind;
  startsAt?: string;
  expiresAt: string;
  callId?: string;
};
type Mode = "Select people" | "Send call link" | "Schedule call";
export function callUrl(id: string, live = false) {
  return invitationUrl(live ? "call" : "meeting", id);
}
export function parseLink(value: string) {
  const link = readInvitation(value);
  if (link && link.kind !== "join")
    return { id: link.id, live: link.kind === "call" };
}

export function CallMessage({
  body,
  visit,
}: {
  body: string;
  visit: (url: string) => void;
}) {
  const rows = body.split("\n");
  const link = readInvitation(rows.at(-1)!);
  if (!link)
    return <span style={{ whiteSpace: "pre-wrap" }}>{body}</span>;
  const url = invitationUrl(link.kind, link.id);
  if (link.kind === "join")
    return (
      <span style={{ whiteSpace: "pre-wrap" }}>
        {rows.length > 1 && rows.slice(0, -1).join("\n") + "\n"}
        <a href={url}>Open group invitation</a>
      </span>
    );
  return (
    <div className="callMessage">
      <strong>
        <Phone size={17} />
        {rows.slice(0, -1).join(" ") || "Call invitation"}
      </strong>
      <a
        href={url}
        onClick={(e) => {
          e.preventDefault();
          visit(url);
        }}
      >
        Open call link
      </a>
    </div>
  );
}

export function CallMenu({
  group,
  start,
  show,
  ready,
}: {
  group: Group;
  start: (type: Kind, ids?: string[]) => void;
  show: (message: string) => void;
  ready: boolean;
}) {
  const [expanded, toggle] = useState(false);
  const [mode, open] = useState<Mode>();
  const [picked, pick] = useState<string[]>([]);
  const [type, kind] = useState<Kind>("AUDIO");
  const [when, schedule] = useState("");
  const [link, setLink] = useState("");
  const [error, fail] = useState("");
  const [working, lock] = useState(false);
  const menu = useRef<HTMLDivElement>(null);
  const others = group.members.filter((m) => m.uid !== me.uid);
  useEffect(() => {
    const outside = (e: PointerEvent) => {
      if (!menu.current?.contains(e.target as Node)) toggle(false);
    };
    const escape = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        toggle(false);
        if (!working) open(undefined);
      }
    };
    document.addEventListener("pointerdown", outside);
    document.addEventListener("keydown", escape);
    return () => {
      document.removeEventListener("pointerdown", outside);
      document.removeEventListener("keydown", escape);
    };
  }, [working]);
  function choose(next: Mode) {
    toggle(false);
    open(next);
    pick([]);
    kind("AUDIO");
    schedule("");
    setLink("");
    fail("");
  }
  function dial(type: Kind, ids?: string[]) {
    toggle(false);
    open(undefined);
    start(type, ids);
  }
  const scheduled = mode === "Schedule call";
  const selecting = mode === "Select people";
  async function share(send: boolean) {
    if (working) return;
    fail("");
    lock(true);
    try {
      const at = scheduled ? new Date(when) : undefined;
      if (
        at &&
        (!Number.isFinite(at.getTime()) ||
          at.getTime() <= Date.now() ||
          at.getTime() > Date.now() + 31536000000)
      )
        throw Error("Choose a future time within one year.");
      const description =
        (type === "VIDEO" ? "Video" : "Voice") +
        " call" +
        (at
          ? " · " +
            at.toLocaleString(undefined, {
              dateStyle: "medium",
              timeStyle: "short",
            }) +
            " " +
            Intl.DateTimeFormat().resolvedOptions().timeZone
          : "");
      let url = link;
      if (!url) {
        const created = await api<MeetingLink>(
          "calls/rooms/" + group.id + "/links",
          "POST",
          { type, startsAt: at?.toISOString(), allowGuests: !group.direct },
        );
        url = callUrl(created.id);
        if (at && !group.direct) {
          await api("events/" + group.id, "POST", {
            title: type === "VIDEO" ? "Video call" : "Voice call",
            venue: url,
            startsAt: at.toISOString(),
            endsAt: new Date(at.getTime() + 3600000).toISOString(),
            capacity: Math.min(15, group.members.length),
            reminderMinutes: 1,
          });
        }
        setLink(url);
      }
      if (send) {
        await sendOrQueue(group, description + "\n" + url);
        open(undefined);
        show(
          scheduled
            ? "Call scheduled and invitation queued"
            : "Call invitation queued",
        );
      } else {
        await navigator.clipboard.writeText(url);
        show("Call link copied");
      }
    } catch (e) {
      fail((e as Error).message);
    } finally {
      lock(false);
    }
  }
  return (
    <div ref={menu} className="callLauncher">
      <button
        type="button"
        title="Call options"
        aria-label="Call options"
        aria-expanded={expanded}
        onClick={() => toggle(!expanded)}
      >
        <Video />
        <ChevronDown size={14} />
      </button>
      {expanded && (
        <div className="callDropdown">
          <button title="Voice call" onClick={() => dial("AUDIO")}>
            <Phone />
            Voice call
          </button>
          <button title="Video call" onClick={() => dial("VIDEO")}>
            <Video />
            Video call
          </button>
          <hr />
          {!group.direct && (
            <button onClick={() => choose("Select people")}>
              <UserCheck />
              Select people
            </button>
          )}
          <button onClick={() => choose("Send call link")}>
            <Link2 />
            Send call link
          </button>
          <button onClick={() => choose("Schedule call")}>
            <CalendarDays />
            Schedule call
          </button>
        </div>
      )}
      {mode &&
        createPortal(
          <div className="featureBackdrop">
            <section
              className="callSetup"
              role="dialog"
              aria-modal="true"
              aria-label={mode}
            >
              <button
                className="closeFeature"
                disabled={working}
                aria-label="Close"
                onClick={() => open(undefined)}
              >
                <X />
              </button>
              <h2>{mode}</h2>
              <p>{group.name}</p>
              {selecting ? (
                <>
                  <div className="callChoices">
                    {others.map((m) => (
                      <label key={m.uid}>
                        <input
                          type="checkbox"
                          checked={picked.includes(m.uid)}
                          disabled={
                            picked.length >= 14 && !picked.includes(m.uid)
                          }
                          onChange={(e) =>
                            pick(
                              e.target.checked
                                ? [...picked, m.uid]
                                : picked.filter((id) => id !== m.uid),
                            )
                          }
                        />
                        {m.name}
                      </label>
                    ))}
                  </div>
                  <small>
                    {picked.length} of 14 selected · Only selected members can
                    join.
                  </small>
                  <button
                    disabled={!picked.length}
                    onClick={() => dial("AUDIO", picked)}
                  >
                    <Phone />
                    Voice call
                  </button>
                  <button
                    disabled={!picked.length}
                    onClick={() => dial("VIDEO", picked)}
                  >
                    <Video />
                    Video call
                  </button>
                </>
              ) : (
                <>
                  <div className="kindSwitch">
                    {(["AUDIO", "VIDEO"] as const).map((t) => (
                      <button
                        key={t}
                        aria-pressed={t === type}
                        disabled={working || !!link}
                        onClick={() => kind(t)}
                      >
                        {t === "AUDIO" ? <Phone /> : <Video />}
                        {t === "AUDIO" ? "Voice" : "Video"}
                      </button>
                    ))}
                  </div>
                  {scheduled && (
                    <label>
                      Starts in your local time
                      <input
                        type="datetime-local"
                        disabled={working || !!link}
                        value={when}
                        onChange={(e) => schedule(e.target.value)}
                      />
                    </label>
                  )}
                  <small>
                    {!group.direct
                      ? "Anyone with this link can sign in and join the call. The group chat stays private."
                      : "Only members of this chat can join."}{" "}
                    {scheduled
                      ? "Available for one hour from the scheduled start. " +
                        (!group.direct
                          ? "You and members marked Going get a reminder one minute before the call."
                          : "Both of you get a reminder one minute before the call.")
                      : "Valid for 24 hours or until the call ends."}{" "}
                    The first person to join rings the chat.
                  </small>
                  {link && (
                    <input
                      aria-label="Call link"
                      readOnly
                      onFocus={(e) => e.target.select()}
                      value={link}
                    />
                  )}
                  <button
                    disabled={working || !ready}
                    onClick={() => void share(true)}
                  >
                    <Send />
                    {scheduled ? "Schedule and send" : "Send to chat"}
                  </button>
                  {!scheduled && (
                    <button
                      disabled={working}
                      onClick={() => void share(false)}
                    >
                      <Copy />
                      Copy link
                    </button>
                  )}
                  {!ready && (
                    <small>Unlock encrypted chat to send invitations.</small>
                  )}
                </>
              )}
              {error && <p role="alert">{error}</p>}
            </section>
          </div>,
          document.body,
        )}
    </div>
  );
}
