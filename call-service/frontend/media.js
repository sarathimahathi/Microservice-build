import {Room,RoomEvent,Track} from 'livekit-client'

export async function connect(ticket, video, refresh, lost, sound) {
  const room = new Room({adaptiveStream:true,dynacast:true,videoCaptureDefaults:{resolution:{width:640,height:360,frameRate:20}},publishDefaults:{simulcast:true}})
  for(const name of ['ActiveSpeakersChanged','ParticipantConnected','ParticipantDisconnected','TrackSubscribed',
    'TrackUnsubscribed','TrackMuted','TrackUnmuted','LocalTrackPublished','LocalTrackUnpublished',
    'Reconnecting','Reconnected']) room.on(RoomEvent[name],refresh)
  room.on(RoomEvent.AudioPlaybackStatusChanged,()=>sound(!room.canPlaybackAudio))
  let stage="LiveKit connection"
  try {
    await room.connect(ticket.url,ticket.token)
    stage="Microphone"
    await room.localParticipant.setMicrophoneEnabled(true)
    stage="Camera"
    if(video) await room.localParticipant.setCameraEnabled(true)
    room.on(RoomEvent.Disconnected,lost)
    sound(!room.canPlaybackAudio)
    return room
  } catch(e) {
    await room.disconnect()
    const reason = e instanceof SyntaxError ? "Unexpected server response. Check the LiveKit project URL and network." :
      e.name==="NotAllowedError" ? "Allow device access in your browser settings." : e.message
    throw new Error(stage+' • '+reason)
  }
}
export function tracks(room,id) {
  const p = room?.localParticipant.identity===id ? room.localParticipant : room?.remoteParticipants.get(id)
  const camera = p?.getTrackPublication(Track.Source.Camera)
  return {camera:camera?.isMuted ? null : camera?.track,
    audio:p?.getTrackPublication(Track.Source.Microphone)?.track, speaking:p?.isSpeaking,
    muted:p ? !p.isMicrophoneEnabled : undefined, online:!!p}
}
