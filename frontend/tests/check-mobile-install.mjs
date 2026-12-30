import { chromium, devices, expect } from "@playwright/test";

const baseURL = new URL(process.argv[2]).origin;
for (const [device, platform] of [["Pixel 7", "android"], ["iPhone 13", "ios"]]) {
  const context = await chromium.launchPersistentContext("", { ...devices[device], baseURL, channel: "chrome" });
  try {
    const page = context.pages()[0];
    page.on("response", r => {
      if (/\/(app\.webmanifest|install\.js)$/.test(r.url()))
        console.log(new URL(r.url()).pathname.split("/").pop(), r.status(), r.headers()["content-type"]);
    });
    const chrome = await context.newCDPSession(page);
    async function checkInstall(label) {
      const {installabilityErrors} = await chrome.send("Page.getInstallabilityErrors");
      console.log(device, label, installabilityErrors.map(e => e.errorId));
      return installabilityErrors;
    }
    page.setDefaultTimeout(18000);
    await page.goto("/install.html");
    const gate = page.getByText("Visit Site", { exact: true });
    await gate.or(page.locator("#android")).first().waitFor();
    if (await gate.isVisible()) await gate.click();
    await expect(page.locator("#" + platform)).toHaveAttribute("open", "");
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    const sw = await page.evaluate(async () => (await navigator.serviceWorker.ready).scope);
    expect(sw).toBe(baseURL + "/");
    const manifest = await (await context.request.get("/app.webmanifest")).json();
    expect(manifest.display).toBe("standalone");
    expect(manifest.start_url).toBe("/");
    for (const icon of manifest.icons) {
      const size = await page.evaluate(async src => {
        const img = new Image();
        img.src = src;
        await img.decode();
        return img.naturalWidth + "x" + img.naturalHeight;
      }, icon.src);
      expect(size).toBe(icon.sizes);
    }
    const installErrors = await checkInstall("installation page");
    await page.getByText("Open LooPzyy", { exact: true }).click();
    await expect(page.getByRole("link", {name: "Create account"})).toBeVisible();
    await page.locator('head link[rel="manifest"][crossorigin="use-credentials"]').waitFor({ state: "attached" });
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    const loginErrors = await checkInstall("sign-in page");
    expect(installErrors).toEqual([]);
    expect(loginErrors).toEqual([]);
  } finally {
    await context.close();
  }
}
