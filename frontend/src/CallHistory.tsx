import { useEffect, useState } from "react";
import {
  Phone,
  Video,
  ArrowDownLeft,
  ArrowUpRight,
  UserRound,
  Users,
} from "lucide-react";
import { api, type Group } from "./api";
import type { Call, Kind } from "./Features";

type Recent = Call & { outgoing: boolean; joined: boolean };
const recent = (id: string) => api<Recent[]>("calls/rooms/" + id + "/recent");
const name = (c: Call) => (c.type === "VIDEO" ? "Video call" : "Voice call");
function missed(c: Recent) {
  return c.endedAt && !c.outgoing && !c.joined && c.outcome !== "DECLINED";
}
function outcome(c: Recent) {
  if (!c.endedAt) return "In progress";
  if (c.outcome === "DECLINED") return "Declined";
  if (missed(c)) return "Missed call";
  if (!c.answeredAt) return "No answer";
  const seconds = Math.max(
    0,
    Math.floor((Date.parse(c.endedAt) - Date.parse(c.answeredAt)) / 1000),
  );
  return (
    "Call ended · " +
    Math.floor(seconds / 60) +
    ":" +
    String(seconds % 60).padStart(2, "0")
  );
}
function CallIcon({ call: c }: { call: Recent }) {
  const Icon = c.type === "VIDEO" ? Video : Phone;
  const Direction = c.outgoing ? ArrowUpRight : ArrowDownLeft;
  return (
    <span className="callGlyph">
      <Icon size={19} />
      <Direction size={13} />
    </span>
  );
}
export function CallCard({ call: c }: { call: Recent }) {
  return (
    <div
      className={c.outgoing ? "bubble mine callRecord" : "bubble callRecord"}
    >
      <div className="callSummary">
        <CallIcon call={c} />
        <div>
          <strong>{name(c)}</strong>
          <div className={missed(c) ? "missedCall" : ""}>{outcome(c)}</div>
        </div>
      </div>
      <time dateTime={c.endedAt}>
        {new Date(c.endedAt!).toLocaleTimeString([], {
          hour: "2-digit",
          minute: "2-digit",
        })}
      </time>
    </div>
  );
}
export function useChatCalls(
  id: string,
  feed: React.RefObject<HTMLDivElement | null>,
) {
  const [calls, set] = useState<Recent[]>([]);
  useEffect(() => {
    let stopped = false,
      seq = 0;
    async function refresh() {
      if (document.hidden) return;
      const n = ++seq;
      try {
        const rows = (await recent(id)).filter((c) => c.endedAt);
        if (stopped || n !== seq) return;
        const box = feed.current;
        const pinned =
          box && box.scrollHeight - box.clientHeight - box.scrollTop < 90;
        set((old) =>
          old.length === rows.length && old.every((c, i) => c.id === rows[i].id)
            ? old
            : rows,
        );
        if (pinned)
          requestAnimationFrame(() => (box.scrollTop = box.scrollHeight));
      } catch {
        /* Keep the last available history during reconnect. */
      }
    }
    void refresh();
    const timer = setInterval(refresh, 15000);
    document.addEventListener("visibilitychange", refresh);
    window.addEventListener("calls-changed", refresh);
    return () => {
      stopped = true;
      clearInterval(timer);
      document.removeEventListener("visibilitychange", refresh);
      window.removeEventListener("calls-changed", refresh);
    };
  }, [id]);
  return calls;
}

export function CallHistory({
  groups,
  stars,
  dial,
  chat,
}: {
  groups: Group[];
  stars: string[];
  dial: (g: Group, type: Kind, c?: Call) => void;
  chat: (id: string) => void;
}) {
  const [query, search] = useState("");
  const [rows, set] = useState<{ id: string; call: Recent }[]>([]);
  const [loading, busy] = useState(true);
  const [failed, error] = useState(false);
  const ids = groups
    .map((g) => g.id)
    .sort()
    .join(",");
  useEffect(() => {
    let stopped = false,
      timer: number;
    async function load() {
      const queue = ids ? ids.split(",") : [];
      const result: typeof rows = [];
      let failure = false;
      async function worker() {
        while (queue.length && !stopped) {
          const id = queue.shift()!;
          try {
            for (const call of await recent(id)) result.push({ id, call });
          } catch {
            failure = true;
          }
        }
      }
      await Promise.all(Array.from({ length: 4 }, worker));
      if (stopped) return;
      set(
        result.sort(
          (a, b) => Date.parse(b.call.startedAt) - Date.parse(a.call.startedAt),
        ),
      );
      error(failure);
      busy(false);
      timer = window.setTimeout(load, 30000);
    }
    void load();
    return () => {
      stopped = true;
      clearTimeout(timer);
    };
  }, [ids]);
  const matches = groups.filter((g) =>
    g.name.toLowerCase().includes(query.trim().toLowerCase()),
  );
  const byId = new Map(matches.map((g) => [g.id, g]));
  const visible = rows.filter((r) => byId.has(r.id));
  const favourites = matches.filter((g) => stars.includes(g.id));
  function avatar(g: Group) {
    return (
      <span className="callAvatar">
        {g.icon ? (
          <img src={g.icon} alt="" />
        ) : g.direct ? (
          <UserRound />
        ) : (
          <Users />
        )}
      </span>
    );
  }
  return (
    <div className="recentCalls">
      <input
        type="search"
        placeholder="Search conversations"
        aria-label="Search conversations"
        value={query}
        onChange={(e) => search(e.target.value)}
      />
      {favourites.length > 0 && (
        <>
          <h3>Favourites</h3>
          {favourites.map((g) => (
            <div className="recentRow" key={g.id}>
              {avatar(g)}
              <strong>{g.name}</strong>
              <button
                aria-label={"Video call " + g.name}
                onClick={() => dial(g, "VIDEO")}
              >
                <Video />
              </button>
              <button
                aria-label={"Voice call " + g.name}
                onClick={() => dial(g, "AUDIO")}
              >
                <Phone />
              </button>
            </div>
          ))}
        </>
      )}
      <h3>Recent</h3>
      {failed && <p role="alert">Some call records could not be loaded.</p>}
      {loading ? (
        <p>Loading calls…</p>
      ) : (
        !visible.length && <p>No recent calls.</p>
      )}
      {visible.map(({ id, call: c }) => {
        const g = byId.get(id)!;
        const date = new Date(c.startedAt);
        return (
          <div key={c.id} className="recentRow">
            {avatar(g)}
            <button className="callDetails" onClick={() => chat(id)}>
              <strong>{g.name}</strong>
              <small className={missed(c) ? "missedCall" : ""}>
                <CallIcon call={c} />
                {missed(c)
                  ? "Missed"
                  : c.outgoing
                    ? "Outgoing"
                    : "Incoming"} · {name(c)}
              </small>
              {!missed(c) && <small>{outcome(c)}</small>}
            </button>
            <time title={date.toLocaleString()}>
              {date.toDateString() === new Date().toDateString()
                ? date.toLocaleTimeString([], {
                    hour: "2-digit",
                    minute: "2-digit",
                  })
                : date.toLocaleDateString([], {
                    month: "short",
                    day: "numeric",
                  })}
            </time>
            {!c.endedAt && (
              <button onClick={() => dial(g, c.type, c)}>Join</button>
            )}
          </div>
        );
      })}
    </div>
  );
}
