import { createServer } from "node:http";
import { setTimeout as sleep } from "node:timers/promises";
import { createRemoteJWKSet, jwtVerify } from "jose";
import { Pool } from "pg";
import * as push from "web-push";

const origin = "https://" + process.env.DOMAIN;
const jwks = createRemoteJWKSet(
  new URL("http://keycloak:8080/realms/circle/protocol/openid-connect/certs"),
);
function database(host, database) {
  const pool = new Pool({
    host,
    database,
    user: "loopzyy_push",
    password: process.env.PUSH_PASSWORD,
    max: 4,
    connectionTimeoutMillis: 5000,
  });
  pool.on("error", () => console.warn("Database connection interrupted"));
  return pool;
}
const chat = database("postgres", "groups");
const notices = database("notifications-db", "circleup_notifications");
const calls = database("calls-db", "circleup_calls");
await chat.query(
  "INSERT INTO webpush.identity VALUES(true,$1) ON CONFLICT DO NOTHING",
  [push.generateVAPIDKeys()],
);
const { pair } = (await chat.query("SELECT pair FROM webpush.identity"))
  .rows[0];
push.setVapidDetails(origin, pair.publicKey, pair.privateKey);

function validEndpoint(endpoint) {
  if (typeof endpoint !== "string" || endpoint.length > 2048) return false;
  const url = new URL(endpoint);
  return (
    url.protocol === "https:" &&
    !url.port &&
    !url.username &&
    !url.password &&
    !url.hash &&
    ([
      "fcm.googleapis.com",
      "updates.push.services.mozilla.com",
      "web.push.apple.com",
    ].includes(url.hostname) ||
      url.hostname.endsWith(".notify.windows.com") ||
      url.hostname.endsWith(".push.apple.com"))
  );
}
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
createServer(async (req, res) => {
  function reply(code, data = {}) {
    res.writeHead(code, {
      "Content-Type": "application/json",
      "Cache-Control": "no-store",
    });
    res.end(JSON.stringify(data));
  }
  if (req.url !== "/api/webpush") return reply(404);
  if (req.headers.origin && req.headers.origin !== origin) return reply(403);
  // Only this device may read its short-lived notification label. Never
  // return account identifiers, conversation data or subscription details.
  if (req.method === "POST" && req.headers["x-loopzyy-alert"] === "current") {
    try {
      let raw = "";
      for await (const chunk of req) {
        raw += chunk;
        if (raw.length > 4096) return reply(413);
      }
      const { endpoint, keys } = JSON.parse(raw);
      if (!validEndpoint(endpoint) || !/^[\w-]{22}$/.test(keys?.auth))
        return reply(400);
      const lookup = await chat.query(
        "SELECT alert_kind FROM webpush.devices WHERE endpoint=$1 AND keys->>'auth'=$2 AND alert_until>now()",
        [endpoint, keys.auth],
      );
      return reply(200, { kind: lookup.rows[0]?.alert_kind || "notice" });
    } catch { return reply(400); }
  }
  let uid;
  try {
    const { payload } = await jwtVerify(
      (req.headers.authorization || "").replace(/^Bearer /, ""),
      jwks,
      {
        algorithms: ["RS256"],
        issuer: origin + "/realms/circle",
        audience: "circle-api",
        requiredClaims: ["sub", "exp"],
      },
    );
    uid = payload.sub;
  } catch {
    return reply(401);
  }
  if (req.method === "GET") return reply(200, { publicKey: pair.publicKey });
  if (!["POST", "DELETE"].includes(req.method)) return reply(405);
  let input;
  try {
    let data = "";
    for await (const chunk of req) {
      data += chunk;
      if (data.length > 65536) return reply(413);
    }
    input = JSON.parse(data);
    if (!validEndpoint(input.endpoint)) return reply(400);
  } catch {
    return reply(400);
  }
  const { endpoint, keys, muted } = input;
  try {
    if (req.method === "DELETE") {
      await chat.query(
        "DELETE FROM webpush.devices WHERE uid=$1 AND endpoint=$2",
        [uid, endpoint],
      );
      return reply(200);
    }
    if (
      !Array.isArray(muted) ||
      muted.length > 1000 ||
      !muted.every((x) => uuid.test(x)) ||
      !/^[\w-]{87}$/.test(keys?.p256dh) ||
      !/^[\w-]{22}$/.test(keys?.auth)
    )
      return reply(400);
    // Validate the supplied subscription with the same library used for delivery.
    push.generateRequestDetails({ endpoint, keys }, "check");
    const saved = await chat.query(
      `INSERT INTO webpush.devices(endpoint,uid,keys,muted)
      SELECT $1,$2,$3,$4 WHERE (SELECT count(*) FROM webpush.devices WHERE uid=$2)<20
      OR EXISTS(SELECT FROM webpush.devices WHERE uid=$2 AND endpoint=$1)
      ON CONFLICT(endpoint) DO UPDATE SET keys=excluded.keys,muted=excluded.muted,updated=now()
      WHERE webpush.devices.uid=excluded.uid RETURNING uid`,
      [endpoint, uid, keys, muted],
    );
    return reply(saved.rowCount ? 200 : 409);
  } catch (e) {
    console.warn("Subscription rejected", e.code || e.name);
    return reply(400);
  }
}).listen(8098, "0.0.0.0");

