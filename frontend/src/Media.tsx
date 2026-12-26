import { useEffect, useState } from "react";
import { attachment } from "./api";
import { verifiedBlob } from "./secure";
import type { Message } from "./realtime";

export function Media({ message: m }: { message: Message }) {
  const [url, setUrl] = useState("");
  const [fetching, load] = useState(false);
  const [failed, fail] = useState("");
  useEffect(() => {
    if (!fetching) return;
    const control = new AbortController();
    let src = "";
    attachment("chat/" + m.room + "/media/" + m.id, control.signal)
      .then((blob) => verifiedBlob(m, blob))
      .then((blob) => {
        if (!control.signal.aborted) {
          src = URL.createObjectURL(blob);
          setUrl(src);
        }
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
  }, [fetching, m.id, m.room]);
  const label = m.filename + " · " + Math.ceil((m.bytes || 0) / 1024) + " KB";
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
      {m.mime?.startsWith("image/") && <img alt={m.filename} src={url} />}
      {m.mime?.startsWith("video/") && <video controls playsInline src={url} />}
      {m.mime?.startsWith("audio/") && <audio controls src={url} />}
      <a href={url} download={m.filename}>
        Download {label}
      </a>
    </div>
  );
}
