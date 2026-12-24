import React, { useEffect, useState, useRef } from 'react'
import { createRoot } from 'react-dom/client'
import {
  CalendarDays,
  Users,
  Plus,
  Search,
  MapPin,
  Clock,
  RotateCw,
  ChevronRight,
  X,
  History,
  Bell,
  UserPlus,
  Repeat,
  Check,
  CalendarCheck,
  CalendarPlus,
  Sun,
  Mountain,
  ArrowRight,
} from 'lucide-react'
import './style.css'
const fmt = (t) => new Date(t).toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' })
function local(time) {
  if (!time) return ''
  const d = new Date(time)
  return new Date(+d - d.getTimezoneOffset() * 60000).toISOString().slice(0, 16)
}
const initial = { q: '', from: '', to: '', status: 'ALL', scope: '', page: 0 }
const label = (s) => s.slice(0, 1) + s.slice(1).replaceAll('_', ' ').toLowerCase()
function App() {
  const [dir, D] = useState({ users: [], members: [], groups: [] }),
    [user, U] = useState(localStorage.actor || 'sasmitha'),
    [group, G] = useState(localStorage.team || 'temple-trip')
  const [filter, F] = useState(initial),
    [rows, R] = useState(null),
    [modal, M] = useState(''),
    [detail, H] = useState(null),
    [error, E] = useState(''),
    [busy, B] = useState(false),
    [rev, V] = useState(0)
  const dialog = useRef(),
    selected = detail?.event
  const base = '/api/groups/' + group + '/events'
  const teams = dir.groups.filter((g) => dir.members.some((m) => m.person === user && m.team === g.id))
  const members = dir.members.filter((m) => m.team === group).map((m) => m.person)
  const available = dir.users.filter((x) => !members.includes(x))
  async function api(path, method = 'GET', data) {
    const res = await fetch('/api/' + path.replace(/^\/api\//, ''), {
      method,
      headers: { 'Content-Type': 'application/json', 'X-User-Id': user },
      body: JSON.stringify(data),
    })
    const value = await res.json()
    if (!res.ok) throw Error(value.detail || 'Request failed. Refresh and retry.')
    return value
  }
  async function run(fn) {
    if (busy) return
    B(true)
    E('')
    try {
      await fn()
    } catch (e) {
      E(e.message)
    } finally {
      B(false)
    }
  }
  function show(m) {
    M(m)
    E('')
  }
  function switchTo(d, u, g) {
    if (!d.users.includes(u)) u = d.users[0]
    const valid = d.members.filter((m) => m.person === u).map((m) => m.team)
    if (!valid.includes(g)) g = valid[0] || ''
    D(d)
    U(u)
    G(g)
    localStorage.actor = u
    localStorage.team = g
    F(initial)
    H(null)
    R(null)
    show('')
  }
  useEffect(() => {
    run(async () => switchTo(await api('local'), user, group))
  }, [])
  useEffect(() => {
    if (!dir.users.length || !group) return
    let ignore = false
    const timer = setTimeout(async () => {
      const { scope, from, to, ...query } = filter
      if (from) query.from = new Date(from + 'T00:00').toISOString()
      if (to) {
        const end = new Date(to + 'T00:00')
        end.setDate(end.getDate() + 1)
        query.to = end.toISOString()
      }
      try {
        const data = await api(base + scope + '?' + new URLSearchParams(query))
        if (!ignore) {
          R(data)
          if (!modal) E('')
        }
      } catch (e) {
        if (!ignore) {
          R([])
          E(e.message)
        }
      }
    }, 180)
    return () => {
      ignore = true
      clearTimeout(timer)
    }
  }, [user, group, filter, rev, dir])
  useEffect(() => {
    if (modal) {
      dialog.current.showModal()
      dialog.current.scrollTop = 0
    } else dialog.current.close()
  }, [modal])
  const change = (patch) => F({ ...filter, page: 0, ...patch })
  async function open(id) {
    const p = base + '/' + id
    const [event, people, history, alerts] = await Promise.all(
      ['', '/participants', '/history', '/reminders'].map((t) => api(p + t)),
    )
    H({ event, people, history, alerts })
    show('details')
  }
  async function submit(ev) {
    ev.preventDefault()
    const f = Object.fromEntries(new FormData(ev.target))
    run(async () => {
      if (['users', 'groups', 'members'].includes(modal)) {
        const id = f.id.trim()
        await api('local/' + (modal === 'members' ? 'groups/' + group + '/members' : modal), 'POST', {
          id,
        })
        switchTo(await api('local'), modal === 'users' ? id : user, modal === 'groups' ? id : group)
        return
      }
      if (modal === 'cancel') {
        await api(base + '/' + selected.id + '/cancel', 'POST', { reason: f.reason.trim() })
        V((x) => x + 1)
        return open(selected.id)
      }
      const editing = modal === 'edit'
      const payload = {
        ...f,
        capacity: +f.capacity,
        startsAt: new Date(f.startsAt).toISOString(),
        endsAt: new Date(f.endsAt).toISOString(),
        deadline: f.deadline ? new Date(f.deadline).toISOString() : null,
        reminders: f.reminders.trim() ? f.reminders.split(',').map(Number) : [],
        timeZone: Intl.DateTimeFormat().resolvedOptions().timeZone,
        frequency: f.frequency || null,
        occurrences: f.frequency ? +f.occurrences : 1,
      }
      if (payload.reminders.some((n) => !Number.isInteger(n) || n < 1 || n > 43200))
        throw Error('Enter whole minutes from 1 to 43200, separated by commas.')
      const saved = await api(
        base + (editing ? '/' + selected.id : ''),
        editing ? 'PUT' : 'POST',
        payload,
      )
      F(initial)
      V((x) => x + 1)
      await open(saved.id)
    })
  }
  const err = error && <p role="alert">{error}</p>
  function plan() {
    H(null)
    show('new')
  }
  const current = detail?.people.find((p) => p.userId === user)?.response
  const reload = () =>
    run(async () => {
      D(await api('local'))
      V((x) => x + 1)
      if (modal === 'details') await open(selected.id)
    })
  return (
    <>
      <header>
        <nav>
          <strong>
            <span className="logo">
              <Mountain />
            </span>
            CircleUp
          </strong>
          <span className="local">Local workspace</span>
          <div className="push" />
          <label className="inline">
            Acting as
            <select
              aria-label="Current user"
              value={user}
              onChange={(e) => switchTo(dir, e.target.value, group)}
            >
              {dir.users.map((x) => (
                <option key={x}>{x}</option>
              ))}
            </select>
          </label>
          <button title="Create user" onClick={() => show('users')}>
            <UserPlus />
            Add user
          </button>
        </nav>
      </header>
      <main>
        <aside>
          <small>GROUPS</small>
          {teams.map((g) => (
            <button
              className={group === g.id ? 'active' : ''}
              key={g.id}
              onClick={() => switchTo(dir, user, g.id)}
            >
              <Users />
              {g.id}
            </button>
          ))}
          <button onClick={() => show('groups')}>
            <Plus />
            New group
          </button>
          {group && (
            <>
              <hr />
              <small>MEMBERS · {members.length}</small>
              {members.map((person) => (
                <div className="person" key={person}>
                  <b>{person[0].toUpperCase()}</b>
                  {person}
                </div>
              ))}
              {teams.find((g) => g.id === group)?.owner === user && (
                <button onClick={() => show('members')}>
                  <UserPlus />
                  Add member
                </button>
              )}
            </>
          )}
        </aside>
        <section>
          {!modal && err}
          <div className="hero">
            <div>
              <small>{group || 'WELCOME'}</small>
              <h1>Events</h1>
              <button className="primary" disabled={!group} onClick={plan}>
                <Plus />
                New event
              </button>
            </div>
            <svg viewBox="0 0 460 200" className="land" aria-hidden="true">
              <circle cx="300" cy="79" r="49" fill="#ffd589" />
              <path d="M0 200L170 70 258 142 390 50 500 180V220Z" fill="#a6ccc1" />
              <path d="M50 200L220 114 319 155 480 65V220Z" fill="#58958c" />
              <path d="M75 210Q300 110 485 177V210" fill="#226358" />
              <path d="M216 210Q265 187 317 174T318 151Q379 163 336 179L295 210" fill="#f4e1bb" />
              {[127, 158, 409, 433].map((x, i) => (
                <path
                  key={x}
                  transform={'translate(' + x + ' ' + (i % 2 ? 138 : 119) + ')'}
                  d="M0 0L-16 44H-9L-23 69H23L9 44H16Z"
                  fill="#164c46"
                />
              ))}
            </svg>
          </div>
          {!group ? (
            <article>Create a group or ask a local group owner to add this user.</article>
          ) : (
            <>
              <div className="tabs">
                {[
                  ['', 'All events', CalendarDays],
                  ['/mine/created', 'Created by me', CalendarPlus],
                  ['/mine/attending', 'Attending', CalendarCheck],
                ].map(([scope, title, Icon]) => (
                  <button
                    className={filter.scope === scope ? 'tab on' : 'tab'}
                    key={title}
                    onClick={() => change({ scope })}
                  >
                    <Icon />
                    {title}
                  </button>
                ))}
                <div className="push" />
                <button title="Refresh" onClick={reload}>
                  <RotateCw />
                </button>
              </div>
              <div className="filters">
                <label>
                  Search
                  <input
                    type="search"
                    placeholder="Event title"
                    value={filter.q}
                    onChange={(e) => change({ q: e.target.value })}
                  />
                </label>
                <label>
                  Status
                  <select value={filter.status} onChange={(e) => change({ status: e.target.value })}>
                    {['ALL', 'UPCOMING', 'ONGOING', 'COMPLETED', 'CANCELLED'].map((s) => (
                      <option key={s} value={s}>
                        {label(s)}
                      </option>
                    ))}
                  </select>
                </label>
                {['from', 'to'].map((k) => (
                  <label key={k}>
                    {k === 'from' ? 'From' : 'Through'}
                    <input
                      type="date"
                      value={filter[k]}
                      onChange={(e) => change({ [k]: e.target.value })}
                    />
                  </label>
                ))}
              </div>
              {!rows ? (
                'Loading…'
              ) : rows.length === 0 ? (
                <article className="empty">
                  <CalendarDays />
                  <h2>No events here yet</h2>
                  <button onClick={() => F(initial)}>Clear filters</button>
                  <button onClick={plan}>
                    Plan an event <ArrowRight />
                  </button>
                </article>
              ) : (
                rows.map((e) => {
                  const d = new Date(e.startsAt)
                  return (
                    <button
                      key={e.id}
                      className="card"
                      disabled={busy}
                      onClick={() => run(() => open(e.id))}
                    >
                      <span className="day">
                        {d.toLocaleString(undefined, { month: 'short' })}
                        <b>{d.getDate()}</b>
                      </span>
                      <span className="summary">
                        <small>
                          {label(e.status)}{' '}
                          {e.frequency && ' · ' + label(e.frequency) + ' #' + e.occurrence}
                        </small>
                        <strong>{e.title}</strong>
                        <span>
                          <Clock />
                          {fmt(e.startsAt)}{' '}
                          {e.venue && (
                            <>
                              <MapPin />
                              {e.venue}
                            </>
                          )}
                        </span>
                      </span>
                      <span className="count">
                        <Users />
                        {e.going}/{e.capacity}
                        {e.waiting > 0 ? ' · ' + e.waiting + ' waiting' : ''}
                      </span>
                      <ChevronRight />
                    </button>
                  )
                })
              )}
              <div className="inline">
                {filter.page > 0 && (
                  <button onClick={() => change({ page: filter.page - 1 })}>Previous</button>
                )}
                {rows?.length === 50 && (
                  <button onClick={() => change({ page: filter.page + 1 })}>Next</button>
                )}
              </div>
            </>
          )}
        </section>
      </main>
      <dialog ref={dialog} onCancel={() => show('')}>
        <button className="close" aria-label="Close" onClick={() => show('')}>
          <X />
        </button>
        {modal === 'details' && selected ? (
          <>
            <small>
              {selected.status} · {selected.organizer}
            </small>
            <h2>{selected.title}</h2>
            <p>
              {fmt(selected.startsAt)} – {fmt(selected.endsAt)}
            </p>
            <p>{selected.venue}</p>
            <p>{selected.description}</p>
            {selected.frequency && (
              <p>
                Repeats {label(selected.frequency).toLowerCase()} · Occurrence {selected.occurrence}
              </p>
            )}
            {selected.cancelled && (
              <p>Cancelled · {selected.cancellationReason || 'No reason supplied'}</p>
            )}
            {selected.status === 'UPCOMING' && (
              <>
                <h3>Your RSVP</h3>
                <p>Closes {fmt(selected.deadline || selected.startsAt)}</p>
                <div className="actions">
                  {[
                    selected.going >= selected.capacity && current !== 'GOING' ? 'WAITLISTED' : 'GOING',
                    'MAYBE',
                    'NOT_GOING',
                  ].map((response) => (
                    <button
                      key={response}
                      className={response === current ? 'primary' : ''}
                      disabled={busy || Date.now() >= Date.parse(selected.deadline || selected.startsAt)}
                      onClick={() =>
                        run(async () => {
                          await api(base + '/' + selected.id + '/rsvp', 'PUT', { response })
                          V((x) => x + 1)
                          await open(selected.id)
                        })
                      }
                    >
                      {current === response && <Check />}
                      {response === 'WAITLISTED' && current !== response
                        ? 'Join waitlist'
                        : label(response)}
                    </button>
                  ))}
                </div>
                {selected.organizer === user && (
                  <div className="actions">
                    <button onClick={() => show('edit')}>Edit event</button>
                    <button className="danger" onClick={() => show('cancel')}>
                      Cancel event
                    </button>
                  </div>
                )}
              </>
            )}
            <h3>
              Responses · {selected.going}/{selected.capacity} going
            </h3>
            {detail.people.map((p) => (
              <div className="line" key={p.userId}>
                {p.userId}
                <b>
                  {label(p.response)}{' '}
                  {p.response === 'WAITLISTED' &&
                    '#' + (1 + detail.people.filter((x) => x.response === 'WAITLISTED').indexOf(p))}
                </b>
              </div>
            ))}
            <h3>
              <Bell /> Reminders
            </h3>
            {!detail.alerts.length && 'None scheduled'}
            {detail.alerts.map((a) => (
              <div key={a.dueAt} className="line">
                {fmt(a.dueAt)}
                <b>
                  {a.publishedAt ? 'Published · offset ' + a.kafkaOffset
                    : a.suppressedAt ? 'Suppressed'
                    : a.lastError ? 'Retry pending · ' + a.attempts + ' attempts'
                    : a.queuedAt
                    ? 'Queued for Kafka'
                    : Date.parse(selected.startsAt) <= Date.now()
                      ? 'Expired'
                      : 'Scheduled'}
                </b>
              </div>
            ))}
            <h3>
              <History /> History
            </h3>
            {detail.history.map((item, i) => {
              const s = JSON.parse(item.snapshot)
              return (
                <details key={i}>
                  <summary>
                    {item.action} by {item.actor} · {fmt(item.changedAt)}
                  </summary>
                  <p>
                    {s.title} · {s.venue} · {s.capacity} seats
                  </p>
                  <p>{s.description}</p>
                  <p>
                    {fmt(s.starts_at)} – {fmt(s.ends_at)}
                  </p>
                  {s.deadline && <p>RSVP by {fmt(s.deadline)}</p>}
                  {s.reminders?.map((t) => (
                    <p key={t}>Reminder · {fmt(t)}</p>
                  ))}
                  {s.cancellation_reason}
                </details>
              )
            })}
            <button onClick={reload}>
              <RotateCw /> Refresh
            </button>
          </>
        ) : (
          modal && (
            <form onSubmit={submit} key={modal}>
              {['new', 'edit'].includes(modal) ? (
                <Editor event={modal === 'edit' ? selected : null} />
              ) : modal === 'cancel' ? (
                <>
                  <h2>Cancel this event?</h2>
                  <label>
                    Reason
                    <textarea name="reason" required maxLength={500} />
                  </label>
                </>
              ) : (
                <>
                  <h2>
                    {
                      { users: 'Create local user', groups: 'Create group', members: 'Add member' }[
                        modal
                      ]
                    }
                  </h2>
                  {modal === 'members' ? (
                    available.length ? (
                      <label>
                        Local user
                        <select name="id">
                          {available.map((x) => (
                            <option key={x}>{x}</option>
                          ))}
                        </select>
                      </label>
                    ) : (
                      <p>All users belong to this group. Create another local user first.</p>
                    )
                  ) : (
                    <label>
                      Unique ID
                      <input
                        name="id"
                        required
                        maxLength={64}
                        placeholder={modal === 'users' ? 'alex' : 'weekend-trip'}
                      />
                      Use letters, digits, underscores or hyphens.
                    </label>
                  )}
                </>
              )}
              <div className="actions">
                <button
                  className="primary"
                  disabled={busy || (modal === 'members' && !available.length)}
                >
                  {modal === 'cancel' ? 'Confirm cancellation' : 'Save'}
                </button>
                <button type="button" onClick={() => show('')}>
                  Close
                </button>
              </div>
            </form>
          )
        )}
        {err}
      </dialog>
    </>
  )
}