async function deliver(job) {
  let kind = job.kind;
  if (kind === "ring" && uuid.test(job.ref)) {
    const active = await calls.query(
      "SELECT kind,room FROM webpush.ringing WHERE id=$1", [job.ref]
    ).catch(() => null);
    if (active && !active.rowCount) return false;
    if (active) {
      kind = active.rows[0].kind === "VIDEO" ? "video" : "voice";
      job.room = active.rows[0].room;
    }
  }
  const targets = await chat.query(
    `SELECT endpoint,keys FROM webpush.devices WHERE uid=$1
    AND ($2::uuid IS NULL OR NOT ($2=ANY(muted)))`,
    [job.uid, job.room],
  );
  let retry = false;
  await Promise.all(
    targets.rows.map(async (sub) => {
      const TTL = Math.min(3600, Math.floor((job.expires - Date.now()) / 1000));
      if (TTL <= 0) return;
      try {
        // Only the recipient's authenticated inbox can resolve this opaque UUID.
        // Include it in the encrypted push so simultaneous reminders cannot collide.
        const scheduled = ["scheduled-voice", "scheduled-video"].includes(kind)
          && uuid.test(job.ref) && job.starts_at;
        const category = ["voice","video","chat","ring"].includes(kind) ? kind : "notice";
        const stored = await chat.query(
          `UPDATE webpush.devices SET alert_kind=$1,alert_until=now()+$2*interval '1 second'
           WHERE endpoint=$3 AND uid=$4`,
          [category, Math.min(TTL, 60), sub.endpoint, job.uid]
        );
        if (!stored.rowCount) return;
        const payload = scheduled
          ? JSON.stringify({ kind, reminder: job.ref, startsAt: job.starts_at })
          : "LooPzyy";
        await push.sendNotification(sub, payload, {
          TTL,
          urgency: "high",
          timeout: 10000,
        });
        console.log("Push accepted", job.kind);
      } catch (e) {
        console.warn("Push failed", job.kind, e.statusCode || e.code || e.name);
        if ([404, 410].includes(e.statusCode))
          await chat.query(
            "DELETE FROM webpush.devices WHERE endpoint=$1 AND uid=$2",
            [sub.endpoint, job.uid],
          );
        else if (!e.statusCode || e.statusCode === 429 || e.statusCode >= 500)
          retry = true;
      }
    }),
  );
  return retry;
}
async function run(db) {
  while (true) {
    try {
      const jobs = await db.query(
        "SELECT * FROM webpush.queue WHERE due<=now() ORDER BY id LIMIT 16",
      );
      await Promise.all(
        jobs.rows.map(async (job) => {
          if (
            job.expires > Date.now() &&
            (await deliver(job)) &&
            job.attempts < 4
          )
            await db.query(
              "UPDATE webpush.queue SET attempts=attempts+1,due=now()+interval '4 seconds'*power(2,attempts) WHERE id=$1",
              [job.id],
            );
          else
            await db.query("DELETE FROM webpush.queue WHERE id=$1", [job.id]);
        }),
      );
    } catch {
      console.warn("Delivery queue unavailable");
      await sleep(4000);
    }
    await sleep(1000);
  }
}
await Promise.all([run(chat), run(notices)]);
