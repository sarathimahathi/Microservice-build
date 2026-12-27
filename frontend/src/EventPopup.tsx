import { useEffect, useRef, useState, type FormEvent } from "react";
import {
  Bell,
  Check,
  ChevronRight,
  History,
  Plus,
  RefreshCw,
  X,
} from "lucide-react";
import { api, me, type Group } from "./api";
import "./events.css";

type Meeting = {
  id: string;
  title: string;
  venue?: string;
  description?: string;
  startsAt: string;
  endsAt: string;
  organizer: string;
  capacity: number;
  going: number;
  waiting: number;
  deadline?: string;
  status: string;
  cancellationReason?: string;
  reminders: number[];
  seriesId?: string;
  frequency?: string;
};
const answers = {
  GOING: "Going",
  MAYBE: "Maybe",
  NOT_GOING: "Not going",
  WAITLISTED: "Waitlisted",
};
type Answer = keyof typeof answers;
type Participant = { userId: string; response: Answer };
type Reminder = {
  dueAt: string;
  queuedAt?: string;
  suppressedAt?: string;
  publishedAt?: string;
  lastError?: string;
};
type Change = {
  actor: string;
  action: string;
  changedAt: string;
  snapshot: string;
};
type Details = {
  event: Meeting;
  people: Participant[];
  reminders: Reminder[];
  history: Change[];
};
type Screen = "list" | "new" | "details" | "edit" | "cancel";
const zone = Intl.DateTimeFormat().resolvedOptions().timeZone;
const date = (value: string) =>
  new Date(value).toLocaleString(undefined, {
    dateStyle: "medium",
    timeStyle: "short",
  });
function local(value: string | number) {
  const d = new Date(value);
  return new Date(d.getTime() - d.getTimezoneOffset() * 60000)
    .toISOString()
    .slice(0, 16);
}

function EventFields({ event }: { event?: Meeting }) {
  const [repeat, setRepeat] = useState("");
  const [start, setStart] = useState(() =>
    local(event?.startsAt ?? Date.now() + 86400000),
  );
  const [end, setEnd] = useState(() =>
    local(event?.endsAt ?? Date.now() + 90000000),
  );
  return (
    <>
      {event?.seriesId && <p>Changes apply to this occurrence only.</p>}
      <label>
        Title
        <input
          name="title"
          maxLength={150}
          required
          defaultValue={event?.title}
        />
      </label>
      <label>
        Venue
        <input name="venue" maxLength={300} defaultValue={event?.venue} />
      </label>
      <label>
        Description
        <textarea
          rows={2}
          name="description"
          maxLength={3000}
          defaultValue={event?.description}
        />
      </label>
      <div className="evPair">
        <label>
          Starts
          <input
            type="datetime-local"
            required
            name="startsAt"
            value={start}
            onChange={(e) => {
              const next = e.target.value;
              const duration = Date.parse(end) - Date.parse(start);
              if (next)
                setEnd(
                  local(Date.parse(next) + (duration > 0 ? duration : 3600000)),
                );
              setStart(next);
            }}
          />
        </label>
        <label>
          Ends
          <input
            type="datetime-local"
            required
            name="endsAt"
            value={end}
            onChange={(e) => setEnd(e.target.value)}
          />
        </label>
      </div>
      <div className="evPair">
        <label>
          RSVP deadline (optional)
          <input
            type="datetime-local"
            name="deadline"
            defaultValue={event?.deadline ? local(event.deadline) : ""}
          />
        </label>
        <label>
          Seats including host
          <input
            type="number"
            required
            min={Math.max(1, event?.going ?? 1)}
            max={100000}
            name="capacity"
            defaultValue={event?.capacity ?? 10}
          />
        </label>
      </div>
      <label>
        Reminders · minutes before start
        <input
          name="reminders"
          defaultValue={event ? event.reminders.join(", ") : "60, 15"}
        />
        Up to 10 offsets, separated by commas. Clear for none.
      </label>
      {!event && (
        <div className="evPair">
          <label>
            Repeat
            <select
              name="frequency"
              value={repeat}
              onChange={(e) => setRepeat(e.target.value)}
            >
              <option value="">Once</option>
              <option value="DAILY">Daily</option>
              <option value="WEEKLY">Weekly</option>
              <option value="MONTHLY">Monthly</option>
            </select>
          </label>
          {repeat && (
            <label>
              Total events
              <input
                type="number"
                min={2}
                max={52}
                name="occurrences"
                required
                defaultValue={4}
              />
            </label>
          )}
        </div>
      )}
    </>
  );
}

