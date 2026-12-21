import { useState, useEffect, useRef, lazy, Suspense } from "react";
import {
  api,
  media,
  me,
  type Group,
  nativeMessage,
  startBackground,
} from "./api";
import { Phone, Video, Images, MapPin, Wallet } from "lucide-react";

export function Split({ group }: { group: Group }) {
  const [mode, set] = useState("equal");
  return (
    <>
      <select name="mode" value={mode} onChange={(e) => set(e.target.value)}>
        <option value="equal">Equal shares</option>
        <option value="amount">Exact amounts</option>
        <option value="percent">Percentages</option>
      </select>
      {mode !== "equal" &&
        group.members.map((m) => (
          <label key={m.uid}>
            {m.name} {mode === "amount" ? "₹" : "%"}
            <input type="number" name={m.uid} min="0" step="0.01" required />
          </label>
        ))}
    </>
  );
}
type Debt = {
  from: string;
  to: string;
  debtor: string;
  creditor: string;
  paise: number;
};
function Balances({ path }: { path: string }) {
  const [rows, set] = useState<Debt[]>([]);
  const load = () =>
    api<Debt[]>(path)
      .then(set)
      .catch((e) => alert(e.message));
  useEffect(() => {
    load();
  }, [path]);
  return (
    <>
      {!rows.length && <p>No outstanding balances</p>}
      {rows.map((d) => (
        <p key={d.from + d.to}>
          {d.debtor} owes {d.creditor} ₹{(d.paise / 100).toFixed(2)}
          {me.uid === d.to && (
            <button
              onClick={() => {
                if (confirm("Have you received this payment?"))
                  api(path, "POST", d)
                    .then(load)
                    .catch((e) => alert(e.message));
              }}
            >
              Confirm payment
            </button>
          )}
        </p>
      ))}
    </>
  );
}

export function Photo({ path }: { path: string }) {
  const [src, set] = useState("");
  useEffect(() => {
    let current = true,
      url = "";
    media(path + "?thumb=true")
      .then((blob) => {
        if (current) {
          url = URL.createObjectURL(blob);
          set(url);
        }
      })
      .catch(() => set(""));
    return () => {
      current = false;
      URL.revokeObjectURL(url);
    };
  }, [path]);
  async function download() {
    const link = document.createElement("a");
    link.href = URL.createObjectURL(await media(path));
    link.download = "CircleUp.jpg";
    link.click();
    setTimeout(() => URL.revokeObjectURL(link.href), 5000);
  }
  return (
    <button
      className="photo"
      title="Download photo"
      onClick={() => download().catch((e) => alert(e.message))}
    >
      {src ? <img src={src} alt="Shared photo" /> : "Photo"}
    </button>
  );
}
function Album({ id }: { id: string }) {
  const [items, set] = useState<string[]>([]);
  const [status, note] = useState("");
  const path = id + "/photos";
  function load() {
    api<string[]>("activity/" + path)
      .then(set)
      .catch((e) => note(e.message));
  }
  useEffect(load, [id]);
  return (
    <>
      <label>
        Add a JPEG or PNG
        <input
          aria-label="Upload photo"
          type="file"
          accept="image/png,image/jpeg"
          onChange={async (e) => {
            const file = e.target.files?.[0];
            if (!file) return;
            note("Uploading…");
            try {
              await media(path, file);
              load();
              note("Shared. Select a photo to download it.");
            } catch (e) {
              note(String(e));
            }
          }}
        />
      </label>
      <p>{status}</p>
      <div className="album">
        {items.map((key) => (
          <Photo key={key} path={path + "/" + key} />
        ))}
      </div>
    </>
  );
}