function Editor({ event: e }) {
  const [repeat, setRepeat] = useState('')
  return (
    <>
      <small>{Intl.DateTimeFormat().resolvedOptions().timeZone}</small>
      <h2>{e ? 'Edit event' : 'New event'}</h2>
      {e?.seriesId && <p>Changes apply to this occurrence only.</p>}
      <label>
        Title
        <input name="title" required maxLength={150} defaultValue={e?.title} />
      </label>
      <label>
        Venue
        <input name="venue" maxLength={300} defaultValue={e?.venue} />
      </label>
      <label>
        Description
        <textarea name="description" maxLength={3000} defaultValue={e?.description} />
      </label>
      <div className="pair">
        <label>
          Starts
          <input
            type="datetime-local"
            name="startsAt"
            defaultValue={local(e?.startsAt || Date.now() + 86400000)}
            required
          />
        </label>
        <label>
          Ends
          <input
            type="datetime-local"
            name="endsAt"
            defaultValue={local(e?.endsAt || Date.now() + 90000000)}
            required
          />
        </label>
      </div>
      <div className="pair">
        <label>
          RSVP deadline (optional)
          <input type="datetime-local" name="deadline" defaultValue={local(e?.deadline)} />
        </label>
        <label>
          Seats including host
          <input
            type="number"
            min="1"
            max="100000"
            name="capacity"
            required
            defaultValue={e?.capacity || 10}
          />
        </label>
      </div>
      <label>
        Reminders · minutes before start
        <input name="reminders" defaultValue={e ? e.reminders.join(', ') : '60, 15'} />
        Up to 10 offsets, separated by commas. Clear for none.
      </label>
      {!e && (
        <div className="pair">
          <label>
            Repeat
            <select name="frequency" onChange={(ev) => setRepeat(ev.target.value)}>
              <option value="">Once</option>
              {['DAILY', 'WEEKLY', 'MONTHLY'].map((s) => (
                <option key={s} value={s}>
                  {label(s)}
                </option>
              ))}
            </select>
          </label>
          {repeat && (
            <label>
              Total events
              <input type="number" min="2" max="52" name="occurrences" required defaultValue={4} />
            </label>
          )}
        </div>
      )}
    </>
  )
}
createRoot(document.getElementById('root')).render(<App />)
