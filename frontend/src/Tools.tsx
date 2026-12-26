import { useEffect, useState, useRef } from "react";
import { MapPin } from "lucide-react";
import mapWorker from "maplibre-gl/dist/maplibre-gl-worker.mjs?worker&url";
import { api, nativeMessage, startBackground, type Group } from "./api";
type Point = { lat: number; lng: number; until: number };
function MapView({ points }: { points: Record<string, Point> }) {
  const target = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!target.current || !Object.keys(points).length) return;
    let cancelled = false,
      dispose = () => {};
    import("maplibre-gl")
      .then(({ Map, Marker, LngLatBounds, setWorkerUrl }) => {
        if (cancelled) return;
        setWorkerUrl(mapWorker);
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
export function GroupTools({
  g,
  open,
  setOpen,
}: {
  g: Group;
  open: boolean;
  setOpen: (open: boolean) => void;
}) {
  const [sharing, share] = useState(0);
  const [points, locate] = useState<Record<string, Point>>({});
  const [error, warn] = useState("");
  const path = "location/" + g.id;
  function refresh() {
    api<typeof points>(path)
      .then(locate)
      .catch((e) => {
        locate({});
        warn(e.message);
      });
  }
  useEffect(() => {
    let disposed = false;
    let socket: WebSocket | undefined;
    let retry: number;
    function reconnect() {
      if (!disposed) retry = window.setTimeout(connect, 5000);
    }
    async function connect() {
      try {
        const { ticket } = await api<{ ticket: string }>(
          path + "/ticket",
          "POST",
        );
        if (disposed) return;
        const protocol = location.protocol === "https:" ? "wss:" : "ws:";
        socket = new WebSocket(
          protocol + "//" + location.host + "/ws/location",
          ["circle", ticket],
        );
        socket.onopen = refresh;
        socket.onmessage = refresh;
        socket.onclose = reconnect;
      } catch {
        reconnect();
      }
    }
    refresh();
    connect();
    const timer = setInterval(refresh, 10000);
    return () => {
      disposed = true;
      clearTimeout(retry);
      clearInterval(timer);
      socket?.close();
    };
  }, [path]);
  useEffect(() => {
    if (!sharing) return;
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
              await api(path, "PUT", {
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
        .then(() => api(path, "DELETE"))
        .then(refresh)
        .catch(() => {});
    };
  }, [sharing, path]);
  return (
    <>
      <div className="mapStatus">
        {(!!sharing || !!Object.keys(points).length) && (
          <button onClick={() => setOpen(true)}>
            <MapPin size={15} />
            Live map ({Object.keys(points).length})
          </button>
        )}
        {!!sharing && <button onClick={() => share(0)}>Stop sharing</button>}
        {error && !open && <button onClick={() => warn("")}>{error} ×</button>}
      </div>
      {open && (
        <div className="overlay">
          <section
            className="locationPanel"
            role="dialog"
            aria-label="Location"
          >
            <header>
              <h2>Location</h2>
              <button onClick={() => setOpen(false)}>Close</button>
            </header>
            {error && (
              <button role="alert" onClick={() => warn("")}>
                {error} ×
              </button>
            )}
            <p>
              Shares while this group is open. Map tiles come from
              OpenStreetMap.
            </p>
            <button
              onClick={() =>
                navigator.geolocation.getCurrentPosition(
                  ({ coords }) =>
                    api(path + "/pins", "POST", {
                      lat: coords.latitude,
                      lng: coords.longitude,
                      until: Date.now() + 900000,
                    })
                      .then(refresh)
                      .catch((e) => warn(e.message)),
                  () => warn("Location permission needed"),
                )
              }
            >
              Pin once for 15 min
            </button>
            <button
              onClick={() =>
                api(path + "/pins", "DELETE")
                  .then(refresh)
                  .catch((e) => warn(e.message))
              }
            >
              Remove my pin
            </button>
            <h3>Share live location</h3>
            {sharing ? (
              <button onClick={() => share(0)}>Stop sharing</button>
            ) : (
              [15, 60, 480].map((n) => (
                <button key={n} onClick={() => share(Date.now() + n * 60000)}>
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
          </section>
        </div>
      )}
    </>
  );
}