type Point = { lat: number; lng: number; until: number };
function MapView({ points }: { points: Record<string, Point> }) {
  const target = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!target.current || !Object.keys(points).length) return;
    let cancelled = false,
      dispose = () => {};
    import("maplibre-gl")
      .then(({ Map, Marker, LngLatBounds }) => {
        if (cancelled) return;
        const map = new Map({
          container: target.current!,
          style: {
            version: 8,
            sources: {
              osm: {
                type: "raster",
                tiles: ["https://tile.openstreetmap.org/{z}/{x}/{y}.png"],
                tileSize: 256,
                attribution: "© OpenStreetMap contributors",
              },
            },
            layers: [{ id: "osm", type: "raster", source: "osm" }],
          },
        });
        const bounds = new LngLatBounds();
        Object.entries(points).forEach(([name, p]) => {
          const el = document.createElement("strong");
          el.textContent = name;
          el.className = "marker";
          new Marker({ element: el }).setLngLat([p.lng, p.lat]).addTo(map);
          bounds.extend([p.lng, p.lat]);
        });
        map.fitBounds(bounds, { padding: 50, maxZoom: 15, duration: 0 });
        dispose = () => map.remove();
      })
      .catch(() => {});
    return () => {
      cancelled = true;
      dispose();
    };
  }, [JSON.stringify(points)]);
  return (
    <>
      {!!Object.keys(points).length && (
        <div ref={target} style={{ height: 260 }} />
      )}
    </>
  );
}
const CallRoom = lazy(() => import("./Room"));
type Call = { room: string; host: string; video: boolean; ends: string };
type Entry = { call: Call; token: string };
export function GroupTools({
  g,
  version,
  callButton,
}: {
  g: Group;
  version: number;
  callButton: React.RefObject<HTMLButtonElement | null>;
}) {
  const [tab, set] = useState("");
  const [sharing, share] = useState(0);
  const [points, locate] = useState<Record<string, Point>>({});
  const [call, ring] = useState<Call>();
  const [entry, join] = useState<Entry>();
  const [error, warn] = useState("");
  const base = "activity/" + g.id + "/";
  const rules = g.rules!;
  function refresh() {
    if (!rules.calls) {
      join(undefined);
      ring(undefined);
    }
    if (!rules.pins) {
      locate({});
      share(0);
    }
    if (rules.calls)
      api<Call>(base + "call")
        .then((c) => {
          ring(c);
          if (!c) join(undefined);
        })
        .catch(() => ring(undefined));
    if (rules.pins)
      api<typeof points>(base + "locations")
        .then(locate)
        .catch(() => locate({}));
  }
  useEffect(() => {
    refresh();
  }, [version, rules.calls, rules.pins]);
  useEffect(() => {
    if (!sharing || !rules.pins) return;
    if (
      window.ReactNativeWebView &&
      confirm(
        "Allow location updates in the background while this group stays open?",
      )
    ) {
      startBackground(g.id, sharing).catch(() => share(0));
    }
    let stopped = false,
      last = 0;
    let pending = Promise.resolve();
    const endShare = () => share(0);
    window.addEventListener("pagehide", endShare);
    const timer = setTimeout(() => share(0), Math.max(0, sharing - Date.now()));
    const watcher = navigator.geolocation.watchPosition(
      ({ coords }) => {
        if (stopped || Date.now() - last < 1000) return;
        last = Date.now();
        pending = pending
          .then(async () => {
            if (!stopped)
              await api(base + "locations", "PUT", {
                lat: coords.latitude,
                lng: coords.longitude,
                until: sharing,
              });
          })
          .catch((e) => {
            warn(e.message);
            share(0);
          });
      },
      () => {
        warn("Location unavailable");
        share(0);
      },
      { enableHighAccuracy: true, maximumAge: 1000 },
    );
    return () => {
      nativeMessage({ type: "stop" });
      window.removeEventListener("pagehide", endShare);
      stopped = true;
      clearTimeout(timer);
      navigator.geolocation.clearWatch(watcher);
      pending
        .then(() => api(base + "locations", "DELETE"))
        .then(refresh)
        .catch(() => {});
    };
  }, [sharing, rules.pins]);
  async function enter(video: boolean) {
    try {
      const e = await api<Entry>(base + "call?video=" + video, "POST");
      ring(e.call);
      join(e);
      set("");
    } catch (e) {
      warn(String(e));
    }
  }
  async function leave() {
    join(undefined);
    if (call?.host === me.uid)
      await api(base + "call", "DELETE").catch((e) => warn(e.message));
    refresh();
  }
  return (
    <div className="tools">
      {rules.photos && (
        <button onClick={() => set("Album")}>
          <Images />
          Album
        </button>
      )}
      {rules.expenses && (
        <button onClick={() => set("Balances")}>
          <Wallet />
          Balances
        </button>
      )}
      {rules.pins && (
        <button onClick={() => set("Live map")}>
          <MapPin />
          Live map ({Object.keys(points).length})
        </button>
      )}
      {!!sharing && <button onClick={() => share(0)}>Stop sharing</button>}
      {rules.calls && !call && (
        <>
          <button
            ref={callButton}
            title="Audio call"
            onClick={() => enter(false)}
          >
            <Phone />
          </button>
          <button title="Video call" onClick={() => enter(true)}>
            <Video />
          </button>
        </>
      )}
      {rules.calls && call && !entry && (
        <button
          ref={callButton}
          className="primary"
          onClick={() => enter(call.video)}
        >
          Join {call.video ? "video" : "audio"} call
        </button>
      )}
      {error && <button onClick={() => warn("")}>{error} ×</button>}
      {entry && rules.calls && (
        <Suspense fallback={<button onClick={leave}>Cancel</button>}>
          <CallRoom
            token={entry.token}
            video={entry.call.video}
            leave={leave}
          />
        </Suspense>
      )}
      {tab && (
        <div className="overlay">
          <section>
            <header>
              <h2>{tab}</h2>
              <button onClick={() => set("")}>Close</button>
            </header>
            {tab === "Album" ? (
              <Album id={g.id} />
            ) : tab === "Balances" ? (
              <Balances path={base + "balances"} />
            ) : (
              <>
                <p>
                  Shares while this group is open. Map tiles come from
                  OpenStreetMap.
                </p>
                {sharing ? (
                  <button onClick={() => share(0)}>Stop sharing</button>
                ) : (
                  [15, 60, 480].map((n) => (
                    <button
                      key={n}
                      onClick={() => share(Date.now() + n * 60000)}
                    >
                      {n} min
                    </button>
                  ))
                )}
                {Object.entries(points).map(([name, p]) => (
                  <p key={name}>
                    {name} · {p.lat.toFixed(5)}, {p.lng.toFixed(5)} · until{" "}
                    {new Date(p.until).toLocaleTimeString()}
                  </p>
                ))}
                <MapView points={points} />
              </>
            )}
          </section>
        </div>
      )}
    </div>
  );
}