function payload(data: FormData) {
  const field = (key: string) => String(data.get(key) ?? "").trim();
  const startsAt = new Date(field("startsAt")),
    endsAt = new Date(field("endsAt"));
  const deadline = field("deadline") ? new Date(field("deadline")) : null;
  const reminders = field("reminders")
    ? field("reminders").split(",").map(Number)
    : [];
  if (!field("title")) throw Error("Enter a title.");
  if (startsAt.getTime() <= Date.now())
    throw Error("Choose a future start time.");
  if (endsAt <= startsAt) throw Error("Choose an end time after the start.");
  if (deadline && deadline > startsAt)
    throw Error("Set the RSVP deadline at or before the start.");
  if (
    reminders.length > 10 ||
    reminders.some((n) => !Number.isInteger(n) || n < 1 || n > 43200)
  )
    throw Error("Enter up to 10 reminder times from 1 to 43,200 minutes.");
  return {
    title: field("title"),
    venue: field("venue"),
    description: field("description"),
    startsAt,
    endsAt,
    deadline,
    capacity: Number(field("capacity")),
    reminders,
    timeZone: zone,
    frequency: field("frequency") || null,
    occurrences: Number(field("occurrences")) || 1,
  };
}

function Revision({ change, name }: { change: Change; name: string }) {
  const snapshot = JSON.parse(change.snapshot);
  return (
    <details>
      <summary>
        {change.action} by {name} · {date(change.changedAt)}
      </summary>
      <p>
        {snapshot.title} · {snapshot.capacity} seats
      </p>
      <p>
        {date(snapshot.starts_at)} – {date(snapshot.ends_at)}
      </p>
      <p>{snapshot.venue}</p>
      <p>{snapshot.description}</p>
      {snapshot.deadline && <p>RSVP by {date(snapshot.deadline)}</p>}
      {snapshot.reminders?.map((at: string) => (
        <p key={at}>Reminder · {date(at)}</p>
      ))}
      {snapshot.cancellation_reason && <p>{snapshot.cancellation_reason}</p>}
    </details>
  );
}

