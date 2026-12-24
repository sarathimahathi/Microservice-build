import { test, expect } from "@playwright/test";
import { execFileSync } from "node:child_process";
import path from "node:path";
import { signup } from "./encrypted-user";

// Opt-in, disposable emulator only. Never toggle networking on a connected phone.
const serial = process.env.CIRCLE_TEST_AVD;
const pkg = "dev.circle.local";
test.skip(
  !serial,
  "Requires a clean CircleDelivery35 emulator with the local APK installed",
);
const dashboard = process.env.CIRCLE_TEST_DASHBOARD === "1";
test(
  dashboard
    ? "Android live backup dashboard"
    : "Android sends an offline message after the app process exits",
  async ({ browser }) => {
    test.setTimeout(300000);
    expect(serial).toMatch(/^emulator-\d+$/);
    const adb = path.join(
      process.env.ANDROID_HOME,
      "platform-tools",
      process.platform === "win32" ? "adb.exe" : "adb",
    );
    function command(...args) {
      return execFileSync(adb, ["-s", serial, ...args], {
        encoding: "utf8",
        timeout: 25000,
      }).trim();
    }
    const shell = (...args) => command("shell", ...args);
    expect(command("emu", "avd", "name").split(/\s+/)[0]).toBe(
      "CircleDelivery35",
    );
    const wait = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
    function dump() {
      try {
        if (
          !shell(
            "uiautomator",
            "dump",
            "/data/local/tmp/circle-delivery.xml",
          ).includes("dumped")
        )
          return [];
      } catch {
        return [];
      }
      return (
        shell("cat", "/data/local/tmp/circle-delivery.xml").match(
          /<node [^>]+>/g,
        ) || []
      );
    }
    async function tap(pattern) {
      let found;
      console.log("Locating Android control", String(pattern));
      await expect
        .poll(
          () => {
            found = dump().find((node) => pattern.test(node));
            return !!found;
          },
          { timeout: 45000, message: "Waiting for Android control " + pattern },
        )
        .toBe(true);
      const [x, y, r, b] = found
        .match(/bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"/)
        .slice(1)
        .map(Number);
      shell(
        "input",
        "tap",
        String(Math.floor((x + r) / 2)),
        String(Math.floor((y + b) / 2)),
      );
    }
    async function enter(value) {
      await wait(1000);
      shell("input", "keycombination", "113", "29");
      shell("input", "keyevent", "KEYCODE_DEL");
      await wait(500);
      for (const part of value.match(/.{1,4}/g)) {
        shell("input", "text", part);
        await wait(130);
      }
    }
    const a = await browser.newPage(),
      b = await browser.newPage();
    const owner = await signup(a, { profileOnly: true });
    const recipient = await signup(b);
    const base = "http://localhost:9080/api/";
    const tag = "Android" + Date.now();
    const group = await (
      await a.request.post(base + "groups", {
        headers: owner.headers,
        data: { name: tag },
      })
    ).json();
    await b.request.post(base + "groups/join/" + group.invite, {
      headers: recipient.headers,
      data: {},
    });
    const peer = JSON.parse(
      Buffer.from(recipient.headers.authorization.split(".")[1], "base64url"),
    ).sub;
    const room = await (
      await a.request.post(base + "chat/direct/" + peer, {
        headers: owner.headers,
        data: {},
      })
    ).json();
    await b.locator("aside .row").filter({ hasNotText: tag }).first().click();
    await expect(
      b.getByRole("log", { name: "Private messages" }),
    ).toBeVisible();
    const contacts = await (
      await a.request.get(base + "chat/direct", { headers: owner.headers })
    ).json();
    const peerName = contacts.find((d) => d.id === room.id).name;
    await a.close();
    for (const port of [5173, 8180])
      command("reverse", "tcp:" + port, "tcp:" + port);
    shell("input", "keyevent", "KEYCODE_WAKEUP");
    shell("wm", "dismiss-keyguard");
    shell("am", "start", "-W", "-n", pkg + "/.MainActivity");
    await tap(/class="android.widget.EditText"/);
    await enter(owner.name);
    await expect
      .poll(
        () => dump().some((node) => node.includes('text="' + owner.name + '"')),
        { timeout: 15000 },
      )
      .toBe(true);
    await tap(/class="android.widget.EditText".*password="true"/);
    await enter(owner.password);
    shell("input", "keyevent", "KEYCODE_ENTER");
    console.log("Login submitted to emulator");
    await tap(new RegExp('(?:text|content-desc)="' + peerName + " "));
    await expect
      .poll(() => dump().some((n) => n.includes("Private messages")), {
        timeout: 30000,
      })
      .toBe(true);
    const text = (dashboard ? "dashboard" : "offline") + Date.now();
    await tap(/Type a message|class="android.widget.EditText"/);
    await wait(1300);
    shell("input", "text", text);
    await expect
      .poll(() => dump().some((n) => n.includes(text)), { timeout: 20000 })
      .toBe(true);
    const history = async () =>
      (
        await b.request.get(base + "chat/" + room.id + "/messages", {
          headers: recipient.headers,
        })
      ).json();
    if (dashboard) {
      await tap(/Send message/);
      await expect(b.locator(".bubble").filter({ hasText: text })).toHaveCount(
        1,
      );
      const [row] = await history();
      expect(row.encrypted).toBeTruthy();
      expect(row.body.includes(text)).toBe(false);
      await tap(/(?:text|content-desc)="Chat backup"/i);
      async function visible(pattern) {
        await expect
          .poll(() => dump().some((n) => pattern.test(n)), {
            timeout: 35000,
            message: String(pattern),
          })
          .toBe(true);
      }
      await visible(/History key backed up/);
      await tap(/Back up now/);
      await visible(/Backup complete. 1 encrypted/);
      console.log("Android verified the encrypted history key");
      const reply = "Incoming" + Date.now();
      await b.getByLabel("Message", { exact: true }).fill(reply);
      await b.getByLabel("Send message").click();
      const { createHash } = await import("node:crypto");
      await expect
        .poll(
          async () => {
            const incoming = (await history()).find((m) => m.id !== row.id);
            if (!incoming) return false;
            const hash = createHash("sha256")
              .update(incoming.body)
              .digest("hex");
            const response = await b.request.get(
              base + "chat/backups/" + hash,
              {
                headers: owner.headers,
              },
            );
            return !!(await response.json()).envelope;
          },
          { timeout: 30000 },
        )
        .toBe(true);
      await visible(/History key backed up/);
      await tap(/Back up now/);
      await visible(/Backup complete. 2 encrypted/);
      await visible(/Backup verified/);
      await tap(/Close panel/);
      await visible(new RegExp(reply));
      await b.close();
      return;
    }
    try {
      shell("svc", "data", "disable");
      shell("svc", "wifi", "disable");
      await expect
        .poll(
          () =>
            shell("dumpsys", "connectivity").includes(
              "Active default network: none",
            ),
          { timeout: 15000 },
        )
        .toBe(true);
      await tap(/Send message/);
      await expect
        .poll(
          () => shell("dumpsys", "jobscheduler", pkg).includes("OutboxJob"),
          {
            timeout: 15000,
          },
        )
        .toBe(true);
      expect(await history()).toHaveLength(0);
      shell("input", "keyevent", "KEYCODE_HOME");
      await wait(3000);
      shell("am", "kill", pkg);
      await expect
        .poll(() => shell("ps", "-A").includes(pkg), { timeout: 15000 })
        .toBe(false);
      console.log("Sender process gone while offline, no message on server");
    } finally {
      shell("svc", "wifi", "enable");
      shell("svc", "data", "enable");
    }
    await expect(b.locator(".bubble").filter({ hasText: text })).toHaveCount(
      1,
      {
        timeout: 100000,
      },
    );
    const rows = await history();
    expect(rows).toHaveLength(1);
    expect(rows[0].encrypted).toBeTruthy();
    expect(rows[0].body.includes(text)).toBe(false);
    expect(shell("dumpsys", "activity", "activities")).not.toMatch(
      /topResumedActivity=.*dev\.circle\.local/,
    );
    await b.close();
  },
);
