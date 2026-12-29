import { chromium, expect } from "@playwright/test";
import { signup } from "./encrypted-user.js";
const browser = await chromium.launch({ channel: "chrome" });
try {
  const p = await browser.newPage({
    baseURL: process.argv[2],
    extraHTTPHeaders: { "ngrok-skip-browser-warning": "true" },
  });
  await signup(p);
  await p.getByTitle("New group", { exact: true }).click();
  await p.getByPlaceholder("Group name").fill("Panel layout check");
  await p.getByRole("button", { name: "Create group", exact: true }).click();
  await p.getByTitle("Group info", { exact: true }).click();
  await p.locator(".groupInfo").waitFor();
  await p.evaluate(() => {
    document.querySelector("article .title small").textContent =
      "very-long-member@example.test, ".repeat(9);
    const bubble = document.createElement("div");
    bubble.className = "bubble mine";
    const button = document.createElement("button");
    button.className = "chatFile";
    button.textContent = "Open " + "filename".repeat(20) + ".jpeg";
    bubble.append(button, "longmessage".repeat(16));
    document.querySelector(".history").append(bubble);
  });
  for (const width of [1536, 1366, 1151, 1150, 900, 761, 760, 390]) {
    await p.setViewportSize({ width, height: 740 });
    const result = await p.evaluate(() => {
      const box = (s) => document.querySelector(s).getBoundingClientRect();
      const info = box(".groupInfo");
      const overflow = [
        "article > header",
        ".thread",
        ".bubble",
        ".chatFile",
        "article footer",
      ].filter((s) => box(s).right > info.left + 1);
      return {
        overflow,
        left: info.left,
        right: info.right,
        chat: box("article").width,
      };
    });
    console.log(width, result);
    expect(result.overflow).toEqual([]);
    expect(Math.abs(result.right - width)).toBeLessThan(2);
    if (width <= 760) expect(result.chat).toBe(0);
    else expect(result.chat).toBeGreaterThan(320);
  }
  await p.getByLabel("Close panel").click();
  await expect(p.getByLabel("Message", { exact: true })).toBeVisible();
  console.log("Chat restored");
} finally {
  await browser.close();
}
