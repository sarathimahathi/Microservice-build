// Only the public Caddy origin belongs in the browser bundle.
const configured = import.meta.env.VITE_BACKEND_ORIGIN?.trim().replace(/\/$/, "");
export const backend = configured || location.origin;
export const identity = configured || (location.protocol === "https:" ? location.origin : "http://localhost:8180");
export const socketOrigin = backend.replace(/^http/, "ws");
export const previewOnly = !configured && import.meta.env.MODE === "vercel";
