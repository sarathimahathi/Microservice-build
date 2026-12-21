import { useEffect, useState, useRef } from "react";
import { MapPin } from "lucide-react";
import { api, nativeMessage, startBackground } from "./api";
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
export function LocationTools({ peer }: { peer: string }) {
  const [tab, set] = useState("");
  const [sharing, share] = useState(0);
  const [points, locate] = useState<Record<string, Point>>({});
  const [error, warn] = useState("");
  const path = "location/" + peer;
  function refresh() {
    api<typeof points>(path)
      .then(locate)
      .catch((e) => {
        locate({});
        warn(e.message);
      });
  }
  useEffect(() => {
    refresh();
    const timer = setInterval(refresh, 5000);
    return () => clearInterval(timer);
  }, [path]);
  useEffect(() => {
    if (!sharing) return;
    if (
      window.ReactNativeWebView &&
      confirm(
        "Allow location updates in the background while this view stays open?",
      )
    ) {
      startBackground(peer, sharing).catch(() => share(0));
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
              }).then(refresh);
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
    <div className="tools">
      <button onClick={() => set("Live map")}>
        <MapPin />
        Live map ({Object.keys(points).length})
      </button>
      {!!sharing && <button onClick={() => share(0)}>Stop sharing</button>}
      {error && <button onClick={() => warn("")}>{error} ×</button>}
      {tab && (
        <div className="overlay">
          <section>
            <header>
              <h2>{tab}</h2>
              <button onClick={() => set("")}>Close</button>
            </header>
            <p>
              Sharing stops when you leave this view or the timer expires. Map
              tiles come from OpenStreetMap.
            </p>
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
    </div>
  );
}
