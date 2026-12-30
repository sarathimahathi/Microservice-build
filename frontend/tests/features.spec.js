import { test, expect } from "@playwright/test";
import { signup } from "./encrypted-user";

test.use({
  launchOptions: {
    args: [
      "--use-fake-device-for-media-stream=device-count=2",
      "--use-fake-ui-for-media-stream",
      "--disable-backgrounding-occluded-windows",
      "--disable-renderer-backgrounding",
      "--disable-background-timer-throttling",
    ],
  },
});
const base = "http://localhost:9080/api/";

test("new routes require a bearer token", async ({ request }) => {
  for (const path of [
    "calls/rooms/invalid",
    "events/invalid",
    "notifications",
  ]) {
    const res = await request.get(base + path, {
      headers: { "X-User-Id": "sasmitha" },
    });
    expect(res.status(), path).toBe(401);
  }
});

test("calendar, notification delivery and two-way media", async ({
  browser,
}) => {
  test.setTimeout(155000);
  async function user() {
    const page = await browser.newPage({
      permissions: ["camera", "microphone"],
    });

    const frames = [];
    page.on("websocket", (ws) => {
      if (ws.url().includes("/ws/notifications"))
        ws.on("framereceived", (frame) =>
          frames.push(JSON.parse(frame.payload)),
        );
    });
    const { headers, name } = await signup(page);
    async function api(path, method = "GET", data, status = 200) {
      const r = await page.request.fetch(base + path, {
        method,
        headers: { ...headers, "X-User-Id": "sasmitha" },
        data,
      });
      expect(r.status(), method + " " + path).toBe(status);
      const text = await r.text();
      if (text && status < 300) return JSON.parse(text);
    }
    return { page, api, frames, name };
  }
  const a = await user(),
    b = await user();
  const name = "Meeting " + Date.now();
  const g = await a.api("groups", "POST", { name });
  const events = "events/" + g.id,
    calls = "calls/rooms/" + g.id;
  await b.api(events, "GET", undefined, 403);
  await b.api(calls, "GET", undefined, 403);
  await b.api("groups/join/" + g.invite, "POST", {});
  const { ticket } = await a.api("notifications/ticket", "POST");
  const handshake = () =>
    a.page.evaluate(
      (key) =>
        new Promise((resolve) => {
          const ws = new WebSocket(
            "ws://localhost:5173/ws/notifications?ticket=" + key,
          );
          ws.onopen = () => {
            ws.close();
            resolve(true);
          };
          ws.onerror = () => resolve(false);
        }),
      ticket,
    );
  expect(await handshake()).toBe(true);
  expect(await handshake()).toBe(false);
  await b.api("notifications", "POST", {}, 403);
  await b.api("notifications/events", "POST", {}, 403);
  const pref = await b.api("notifications/preferences/EVENT");
  await b.api("notifications/preferences/EVENT", "PUT", pref);
  const device = { token: "test-" + g.id };
  await b.api("notifications/devices", "POST", device, 204);
  await b.api("notifications/devices", "DELETE", device, 204);
  const start = Date.now() + 3600000;
  const data = {
    title: name,
    startsAt: new Date(start),
    endsAt: new Date(start + 3600000),
    capacity: 5,
    reminderMinutes: 10,
  };
  const meeting = await a.api(events, "POST", data, 201);
  expect(meeting.organizer).toBe(g.owner);
  const item = events + "/" + meeting.id;
  await b.api(item + "/rsvp", "PUT", { response: "GOING" });
  expect((await a.api(item)).going).toBe(2);
  await a.api(item + "/participants");
  await a.api(item + "/history");
  await a.api(item + "/reminders");
  await a.api(events + "/mine/created");
  await b.api(events + "/mine/attending");
  await a.api(item, "PUT", data);
  await a.api(item + "/cancel", "POST", {});
  await expect
    .poll(async () =>
      (await b.api("notifications")).some((n) => n.body.includes(name)),
    )
    .toBeTruthy();
  await expect
    .poll(() => b.frames.some((frame) => frame.category === "EVENT"))
    .toBe(true);
  const notice = (await b.api("notifications"))[0],
    path = "notifications/" + notice.id;
  await a.api(path, "GET", undefined, 404);
  await b.api(path);
  await b.api(path + "/read", "PATCH");
  await b.api("notifications/unread-count");
  await b.api(path, "DELETE", undefined, 204);
  await b.page.getByTitle("Notifications", { exact: true }).click();
  await b.page.getByRole("button", { name: "Mark all read" }).click();
  await b.page.getByLabel("Close", { exact: true }).click();
  for (const { page } of [a, b])
    await page.locator("aside .row").filter({ hasText: name }).click();
  await a.page.getByLabel("Attach", { exact: true }).click();
  await a.page
    .locator(".attachMenu button")
    .filter({ hasText: "Event" })
    .click();
  const calendar = a.page.locator("dialog.eventPopup");
  await expect(
    calendar.getByRole("heading", { name: "New event" }),
  ).toBeVisible();
  await a.page.screenshot({ path: "../.logs/event-form.png" });
  await calendar.getByLabel("Title").fill("Planning session");
  await calendar.getByLabel("Venue").fill("Library");
  await calendar.getByLabel("Description").fill("Plan the trip");
  await calendar.getByLabel("Repeat").selectOption("WEEKLY");
  await calendar.getByLabel("Total events").fill("2");
  await calendar.getByLabel("Seats including host").fill("1");
  await calendar.locator("[name=reminders]").fill("60, -1");
  const save = calendar.getByRole("button", { name: "Save" });
  await save.click();
  await expect(calendar.getByRole("alert")).toContainText("reminder");
  await calendar.locator("[name=reminders]").fill("60, 15");
  await save.click();
  await expect(
    calendar.getByText("Planning session", { exact: true }),
  ).toBeVisible();
  await expect(calendar.getByText("Scheduled")).toHaveCount(2);
  await expect(calendar.getByText("Responses · 1/1 going")).toBeVisible();
  await b.page.setViewportSize({ width: 375, height: 760 });
  await b.page.getByTitle("Group events").click();
  const member = b.page.locator("dialog.eventPopup");
  const occurrences = member.getByRole("button", { name: /Planning session/ });
  await expect(occurrences).toHaveCount(2);
  await occurrences.first().click();
  await member.getByText("Join waitlist").click();
  await expect(
    member.getByRole("button", { name: "Waitlisted", pressed: true }),
  ).toBeVisible();
  await expect(member.getByText("Edit event")).toHaveCount(0);
  await calendar.getByText("Edit event").click();
  await calendar.getByLabel("Seats including host").fill("10");
  await save.click();
  await expect(calendar.getByText("Responses · 2/10 going")).toBeVisible();
  await member.getByText("Refresh").click();
  await expect(
    member.getByRole("button", { name: "Going", exact: true, pressed: true }),
  ).toBeVisible();
  await member.getByText("Maybe", { exact: true }).first().click();
  await expect(
    member.getByRole("button", { name: "Maybe", pressed: true }),
  ).toBeVisible();
  await member.getByRole("button", { name: "Going", exact: true }).click();
  await expect(member.getByText("Responses · 2/10 going")).toBeVisible();
  await b.page.screenshot({ path: "../.logs/event-member.png" });
  await a.page.screenshot({ path: "../.logs/event-host.png" });
  await calendar.getByText("Cancel event", { exact: true }).click();
  await calendar.getByLabel("Reason").fill("Trip postponed");
  await calendar.getByText("Confirm cancellation").click();
  await expect(calendar.getByText("Cancelled · Trip postponed")).toBeVisible();
  await member.getByText("Refresh").click();
  await expect(member.getByRole("button", { name: "Maybe" })).toBeDisabled();
  await a.api(
    events,
    "POST",
    { ...data, title: "Deadline check", deadline: new Date(Date.now() + 6500) },
    201,
  );
  await member.getByText("All events").click();
  await member.getByRole("button", { name: /Deadline check/ }).click();
  await expect(member.getByRole("button", { name: "Maybe" })).toBeEnabled();
  await expect(member.getByRole("button", { name: "Maybe" })).toBeDisabled({
    timeout: 10000,
  });
  await expect(member.getByText("RSVPs closed")).toBeVisible();
  await b.page.keyboard.press("Escape");
  await expect(member).toHaveCount(0);
  await b.page.setViewportSize({ width: 1280, height: 720 });
  await calendar.getByLabel("Close").click();
  const reminder = await a.api(
    events,
    "POST",
    { ...data, startsAt: new Date(Date.now() + 120000) },
    201,
  );
  const peer = await b.api("groups/profile");
  const direct = await a.api("chat/direct/" + peer.uid, "POST");
  await b.api("events/" + direct.id, "GET", undefined, 403);
  async function playingRingback() {
    const tone = await a.page.locator("audio.outgoingRingback").elementHandle();
    await expect
      .poll(() =>
        tone.evaluate(
          (el) => el.loop && !el.paused && el.volume > 0 && el.currentTime > 0,
        ),
      )
      .toBe(true);
    await expect(b.page.locator(".outgoingRingback")).toHaveCount(0);
    return tone;
  }
  await a.page.locator("aside .row strong").filter({ hasText: b.name }).click();
  const created = a.page.waitForResponse(
    (r) =>
      r.url().endsWith("calls/rooms/" + direct.id) &&
      r.request().method() === "POST",
  );
  await a.page.getByTitle("Call options").click();
  await a.page.getByTitle("Voice call", { exact: true }).click();
  const privateCall = await (await created).json();
  const outgoing = await playingRingback();
  await expect(a.page.getByTitle("Mute", { exact: true })).toBeVisible();
  const call = "calls/" + privateCall.id;
  await a.api(call + "/heartbeat", "POST");
  await b.api(call + "/token", "POST", undefined, 403);
  const directRing = b.page.getByRole("dialog", { name: a.name, exact: true });
  await expect(directRing).toContainText("Incoming voice call");
  const declined = b.page.waitForResponse((r) =>
    r.url().endsWith(call + "/decline"),
  );
  const directTone = await directRing.locator("audio").elementHandle();
  await directRing.getByText("Ignore", { exact: true }).click();
  await expect.poll(() => directTone.evaluate((el) => el.paused)).toBe(true);
  expect((await declined).status()).toBe(200);
  expect((await a.api(call)).call.outcome).toBe("DECLINED");
  await expect.poll(() => outgoing.evaluate((el) => el.paused)).toBe(true);
  await a.page.locator(".endStage").getByText("Close").click();
  await a.page.locator("aside .row").filter({ hasText: name }).click();
  const next = await a.api(calls, "POST", { type: "AUDIO" });
  const cancelled = b.page.locator(".incomingCall audio");
  await expect(cancelled).toHaveCount(1);
  const cancelledTone = await cancelled.elementHandle();
  await a.api("calls/" + next.id + "/leave", "POST");
  await expect(cancelled).toHaveCount(0);
  expect(await cancelledTone.evaluate((el) => el.paused)).toBe(true);
  for (const mode of ["Voice", "Video"]) {
    await a.page.getByTitle("Call options").click();
    await a.page.getByTitle(mode + " call", { exact: true }).click();
    await expect(
      a.page.getByRole("button", { name: "Mute", exact: true }),
    ).toBeVisible();
    const ring = b.page.getByRole("dialog", { name, exact: true });
    await expect(ring).toContainText("Group " + mode.toLowerCase() + " call");
    await expect(ring).toContainText("From " + a.name);
    await expect(ring.locator(".ringBadge svg")).toHaveCount(1);
    const ringback = await playingRingback();
    const tone = await ring.locator("audio").elementHandle();
    const playing = () =>
      tone.evaluate(
        (el) => el.loop && !el.paused && !el.muted && el.currentTime > 0,
      );
    await expect.poll(playing).toBe(true);
    await ring.getByText("Silence", { exact: true }).click();
    expect(await tone.evaluate((el) => el.paused)).toBe(true);
    await ring.getByText("Resume ringtone", { exact: true }).click();
    await expect.poll(playing).toBe(true);
    await ring.screenshot({ path: "../.logs/incoming-" + mode + ".png" });
    await ring.getByRole("button", { name: "Open", exact: true }).click();
    await expect.poll(() => tone.evaluate((el) => el.paused)).toBe(true);
    await expect.poll(() => ringback.evaluate((el) => el.paused)).toBe(true);
    await expect(
      b.page.getByRole("button", { name: "Mute", exact: true }),
    ).toBeVisible();
    if (mode === "Video") {
      await expect(b.page.getByTitle("Camera off")).toBeVisible();
      await expect
        .poll(() =>
          b.page.getByLabel("Your camera").evaluate((el) => el.videoWidth),
        )
        .toBeGreaterThan(0);
    }
    for (const { page } of [a, b]) {
      await expect(page.locator(".callTracks audio")).toHaveCount(1);
      if (mode === "Video") {
        await page.bringToFront();
        const videos = page.locator(".callTracks video");
        await expect(videos).toHaveCount(2);

        await expect
          .poll(() =>
            videos.evaluateAll((els) =>
              els
                .map((el) => ({
                  source: el.dataset.local || "remote",
                  width: el.videoWidth,
                  time: el.currentTime,
                  paused: el.paused,
                  stream: el.srcObject?.active,
                  tracks: el.srcObject
                    ?.getVideoTracks()
                    .map((t) => [t.readyState, t.enabled, t.muted]),
                  state: el.readyState,
                }))
                .filter((v) => !v.width || !v.time),
            ),
          )
          .toEqual([]);
      }
    }
    if (mode === "Video") {
      const self = a.page.getByLabel("Your camera");
      await a.page.bringToFront();
      await expect(self).toBeVisible();
      await a.page.getByTitle("Camera settings").click();
      const selector = a.page.getByRole("combobox", { name: "Camera" });
      await expect(selector).toBeVisible();
      const initial = await selector.inputValue();
      const other = await selector
        .locator("option")
        .evaluateAll(
          (options, first) =>
            options.find((o) => o.value && o.value !== first)?.value,
          initial,
        );
      expect(other).toBeTruthy();
      await selector.selectOption(other);
      await expect
        .poll(() =>
          self.evaluate(
            (el) =>
              el.srcObject?.getVideoTracks()[0]?.getSettings().deviceId ===
                el.closest("section").querySelector("select").value &&
              el.videoWidth > 0 &&
              el.currentTime > 0,
          ),
        )
        .toBe(true);
      await expect(selector).toHaveValue(other);
      await a.page.getByTitle("Camera settings").click();
      await a.page
        .getByRole("button", { name: "Camera off", exact: true })
        .click();
      await expect(self).toHaveCount(0);
      await a.page
        .getByRole("button", { name: "Camera on", exact: true })
        .click();
      await expect(self).toBeVisible();
      await expect
        .poll(() =>
          self.evaluate(
            (el) => el.videoWidth > 0 && el.currentTime > 0 && !el.paused,
          ),
        )
        .toBe(true);
    }
    await a.page.getByRole("button", { name: "Mute", exact: true }).click();
    await expect(
      a.page.getByRole("button", { name: "Unmute", exact: true }),
    ).toBeVisible();
    await a.page.getByRole("button", { name: "End for everyone" }).click();
    for (const { page } of [a, b]) {
      await expect(page.getByText("Call ended", { exact: true })).toBeVisible();
      await page
        .locator(".endStage")
        .getByText("Close", { exact: true })
        .click();
    }
  }
  expect((await a.api(calls)).length).toBe(3);
  expect(b.frames.some((f) => f.type === "RING_START")).toBe(true);
  await expect
    .poll(
      async () =>
        (await a.api("notifications")).some(
          (n) => n.title === "Event reminder" && n.body.includes(name),
        ),
      { timeout: 35000 },
    )
    .toBe(true);
  await a.api(events + "/" + reminder.id + "/cancel", "POST", {});
});

