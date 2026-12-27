import { socketOrigin } from "./endpoints";
import { EventPopup } from "./EventPopup";
import "./features.css";
import { CallWindow, CallEnded, IncomingCall, type Ended } from "./CallWindow";
import { parseLink, type MeetingLink } from "./CallMenu";
import { useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { Bell, X } from "lucide-react";
import type { Room, LocalVideoTrack } from "livekit-client";
import { api, me, type Group } from "./api";

export type Kind = "VIDEO" | "AUDIO";
export type Call = {
  id: string;
  type: Kind;
  startedAt: string;
  answeredAt?: string;
  hostId?: number;
  endedAt?: string;
  recipientId?: number;
  outcome?: string;
};
type Invitation = { room: string; call: Call; people: Record<string, string> };
type Notice = {
  id: string;
  title: string;
  body: string;
  category: string;
  readAt?: string;
  createdAt: string;
};
export type Session = {
  id: string;
  invitees?: string[];
  room: Room;
  call: Call;
  name: string;
  host: boolean;
};
type Panel = "Notifications" | "Events" | "Calls";
const action = (call: Call, verb: string) =>
  api("calls/" + call.id + "/" + verb, "POST");
const date = (value: string) => new Date(value).toLocaleString();
const label = (type: Kind) => (type === "VIDEO" ? "Video call" : "Voice call");

export function useFeatures(
  enabled: boolean,
  groups: Group[],
  group: Group | undefined,
  show: (s: string) => void,
  choose: (id: string) => void,
  preferences:Record<string,{quiet?:boolean}>,
) {
  const [panel, open] = useState<Panel>();
  const [notices, inbox] = useState<Notice[]>([]);
  const [creating, setCreating] = useState(false);
  const [calls, log] = useState<Call[]>([]);
  const [invite, ring] = useState<Invitation & { expiresAt: string }>();
  useEffect(() => {
    if (!invite) return;
    const remaining = Date.parse(invite.expiresAt) - Date.now();
    const timer = window.setTimeout(
      () => ring(undefined),
      Math.max(0, remaining),
    );
    return () => window.clearTimeout(timer);
  }, [invite]);
  const [session, setSession] = useState<Session>();
  const [dialing, setDialing] = useState<Call>();
  const ringback = useRef<HTMLAudioElement>(null);

  useEffect(() => {
    const audio = ringback.current;
    if (!dialing || !audio) return;
    let disposed = false;
    let retry: number;
    const stop = () => {
      if (!disposed) setDialing(undefined);
    };
    // An answer can precede LiveKit media while the recipient grants permissions.
    async function check(id: string) {
      try {
        const { call } = await api<{ call: Call }>("calls/" + id);
        if (call.answeredAt || call.endedAt || call.outcome === "DECLINED")
          return stop();
      } catch (error) {
        if ([401, 403, 404, 409].includes((error as { status: number }).status))
          return stop();
      }
      if (!disposed) retry = window.setTimeout(check, 1200, id);
    }
    const remaining = Math.min(
      45000,
      Date.parse(dialing.startedAt) + 45000 - Date.now(),
    );
    const timeout = window.setTimeout(stop, remaining);
    retry = window.setTimeout(check, 1200, dialing.id);
    audio.volume = 0.38;
    const play = () =>
      void audio.play().catch(() => {
        if (!disposed) window.addEventListener("click", play, { once: true });
      });
    if (remaining > 0) play();
    return () => {
      disposed = true;
      window.removeEventListener("click", play);
      clearTimeout(timeout);
      clearTimeout(retry);
      audio.pause();
    };
  }, [dialing]);
  const [busy, setBusy] = useState(false);
  const [muted, mute] = useState(false);
  const [camera, video] = useState<LocalVideoTrack>();
  const [devices, setDevices] = useState<MediaDeviceInfo[]>([]);
  const [device, setDevice] = useState("");
  const [changing, setChanging] = useState(false);
  const [cameraError, setCameraError] = useState("");
  const preview = useRef<HTMLVideoElement>(null);
  const [revision, refresh] = useState(0);
  const [error, warn] = useState("");
  const [ended, finish] = useState<Ended>();
  const [mini, minimize] = useState(false);
  const [link, viewLink] = useState<MeetingLink>();
  const initialLink = useRef(location.href);
  const [linkBusy, resolving] = useState(false);
  async function visit(url: string) {
    const parsed = parseLink(url);
    if (!parsed || active.current || connecting.current) return;
    resolving(true);
    finish(undefined);
    open(undefined);
    warn("");
    try {
      if (parsed.live) {
        const info = await api<Invitation>("calls/" + parsed.id);
        if (info.call.endedAt) throw Error("Call ended");
        viewLink({
          id: parsed.id,
          room: info.room,
          type: info.call.type,
          callId: info.call.id,
          expiresAt: "",
        });
      } else viewLink(await api<MeetingLink>("calls/links/" + parsed.id));
    } catch {
      show("Call unavailable. Check your membership or request a new link.");
    } finally {
      resolving(false);
    }
  }
  useEffect(() => {
    if (!enabled || !parseLink(initialLink.current)) return;
    void visit(initialLink.current);
    initialLink.current = "";
    window.history.replaceState({}, "", "/");
  }, [enabled]);
  const active = useRef<Session | undefined>(undefined);
  const dismissed = useRef(new Set<string>());
  const connecting = useRef(false);
  const roomId = group?.id;
  const report = (e: Error) => {
    warn(e.message);
    show(e.message);
  };
  const reload = () => refresh((n) => n + 1);

  useEffect(() => {
    if (!enabled) return;
    let stopped = false,
      socket: WebSocket | undefined,
      retry: number,
      sequence = 0;
    async function sync() {
      const seq = ++sequence;
      const [items, rings] = await Promise.all([
        api<Notice[]>("notifications"),
        api<{ callId: string; expiresAt: string }[]>("notifications/rings"),
      ]);
      if (stopped || seq !== sequence) return;
      inbox(items);
      const next = rings.find((r) => !dismissed.current.has(r.callId));
      if (!next) {
        ring(undefined);
        return;
      }
      const nextInvite = await api<Invitation>("calls/" + next.callId);
      if (!stopped && seq === sequence && !dismissed.current.has(next.callId))
        ring(
          nextInvite.call.endedAt || Date.parse(next.expiresAt) <= Date.now()
            ? undefined
            : { ...nextInvite, expiresAt: next.expiresAt },
        );
    }
    const reconcile = () => void sync().catch(() => {});
    async function listen() {
      try {
        const { ticket } = await api<{ ticket: string }>(
          "notifications/ticket",
          "POST",
        );
        if (stopped) return;
        socket = new WebSocket(
          socketOrigin +
            "/ws/notifications?ticket=" +
            encodeURIComponent(ticket),
        );
        socket.onopen = reconcile;
        socket.onmessage = ({ data }) => {
          if (stopped) return;
          const item = JSON.parse(data);
          if (item.type === "RING_STOP") {
            dismissed.current.add(item.callId);
            ring((old) => (old?.call.id === item.callId ? undefined : old));
          }
          if (item.title) show(item.title + " · " + item.body);
          if (item.category === "EVENT") reload();
          reconcile();
        };
        socket.onclose = () => {
          if (!stopped) retry = window.setTimeout(listen, 3000);
        };
      } catch {
        if (!stopped) retry = window.setTimeout(listen, 5000);
      }
    }
    void listen();
    const timer = setInterval(reconcile, 15000);
    window.addEventListener("online", reconcile);
    return () => {
      stopped = true;
      socket?.close();
      clearTimeout(retry);
      clearInterval(timer);
      window.removeEventListener("online", reconcile);
    };
  }, [enabled]);

  useEffect(() => {
    if (!panel || panel === "Events") return;
    let stop = false;
    warn("");
    async function load() {
      if (panel === "Calls" && roomId) {
        const data = await api<Call[]>("calls/rooms/" + roomId);
        if (!stop) log(data);
      }
      if (panel === "Notifications") {
        const data = await api<Notice[]>("notifications");
        if (!stop) inbox(data);
      }
    }
    const run = () =>
      void load().catch((e) => {
        if (!stop) warn(e.message);
      });
    run();
    const timer = setInterval(run, 7000);
    return () => {
      stop = true;
      clearInterval(timer);
    };
  }, [panel, roomId, revision]);
  useEffect(() => {
    open(undefined);
    log([]);
  }, [roomId]);

  function leave(current: Session, verb = "leave") {
    if (active.current !== current) return;
    active.current = undefined;
    finish({
      id: current.id,
      name: current.name,
      type: current.call.type,
      invitees: current.invitees,
    });
    minimize(false);
    setDialing(undefined);
    setSession(undefined);
    video(undefined);
    warn("");
    void current.room.disconnect();
    if (verb) void action(current.call, verb).catch(() => {});
  }
  useEffect(
    () => () => {
      if (active.current) leave(active.current);
    },
    [],
  );
  useEffect(() => {
    if (!session) return;
    const timer = setInterval(
      () =>
        void action(session.call, "heartbeat").catch((e) => {
          if ([401, 403, 404, 409].includes(e.status)) leave(session);
        }),
      10000,
    );
    return () => clearInterval(timer);
  }, [session]);

  useEffect(() => {
    if (!session || !navigator.mediaDevices) return;
    let stopped = false;
    async function enumerate() {
      const all = await navigator.mediaDevices
        .enumerateDevices()
        .catch(() => []);
      if (!stopped)
        setDevices(all.filter((d) => d.kind === "videoinput" && d.deviceId));
    }
    void enumerate();
    navigator.mediaDevices.addEventListener("devicechange", enumerate);
    return () => {
      stopped = true;
      navigator.mediaDevices.removeEventListener("devicechange", enumerate);
    };
  }, [session, camera, device]);

  useEffect(() => {
    const el = preview.current;
    if (!session || !camera || !el) return;
    const track = camera.mediaStreamTrack;
    el.srcObject = new MediaStream([track]);
    const ended = () =>
      setCameraError(
        "The webcam stopped sending video. Choose another camera or retry.",
      );
    track.addEventListener("ended", ended);
    const check = setTimeout(() => {
      if (!el.videoWidth || el.paused || track.muted)
        setCameraError(
          "No camera picture. Check your webcam shutter or choose another camera, then retry.",
        );
    }, 5000);
    void el.play().catch(() => {
      if (preview.current === el)
        setCameraError("Your camera preview is paused. Select Retry camera.");
    });
    return () => {
      clearTimeout(check);
      track.removeEventListener("ended", ended);
      el.srcObject = null;
    };
  }, [session, camera, device]);

  async function changeCamera(
    current: Session,
    on: boolean,
    id = "",
    restart = false,
  ) {
    const room = current.room;
    setChanging(true);
    setCameraError("");
    try {
      if (restart) {
        video(undefined);
        await room.localParticipant.setCameraEnabled(false);
      }
      if (active.current !== current) return;
      if (
        id &&
        on &&
        id !== device &&
        !(await room.switchActiveDevice("videoinput", id))
      )
        throw Error("Camera unavailable");
      if (active.current !== current) return;
      const pub = await room.localParticipant.setCameraEnabled(on);
      if (active.current !== current) return;
      const track = on ? pub?.videoTrack : undefined;
      if (on && !track) throw Error("Camera unavailable");
      video(track);
      if (track) setDevice(track.mediaStreamTrack.getSettings().deviceId || id);
    } catch (e) {
      if (active.current !== current) return;
      if (!room.localParticipant.isCameraEnabled) video(undefined);
      const name = (e as Error).name;
      setCameraError(
        name === "NotAllowedError"
          ? "Camera blocked. Allow camera access in your browser, then retry."
          : name === "NotFoundError"
            ? "No camera found. Connect or enable your webcam."
            : "Camera unavailable. Check your shutter or choose another camera.",
      );
    } finally {
      if (active.current === current) setChanging(false);
    }
  }

  async function connect(
    id: string,
    name: string,
    type: Kind,
    existing?: Call,
    invitees?: string[],
    linkId?: string,
  ) {
    if (connecting.current || active.current) return;
    connecting.current = true;
    minimize(false);
    finish(undefined);
    viewLink(undefined);
    setBusy(true);
    warn("");
    open(undefined);
    ring(undefined);
    let call: Call | undefined, room: Room | undefined;
    try {
      const { Room, RoomEvent, DisconnectReason } =
        await import("livekit-client");
      const linked = linkId
        ? await api<{ call: Call; host: boolean }>(
            "calls/links/" + linkId + "/join",
            "POST",
          )
        : undefined;
      call = linked
        ? linked.call
        : existing
          ? await api<Call>("calls/" + existing.id + "/join", "POST")
          : await api<Call>("calls/rooms/" + id, "POST", { type, invitees });
      const outgoing =
        !existing && (!linked || linked.host) && !call.answeredAt;
      if (outgoing) setDialing(call);
      dismissed.current.add(call.id);
      // Preserve the audience when an invited participant uses Call again.
      const details = existing
        ? await api<{
            restricted: boolean;
            invited: string[];
            people: Record<string, string>;
            user: number;
          }>("calls/" + call.id)
        : undefined;
      if (details?.restricted) {
        const creator = details.people[String(call.hostId)];
        invitees = [...new Set([creator, ...details.invited])].filter(
          (uid) => uid && uid !== me.uid,
        );
      }
      const ticket = await api<{ url: string; token: string }>(
        "calls/" + call.id + "/token",
        "POST",
      );
      room = new Room({
        publishDefaults: { videoCodec: "vp8", simulcast: false },
        videoCaptureDefaults: {
          resolution: { width: 640, height: 360, frameRate: 24 },
        },
      });
      const current = {
        id,
        room,
        call,
        name,
        host: linked?.host ?? (details ? details.user === call.hostId : true),
        invitees,
      };
      room.on(RoomEvent.Disconnected, (reason) =>
        leave(
          current,
          reason === DisconnectReason.ROOM_DELETED ||
            reason === DisconnectReason.PARTICIPANT_REMOVED
            ? ""
            : "leave",
        ),
      );
      const stopRingback = () =>
        setDialing((old) => (old === current.call ? undefined : old));
      if (outgoing) {
        room.once(RoomEvent.ParticipantConnected, stopRingback);
        room.once(RoomEvent.Disconnected, stopRingback);
      }
      await room.connect(ticket.url, ticket.token);
      if (room.remoteParticipants.size) stopRingback();
      await room.localParticipant.setMicrophoneEnabled(true);
      if (room.state !== "connected") throw Error("Call disconnected");
      active.current = current;
      setSession(current);
      mute(false);
      video(undefined);
      setDevice("");
      setDevices([]);
      setChanging(false);
      setCameraError("");
      if (type === "VIDEO") void changeCamera(current, true);
    } catch (e) {
      setDialing(undefined);
      void room?.disconnect();
      if (call) void action(call, "leave").catch(() => {});
      report(e as Error);
    } finally {
      connecting.current = false;
      setBusy(false);
    }
  }
  const conversation = groups.find((g) => g.id === invite?.room);
  const callerUid = invite?.people?.[String(invite.call.hostId)];
  const caller =
    conversation?.members.find((m) => m.uid === callerUid)?.name ||
    groups.flatMap((g) => g.members).find((m) => m.uid === callerUid)?.name ||
    (invite?.call.recipientId ? conversation?.name : undefined) ||
    "Unknown caller";
  const incomingGroup =
    invite && !invite.call.recipientId
      ? conversation?.name || "Group call"
      : undefined;
  const unread = notices.filter((n) => !n.readAt).length;
  const start = (type: Kind, ids?: string[]) => {
    if (active.current) {
      minimize(false);
      return;
    }
    if (group) void connect(group.id, group.name, type, undefined, ids);
  };
  const history = () =>
    active.current
      ? minimize(false)
      : group
        ? open("Calls")
        : show("Choose a conversation to see its calls");
  const calendar = (create = false) => {
    if (!group || group.direct)
      return show("Choose a group to schedule an event");
    setCreating(create);
    open("Events");
  };
  const bell = (
    <button title="Notifications" onClick={() => open("Notifications")}>
      <Bell />
      {unread > 0 && <strong>{unread}</strong>}
    </button>
  );
  const update = (promise: Promise<unknown>) =>
    void promise.then(reload).catch(report);
  const incoming = invite && !session && !busy && !link ? invite : undefined;
  const visible = !!(busy || panel || session || ended || link || linkBusy);
  const linkedGroup = groups.find((g) => g.id === link?.room);
  const overlay = createPortal(
    <>
      {panel === "Events" && group && (
        <EventPopup
          key={group.id}
          group={group}
          create={creating}
          suspended={!!incoming}
          close={() => open(undefined)}
        />
      )}
      {dialing && (
        <audio
          key={dialing.id}
          className="outgoingRingback"
          ref={ringback}
          src="/circle-ring.wav"
          loop
        />
      )}
      {incoming && (
        <IncomingCall
          key={incoming.call.id}
          quiet={preferences[incoming.room]?.quiet}
          caller={caller}
          group={incomingGroup}
          type={incoming.call.type}
          onOpen={() =>
            void connect(
              incoming.room,
              incomingGroup || caller,
              incoming.call.type,
              incoming.call,
            )
          }
          onIgnore={() => {
            dismissed.current.add(incoming.call.id);
            ring(undefined);
            if (incoming.call.recipientId)
              void action(incoming.call, "decline").catch(report);
          }}
        />
      )}
      {session && mini && (
        <button className="returnCall" onClick={() => minimize(false)}>
          Return to call · {session.name}
        </button>
      )}
      <div
        hidden={!visible || panel === "Events" || (!!session && mini)}
        className={
          "featureBackdrop" + (session || ended ? " callBackdrop" : "")
        }
      >
        <section
          role="dialog"
          aria-modal="true"
          aria-label={session?.name || panel || "Call"}
        >
          {busy || linkBusy ? (
            <h2>Connecting…</h2>
          ) : session ? (
            <CallWindow
              session={session}
              group={groups.find((g) => g.id === session.id)}
              muted={muted}
              camera={!!camera}
              changing={changing}
              toggleMic={async () => {
                try {
                  const next = !muted;
                  await session.room.localParticipant.setMicrophoneEnabled(
                    !next,
                  );
                  mute(next);
                  await api("calls/" + session.call.id + "/mute", "PATCH", {
                    muted: next,
                  });
                } catch (e) {
                  report(e as Error);
                }
              }}
              toggleCamera={() => void changeCamera(session, !camera, device)}
              minimize={(chat) => {
                minimize(true);
                if (chat) choose(session.id);
              }}
              hangup={(end) => leave(session, end ? "end" : "leave")}
              problem={cameraError || error}
              settings={
                <>
                  {(camera || cameraError) && devices.length > 0 && (
                    <label className="cameraChoice">
                      Camera
                      <select
                        disabled={changing}
                        value={device}
                        onChange={(e) =>
                          void changeCamera(session, true, e.target.value)
                        }
                      >
                        {!devices.some((d) => d.deviceId === device) && (
                          <option value="" disabled>
                            Choose camera
                          </option>
                        )}
                        {devices.map((d, i) => (
                          <option key={d.deviceId} value={d.deviceId}>
                            {d.label || "Camera " + (i + 1)}
                          </option>
                        ))}
                      </select>
                    </label>
                  )}
                  {cameraError && (
                    <p role="alert">
                      {cameraError}{" "}
                      <button
                        disabled={changing}
                        onClick={() =>
                          void changeCamera(session, true, "", true)
                        }
                      >
                        Retry camera
                      </button>
                    </p>
                  )}
                </>
              }
            >
              <figure className="selfView">
                <video
                  ref={preview}
                  data-local="true"
                  aria-label="Your camera"
                  autoPlay
                  muted
                  playsInline
                />
                <figcaption>You</figcaption>
              </figure>
            </CallWindow>
          ) : link ? (
            <>
              <button
                className="closeFeature"
                aria-label="Close"
                onClick={() => viewLink(undefined)}
              >
                <X />
              </button>
              <h2>{label(link.type)}</h2>
              <p>{linkedGroup?.name || "Call invitation"}</p>
              {link.startsAt && <p>Scheduled for {date(link.startsAt)}</p>}
              <button
                onClick={() => {
                  if (link.startsAt && Date.parse(link.startsAt) > Date.now()) {
                    warn("This call has not started yet.");
                    return;
                  }
                  const existing = link.expiresAt
                    ? undefined
                    : { id: link.id, type: link.type, startedAt: "" };
                  void connect(
                    link.room,
                    linkedGroup?.name || label(link.type),
                    link.type,
                    existing,
                    undefined,
                    link.expiresAt ? link.id : undefined,
                  );
                }}
              >
                Join call
              </button>
            </>
          ) : ended ? (
            <CallEnded
              ended={ended}
              close={() => finish(undefined)}
              message={() => {
                finish(undefined);
                choose(ended.id);
              }}
              again={() =>
                void connect(
                  ended.id,
                  ended.name,
                  ended.type,
                  undefined,
                  ended.invitees,
                )
              }
            />
          ) : (
            panel &&
            panel !== "Events" && (
              <>
                <button
                  className="closeFeature"
                  aria-label="Close"
                  onClick={() => open(undefined)}
                >
                  <X />
                </button>
                <h2>{panel}</h2>
                {panel !== "Notifications" && <p>{group?.name}</p>}
                {panel === "Notifications" && (
                  <>
                    {unread > 0 && (
                      <button
                        onClick={() =>
                          update(api("notifications/read-all", "PATCH"))
                        }
                      >
                        Mark all read
                      </button>
                    )}
                    {!notices.length && <p>No notifications yet.</p>}
                    {notices.map((n) => (
                      <div key={n.id}>
                        <strong>{n.title}</strong>
                        <p>{n.body}</p>
                        <small>{date(n.createdAt)}</small>
                        {!n.readAt && (
                          <button
                            onClick={() =>
                              update(
                                api("notifications/" + n.id + "/read", "PATCH"),
                              )
                            }
                          >
                            Mark read
                          </button>
                        )}
                      </div>
                    ))}
                  </>
                )}
                {panel === "Calls" && group && (
                  <>
                    <button onClick={() => start("AUDIO")}>Voice call</button>
                    <button onClick={() => start("VIDEO")}>Video call</button>
                    {calls.map((c) => (
                      <div key={c.id}>
                        {label(c.type)} · {date(c.startedAt)}{" "}
                        {c.endedAt ? (
                          c.outcome
                        ) : (
                          <button
                            onClick={() =>
                              void connect(group.id, group.name, c.type, c)
                            }
                          >
                            Join
                          </button>
                        )}
                      </div>
                    ))}
                  </>
                )}
              </>
            )
          )}
          {!session && error && <p role="alert">{error}</p>}
        </section>
      </div>
    </>,
    document.body,
  );
  return { overlay, start, history, calendar, bell, visit };
}
