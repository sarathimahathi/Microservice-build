import { useEffect, useState, useRef, type ReactNode } from "react";
import type { RemoteTrack, RemoteParticipant } from "livekit-client";
import {
  Video,
  VideoOff,
  Send,
  Phone,
  Mic,
  MicOff,
  ChevronDown,
  MonitorUp,
  Hand,
  Users,
  Smile,
  MessageSquare,
  Link2,
  Minimize2,
  Maximize2,
  Minus,
  X,
  Lock,
  MessageCircle,
  UserRound,
  Volume2,
  VolumeX,
  ScreenShareOff,
} from "lucide-react";
import { api, me, type Group } from "./api";
import type { Session, Kind } from "./Features";
import { sendOrQueue } from "./outbox";
import { callUrl } from "./CallMenu";

function RemoteMedia({ track }: { track: RemoteTrack }) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const el = track.attach();
    ref.current?.append(el);
    void el.play().catch(() => {});
    return () => {
      track.detach(el);
      el.remove();
    };
  }, [track]);
  return (
    <div
      ref={ref}
      className={track.kind === "audio" ? "audioSlot" : "videoSlot"}
    />
  );
}
function Avatar({ group = false }: { group?: boolean }) {
  return (
    <span className="callAvatar">{group ? <Users /> : <UserRound />}</span>
  );
}
export function IncomingCall({
  quiet,
  group,
  caller,
  type,
  onOpen,
  onIgnore,
}: {
  quiet?:boolean;
  group?: string;
  caller: string;
  type: Kind;
  onOpen: () => void;
  onIgnore: () => void;
}) {
  const dialog = useRef<HTMLDialogElement>(null);
  const ringtone = useRef<HTMLAudioElement>(null);
  const [sound, setSound] = useState<"playing" | "blocked" | "silent">(
    "playing",
  );
  function playRing() {
    const audio = ringtone.current;
    if (!audio) return;
    void audio
      .play()
      .then(() => {
        if (!audio.paused) setSound("playing");
      })
      .catch((e) => {
        if (e.name !== "AbortError") setSound("blocked");
      });
  }
  useEffect(() => {
    const audio = ringtone.current!;
    if(quiet){setSound("silent");return}
    audio.volume = 0.82;
    playRing();
    const stop = () => {
      audio.pause();
      audio.currentTime = 0;
    };
    window.addEventListener("pagehide", stop);
    return () => {
      window.removeEventListener("pagehide", stop);
      stop();
    };
  }, [quiet]);
  const video = type === "VIDEO";
  useEffect(() => {
    const el = dialog.current!;
    el.showModal();
    el.querySelector("h2")?.focus();
    return () => el.close();
  }, []);
  return (
    <dialog
      ref={dialog}
      className="incomingCall"
      aria-labelledby="ring-name"
      aria-describedby="ring-description"
      onCancel={(e) => {
        e.preventDefault();
        onIgnore();
      }}
    >
      <audio ref={ringtone} src="/circle-ring.wav" loop preload="auto" />
      <div className="ringBar">
        <span>
          <MessageCircle aria-hidden="true" />
          LooPzyy
        </span>
        <button
          className="ringSound"
          onClick={() => {
            if (sound === "playing") {
              ringtone.current?.pause();
              setSound("silent");
            } else playRing();
          }}
        >
          {sound === "playing" ? <Volume2 /> : <VolumeX />}
          {sound === "playing"
            ? "Silence"
            : sound === "blocked"
              ? "Enable ringtone"
              : "Resume ringtone"}
        </button>
        <button aria-label="Close incoming call" onClick={onIgnore}>
          <X />
        </button>
      </div>
      <div className="ringIdentity">
        <div className="ringPortrait" aria-hidden="true">
          <Avatar group={!!group} />
          <span className="ringBadge">{video ? <Video /> : <Phone />}</span>
        </div>
        <h2 tabIndex={-1} id="ring-name">
          {group || caller}
        </h2>
        <div id="ring-description">
          <p>
            {group ? "Group " : "Incoming "}
            {video ? "video" : "voice"} call
          </p>
          {group && <p className="ringFrom">From {caller}</p>}
        </div>
      </div>
      <div className="ringActions">
        <button onClick={onOpen}>Open</button>
        <button onClick={onIgnore}>Ignore</button>
      </div>
    </dialog>
  );
}

