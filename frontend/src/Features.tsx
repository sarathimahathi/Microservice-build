import {CallHistory} from "./CallHistory";
import { socketOrigin } from "./endpoints";
import { EventPopup } from "./EventPopup";
import "./features.css";
import { CallWindow, CallEnded, IncomingCall, type Ended } from "./CallWindow";
import { callUrl, parseLink, type MeetingLink } from "./CallMenu";
import { readInvitation } from "./invitations";
import { useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { Bell, X } from "lucide-react";
import type { Room, LocalVideoTrack } from "livekit-client";
import { api, me, type Group } from "./api";
import { alertUser, BrowserAlerts } from "./BrowserAlerts";
import { subscribe } from "./realtime";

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
  eventId?: string;
  id: string;
  title: string;
  body: string;
  category: string;
  readAt?: string;
  createdAt: string;
};
export type Session = {
  id: string;
  guest?: boolean;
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
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
function scheduled(n: Notice) {
  return n.title === "Event reminder" &&
    (n.eventId?.startsWith("direct-reminder-") || n.eventId?.startsWith("meeting:"));
}
function noticeText(notice: Notice) {
  const match = /^(Voice call|Video call) starts at (.+)$/.exec(notice.body);
  if (notice.title !== "Event reminder" || !match) return notice.body;
  const start = Date.parse(match[2]);
  if (!Number.isFinite(start)) return notice.body;
  const remainingMs = start - Date.now();
  if (remainingMs > 0 && remainingMs <= 61000)
    return match[1] + (remainingMs < 30000 ? " starts in less than a minute" : " starts in 1 minute");
  return match[1] + " · " + date(match[2]);
}
const label = (type: Kind) => (type === "VIDEO" ? "Video call" : "Voice call");

export function useFeatures(
  enabled: boolean,
  groups: Group[],
  group: Group | undefined,
  show: (s: string) => void,
  choose: (id: string) => void,
  preferences:Record<string,{quiet?:boolean}>,
  chatCounts: Record<string, number>,
  stars: string[],
  joined: (group: Group) => void,
) {
  const [panel, open] = useState<Panel>();
  const [notices, inbox] = useState<Notice[]>([]);
  const [creating, setCreating] = useState(false);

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
  const [pendingCall, setPendingCall] = useState("");
  const [accessError, setAccessError] = useState("");
  const [joining, setJoining] = useState(false);
  const initialLink = useRef(location.href);
  const [linkBusy, resolving] = useState(false);
  function clearCallUrl() {
    if (parseLink(location.href)) window.history.replaceState({}, "", "/");
  }
  async function openReminder(id: string) {
    if (!uuid.test(id)) return;
    if (active.current || connecting.current) {
      show("Finish your current call before joining another.");
      return;
    }
    try {
      const notice = await api<Notice>("notifications/" + id);
      if (!scheduled(notice)) throw Error();
      const ref = notice.eventId!;
      let meeting: string;
      if (ref.startsWith("direct-reminder-")) {
        meeting = ref.slice("direct-reminder-".length);
      } else {
        const [, groupId, eventId] = ref.split(":");
        if (!uuid.test(groupId) || !uuid.test(eventId)) throw Error();
        const event = await api<{venue:string; cancelled:boolean}>("events/" + groupId + "/" + eventId);
        const invitation = readInvitation(event.venue);
        if (event.cancelled || invitation?.kind !== "meeting") throw Error();
        meeting = invitation.id;
      }
      if (!uuid.test(meeting)) throw Error();
      await visit(callUrl(meeting));
    } catch {
      open("Notifications");
      warn("This call is unavailable. Check your account and connection or reopen the invitation in chat.");
    }
  }
  async function visit(url: string, afterJoin = false) {
    const parsed = parseLink(url);
    if (!parsed || active.current || connecting.current) return;
    setAccessError("");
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
      setPendingCall("");
      clearCallUrl();
    } catch (e) {
      if ((e as { status?: number }).status === 403) {
        setPendingCall(url);
        if (afterJoin) setAccessError("You joined the group, but this call still requires an invitation from the host.");
      } else {
        setPendingCall("");
        show("Call unavailable. Check your connection or request a new link.");
      }
    } finally {
      resolving(false);
    }
  }
  async function joinForCall(value: string) {
    if (joining) return;
    const invite = readInvitation(value.trim());
    if (invite?.kind !== "join") {
      setAccessError("Paste a group invitation link from the group owner.");
      return;
    }
    setJoining(true);
    setAccessError("");
    try {
      const group = await api<Group>("groups/join/" + invite.id, "POST", {});
      joined(group);
      await visit(pendingCall, true);
    } catch (e) {
      setAccessError((e as Error).message);
    } finally {
      setJoining(false);
    }
  }
  useEffect(() => {
    if (!enabled || !parseLink(initialLink.current)) return;
    void visit(initialLink.current);
    initialLink.current = "";
  }, [enabled]);
  const active = useRef<Session | undefined>(undefined);
  const dismissed = useRef(new Set<string>());
  const connecting = useRef(false);
  const lastHangup = useRef<{
    room: string;
    time: number;
    released: Promise<unknown>;
  } | undefined>(undefined);
  const roomId = group?.id;
  const report = (e: Error) => {
    warn(e.message);
    show(e.message);
  };
  const reload = () => refresh((n) => n + 1);
  const alerted = useRef(new Set<number>());
  const [popup, setPopup] = useState<{ id: number; room: string; sender: string; preview: string }>();
  const popupGroup = groups.find(g => g.id === popup?.room);
  useEffect(() => {
    if (!popup) return;
    const timer = window.setTimeout(() => setPopup(undefined), 5500);
    return () => clearTimeout(timer);
  }, [popup]);
  useEffect(() => {
    if (!enabled) return;
    return subscribe((event) => {
      if (event.type === "deleted") {
        setPopup(old => old?.id === event.id ? undefined : old);
        return;
      }
      if (event.type !== "message") return;
      const m = event.message;
      if (m.sender === me.uid || m.deleted || preferences[m.room]?.quiet ||
          alerted.current.has(m.id)) return;
      alerted.current.add(m.id);
      if (alerted.current.size > 500)
        alerted.current.delete(alerted.current.values().next().value!);
      if (document.visibilityState === "visible") {
        const preview = m.unavailable ? "New message" :
          m.body.trim().slice(0, 140) || (m.mime?.startsWith("image/") ? "Photo" : "Attachment");
        setPopup({ id: m.id, room: m.room, sender: m.name, preview });
      }
      if (!document.hasFocus() || document.visibilityState !== "visible")
        alertUser("You have a new message.", "chat-" + m.room, m.room);
    });
  }, [enabled, preferences]);

  useEffect(() => {
    if (!enabled || !("serviceWorker" in navigator)) return;
    const url = new URL(location.href);
    const reminder = url.searchParams.get("reminder");
    if (reminder && uuid.test(reminder)) {
      url.searchParams.delete("reminder");
      window.history.replaceState({}, "", url);
      void openReminder(reminder);
    } else if (url.searchParams.get("inbox") === "1") {
      url.searchParams.delete("inbox");
      window.history.replaceState({}, "", url);
      open("Notifications");
    }
    function clicked({ data }: MessageEvent) {
      if (data?.type !== "loopzyy-notice") return;
      if (data.reminder) return void openReminder(data.reminder);
      if (!data.inbox && data.uid !== me.uid) return;
      if (data.room && groups.some((g) => g.id === data.room)) {
        open(undefined);
        choose(data.room);
      } else open("Notifications");
    }
    navigator.serviceWorker.addEventListener("message", clicked);
    return () => navigator.serviceWorker.removeEventListener("message", clicked);
  }, [enabled, groups, choose]);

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
            window.dispatchEvent(new Event("calls-changed"));
            dismissed.current.add(item.callId);
            ring((old) => (old?.call.id === item.callId ? undefined : old));
          }
          if (item.title) {
            show(item.title + " · " + noticeText(item));
            if (item.category !== "CHAT" && item.category !== "CALL")
              alertUser(item.title === "Event reminder" ? noticeText(item) : "You have a new notification.", "notice-" + item.id, undefined, scheduled(item) ? item.id : undefined);
          }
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
    reconcile();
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
    if (panel !== "Notifications") return;
    let stop = false;
    warn("");
    async function load() {
      const data = await api<Notice[]>("notifications");
      if (!stop) inbox(data);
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
    open(old => old === "Notifications" ? old : undefined);
  }, [roomId]);

  function leave(current: Session, verb = "leave") {
    if (active.current !== current) return;
    active.current = undefined;
    finish({
      id: current.id,
      name: current.name,
      type: current.call.type,
      invitees: current.invitees,
      guest: current.guest,
    });
    minimize(false);
    setDialing(undefined);
    setSession(undefined);
    video(undefined);
    warn("");
    // The remote peer can receive RoomDeleted before the DB transaction commits.
    lastHangup.current = {
      room: current.id,
      time: Date.now(),
      released: Promise.allSettled([
        current.room.disconnect(),
        ...(verb ? [action(current.call, verb)] : []),
      ]).finally(() => {
        const refresh = () => window.dispatchEvent(new Event("calls-changed"));
        refresh();
        // A remote disconnect can arrive just before the host commits the end time.
        if (!verb) window.setTimeout(refresh, 1200);
      }),
    };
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
    if (!session || !camera || !el || changing) return;
    // LiveKit reattaches the replacement track when a camera is restarted.
    camera.attach(el);
    let disposed = false, retried = false, recovering = false;
    let lastTime = -1, stalled = 0;
    const check = window.setInterval(async () => {
      if (disposed || recovering || active.current !== session) return;
      const track = camera.mediaStreamTrack;
      if (el.videoWidth && !el.paused && el.currentTime > lastTime &&
          track.readyState === "live" && !track.muted) {
        lastTime = el.currentTime;
        stalled = 0;
        setCameraError("");
        return;
      }
      if (document.hidden || ++stalled < 5) return;
      if (retried || camera.isMuted) {
        setCameraError("No camera picture. Check your webcam or select Retry camera.");
        return;
      }
      // Give LiveKit's own recovery time first. Never switch to another
      // physical camera, prompt for permission again, or retry indefinitely.
      recovering = retried = true;
      try {
        const permission = await navigator.permissions.query({ name: "camera" as PermissionName });
        if (disposed || active.current !== session || camera.isMuted) return;
        if (permission.state !== "granted" || !device) throw Error();
        await camera.restartTrack({
          deviceId: { exact: device },
          resolution: { width: 320, height: 240, frameRate: 15 },
        });
        stalled = 0;
        lastTime = -1;
      } catch {
        if (!disposed) setCameraError("Camera unavailable. Select Retry camera.");
      } finally {
        recovering = false;
      }
    }, 1000);
    return () => {
      disposed = true;
      clearInterval(check);
      camera.detach(el);
    };
  }, [session, camera, device, changing]);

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
      const previous = lastHangup.current;
      await previous?.released;
      async function startCall() {
        // Only retry explicit conflicts immediately after a same-chat hangup.
        // A timeout could mean a call was created, so never replay it.
        for (const delay of [0, 300, 700, 1500]) {
          if (delay) await new Promise(resolve => setTimeout(resolve, delay));
          try {
            return await api<Call>("calls/rooms/" + id, "POST", { type, invitees });
          } catch (e) {
            if ((e as { status?: number }).status !== 409 ||
                previous?.room !== id || Date.now() - previous.time > 10000 ||
                delay === 1500) throw e;
          }
        }
        throw Error("Previous call is still closing.");
      }
      const { Room, RoomEvent, DisconnectReason } =
        await import("livekit-client");
      const linked = linkId
        ? await api<{ call: Call; host: boolean; guest?: boolean }>(
            "calls/links/" + linkId + "/join",
            "POST",
          )
        : undefined;
      call = linked
        ? linked.call
        : existing
          ? await api<Call>("calls/" + existing.id + "/join", "POST")
          : await startCall();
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
        guest: linked?.guest,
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
      : open("Calls");
  const calendar = (create = false) => {
    if (!group || group.direct)
      return show("Choose a group to schedule an event");
    setCreating(create);
    open("Events");
  };
  const unreadChats = groups.filter(g => !preferences[g.id]?.quiet && chatCounts[g.id] > 0);
  const totalUnread = unreadChats.reduce((n, g) => n + chatCounts[g.id], unread);
  const bell = (
    <button title="Notifications" onClick={() => open("Notifications")}>
      <Bell />
      {totalUnread > 0 && <strong>{totalUnread > 99 ? "99+" : totalUnread}</strong>}
    </button>
  );
  const update = (promise: Promise<unknown>) =>
    void promise.then(reload).catch(report);
  const incoming = invite && !session && !busy && !link && !pendingCall && !linkBusy ? invite : undefined;
  const quiet = incoming && preferences[incoming.room]?.quiet;
  useEffect(() => {
    if (incoming && !quiet)
      alertUser("Incoming " + label(incoming.call.type).toLowerCase(), "call-" + incoming.call.id, incoming.room);
    if (!incoming || quiet || !("serviceWorker" in navigator)) return;
    return () => {
      void navigator.serviceWorker.getRegistration("/").then(async reg=>{
        if (!reg) return;
        for (const item of await reg.getNotifications({tag:"loopzyy-ring"})) item.close();
      }).catch(()=>{});
    };
  }, [incoming?.call.id, quiet]);
  const visible = !!(busy || panel || session || ended || link || linkBusy || pendingCall);
  const linkedGroup = groups.find((g) => g.id === link?.room);
  const overlay = createPortal(
    <>
      {enabled && popup && !preferences[popup.room]?.quiet && (
        <div className="messagePopup" role="status" key={popup.id}>
          <button className="popupChat" onClick={() => {
            open(undefined);
            choose(popup.room);
            setPopup(undefined);
          }}>
            <span className="popupInitial" aria-hidden="true">
              {(popupGroup?.name || popup.sender || "L").slice(0, 1).toUpperCase()}
            </span>
            <span className="popupContent">
              <strong>{popupGroup?.name || popup.sender}</strong>
              <span>{popupGroup && !popupGroup.direct && <b>{popup.sender}: </b>}{popup.preview}</span>
            </span>
          </button>
          <button aria-label="Dismiss message notification" onClick={() => setPopup(undefined)}>
            <X size={18} />
          </button>
        </div>
      )}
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
          ) : pendingCall ? (
            <>
              <button className="closeFeature" aria-label="Close" disabled={joining}
                onClick={() => { setPendingCall(""); clearCallUrl(); }}>
                <X />
              </button>
              <h2>Call invitation</h2>
              <p>Only invited chat members can join. For a group call, ask the owner for a group invitation and paste it here.</p>
              <form onSubmit={(event) => {
                event.preventDefault();
                void joinForCall(String(new FormData(event.currentTarget).get("invitation") || ""));
              }}>
                <label>Group invitation link
                  <input type="url" name="invitation" required disabled={joining}
                    placeholder="https://…" autoComplete="off" style={{width:"100%", boxSizing:"border-box"}} />
                </label>
                {accessError && <p role="alert">{accessError}</p>}
                <button disabled={joining}>{joining ? "Joining…" : "Join group and return to call"}</button>
              </form>
              <button disabled={joining} onClick={() => void visit(pendingCall)}>Check access again</button>
            </>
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
                    <BrowserAlerts />
                    {unreadChats.map(chat => (
                      <div key={chat.id}>
                        <strong>{chat.name}</strong>
                        <button onClick={() => { open(undefined); choose(chat.id); }}>
                          Open chat · {chatCounts[chat.id]} unread
                        </button>
                      </div>
                    ))}
                    {unread > 0 && (
                      <button
                        onClick={() =>
                          update(api("notifications/read-all", "PATCH"))
                        }
                      >
                        Mark all read
                      </button>
                    )}
                    {!notices.length && !unreadChats.length && <p>No notifications yet.</p>}
                    {notices.map((n) => (
                      <div key={n.id}>
                        <strong>{n.title}</strong>
                        <p>{noticeText(n)}</p>
                        <small>{date(n.createdAt)}</small>
                        {scheduled(n) && <button onClick={() => void openReminder(n.id)}>Open scheduled call</button>}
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
                {panel === "Calls" && (
                  <>
                    {group && <><button onClick={() => start("AUDIO")}>Voice call</button>
                    <button onClick={() => start("VIDEO")}>Video call</button></>}
                    <CallHistory groups={groups} stars={stars}
                      chat={id=>{open(undefined);choose(id)}}
                      dial={(g,type,c)=>void connect(g.id,g.name,type,c)}/>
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
