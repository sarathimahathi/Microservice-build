import { useEffect, useState, useRef } from "react";
import { api } from "../../../api";
import { subscribe, visibleMessage, type Message } from "../../../realtime";
import { reveal } from "../../../secure";
import { Media } from "../../../Media";

export function ChatPhotos({
  room,
  cleared,
  compact = false,
}: {
  room: string;
  cleared: number;
  compact?: boolean;
}) {
  const [photos, set] = useState<Message[]>([]);
  const [loading, busy] = useState(true);
  const [error, fail] = useState(false);
  const [more, showMore] = useState(false);
  const [unavailable, locked] = useState(false);
  const next = useRef<() => void>(() => {});
  useEffect(() => {
    set([]);
    locked(false);
    let stopped = false,
      cursor = 0;
    function add(rows: Message[]) {
      if (stopped) return;
      const visible = rows
        .flatMap(visibleMessage)
        .filter((m) => m.room === room && m.id > cleared && !m.deleted);
      if (visible.some((m) => m.unavailable)) locked(true);
      set((old) => {
        const unique = new Map(old.map((m) => [m.id, m]));
        for (const m of visible)
          if (m.filename && m.mime?.startsWith("image/")) unique.set(m.id, m);
        return [...unique.values()].sort((a, b) => b.id - a.id);
      });
    }
    async function load() {
      busy(true);
      fail(false);
      try {
        const batch = await api<Message[]>(
          "chat/" +
            room +
            "/messages?attachments=true" +
            (cursor ? "&before=" + cursor : ""),
        );
        if (stopped) return;
        const rows = batch.filter(
          (m) => m.id > cleared && m.filename && !m.deleted,
        );
        let found = 0;
        for (let i = rows.length; i > 0 && !stopped; i -= 5) {
          const opened = await Promise.all(
            rows.slice(Math.max(0, i - 5), i).map(reveal),
          );
          add(opened);
          found += opened.filter((m) => m.mime?.startsWith("image/")).length;
          if (compact && found >= 6) break;
        }
        if (stopped) return;
        cursor = batch[0]?.id || 0;
        showMore(batch.length === 50 && cursor > cleared);
      } catch {
        if (!stopped) fail(true);
      } finally {
        if (!stopped) busy(false);
      }
    }
    next.current = load;
    const unsubscribe = subscribe((e) => {
      if (e.type === "deleted" && e.room === room)
        set((old) => old.filter((m) => m.id !== e.id));
      if (e.type === "message" && e.message.room === room && e.message.filename)
        add([e.message]);
    });
    void load();
    return () => {
      stopped = true;
      unsubscribe();
    };
  }, [room, cleared, compact]);
  if (compact) {
    return photos.length ? (
      <div className="cardGallery">
        {photos.slice(0, 6).map((m) => (
          <Media key={m.id} message={m} thumbnail />
        ))}
      </div>
    ) : (
      <p>
        {loading
          ? "Loading photos…"
          : error
            ? "Photos unavailable"
            : unavailable
              ? "Some photos are locked"
              : more
                ? "Browse older attachments"
                : "No shared photos yet"}
      </p>
    );
  }
  return (
    <section>
      <h2 className="wa-section-title">Photos shared in chat</h2>
      <div className="groupPhotos">
        {photos.map((m) => (
          <figure key={m.id}>
            <Media message={m} />
            <figcaption>
              {m.name} · {new Date(m.sentAt).toLocaleDateString()}
            </figcaption>
          </figure>
        ))}
      </div>
      {unavailable && (
        <p>Some attachments could not be decrypted on this device.</p>
      )}
      {loading ? (
        <p role="status">Loading shared photos…</p>
      ) : error ? (
        <p role="alert">
          Could not load photos.{" "}
          <button className="btn" onClick={() => next.current()}>
            Retry
          </button>
        </p>
      ) : more ? (
        <button className="btn" onClick={() => next.current()}>
          Load older attachments
        </button>
      ) : (
        !photos.length &&
        !unavailable && <p>No photos shared in this group chat yet.</p>
      )}
    </section>
  );
}
