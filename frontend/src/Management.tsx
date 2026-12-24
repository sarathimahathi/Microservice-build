import { useState, useEffect } from "react";
import { api, me, type Rules } from "./api";
type Person = {
  name: string;
  uid: string;
  blocked: boolean;
  scope: string;
  phone: string;
};
type Circle = { name: string; id: string; scope: string; disabled: boolean };
type Report = { id: number; name: string; reason: string; resolved: boolean };
type Dashboard = { people: Person[]; groups: Circle[]; reports: Report[] };

export function Registration({ done }: { done: (name: string) => void }) {
  const [error, warn] = useState("");
  const [saving, setSaving] = useState(false);
  return (
    <main>
      <section>
        <h2>Complete registration</h2>
        <p>
          CircleUp uses your date of birth to check registration and group age
          limits.
        </p>
        <p>Chat encryption keys are created automatically on this device.</p>
        <form
          onSubmit={async (e) => {
            e.preventDefault();
            if (saving) return;
            setSaving(true);
            try {
              const profile = await api<{ name: string }>(
                "groups/profile",
                "POST",
                {
                  dob: new FormData(e.currentTarget).get("dob"),
                },
              );
              done(profile.name);
            } catch {
              setSaving(false);
              warn(
                "Check your date of birth. Your age must be within the permitted range.",
              );
            }
          }}
        >
          <input type="date" name="dob" required />
          <button className="primary" disabled={saving}>
            Register
          </button>
        </form>
        {error}
      </section>
    </main>
  );
}

export function Management() {
  const [data, set] = useState<Dashboard>();
  const [scope, select] = useState("global");
  const [rules, edit] = useState<Rules>();
  const [status, note] = useState("");
  const [busy, wait] = useState(false);
  async function load(key: string) {
    wait(true);
    try {
      const dashboard = await api<Dashboard>("groups/manage");
      set(dashboard);
      edit(await api("groups/rules?scope=" + encodeURIComponent(key)));
      select(key);
    } catch {
      note("Access denied. Sign in with a manager account.");
    } finally {
      wait(false);
    }
  }
  useEffect(() => {
    load("global");
  }, []);
  async function save(path: string, body?: unknown) {
    try {
      await api("groups/" + path, "PUT", body);
      await load(scope);
      note("Rules saved");
    } catch (e) {
      note(String(e));
    }
  }
  const fields = {
    minimum: "Minimum active group size",
    capacity: "Maximum group size",
    registerMin: "Minimum registration age",
    registerMax: "Maximum registration age",
    joinMin: "Minimum joining age",
    joinMax: "Maximum joining age",
  };
  return (
    <main className="manager">
      <section>
        <a href="/">← Groups</a>
        <h1>CircleUp admin</h1>
        {status && <p role="status">{status}</p>}
        {data && rules && (
          <>
            <h3>Rules</h3>
            <p>
              Use global for defaults or enter an organization or region. New
              scopes start with global settings.
            </p>
            <form
              onSubmit={(e) => {
                e.preventDefault();
                const key = String(new FormData(e.currentTarget).get("scope"));
                note("");
                load(key);
              }}
            >
              <input
                name="scope"
                defaultValue="global"
                required
                pattern="[a-zA-Z0-9_\-]+"
              />
              <button disabled={busy}>Load scope</button>
            </form>
            <h3>Editing {scope}</h3>
            <form
              inert={busy}
              className="fields"
              onSubmit={(e) => {
                e.preventDefault();
                save("rules?scope=" + encodeURIComponent(scope), rules);
              }}
            >
              {(Object.keys(fields) as (keyof typeof fields)[]).map((k) => (
                <label key={k}>
                  {fields[k]}
                  <input
                    type="number"
                    required
                    min={0}
                    value={rules[k]}
                    onChange={(e) =>
                      edit({ ...rules, [k]: Number(e.target.value) })
                    }
                  />
                </label>
              ))}
              {(["pins"] as const).map((k) => (
                <label key={k}>
                  <input
                    type="checkbox"
                    checked={!!rules[k]}
                    onChange={() => edit({ ...rules, [k]: !rules[k] })}
                  />{" "}
                  Enable location sharing
                </label>
              ))}
              <button className="primary">Save rules</button>
            </form>
            <h3>Members</h3>
            {data.people.map((p) => (
              <form
                className="line"
                key={p.uid}
                onSubmit={(e) => {
                  e.preventDefault();
                  const f = new FormData(e.currentTarget);
                  save("manage/users/" + p.uid, {
                    scope: f.get("scope"),
                    phone: f.get("phone"),
                    blocked: f.has("block"),
                  });
                }}
              >
                {p.name}
                <input name="scope" defaultValue={p.scope} required />
                <input
                  name="phone"
                  placeholder="Verified +country number"
                  defaultValue={p.phone || ""}
                />
                <label>
                  <input
                    name="block"
                    type="checkbox"
                    defaultChecked={p.blocked}
                  />{" "}
                  Block
                </label>
                <button>Update</button>
              </form>
            ))}
            <h3>Groups</h3>
            {data.groups.map((g) => (
              <form
                key={g.id}
                className="line"
                onSubmit={(e) => {
                  e.preventDefault();
                  const f = new FormData(e.currentTarget);
                  save("manage/groups/" + g.id, {
                    scope: f.get("scope"),
                    blocked: f.has("block"),
                  });
                }}
              >
                {g.name}
                <input name="scope" defaultValue={g.scope} required />
                <label>
                  <input
                    name="block"
                    type="checkbox"
                    defaultChecked={g.disabled}
                  />{" "}
                  Suspend
                </label>
                <button>Update</button>
              </form>
            ))}
            <h3>Reports</h3>
            {data.reports.map((r) => (
              <p key={r.id}>
                {r.name} · {r.reason}{" "}
                {r.resolved ? (
                  "Closed"
                ) : (
                  <button onClick={() => save("manage/reports/" + r.id)}>
                    Resolve
                  </button>
                )}
              </p>
            ))}
          </>
        )}
      </section>
    </main>
  );
}

