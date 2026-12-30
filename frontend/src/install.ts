type InstallPrompt = Event & { prompt(): Promise<unknown> };
const install = document.querySelector("button")!;
const instructions = document.querySelector("section")!;
const apple = /iPhone|iPod|iPad/.test(navigator.userAgent) ||
  (navigator.platform === "MacIntel" && navigator.maxTouchPoints > 1);
if (apple) {
  document.querySelector<HTMLDetailsElement>("#android")!.open = false;
  document.querySelector<HTMLDetailsElement>("#ios")!.open = true;
}

if (matchMedia("(display-mode: standalone)").matches ||
    (navigator as Navigator & { standalone?: boolean }).standalone) {
  location.replace("/");
} else {
  window.addEventListener("beforeinstallprompt", (event) => {
    event.preventDefault();
    install.hidden = false;
    install.onclick = async () => {
      install.hidden = true;
      try {
        await (event as InstallPrompt).prompt();
      } catch {
        // The manual installation instructions remain available.
        instructions.querySelector("details")!.open = true;
      }
    };
  });
  window.addEventListener("appinstalled", () => {
    install.hidden = instructions.hidden = true;
    document.querySelector("h1")!.textContent = "LooPzyy installed";
  });
  if ("serviceWorker" in navigator)
    void navigator.serviceWorker.register("/outbox-worker.js", {
      scope: "/", updateViaCache: "none",
    }).catch(() => console.warn("Could not register the LooPzyy worker"));
}
export {};