test("chat invitations, scheduling and selected people", async ({
  browser,
}) => {
  test.setTimeout(140000);
  const account = async () => {
    const page = await browser.newPage({
      permissions: ["camera", "microphone"],
    });
    const user = await signup(page);
    page.setDefaultTimeout(16000);
    async function request(path, method = "GET", data, status = 200) {
      const response = await page.request.fetch(base + path, {
        method,
        data,
        headers: user.headers,
      });
      expect(response.status(), path).toBe(status);
      if (status === 200) return response.json();
    }
    return { page, request, name: user.name };
  };
  const a = await account(),
    b = await account();
  const name = "Weekend plans " + Date.now().toString().slice(-4);
  const group = await a.request("groups", "POST", { name });
  await b.request("groups/join/" + group.invite, "POST", {});
  const c = await account();
  for (const { page } of [a, b])
    await page.locator("aside .row").filter({ hasText: name }).click();
  async function option(label) {
    await a.page.getByTitle("Call options").click();
    await a.page
      .locator(".callDropdown")
      .getByText(label, { exact: true })
      .click();
  }
  const invite = b.page.locator(".callMessage a");
  await option("Send call link");
  await a.page.getByText("Send to chat", { exact: true }).click();
  await expect(invite).toHaveCount(1);
  const key = new URL(
    await invite.first().getAttribute("href"),
  ).searchParams.get("meeting");
  const path = "calls/links/" + key;
  await c.request(path, "GET", undefined, 403);
  await invite.first().click();
  await b.page.getByText("Join call", { exact: true }).click();
  await expect(b.page.getByTitle("End for everyone")).toBeVisible();
  await a.page
    .locator(".incomingCall")
    .getByText("Open", { exact: true })
    .click();
  await expect(a.page.locator(".callTracks audio")).toHaveCount(1);
  await b.page.getByTitle("Share call link").click();
  await b.page.locator(".shareLive").getByText("Send to chat").click();
  await expect(a.page.locator(".callMessage a")).toHaveCount(2);
  await b.page.getByTitle("Raise hand").click();
  await expect(b.page.getByTitle("Lower hand")).toBeVisible();
  await b.page.getByTitle("Message", { exact: true }).click();
  await b.page.locator(".returnCall").click();
  await b.page.getByTitle("End for everyone").click();
  for (const { page } of [a, b])
    await page.locator(".endStage").getByText("Close").click();
  await expect(a.page.locator(".callRecord")).toContainText("Call ended", {timeout: 18000});
  await expect(b.page.locator(".callRecord.mine")).toContainText("Voice call");
  await b.page.getByTitle("Calls", {exact:true}).click();
  await expect(b.page.locator(".callDetails").first()).toContainText("Outgoing");
  await b.page.getByRole("dialog", {name:"Calls"}).getByLabel("Close", {exact:true}).click();
  await a.request(path, "GET", undefined, 410);
  await option("Schedule call");
  const start = new Date(Date.now() + 3600000);
  start.setMinutes(start.getMinutes() - start.getTimezoneOffset());
  await a.page
    .locator(".callSetup input[type=datetime-local]")
    .fill(start.toISOString().slice(0, 16));
  await a.page
    .locator(".callSetup")
    .getByText("Video", { exact: true })
    .click();
  await a.page.getByText("Schedule and send").click();
  await expect(invite).toHaveCount(3);
  const scheduled = new URL(
    await invite.last().getAttribute("href"),
  ).searchParams.get("meeting");
  await b.request("calls/links/" + scheduled + "/join", "POST", undefined, 409);
  const meeting = (await b.request("events/" + group.id))[0];
  expect(meeting.venue).toContain(scheduled);
  expect(meeting.reminderMinutes).toBe(1);
  await a.page.getByLabel("Attach", {exact:true}).click();
  await a.page.getByText("Photos & videos", {exact:true}).click();
  await a.page.getByLabel("Choose attachment").setInputFiles("public/circle-192.png");
  await a.page.getByLabel("Send message").click();
  await expect(b.page.locator(".chatMedia img")).toBeVisible();
  await b.page.getByTitle("Media", {exact:true}).click();
  await expect(b.page.locator(".groupPhotos img")).toHaveAttribute("alt","circle-192.png");
  await b.page.getByLabel("Close services").click();
  await c.request("groups/join/" + group.invite, "POST", {});
  await expect(a.page.locator("article header .title")).toContainText(c.name);
  await option("Select people");
  await a.page.getByRole("checkbox", { name: b.name }).check();
  await a.page
    .locator(".callSetup")
    .getByText("Voice call", { exact: true })
    .click();
  await expect(a.page.locator(".callPeople")).toContainText(b.name);
  await expect(a.page.locator(".callPeople")).not.toContainText(c.name);
  await b.page.setViewportSize({ width: 390, height: 844 });
  const ring = b.page.getByRole("dialog", { name, exact: true });
  await expect(ring).toContainText("From " + a.name);
  await ring.getByText("Ignore", { exact: true }).click();
  await expect(ring).toHaveCount(0);
  await expect(c.page.locator(".incomingCall")).toHaveCount(0);
  await expect(a.page.getByTitle("End for everyone")).toBeVisible();
  const history = "calls/rooms/" + group.id;
  const call = (await a.request(history))[0];
  expect((await c.request(history)).some((item) => item.id === call.id)).toBe(
    false,
  );
  await c.request("calls/" + call.id + "/join", "POST", undefined, 403);
  await a.page.setViewportSize({ width: 390, height: 844 });
  await a.page.getByTitle("Hide participants").click();
  await a.page.getByTitle("Share call link").click();
  await expect(a.page.locator(".shareLive")).toContainText(
    "Only selected people",
  );
  await expect(
    a.page.locator(".shareLive").getByText("Send to chat"),
  ).toHaveCount(0);
  await a.page.getByTitle("Share call link").click();
  const ringback = await a.page.locator(".outgoingRingback").elementHandle();
  await a.page.getByTitle("End for everyone").click();
  await expect.poll(() => ringback.evaluate((el) => el.paused)).toBe(true);
  await a.page.locator(".endStage").getByText("Message").click();
  await expect(a.page.locator("article header .title")).toContainText(name);
  await Promise.all([a, b, c].map((user) => user.page.close()));
});
