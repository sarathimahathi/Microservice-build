import { useEffect, useLayoutEffect, useRef, useState } from "react";
import { Download, ImageIcon } from "lucide-react";
import { attachment } from "./api";
import { verifiedBlob } from "./secure";
import type { Message } from "./realtime";

export function Media({ message: m, thumbnail = false }: { message: Message; thumbnail?: boolean }) {
  const [url, setUrl] = useState("");
  const [fetching, load] = useState(false);
  const [failed, fail] = useState("");
  const image = m.mime?.startsWith("image/");
  const placeholder = useRef<HTMLDivElement>(null);
  const pinned = useRef<HTMLElement | null>(null);
  useEffect(() => {
    const node = placeholder.current;
    if (!image || !node || fetching || failed || url) return;
    if (!window.IntersectionObserver) {
      load(true);
      return;
    }
    const observer = new IntersectionObserver(
      ([entry]) => {
        if (entry.isIntersecting) {
          observer.disconnect();
          load(true);
        }
      },
      { root: node.closest(".thread"), rootMargin: "160px 0px" },
    );
    observer.observe(node);
    return () => observer.disconnect();
  }, [image, fetching, failed, url]);
  useLayoutEffect(() => {
    const thread = pinned.current;
    if (thread && url) thread.scrollTop = thread.scrollHeight;
    pinned.current = null;
  }, [url]);
  useEffect(() => {
    if (!fetching) return;
    const control = new AbortController();
    let src = "";
    attachment("chat/" + m.room + "/media/" + m.id, control.signal)
      .then((blob) => verifiedBlob(m, blob))
      .then(async (blob) => {
        if (control.signal.aborted) return;
        src = URL.createObjectURL(blob);
        if (image) {
          const photo = new Image();
          photo.src = src;
          await photo.decode();
          if (control.signal.aborted) return;
          const thread = placeholder.current?.closest<HTMLElement>(".thread");
          if (
            thread &&
            thread.scrollHeight - thread.clientHeight - thread.scrollTop < 32
          )
            pinned.current = thread;
        }
        setUrl(src);
      })
      .catch((e) => {
        if (!control.signal.aborted) {
          fail(e.message);
          load(false);
        }
      });
    return () => {
      control.abort();
      if (src) URL.revokeObjectURL(src);
    };
  }, [fetching, m.id, m.room, image]);
  const label = m.filename + " · " + Math.ceil((m.bytes || 0) / 1024) + " KB";
  if (image && !url && (!failed || fetching))
    return (
      <div ref={placeholder} className="photoPending" role="status">
        <ImageIcon size={22} aria-hidden="true" /> Loading photo…
      </div>
    );
  if (image && url && thumbnail)
    return <a href={url} target="_blank" rel="noopener noreferrer" aria-label={"View " + m.filename}>
      <img src={url} alt={m.filename}/>
    </a>;
  if (image && url)
    return (
      <div className="chatMedia chatPhotoPreview">
        <a
          href={url}
          target="_blank"
          rel="noopener noreferrer"
          aria-label={"View full image " + m.filename}
        >
          <img src={url} alt={m.filename} />
        </a>
        <a
          className="photoDownload"
          href={url}
          download={m.filename}
          aria-label={"Download " + label}
          title={"Download " + label}
        >
          <Download size={17} aria-hidden="true" />
        </a>
      </div>
    );
  if (!url)
    return (
      <button
        className="chatFile"
        disabled={fetching}
        onClick={() => load(true)}
      >
        {fetching
          ? "Verifying and scanning…"
          : failed
            ? failed + " · Retry"
            : "Open"}{" "}
        {label}
      </button>
    );
  return (
    <div className="chatMedia">
      {m.mime?.startsWith("video/") && <video controls playsInline src={url} />}
      {m.mime?.startsWith("audio/") && <audio controls src={url} />}
      <a href={url} download={m.filename}>
        Download {label}
      </a>
    </div>
  );
}
