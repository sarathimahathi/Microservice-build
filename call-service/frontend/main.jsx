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
function App({guest,selected,back,logout}){
  const user=String(guest.id),group=String(selected.id)
  const [names,setNames]=useState({[user]:guest.name})
  const name=id=>names[id]||'Guest '+id
  const [invited,showInvite]=useState(false)
  const [live,L]=useState(params.get('mode')!=='api'),[video,V]=useState(true)
  const [list,H]=useState([]),[current,C]=useState(null),[busy,B]=useState(false)
  const [notice,N]=useState(''),[offline,O]=useState(false),[sound,S]=useState(false)
  const [now,T]=useState(Date.now()),[copied,K]=useState(false)
  const media=useRef(null),connection=useRef(null), [,render]=useState(0)
  const refresh=()=>render(n=>n+1)
  const active=list.find(c=>c.active), room=connection.current
  const groupPath='/groups/'+group+'/calls'
  const valid=/^[1-9]\d{0,14}$/.test(group)
  const callPath=id=>'/calls/'+id
  const guestUrl=location.origin+location.pathname+'?mode='+(live?'live':'api')+'#invite='+selected.invite
  const api=(path,method,body)=>request(guest.token,path,method,body)
  function reset(){
    const old=connection.current
    connection.current=null
    old?.disconnect()
    C(null); S(false)
  }
  useEffect(()=>{
    let cancelled=false
    async function sync(){
      if(!valid)return
      try{
        const [entries,members]=await Promise.all([api(groupPath),api("/demo/groups/"+group+"/members")])
        if(cancelled)return
        H(entries);setNames(members); O(false)
        if(current&&!busy){
          const c=entries.find(x=>x.id===current.id)
          if(!c?.active||!(user in c.mutedByUser)){reset();N('The call has ended.')}
          else C(c)
        }
      }catch(e){if(!cancelled){if(e.status===401){reset();logout()}else O(true)}}
    }
    sync()
    const interval=setInterval(sync,2500)
    return ()=>{cancelled=true;clearInterval(interval)}
  },[group,user,current?.id,busy])
  useEffect(()=>{
    if(!current)return
    const timer=setInterval(()=>T(Date.now()),1000)
    const beat=setInterval(()=>{
      if(connection.current) api(callPath(current.id)+'/heartbeat','POST').catch(e=>{
        if(e.status===409)reset()
        else N('Connection interrupted. Retrying…')
      })
    },20000)
    return ()=>{clearInterval(timer);clearInterval(beat)}
  },[current?.id])
  async function run(task){
    B(true);N('')
    try{await task()}catch(e){N(e.message)}finally{B(false)}
  }
  async function enter(){
    let c
    try{
      if(live)media.current=await import('./media.js')
      c=active?await api(callPath(active.id)+'/join','POST'):await api(groupPath,'POST',{type:video?'VIDEO':'AUDIO'})
      const path=callPath(c.id)
      if(live){
        const ticket=await api(path+'/token','POST')
        const connected=await media.current.connect(ticket,c.type==='VIDEO',refresh,()=>{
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
      if(c)try{await api(callPath(c.id)+'/leave','POST')}catch{throw new Error(e.message+' • Could not leave. Restore LiveKit and retry.')}
      throw e
    }
  }
  async function exit(action){
    await api(callPath(current.id)+'/'+action,'POST')
    reset();N(action==='end'?'Call ended.':'You left the call.')
  }
  async function mute(){
    const next=!current.mutedByUser[user]
    await room?.localParticipant.setMicrophoneEnabled(!next)
    try{C(await api(callPath(current.id)+'/mute','PATCH',{muted:next}))}
    catch(e){await room?.localParticipant.setMicrophoneEnabled(next);throw e}
  }
  const muted=current?.mutedByUser[user]
  const people=Object.entries(current?.mutedByUser||{[user]:false})
  const camera=room?.localParticipant.isCameraEnabled
  const history=list.filter(x=>!x.active)
  const mode=live?'LiveKit':'API only'
  return <>
    <header><div className="wrap row"><b className="brand"><i><AudioLines/></i>CircleUp</b>
      <span className="status"><em className={offline?'off':''}/>{offline?'API offline':'Local workspace'}</span></div></header>
    <main className="wrap">
      <small>CALLS / GROUP #{group}</small>
      <div className="row heading"><h1>{selected.name}</h1>
        <div className="actions">
          {!current&&<button disabled={busy} onClick={back}>My groups</button>}
          <button onClick={()=>run(async()=>{await navigator.clipboard.writeText(guestUrl);showInvite(true);setTimeout(()=>showInvite(false),2000)})}>
            <Copy/>{invited?'Copied':'Copy invite'}</button>
          <a href={guestUrl} target="_blank" rel="noopener noreferrer">Open guest tab <ArrowUpRight size={17}/></a>
        </div>
      </div>
      {notice&&<div role="status">{notice}</div>}
      <div className="layout">
        <section className="stage">
          <div className="row top"><span><Radio size={16}/> {current?(room?.state||'API session'):'Lobby'}</span>
          <span>{current?duration(Math.max(0,Math.floor((now-Date.parse(current.startedAt))/1000))):'Devices off'}</span></div>
          <div className={'grid '+(people.length>1?'multi':'')}>{people.map(([id,m])=>
            <Tile name={name} key={id} id={id} muted={m} room={room} media={media.current} user={user} preview={!current}/>)}</div>
          {current&&<div className="controls">
            <button disabled={busy} onClick={()=>run(mute)}>{muted?<MicOff/>:<Mic/>}{muted?'Unmute':'Mute'}</button>
            {room&&current.type==='VIDEO'&&<button disabled={busy} onClick={()=>run(async()=>{await room.localParticipant.setCameraEnabled(!camera);refresh()})}>
              {camera?<Video/>:<VideoOff/>}{camera?'Stop video':'Start video'}</button>}
            {sound&&room&&<button onClick={()=>run(()=>room.startAudio())}><Volume2/>Play sound</button>}
            <button className="red" disabled={busy} onClick={()=>run(()=>exit('leave'))}><PhoneOff/>Leave</button>
          </div>}
        </section>
        <aside>{current?<><h2><Users/> Participants · {people.length}/8</h2>
          <p>{mode} · {current.type.toLowerCase()} call</p>
          {people.map(([id,m])=><div className="row person" key={id}>{name(id)} {+id===current.hostId?' · Host':''}{m?<MicOff/>:<Mic/>}</div>)}
          <button onClick={()=>run(async()=>{await navigator.clipboard.writeText(current.id);K(true);setTimeout(()=>K(false),1800)})}>{copied?<Check/>:<Copy/>}{copied?'Copied':'Copy call ID'}</button>
          {current.hostId===+user&&<button className="red" disabled={busy} onClick={()=>run(()=>exit('end'))}>End for everyone</button>}
        </>:<>
          <h2>{active?'Call in progress':'Set up your call'}</h2>
          <p>{guest.name} · Guest #{user} · {Object.keys(names).length} group member(s)</p>
          {active?<p>{name(active.hostId)} started a {active.type.toLowerCase()} call · {Object.keys(active.mutedByUser).length}/8</p>:
          <div className="switch">{[false,true].map(v=><button key={String(v)} aria-pressed={v===video} disabled={busy} onClick={()=>V(v)}>{v?<Video/>:<Phone/>}{v?'Video':'Audio'}</button>)}</div>}
          <label className="toggle"><input type="checkbox" checked={live} disabled={busy} onChange={e=>L(e.target.checked)}/>Use LiveKit media</label>
          <p>{live?'Allow microphone and camera access when prompted.':'API only · No sound or video. Test room controls and storage.'}</p>
          <button className="primary" disabled={busy||!valid||offline} onClick={()=>run(enter)}>{busy?'Connecting…':active?'Join call':'Start call'} <ArrowUpRight/></button>
          {active&&active.hostId===+user&&<button disabled={busy} onClick={()=>run(async()=>{await api(callPath(active.id)+'/end','POST');H([])})}>Close existing room</button>}
        </>}</aside>
      </div>
      <section className="history"><h2><History/> Recent calls</h2>
        {!history.length&&<p>Ended calls for this group will appear here.</p>}
        {history.map(c=><div className="row record" key={c.id}><i>{c.type==='VIDEO'?<Video/>:<Phone/>}</i>
          <b>{name(c.hostId)} · {c.type==='VIDEO'?'Video':'Audio'}</b><span>{new Date(c.startedAt).toLocaleString()}</span>
          <strong>{duration(Math.round((Date.parse(c.endedAt)-Date.parse(c.startedAt))/1000))}</strong></div>)}</section>
    </main></>
}
createRoot(document.getElementById('root')).render(<Directory Studio={App}/>)
