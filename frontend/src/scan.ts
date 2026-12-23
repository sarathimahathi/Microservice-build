function identify(b: Uint8Array) {
  const h = String.fromCharCode(...b.slice(0, 16));
  if (h.startsWith("\x89PNG\r\n\x1a\n")) return ["image/png", "png"];
  if (h.startsWith("\xff\xd8\xff")) return ["image/jpeg", "jpg", "jpeg"];
  if (/^GIF8[79]a/.test(h)) return ["image/gif", "gif"];
  if (h.startsWith("RIFF") && h.startsWith("WEBP", 8))
    return ["image/webp", "webp"];
  if (h.startsWith("ftyp", 4))
    return h.startsWith("M4A", 8) ? ["audio/mp4", "m4a"] : ["video/mp4", "mp4"];
  if (h.startsWith("ID3") || (b[0] === 255 && (b[1] & 224) === 224))
    return ["audio/mpeg", "mp3"];
  if (h.startsWith("OggS")) return ["audio/ogg", "ogg"];
  if (h.startsWith("RIFF") && h.startsWith("WAVE", 8))
    return ["audio/wav", "wav"];
  if (h.startsWith("%PDF-")) return ["application/pdf", "pdf"];
  throw Error("Unsupported attachment format");
}

export async function scan(data: Uint8Array, name: string) {
  if (!data.length || data.length > 8388608)
    throw Error("Choose a file up to 8 MB");
  const [mime, ...extensions] = identify(data);
  if (
    !name ||
    name.length > 150 ||
    /[\\/:*?"<>|\x00-\x1f\u202a-\u202e\u2066-\u2069]/.test(name) ||
    !extensions.includes(name.split(".").pop()!.toLowerCase())
  )
    throw Error("File name or extension does not match the contents");
  const worker = new Worker(new URL("./scan.worker.ts", import.meta.url), {
    type: "module",
  });
  try {
    await new Promise<void>((resolve, reject) => {
      const failed = () =>
        reject(Error("Malware scan unavailable. Attachment blocked."));
      const timer = setTimeout(failed, 30000);
      worker.onerror = () => {
        clearTimeout(timer);
        failed();
      };
      worker.onmessage = ({ data: result }) => {
        clearTimeout(timer);
        if (result === "clean") resolve();
        else if (result === "blocked")
          reject(Error("Malware scan blocked suspicious content"));
        else failed();
      };
      worker.postMessage(data);
    });
  } finally {
    worker.terminate();
  }
  return mime;
}
