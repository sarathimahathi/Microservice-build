import { ShieldCheck, Users, Flag, Settings2, Search } from "lucide-react";
import "./admin.css";
import { ServicePanel } from "./ServicePanel";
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
type Dashboard = {
  scopes: string[];
  people: Person[];
  groups: Circle[];
  reports: Report[];
};

export function Registration({ done }: { done: (name: string) => void }) {
  const [error, warn] = useState("");
  const [saving, setSaving] = useState(false);
  return (
    <main>
      <section>
        <h2>Complete registration</h2>
        <p>
          LooPzyy uses your date of birth to check registration and group age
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
  const [moderate, showModeration] = useState(false);
  const [data, set] = useState<Dashboard>();
  const [scope, select] = useState("global");
  const [rules, edit] = useState<Rules>();
  const [target, typeScope] = useState("global");
  const [status, note] = useState("");
  const [busy, wait] = useState(false);
  const [dirty, mark] = useState(false);
  const [query, search] = useState("");
  async function load(key: string, message = "") {
    wait(true);
    note("");
    try {
      const [dashboard, next] = await Promise.all([
        api<Dashboard>("groups/manage"),
        api<Rules>("groups/rules?scope=" + encodeURIComponent(key)),
      ]);
      set({ ...dashboard, scopes: dashboard.scopes || [] });
      select(key);
      typeScope(key);
      edit(next);
      mark(false);
      note(
        message ||
          (key === "global" || dashboard.scopes.includes(key)
            ? "Loaded " + key
            : "New scope · Save rules to create " + key),
      );
    } catch (e) {
      note(
        (message ? "Saved. Refresh failed. " : "Unable to load. ") +
          (e as Error).message,
      );
    } finally {
      wait(false);
    }
  }
  useEffect(() => {
    void load("global");
  }, []);
  const scopes = [
    ...new Set([
      "global",
      ...(data?.scopes || []),
      ...(data?.people || []).map((p) => p.scope),
      ...(data?.groups || []).map((g) => g.scope),
    ]),
  ];
  function switchScope(key: string) {
    if (!dirty || confirm("Discard unsaved rule changes?")) void load(key);
    else typeScope(scope);
  }
  async function save(path: string, body?: unknown) {
    if (busy) return;
    const policy = path.startsWith("rules?");
    if (!policy && dirty) {
      note("Save or reload the rules before updating records.");
      return;
    }
    wait(true);
    try {
      await api("groups/" + path, "PUT", body);
      await load(scope, policy ? "Rules saved" : "Updated successfully");
    } catch (e) {
      note("Could not save. " + (e as Error).message);
      wait(false);
    }
  }
  function matches(name: string) {
    return name.toLowerCase().includes(query.toLowerCase().trim());
  }
  const fields = {
    minimum: "Minimum members for location",
    capacity: "Maximum group size",
    registerMin: "Minimum registration age",
    registerMax: "Maximum registration age",
    joinMin: "Minimum joining age",
    joinMax: "Maximum joining age",
  };
  const known = scope === "global" || data?.scopes.includes(scope);
  const scopeInput = {
    name: "scope",
    required: true,
    maxLength: 40,
    pattern: "[a-zA-Z0-9_\\-]+",
    list: "scopeNames",
    title: "Use up to 40 letters, numbers, underscores or hyphens",
  };
  return (
    <main className="manager">
      <section>
        <div className="adminHero">
          <a href="/">
            <img src="/circle.svg" width="32" alt="" />
            LooPzyy · Back to chats
          </a>
          <h1>
            <ShieldCheck /> Admin centre
          </h1>
          <p>
            Set group limits, manage accounts, suspend groups and review
            reports. Group owners manage their own members and posting
            permissions.
          </p>
          {data && (
            <>
              <button className="primary" onClick={() => showModeration(true)}>
                <ShieldCheck /> Moderation and audit logs
              </button>
              {moderate && (
                <ServicePanel
                  initial="/admin"
                  close={() => showModeration(false)}
                />
              )}
              <div className="stats">
                {[
                  [data.people.length, "Members"],
                  [data.groups.length, "Groups"],
                  [
                    data.reports.filter((r) => !r.resolved).length,
                    "Open reports",
                  ],
                ].map(([n, title]) => (
                  <a
                    key={title}
                    href={"#" + (title === "Open reports" ? "Reports" : title)}
                  >
                    <strong>{n}</strong>
                    {title}
                  </a>
                ))}
              </div>
            </>
          )}
        </div>
        <div className="adminStatus" role="status">
          {busy ? "Working…" : status}
        </div>
        {!busy && !data && (
          <button className="primary" onClick={() => load("global")}>
            Retry with admin access
          </button>
        )}
        {data && rules && (
          <div inert={busy}>
            <datalist id="scopeNames">
              {scopes.filter(Boolean).map((s) => (
                <option key={s} value={s} />
              ))}
            </datalist>
            <div className="adminCard">
              <h2>
                <Settings2 /> Rules
              </h2>
              <p>
                <b>Global</b> is the default for everyone. A scope is a named
                rule set for a team or region. Load a name to preview its rules.
                Saving a new name creates a separate copy. Assign it under
                Members or Groups.
              </p>
              <form
                className="scopeBar"
                onSubmit={(e) => {
                  e.preventDefault();
                  switchScope(target);
                }}
              >
                <label>
                  Rule set
                  <input
                    {...scopeInput}
                    value={target}
                    onChange={(e) => typeScope(e.target.value)}
                  />
                </label>
                <button className="primary">Load scope</button>
                <button type="button" onClick={() => switchScope("global")}>
                  Global defaults
                </button>
              </form>
              {data.scopes.some((s) => s !== "global") && (
                <label>
                  Saved rule sets
                  <select
                    aria-label="Saved rule sets"
                    value={known ? scope : ""}
                    onChange={(e) => switchScope(e.target.value)}
                  >
                    {!known && (
                      <option disabled value="">
                        Unsaved scope
                      </option>
                    )}
                    {[...new Set(["global", ...data.scopes])].map((s) => (
                      <option key={s} value={s}>
                        {s}
                      </option>
                    ))}
                  </select>
                </label>
              )}
              <h3>Editing {scope}</h3>
              <p>
                {scope === "global"
                  ? "Registration always uses global age limits."
                  : known
                    ? "Saved override · Changes to global rules will not replace these settings."
                    : "Using global defaults until you save."}{" "}
                Member scopes apply to newly created groups. Existing groups
                keep their own scope.
              </p>
              {target !== scope && (
                <p role="alert">
                  Load the selected scope before editing rules.
                </p>
              )}
              <form
                className="fields"
                inert={target !== scope}
                onSubmit={(e) => {
                  e.preventDefault();
                  if (target !== scope) return;
                  if (
                    rules.minimum! > rules.capacity ||
                    rules.joinMin! > rules.joinMax! ||
                    rules.registerMin! > rules.registerMax!
                  ) {
                    note("Minimum values cannot exceed their maximum.");
                    return;
                  }
                  void save("rules?scope=" + encodeURIComponent(scope), rules);
                }}
              >
                {(Object.keys(fields) as (keyof typeof fields)[]).map((k) =>
                  scope !== "global" && k.startsWith("register") ? null : (
                    <label key={k}>
                      {fields[k]}
                      <input
                        type="number"
                        required
                        min={k === "minimum" ? 1 : k === "capacity" ? 2 : 0}
                        max={k === "minimum" || k === "capacity" ? 500 : 120}
                        value={Number.isNaN(rules[k]) ? "" : rules[k]}
                        onChange={(e) => {
                          mark(true);
                          edit({ ...rules, [k]: e.target.valueAsNumber });
                        }}
                      />
                    </label>
                  ),
                )}
                <label className="pins">
                  <input
                    type="checkbox"
                    checked={rules.pins}
                    onChange={(e) => {
                      mark(true);
                      edit({ ...rules, pins: e.target.checked });
                    }}
                  />
                  Enable location sharing
                </label>
                <button className="primary" disabled={target !== scope}>
                  Save rules
                </button>
              </form>
            </div>
            <div className="adminCard">
              <h2 id="Members">
                <Users /> Members
              </h2>
              <label className="adminSearch">
                <Search size={18} />
                <input
                  type="search"
                  placeholder="Search members and groups by name or scope"
                  value={query}
                  onChange={(e) => search(e.target.value)}
                />
              </label>
              <p>
                Blocking stops API access. Only enter a phone number after
                verifying it with the member.
              </p>
              {data.people
                .filter((p) => matches(p.name + " " + p.scope))
                .map((p) => (
                  <form
                    className="line"
                    key={JSON.stringify(p)}
                    onSubmit={(e) => {
                      e.preventDefault();
                      const f = new FormData(e.currentTarget);
                      void save("manage/users/" + encodeURIComponent(p.uid), {
                        scope: f.get("scope"),
                        phone: f.get("phone"),
                        blocked: f.has("block"),
                      });
                    }}
                  >
                    <strong>{p.name}</strong>
                    <label>
                      Scope
                      <input {...scopeInput} defaultValue={p.scope} />
                    </label>
                    <label>
                      Verified phone
                      <input
                        name="phone"
                        type="tel"
                        pattern="[+][0-9]{7,15}"
                        placeholder="+country code…"
                        defaultValue={p.phone || ""}
                      />
                    </label>
                    <label>
                      <input
                        name="block"
                        type="checkbox"
                        disabled={me.uid === p.uid}
                        defaultChecked={p.blocked}
                      />{" "}
                      Block
                    </label>
                    <button>Update</button>
                  </form>
                ))}
            </div>
            <div className="adminCard">
              <h2 id="Groups">
                <Users /> Groups
              </h2>
              <p>
                Assign a saved scope to change group limits. Unknown names use
                global rules. Suspension hides the group and prevents access.
              </p>
              {data.groups
                .filter((g) => matches(g.name + " " + g.scope))
                .map((g) => (
                  <form
                    className="line"
                    key={JSON.stringify(g)}
                    onSubmit={(e) => {
                      e.preventDefault();
                      const f = new FormData(e.currentTarget);
                      void save("manage/groups/" + g.id, {
                        scope: f.get("scope"),
                        blocked: f.has("block"),
                      });
                    }}
                  >
                    <strong>{g.name}</strong>
                    <label>
                      Scope
                      <input {...scopeInput} defaultValue={g.scope} />
                    </label>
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
            </div>
            <div className="adminCard">
              <h2 id="Reports">
                <Flag /> Earlier group reports
              </h2>
              {!data.reports.length && <p>No earlier group reports.</p>}
              {data.reports.map((r) => (
                <p key={r.id}>
                  <b>{r.name}</b> · {r.reason}{" "}
                  {r.resolved ? (
                    "Closed"
                  ) : (
                    <button onClick={() => save("manage/reports/" + r.id)}>
                      Resolve
                    </button>
                  )}
                </p>
              ))}
            </div>
          </div>
        )}
      </section>
    </main>
  );
}

export function MemberPicker({
  people,
  disabled,
}: {
  people: { uid: string; name: string }[];
  disabled: boolean;
}) {
  const [query, search] = useState("");
  const [selected, select] = useState<string[]>([]);
  const matches = (name: string) =>
    name.toLowerCase().includes(query.trim().toLowerCase());
  return (
    <fieldset className="memberPicker" disabled={disabled}>
      <legend>
        Add members{" "}
        {selected.length ? "(" + selected.length + ")" : "(optional)"}
      </legend>
      {people.length > 0 && (
        <>
          <input
            type="search"
            placeholder="Search members"
            aria-label="Search members"
            value={query}
            onChange={(e) => search(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Enter") e.preventDefault();
            }}
          />
          <div className="memberChoices">
            {people.map(({ uid, name }) => (
              <label key={uid} hidden={!matches(name)}>
                <input
                  type="checkbox"
                  name="invitees"
                  value={uid}
                  checked={selected.includes(uid)}
                  onChange={(e) =>
                    select(
                      e.target.checked
                        ? [...selected, uid]
                        : selected.filter((id) => id !== uid),
                    )
                  }
                />
                {name}
              </label>
            ))}
            {!people.some((p) => matches(p.name)) && (
              <small>No matching members</small>
            )}
          </div>
        </>
      )}
      <label>
        Invite by email or phone
        <textarea
          name="contacts"
          rows={2}
          placeholder="Email or +country code and number"
        />
      </label>
      <small>
        Separate contacts with commas. Registered users join after accepting the
        invitation.
      </small>
    </fieldset>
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
