import {Room,RoomEvent,Track} from 'livekit-client'

export async function connect(ticket, video, refresh, lost, sound) {
  const room = new Room({adaptiveStream:true,dynacast:true})
  for(const name of ['ActiveSpeakersChanged','ParticipantConnected','ParticipantDisconnected','TrackSubscribed',
    'TrackUnsubscribed','TrackMuted','TrackUnmuted','LocalTrackPublished','LocalTrackUnpublished',
    'Reconnecting','Reconnected']) room.on(RoomEvent[name],refresh)
  room.on(RoomEvent.AudioPlaybackStatusChanged,()=>sound(!room.canPlaybackAudio))
  try {
    await room.connect(ticket.url,ticket.token)
    await room.localParticipant.setMicrophoneEnabled(true)
    if(video) await room.localParticipant.setCameraEnabled(true)
    room.on(RoomEvent.Disconnected,lost)
    sound(!room.canPlaybackAudio)
    return room
  } catch(e) {
    await room.disconnect()
    throw e
  }
}
export function tracks(room,id) {
  const p = room?.localParticipant.identity===id ? room.localParticipant : room?.remoteParticipants.get(id)
  const camera = p?.getTrackPublication(Track.Source.Camera)
  return {camera:camera?.isMuted ? null : camera?.track,
    audio:p?.getTrackPublication(Track.Source.Microphone)?.track, speaking:p?.isSpeaking,
    muted:p ? !p.isMicrophoneEnabled : undefined, online:!!p}
}
