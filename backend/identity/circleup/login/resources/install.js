// Keycloak serves a separate document after the app's login redirect.
// Keep the installed app's start URL at /, never the temporary OAuth URL.
if (location.protocol === "https:" && location.pathname.startsWith("/realms/circle/")) {
  for (const [rel, href] of [
    ["manifest", "/app.webmanifest"],
    ["apple-touch-icon", "/circle-192.png"],
  ]) {
    if (document.head.querySelector('link[rel="' + rel + '"]')) continue;
    const link = document.createElement("link");
    link.rel = rel;
    if (rel === "manifest") link.crossOrigin = "use-credentials";
    link.href = href;
    document.head.append(link);
  }
  if ("serviceWorker" in navigator) {
    navigator.serviceWorker.register("/outbox-worker.js", {
      scope: "/", updateViaCache: "none",
    }).catch(() => console.warn("LooPzyy installation support unavailable"));
  }
}