function TitleBar({
  close,
  children,
}: {
  close: () => void;
  children?: ReactNode;
}) {
  return (
    <div className="callBar">
      <span>
        <MessageCircle />
        LooPzyy
      </span>
      <small>
        <Lock />
        Encrypted transport
      </small>
      <div>
        {children}
        <button
          title={children ? "Close window and keep call running" : "Close"}
          onClick={close}
        >
          <X />
        </button>
      </div>
    </div>
  );
}
export type Ended = {
  id: string;
  guest?: boolean;
  name: string;
  type: Kind;
  invitees?: string[];
};
export function CallEnded({
  ended,
  close,
  again,
  message,
}: {
  ended: Ended;
  close: () => void;
  again: () => void;
  message: () => void;
}) {
  return (
    <>
      <TitleBar close={close} />
      <div className="endStage">
        <Avatar />
        <h2>{ended.name}</h2>
        <p>Call ended</p>
        <div>
          {!ended.guest && <button onClick={message}>
            <span>
              <MessageSquare />
            </span>
            Message
          </button>}
          {!ended.guest && <button onClick={again}>
            <span>
              <Phone />
            </span>
            Call again
          </button>}
          <button onClick={close}>
            <span>
              <X />
            </span>
            Close
          </button>
        </div>
      </div>
    </>
  );
}