export function EventPopup({
  group,
  create,
  suspended,
  close,
}: {
  group: Group;
  create: boolean;
  suspended: boolean;
  close: () => void;
}) {
  const dialog = useRef<HTMLDialogElement>(null);
  const [screen, setScreen] = useState<Screen>(create ? "new" : "list");
  const [page, setPage] = useState(0);
  const [items, setItems] = useState<Meeting[]>();
  const [id, select] = useState("");
  const [details, setDetails] = useState<Details>();
  const [busy, saving] = useState(false);
  const [actionError, warn] = useState("");
  const [loadError, setLoadError] = useState("");
  const error = actionError || loadError;
  const [fromList, setFromList] = useState(!create);
  const [revision, reload] = useState(0);
  const path = "events/" + group.id;
  const item = path + "/" + id;
  const name = (uid: string) =>
    group.members.find((m) => m.uid === uid)?.name ??
    (uid === me.uid ? me.name : "Former member");
  const event = details?.event;
  const refresh = () => reload((n) => n + 1);
  function go(next: Screen) {
    warn("");
    setLoadError("");
    setScreen(next);
    if (next === "list") setFromList(true);
    if (next === "list") setItems(undefined);
  }
  useEffect(() => {
    if (error)
      dialog.current
        ?.querySelector('[role="alert"]')
        ?.scrollIntoView({ block: "nearest" });
  }, [error]);

  function view(selected: string) {
    select(selected);
    setDetails(undefined);
    go("details");
    refresh();
  }
  useEffect(() => {
    const node = dialog.current!;
    if (!suspended) node.showModal();
    return () => node.close();
  }, [suspended]);
  useEffect(() => {
    dialog.current!.scrollTop = 0;
    dialog
      .current!.querySelector<HTMLElement>("input,textarea,h2")
      ?.focus({ preventScroll: true });
  }, [screen, id]);
  useEffect(() => {
    if (busy || suspended || (screen !== "list" && screen !== "details"))
      return;
    let stopped = false,
      timer: number;
    async function read() {
      try {
        if (screen === "list") {
          const data = await api<Meeting[]>(path + "?page=" + page);
          if (!stopped) setItems(data);
        } else {
          const [event, people, reminders, history] = await Promise.all([
            api<Meeting>(item),
            api<Participant[]>(item + "/participants"),
            api<Reminder[]>(item + "/reminders"),
            api<Change[]>(item + "/history"),
          ]);
          if (!stopped) setDetails({ event, people, reminders, history });
        }
        if (!stopped) setLoadError("");
      } catch (e) {
        if (!stopped) setLoadError((e as Error).message);
      }
      if (!stopped) timer = window.setTimeout(read, 7000);
    }
    void read();
    return () => {
      stopped = true;
      clearTimeout(timer);
    };
  }, [path, item, page, screen, revision, busy, suspended]);
  async function save(data?: FormData, response?: Answer) {
    if (busy) return;
    saving(true);
    warn("");
    try {
      const result = response
        ? await api<Meeting>(item + "/rsvp", "PUT", { response })
        : screen === "cancel"
          ? await api<Meeting>(item + "/cancel", "POST", {
              reason: data!.get("reason"),
            })
          : await api<Meeting>(
              screen === "new" ? path : item,
              screen === "new" ? "POST" : "PUT",
              payload(data!),
            );
      view(result.id);
    } catch (e) {
      warn(
        (e as { status?: number }).status === 409
          ? "The event changed or is closed. Check the latest details."
          : (e as Error).message,
      );
    } finally {
      saving(false);
    }
  }
  function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    void save(new FormData(e.currentTarget));
  }
  const mine = details?.people.find((p) => p.userId === me.uid)?.response;
  const full = event && event.going >= event.capacity && mine !== "GOING";
  const upcoming =
    event?.status === "UPCOMING" && Date.parse(event.startsAt) > Date.now();
  const closed =
    !upcoming ||
    !!(event?.deadline && Date.parse(event.deadline) <= Date.now());
  // Close the controls at the deadline even between server refreshes.
  useEffect(() => {
    if (screen !== "details" || !event || closed) return;
    const remaining = Date.parse(event.deadline || event.startsAt) - Date.now();
    if (remaining > 2147483647) return;
    const timer = window.setTimeout(
      () => reload((n) => n + 1),
      Math.max(0, remaining),
    );
    return () => clearTimeout(timer);
  }, [screen, event, closed]);
  const editing = screen === "edit" || screen === "cancel";
  const heading =
    screen === "new"
      ? "New event"
      : screen === "edit"
        ? "Edit event"
        : screen === "cancel"
          ? "Cancel this event?"
          : screen === "list"
            ? "Events"
            : (event?.title ?? "Event details");
  return (
    <dialog
      className="eventPopup"
      ref={dialog}
      aria-labelledby="event-title"
      onCancel={(e) => {
        e.preventDefault();
        if (!busy) close();
      }}
    >
      <button
        type="button"
        className="evClose"
        aria-label="Close"
        disabled={busy}
        onClick={close}
      >
        <X size={17} />
      </button>
      <div className="evMeta">
        {screen === "list"
          ? group.name
          : screen === "details" && event
            ? event.status + " · " + name(event.organizer)
            : zone}
      </div>
      <h2 id="event-title" tabIndex={-1}>
        {heading}
      </h2>
      {screen === "list" ? (
        <>
          <button className="evPrimary" onClick={() => go("new")}>
            <Plus size={17} />
            New event
          </button>
          {!items && !error && <p>Loading events…</p>}
          {items?.length === 0 && (
            <p>{page ? "No more events." : "No events yet."}</p>
          )}
          {items?.map((e) => (
            <button className="evItem" key={e.id} onClick={() => view(e.id)}>
              <span>
                <strong>{e.title}</strong>
                <small>
                  {date(e.startsAt)} · {e.status.toLowerCase()} · {e.going}/
                  {e.capacity} going
                </small>
              </span>
              <ChevronRight size={17} />
            </button>
          ))}
          <div className="evActions">
            {page > 0 && (
              <button
                onClick={() => {
                  setItems(undefined);
                  setPage(page - 1);
                }}
              >
                Previous
              </button>
            )}
            {items?.length === 50 && (
              <button
                onClick={() => {
                  setItems(undefined);
                  setPage(page + 1);
                }}
              >
                Next
              </button>
            )}
          </div>
        </>
      ) : screen !== "details" ? (
        <form key={screen} onSubmit={submit}>
          {screen === "cancel" ? (
            <label>
              Reason
              <textarea required name="reason" maxLength={500} />
            </label>
          ) : (
            <EventFields event={editing ? event : undefined} />
          )}
          <div className="evActions">
            <button
              className={screen === "cancel" ? "evDanger" : "evPrimary"}
              disabled={busy}
            >
              {screen === "cancel" ? "Confirm cancellation" : "Save"}
            </button>
            <button
              type="button"
              disabled={busy}
              onClick={() =>
                editing ? go("details") : fromList ? go("list") : close()
              }
            >
              Close
            </button>
          </div>
        </form>
      ) : (
        <>
          {details && event ? (
            <>
              <p>
                {date(event.startsAt)} – {date(event.endsAt)}
              </p>
              {event.venue && <p>{event.venue}</p>}
              {event.description && <p>{event.description}</p>}
              {event.cancellationReason && (
                <p>Cancelled · {event.cancellationReason}</p>
              )}
              <h3>Your RSVP</h3>
              {closed ? (
                <p>RSVPs closed</p>
              ) : (
                event.deadline && <p>Closes {date(event.deadline)}</p>
              )}
              <div className="evActions">
                {(
                  [
                    full ? "WAITLISTED" : "GOING",
                    "MAYBE",
                    "NOT_GOING",
                  ] as Answer[]
                ).map((answer) => (
                  <button
                    key={answer}
                    disabled={busy || closed}
                    aria-pressed={mine === answer}
                    onClick={() => void save(undefined, answer)}
                  >
                    {mine === answer && <Check size={16} />}
                    {answer === "WAITLISTED" && mine !== answer
                      ? "Join waitlist"
                      : answers[answer]}
                  </button>
                ))}
              </div>
              {event.organizer === me.uid && upcoming && (
                <div className="evActions">
                  <button disabled={busy} onClick={() => go("edit")}>
                    Edit event
                  </button>
                  <button
                    disabled={busy}
                    className="evDanger"
                    onClick={() => go("cancel")}
                  >
                    Cancel event
                  </button>
                </div>
              )}
              <h3>
                Responses · {event.going}/{event.capacity} going
                {event.waiting > 0 ? " · " + event.waiting + " waiting" : ""}
              </h3>
              {details.people.map((p) => (
                <div key={p.userId} className="evLine">
                  <span>{name(p.userId)}</span>
                  <strong>{answers[p.response]}</strong>
                </div>
              ))}
              <h3>
                <Bell size={17} />
                Reminders
              </h3>
              {!details.reminders.length && <p>No reminders scheduled.</p>}
              {details.reminders.map((r) => (
                <div className="evLine" key={r.dueAt}>
                  <span>{date(r.dueAt)}</span>
                  <strong>
                    {r.suppressedAt
                      ? "Suppressed"
                      : r.publishedAt
                        ? "Published"
                        : r.lastError
                          ? "Retrying"
                          : r.queuedAt
                            ? "Queued"
                            : "Scheduled"}
                  </strong>
                </div>
              ))}
              <h3>
                <History size={17} />
                History
              </h3>
              {details.history.map((c) => (
                <Revision key={c.changedAt} change={c} name={name(c.actor)} />
              ))}
            </>
          ) : (
            !error && <p>Loading event…</p>
          )}
          <div className="evActions">
            <button disabled={busy} onClick={() => go("list")}>
              All events
            </button>
            <button
              disabled={busy}
              onClick={() => {
                warn("");
                refresh();
              }}
            >
              <RefreshCw size={15} />
              Refresh
            </button>
          </div>
        </>
      )}
      {error && <p role="alert">{error}</p>}
    </dialog>
  );
}
