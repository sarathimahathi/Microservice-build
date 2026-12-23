import {Members} from './Members.jsx'
import React,{useState,useEffect,useRef} from 'react'
import {createRoot} from 'react-dom/client'
import {Phone,Video,VideoOff,Mic,MicOff,PhoneOff,Users,History,ArrowUpRight,Radio,AudioLines,Copy,Check,Volume2} from 'lucide-react'
import './style.css'

import {Directory,request} from './Directory.jsx'
const params = new URLSearchParams(location.search)
const duration = seconds => [Math.floor(seconds/60),seconds%60].map(n=>String(n).padStart(2,'0')).join(':')
function Stream({track,audio}) {
  const el=useRef()
  useEffect(()=>{ const node=el.current; track.attach(node); return ()=>track.detach(node) },[track])
  return audio ? <audio ref={el} autoPlay/> : <video autoPlay muted playsInline ref={el}/>
}
function Tile({id,user,muted,room,media,preview,name}) {
  const t=media?.tracks(room,id)||{}
  const Icon=(t.muted??muted)?MicOff:Mic
  return <div className={'tile '+(t.speaking?'speaking':'')}>
    {t.camera?<Stream track={t.camera}/>:<div className="avatar">{name(id)[0]}</div>}
    {t.audio && id!==user && <Stream track={t.audio} audio/>}
    <span className="tag">{name(id)}{id===user?' (you)':''}{room&&!t.online?' · waiting':''}</span>
    {!preview && <span className="mic"><Icon size={16}/></span>}
  </div>
}
function App({guest,selected,back,logout,setup,answer,answered,occupy}){
  const user=String(guest.id),group=String(selected.id)
  const [names,setNames]=useState({[user]:guest.name})
  const name=id=>names[id]||'Guest '+id
  const [link,setLink]=useState(''),[dismissed,dismiss]=useState('')
  const [ready,loaded]=useState(false),[joinVideo,setJoinVideo]=useState(false)
  const [invited,showInvite]=useState(false)
  const [live,L]=useState(params.get('mode')!=='api'),[video,V]=useState(true)
  const [list,H]=useState([]),[current,C]=useState(null),[busy,B]=useState(false)
  const [beatFailed,setBeatFailed]=useState(false)
  const [notice,N]=useState(''),[offline,O]=useState(false),[sound,S]=useState(false)
  const [now,T]=useState(Date.now()),[copied,K]=useState(false)
  const media=useRef(null),connection=useRef(null), [,render]=useState(0)
  const refresh=()=>render(n=>n+1)
  const [target,pick]=useState('')
  const direct=list.find(c=>c.active&&c.recipientId)
  const ongoing=list.find(c=>c.active&&!c.recipientId)
  const active=direct || (target && !ongoing?.mutedByUser?.hasOwnProperty(user) ? null : ongoing), room=connection.current
  const full=active && !(user in active.mutedByUser) && Object.keys(active.mutedByUser).length>=active.capacity
  const groupPath='/groups/'+group+'/calls'
  const valid=/^[1-9]\d{0,14}$/.test(group)
  const callPath=id=>'/calls/'+id
  const guestUrl=location.origin+location.pathname+'?mode='+(live?'live':'api')+(setup.team?'#member=':'#guest=')+link
  const api=(path,method,body,timeout)=>request(guest.token,path,method,body,timeout)
  useEffect(()=>{
    if(guest.limited)return
    let stopped=false
    api('/demo/groups/'+group+'/link','POST').then(g=>{if(!stopped)setLink(g.link)})
      .catch(()=>{if(!stopped)N('Could not prepare the guest link. Reload the lobby and retry.')})
    return ()=>{stopped=true}
  },[group,guest.token])
  useEffect(()=>{setJoinVideo(false)},[active?.id])
  function reset(){
    const old=connection.current
    connection.current=null
    old?.disconnect()
    C(null); S(false);setBeatFailed(false)
  }
  useEffect(()=>{
    let cancelled=false, timer, running=false, failures=0
    async function sync(){
      if(!valid||cancelled||running)return
      clearTimeout(timer)
      running=true
      try{
        const [entries,members]=await Promise.all([api(groupPath,'GET',null,9000),api("/demo/groups/"+group+"/members",'GET',null,9000)])
        if(cancelled)return
        failures=0
        H(entries);setNames(members);O(false);loaded(true)
        if(current&&!busy){
          const c=entries.find(x=>x.id===current.id)
          if(!c?.active||!(user in c.mutedByUser)){reset();N(c?.outcome==='MISSED'?'No one answered. Call ended.':'The call has ended.')}
          else C(c)
        }
      }catch(e){
        if(cancelled)return
        if(e.status===401||e.status===403){reset();logout();return}
        failures++
        O(true)
      }finally{
        running=false
        if(!cancelled)timer=setTimeout(sync,Math.min(15000,2500*2**Math.min(failures,3)))
      }
    }
    sync()
    window.addEventListener('online',sync)
    return ()=>{cancelled=true;clearTimeout(timer);window.removeEventListener('online',sync)}
  },[group,user,current?.id,busy])
  useEffect(()=>{
    if(!current)return
    const timer=setInterval(()=>T(Date.now()),1000)
    let stopped=false, pending=false, beat
    async function pulse(){
      if(stopped||pending)return
      clearTimeout(beat)
      pending=true
      let delay=20000
      try{
        await api(callPath(current.id)+'/heartbeat','POST',null,9000)
        if(!stopped)setBeatFailed(false)
      }catch(e){
        if(stopped)return
        if(e.status===409){reset();N('Your call session ended.');return}
        if(e.status===401||e.status===403){reset();logout();return}
        setBeatFailed(true)
        delay=5000
      }finally{
        pending=false
        if(!stopped)beat=setTimeout(pulse,delay)
      }
    }
    beat=setTimeout(pulse,20000)
    window.addEventListener('online',pulse)
    return ()=>{stopped=true;clearInterval(timer);clearTimeout(beat);window.removeEventListener('online',pulse)}
  },[current?.id])
  async function run(task){
    B(true);N('')
    try{await task()}catch(e){N(e.message)}finally{B(false)}
  }
  useEffect(()=>{occupy?.(!!current||busy)},[!!current,busy])
  useEffect(()=>{
    if(!answer||!ready||busy||current||offline)return
    answered()
    if(active?.id!==answer){N('The incoming call has ended.');return}
    if(full){N('Call full. Try again when a place opens.');return}
    run(()=>enter(true))
  },[answer,ready,busy,current,offline,active?.id])
  async function enter(audioOnly=false){
    let c
    try{
      if(live && (!window.isSecureContext || !navigator.mediaDevices)) throw Error('Open the HTTPS invite in Chrome or Safari and allow microphone and camera access.')
      if(live)media.current=await import('./media.js')
      c=active?await api(callPath(active.id)+'/join','POST'):await api(groupPath,'POST',{type:video?'VIDEO':'AUDIO',recipientId:target?Number(target):null})
      const path=callPath(c.id)
      if(live){
        const ticket=await api(path+'/token','POST')
        let connected
        connected=await media.current.connect(ticket,active?!audioOnly&&joinVideo:c.type==='VIDEO',refresh,()=>{
          if(connection.current!==connected)return
          reset();N('Media disconnected. Rejoin when ready.')
          api(path+'/leave','POST').catch(()=>{})
        },S)
        connection.current=connected
        if(c.mutedByUser[user])await connected.localParticipant.setMicrophoneEnabled(false)
      }
      C(c);T(Date.now())
    }catch(e){
      reset()
      if(c)try{await api(callPath(c.id)+'/leave','POST')}catch{throw new Error(e.message+' • Cleanup failed. Check the room before retrying.')}
      throw e
    }
  }
  async function exit(action){
    await api(callPath(current.id)+'/'+action,'POST')
    reset();N(action==='end'?'Call ended.':'You left the call.')
  }
  async function mute(){
    const next=!muted
    await room?.localParticipant.setMicrophoneEnabled(!next)
    try{C(await api(callPath(current.id)+'/mute','PATCH',{muted:next}))}
    catch(e){
      // Never switch the microphone back on because an API request failed.
      if(room && next && !room.localParticipant.isMicrophoneEnabled){
        N('Microphone muted locally. The server could not save the change.')
        return
      }
      if(room)await room.localParticipant.setMicrophoneEnabled(false)
      throw e
    }
  }
  const muted=room?!room.localParticipant.isMicrophoneEnabled:current?.mutedByUser[user]
  const people=Object.entries(current?.mutedByUser||{[user]:false}).map(([id,saved])=>
    [id,media.current?.tracks(room,id).muted??saved])
  const camera=room?.localParticipant.isCameraEnabled
  const hasVideo=room ? camera || people.some(([id])=>media.current.tracks(room,id).camera) : current?.type==='VIDEO'
  const incoming=!setup.team&&active&&!current&&active.hostId!==+user&&!(user in active.mutedByUser)&&dismissed!==active.id
  const history=list.filter(x=>!x.active)
  const mode=live?'LiveKit':'API only'
  return <>
    <header><div className="wrap row"><b className="brand"><i><AudioLines/></i>CircleUp</b>
      <span className="status"><em className={offline?'off':''}/>{offline?'API offline':setup.team?'Team workspace':'Local workspace'}</span></div></header>
    <main className="wrap">
      <small>CALLS / GROUP #{group}</small>
      <div className="row heading"><h1>{selected.name}</h1>
        <div className="actions">
          {!current&&<button disabled={busy} onClick={guest.limited?logout:back}>{guest.limited?'Sign out':'My groups'}</button>}
          {!guest.limited&&link&&<>
          <button disabled={setup.team&&location.protocol!=='https:'} onClick={()=>run(async()=>{await navigator.clipboard.writeText(guestUrl);showInvite(true);setTimeout(()=>showInvite(false),2000)})}>
            <Copy/>{invited?'Copied':setup.team?'Invite members':'Copy guest link'}</button>
          {!setup.team&&<a href={guestUrl} target="_blank" rel="noopener noreferrer">Open guest tab <ArrowUpRight size={17}/></a>}</>}
        </div>
      </div>
      {setup.team&&location.protocol!=='https:'&&<div role="status">Open the public HTTPS address from share.ps1 before copying an invite.</div>}
      {(offline||beatFailed)&&<div role="status">CircleUp server connection interrupted. Retrying… {room?.state==='connected'?'LiveKit is still connected.':''}</div>}
      {incoming&&<section className="incoming" role="status">
        <div><b><Phone size={17}/> {active.recipientId?'Incoming private call':'Incoming group call'}</b>
        <p>{name(active.hostId)} is calling in {selected.name}. Choose whether to share video before joining.</p></div>
        <button onClick={()=>active.recipientId?run(async()=>{await api(callPath(active.id)+'/decline','POST');H([])}):dismiss(active.id)}>{active.recipientId?'Decline':'Dismiss'}</button>
      </section>}
      {notice&&<div role="status">{notice}</div>}
      <div className="layout">
        <section className="stage">
          <div className="row top"><span><Radio size={16}/> {current?(room?.state||'API session'):'Lobby'}</span>
          <span>{current?duration(Math.max(0,Math.floor((now-Date.parse(current.startedAt))/1000))):'Devices off'}</span></div>
          <div className={'grid '+(people.length>6?'multi crowd':people.length>1?'multi':'')}>{people.map(([id,m])=>
            <Tile name={name} key={id} id={id} muted={m} room={room} media={media.current} user={user} preview={!current}/>)}</div>
          {current&&<div className="controls">
            <button disabled={busy} onClick={()=>run(mute)}>{muted?<MicOff/>:<Mic/>}{muted?'Unmute':'Mute'}</button>
            {room&&<button disabled={busy} onClick={()=>run(async()=>{try{await room.localParticipant.setCameraEnabled(!camera)}catch(e){
                throw Error('Camera could not switch. Check permissions and close other camera apps. Your audio call is still open.')
              }finally{refresh()}})}>
              {camera?<Video/>:<VideoOff/>}{camera?'Stop video':'Start video'}</button>}
            {sound&&room&&<button onClick={()=>run(()=>room.startAudio())}><Volume2/>Play sound</button>}
            <button className="red" disabled={busy} onClick={()=>run(()=>exit('leave'))}><PhoneOff/>Leave</button>
          </div>}
        </section>
        <aside>{current?<><h2><Users/> Participants · {people.length}/{current.capacity}</h2>
          {!current.recipientId&&!current.answeredAt&&<p>Ringing group members… Waiting for someone to join (45 seconds).</p>}
          {current.recipientId&&<p>{current.answeredAt?'Private call with '+name(current.hostId===+user?current.recipientId:current.hostId):'Ringing '+name(current.recipientId)+'…'}</p>}
          <p>{mode} · {hasVideo?'video':'audio'} call</p>
          {people.map(([id,m])=><div className="row person" key={id}>{name(id)} {+id===current.hostId?' · Host':''}{m?<MicOff/>:<Mic/>}</div>)}
          <button onClick={()=>run(async()=>{await navigator.clipboard.writeText(current.id);K(true);setTimeout(()=>K(false),1800)})}>{copied?<Check/>:<Copy/>}{copied?'Copied':'Copy call ID'}</button>
          {current.hostId===+user&&<button className="red" disabled={busy} onClick={()=>run(()=>exit('end'))}>End for everyone</button>}
        </>:<>
          <h2>{active?'Call in progress':'Set up your call'}</h2>
          <p>{guest.name} {setup.team?'':' · Guest #'+user} · {Object.keys(names).length} group member(s)</p>
          {!direct&&!ongoing?.mutedByUser?.hasOwnProperty(user)&&<label>Call destination
            <select value={target} disabled={busy} onChange={e=>pick(e.target.value)}>
              <option value="">Group call</option>
              {Object.entries(names).filter(([id])=>id!==user).map(([id,n])=><option key={id} value={id}>Private · {n} (#{id})</option>)}
            </select></label>}
          {active?<p>{name(active.hostId)} started a {active.type.toLowerCase()} call · {Object.keys(active.mutedByUser).length}/{active.capacity}</p>:
          <div className="switch">{[false,true].map(v=><button key={String(v)} aria-pressed={v===video} disabled={busy} onClick={()=>V(v)}>{v?<Video/>:<Phone/>}{v?'Video':'Audio'}</button>)}</div>}
          {active&&live&&<label className="toggle"><input type="checkbox" checked={joinVideo} disabled={busy} onChange={e=>setJoinVideo(e.target.checked)}/>Join with my camera on</label>}
          <label className="toggle"><input type="checkbox" checked={live} disabled={busy} onChange={e=>L(e.target.checked)}/>Use LiveKit media</label>
          <p>{live?((active?joinVideo:video)?'You will join with microphone and camera on.':'Microphone on, camera off. Use Start video at any time.'):'API only · No sound or video. Test room controls and storage.'}</p>
          <button className="primary" disabled={!ready||busy||!valid||offline||full} onClick={()=>run(enter)}>{!ready?'Checking room…':busy?'Connecting…':full?'Call full':active?(active.recipientId===+user&&!active.answeredAt?'Accept':'Join call'):target?'Call '+name(target):'Start call'} <ArrowUpRight/></button>
          {active&&active.hostId===+user&&<button disabled={busy} onClick={()=>run(async()=>{await api(callPath(active.id)+'/end','POST');H([])})}>Close existing room</button>}
        </>}</aside>
      </div>
      <section className="history"><h2><History/> Recent calls · starting mode</h2>
        {!history.length&&<p>Ended calls for this group will appear here.</p>}
        {history.map(c=><div className="row record" key={c.id}><i>{c.type==='VIDEO'?<Video/>:<Phone/>}</i>
          <b>{c.recipientId?name(c.hostId===+user?c.recipientId:c.hostId)+' · '+c.outcome:name(c.hostId)} · {c.type==='VIDEO'?'Video':'Audio'}</b><span>{new Date(c.startedAt).toLocaleString()}</span>
          <strong>{c.recipientId&&!c.answeredAt?'—':duration(Math.round((Date.parse(c.endedAt)-Date.parse(c.answeredAt||c.startedAt))/1000))}</strong></div>)}</section>
    </main></>
}
const root=createRoot(document.getElementById('root'))
request(null,'/setup').then(setup=>root.render(setup.team?<Members Studio={App} setup={setup}/>:<Directory Studio={App} setup={setup}/>))
  .catch(e=>root.render(<main className="wrap">{e.message}</main>))