type Props = {
  session: Session;
  group?: Group;
  camera: boolean;
  changing: boolean;
  muted: boolean;
  toggleCamera: () => void;
  toggleMic: () => void;
  hangup: (end: boolean) => void;
  minimize: (chat: boolean) => void;
  children: ReactNode;
  settings: ReactNode;
  problem: string;
};
type Roster = { people: Record<string, string>; invited: string[] };
const reactions = ["👏", "❤️", "😂", "👍", "🎉"];
export function CallWindow({
  session,
  group,
  camera,
  changing,
  muted,
  toggleCamera,
  toggleMic,
  hangup,
  minimize,
  children,
  settings,
  problem,
}: Props) {
  const { room, call } = session;
  const [sidebar, side] = useState(() => window.innerWidth > 700);
  const [large, expand] = useState(false);
  const [peers, participants] = useState<RemoteParticipant[]>([]);
  const [roster, setRoster] = useState<Roster>({ people: {}, invited: [] });
  const [popup, pop] = useState("");
  const [sending, setSending] = useState(false);
  const canInviteGuests = !!group && !group.direct && !session.invitees;
  const liveLink = useRef<{callId: string; url: string} | undefined>(undefined);
  async function shareUrl() {
    if (!canInviteGuests) return callUrl(call.id, true);
    if (liveLink.current?.callId === call.id) return liveLink.current.url;
    const link = await api<{id: string}>("calls/" + call.id + "/links", "POST");
    const url = callUrl(link.id);
    liveLink.current = {callId: call.id, url};
    return url;
  }
  async function sendLink() {
    if (!group || sending || session.invitees) return;
    setSending(true);
    try {
      await sendOrQueue(
        group,
        (call.type === "VIDEO" ? "Video" : "Voice") +
          " call in progress\n" +
            await shareUrl(),
      );
      pop("");
      flash("Call invitation queued");
    } catch (e) {
      fail((e as Error).message);
    } finally {
      setSending(false);
    }
  }
  const [error, fail] = useState("");
  const [hands, raise] = useState<string[]>([]);
  const [toast, flash] = useState("");
  const [screen, sharing] = useState(false);
  const [audio, enable] = useState(false);
  const [mics, microphones] = useState<MediaDeviceInfo[]>([]);
  const [elapsed, tick] = useState(0);
  const names = useRef<Record<string, string>>({});
  const display = (id: string) => names.current[id] || "Participant";
  const local = room.localParticipant.identity;
  const hand = hands.includes(local);
  const members = group?.members ?? [];
  const title =
    (group?.direct ? "" : "Group ") +
    (call.type === "VIDEO" ? "video" : "voice") +
    " call";
  names.current = Object.fromEntries(
    Object.entries(roster.people).map(([id, uid]) => [
      id,
      uid === me.uid
        ? "You"
        : members.find((m) => m.uid === uid)?.name || "Participant",
    ]),
  );
  const joined = new Set(peers.map((p) => roster.people[p.identity]));
  function signal(id: string, value: string) {
    if (value === "up" || value === "down")
      raise((old) =>
        value === "up"
          ? [...new Set([...old, id])]
          : old.filter((k) => k !== id),
      );
    else if (reactions.includes(value))
      flash((id === local ? "You" : display(id)) + " " + value);
  }
  async function broadcast(value: string) {
    pop("");
    try {
      await room.localParticipant.publishData(new TextEncoder().encode(value), {
        reliable: true,
        topic: "circle-reactions",
      });
      signal(local, value);
    } catch (e) {
      fail((e as Error).message);
    }
  }
  useEffect(() => {
    if (!toast) return;
    const t = setTimeout(() => flash(""), 3000);
    return () => clearTimeout(t);
  }, [toast]);
  useEffect(() => {
    let disposed = false;
    const remove: Array<() => void> = [];
    const timer = setInterval(
      () =>
        tick(
          Math.max(
            0,
            Math.floor((Date.now() - Date.parse(call.startedAt)) / 1000),
          ),
        ),
      1000,
    );
    function refresh() {
      participants([...room.remoteParticipants.values()]);
      sharing(room.localParticipant.isScreenShareEnabled);
      enable(!room.canPlaybackAudio);
    }
    function roster() {
      refresh();
      void api<Roster>("calls/" + call.id)
        .then((v) => {
          if (!disposed) setRoster(v);
        })
        .catch(() => {});
    }
    void import("livekit-client").then(({ RoomEvent: E }) => {
      if (disposed) return;
      const data = (
        bytes: Uint8Array,
        p?: RemoteParticipant,
        _kind?: unknown,
        topic?: string,
      ) => {
        if (p && topic === "circle-reactions" && bytes.length < 32)
          signal(p.identity, new TextDecoder().decode(bytes));
      };
      room.on(E.DataReceived, data);
      remove.push(() => room.off(E.DataReceived, data));
      for (const event of [
        E.TrackSubscribed,
        E.TrackUnsubscribed,
        E.TrackMuted,
        E.TrackUnmuted,
        E.LocalTrackUnpublished,
        E.LocalTrackPublished,
        E.AudioPlaybackStatusChanged,
      ]) {
        room.on(event, refresh);
        remove.push(() => room.off(event, refresh));
      }
      for (const event of [E.ParticipantConnected, E.ParticipantDisconnected]) {
        room.on(event, roster);
        remove.push(() => room.off(event, roster));
      }
      roster();
    });
    void navigator.mediaDevices
      .enumerateDevices()
      .then((all) => microphones(all.filter((d) => d.kind === "audioinput")))
      .catch(() => {});
    return () => {
      disposed = true;
      clearInterval(timer);
      remove.forEach((fn) => fn());
    };
  }, [room, call]);
  function tool(key: string) {
    pop(popup === key ? "" : key);
    fail("");
  }
  const invited = roster.invited.filter(
    (id) => id !== me.uid && !joined.has(id),
  );
  const end = () => hangup(session.host);
  return (
    <div className={"callFrame" + (large ? " enlarged" : "")}>
      <TitleBar close={() => minimize(false)}>
        <button title="Minimize" onClick={() => minimize(false)}>
          <Minus />
        </button>
        <button
          title={large ? "Restore" : "Maximize"}
          onClick={() => expand(!large)}
        >
          {large ? <Minimize2 /> : <Maximize2 />}
        </button>
      </TitleBar>
      <div className="callBody">
        <div className="callStage" onClick={() => pop("")}>
          <p className="callState">
            {!peers.length
              ? "Waiting for others to join…"
              : session.name +
                " · " +
                Math.floor(elapsed / 60) +
                ":" +
                String(elapsed % 60).padStart(2, "0")}
          </p>
          <div className={"callTracks" + (peers.length ? " together" : "")}>
            {peers.map((p) => {
              const tracks = Array.from(p.trackPublications.values()).flatMap(
                (t) => (t.track && !t.isMuted ? [t.track] : []),
              );
              return (
                <div className="peerTile" key={p.sid}>
                  {tracks.map((t) => (
                    <RemoteMedia key={t.sid} track={t} />
                  ))}
                  {!tracks.some((t) => t.kind === "video") && <Avatar />}
                  <span>
                    {hands.includes(p.identity) ? "✋ " : ""}
                    {display(p.identity)}
                  </span>
                </div>
              );
            })}
            {camera ? (
              children
            ) : (
              <div className="peerTile localVoice">
                <Avatar />
                <strong>{hand ? "✋ " : ""}You</strong>
                <small>{muted ? "Muted" : "••••••••••"}</small>
              </div>
            )}
          </div>
          {toast && (
            <div role="status" className="callReaction">
              {toast}
            </div>
          )}
        </div>
        {sidebar && (
          <div className="callPeople">
            <button
              className="hidePeople"
              title="Hide participants"
              onClick={() => side(false)}
            >
              <X />
            </button>
            <Avatar group={!group?.direct} />
            <h2>{session.name}</h2>
            <p>{title}</p>
            <hr />
            {peers.length > 0 && (
              <>
                <h3>In call</h3>
                {peers.map((p) => (
                  <div key={p.sid}>
                    <Avatar />
                    {display(p.identity)}
                    {hands.includes(p.identity) && <Hand />}
                    {!p.isMicrophoneEnabled && <MicOff />}
                  </div>
                ))}
              </>
            )}
            {!!invited.length && (
              <>
                <h3>Invited</h3>
                {invited.map((uid) => (
                  <div key={uid}>
                    <Avatar />
                    {members.find((m) => m.uid === uid)?.name || "Member"}
                  </div>
                ))}
              </>
            )}
            {session.host && !group?.direct && (
              <button className="leaveOnly" onClick={() => hangup(false)}>
                Leave
              </button>
            )}
          </div>
        )}
      </div>
      {(problem || error) && (
        <div className="callProblem" role="alert">
          {problem || error}
          <button onClick={() => tool("camera")}>Devices</button>
        </div>
      )}
      <div className="callDock">
        <div className="devicePair">
          <button
            title={camera ? "Camera off" : "Camera on"}
            disabled={changing}
            onClick={toggleCamera}
          >
            {camera ? <Video /> : <VideoOff />}
          </button>
          <button title="Camera settings" onClick={() => tool("camera")}>
            <ChevronDown />
          </button>
        </div>
        <div className="devicePair">
          <button title={muted ? "Unmute" : "Mute"} onClick={toggleMic}>
            {muted ? <MicOff /> : <Mic />}
          </button>
          <button title="Microphone settings" onClick={() => tool("mic")}>
            <ChevronDown />
          </button>
        </div>
        {popup === "link" && (
          <div className="callTools shareLive">
            <strong>Invite to this call</strong>
            <small>
              {session.invitees
                ? "Only selected people can join."
                  : canInviteGuests
                  ? "Anyone with this link can sign in and join this call. The group chat stays private."
                : "Only members of this chat can join."}
            </small>
            <button
              onClick={() =>
                  void shareUrl()
                    .then(url => navigator.clipboard.writeText(url))
                  .then(() => {
                    pop("");
                    flash("Call link copied");
                  })
                  .catch((e) => fail(e.message))
              }
            >
              <Link2 />
              Copy call link
            </button>
            {!session.invitees && group && (
              <button onClick={() => void sendLink()} disabled={sending}>
                <Send />
                Send to chat
              </button>
            )}
          </div>
        )}
        {popup === "camera" && (
          <div className="callTools">
            {settings}
            {!camera && !problem && (
              <p>Turn on the camera to choose a device.</p>
            )}
          </div>
        )}
        {popup === "mic" && (
          <div className="callTools">
            <label>
              Microphone
              <select
                defaultValue={room.getActiveDevice("audioinput")}
                onChange={(e) =>
                  void room
                    .switchActiveDevice("audioinput", e.target.value)
                    .catch((e) => fail(e.message))
                }
              >
                {mics.map((d, i) => (
                  <option key={d.deviceId} value={d.deviceId}>
                    {d.label || "Microphone " + (i + 1)}
                  </option>
                ))}
              </select>
            </label>
          </div>
        )}
        {popup === "react" && (
          <div className="callTools reactions">
            {reactions.map((r) => (
              <button key={r} onClick={() => void broadcast(r)}>
                {r}
              </button>
            ))}
          </div>
        )}
        <div className="centerTools">
          {audio && (
            <button
              title="Enable sound"
              onClick={() =>
                void room.startAudio().catch((e) => fail(e.message))
              }
            >
              <Volume2 />
            </button>
          )}
          <button title="Reactions" onClick={() => tool("react")}>
            <Smile />
          </button>
          <button
            title={hand ? "Lower hand" : "Raise hand"}
            aria-pressed={hand}
            onClick={() => void broadcast(hand ? "down" : "up")}
          >
            <Hand />
          </button>
          {navigator.mediaDevices.getDisplayMedia !== undefined && (
            <button
              title={screen ? "Stop sharing" : "Share screen"}
              aria-pressed={screen}
              onClick={() =>
                void room.localParticipant
                  .setScreenShareEnabled(!screen, { audio: false })
                  .then(() =>
                    sharing(room.localParticipant.isScreenShareEnabled),
                  )
                  .catch((e) => fail(e.message))
              }
            >
              {screen ? <ScreenShareOff /> : <MonitorUp />}
            </button>
          )}
          <button
            title="Participants"
            aria-pressed={sidebar}
            onClick={() => side(!sidebar)}
          >
            <Users />
          </button>
          {!session.guest && <button title="Share call link" onClick={() => tool("link")}>
            <Link2 />
          </button>}
          {!session.guest && <button title="Message" onClick={() => minimize(true)}>
            <MessageSquare />
          </button>}
        </div>
        <button
          className="endButton"
          title={session.host ? "End for everyone" : "Leave"}
          onClick={end}
        >
          <Phone fill="currentColor" style={{ transform: "rotate(135deg)" }} />
        </button>
      </div>
    </div>
  );
}