export function Inbox({ reload }: { reload: () => void }) {
  const [items, set] = useState<{ id: string; name: string }[]>([]);
  useEffect(() => {
    const load = () =>
      api<typeof items>("groups/inbox")
        .then(set)
        .catch(() => set([]));
    load();
    const timer = setInterval(load, 10000);
    return () => clearInterval(timer);
  }, []);
  return (
    <>
      {items.map((i) => (
        <div key={i.id}>
          {i.name}
          {[true, false].map((answer) => (
            <button
              key={String(answer)}
              onClick={() =>
                api("groups/inbox/" + i.id + "/" + answer, "POST")
                  .then(() => {
                    set(items.filter((x) => x.id !== i.id));
                    reload();
                  })
                  .catch((e) => alert(e.message))
              }
            >
              {answer ? "Accept" : "Decline"}
            </button>
          ))}
        </div>
      ))}
    </>
  );
}

export function Actions({ id, owner }: { id: string; owner: string }) {
  const [message, show] = useState("");
  function ask(invite: boolean) {
    const value = prompt(
      invite
        ? "Registered verified email or phone including country code"
        : "Why are you reporting this group?",
    );
    if (value)
      api(
        "groups/" + id + (invite ? "/invite" : "/report"),
        "POST",
        invite ? { contact: value } : { reason: value },
      )
        .then(() =>
          show(
            invite
              ? "Matching members receive an in-app invite."
              : "Report submitted",
          ),
        )
        .catch((e) => show(e.message));
  }
  return (
    <>
      {owner === me.uid && (
        <button onClick={() => ask(true)}>Invite by email or phone</button>
      )}
      <button onClick={() => ask(false)}>Report group</button>
      <p>{message}</p>
    </>
  );
}
