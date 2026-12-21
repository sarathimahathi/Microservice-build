import { LiveKitRoom, VideoConference } from "@livekit/components-react";
import "@livekit/components-styles";
export default function Room({
  token,
  video,
  leave,
}: {
  token: string;
  video: boolean;
  leave: () => void;
}) {
  return (
    <div className="overlay">
      <div className="room">
        <button className="primary" onClick={leave}>
          Leave call
        </button>
        <LiveKitRoom
          data-lk-theme="default"
          serverUrl={import.meta.env.VITE_LIVEKIT_URL || "ws://localhost:7880"}
          token={token}
          audio
          video={video}
          onDisconnected={leave}
          onError={(e) => console.warn(e.message)}
        >
          <VideoConference />
        </LiveKitRoom>
      </div>
    </div>
  );
}
