import React,{useEffect,useState,useRef} from 'react'
import {AudioLines,Phone,PhoneOff,Users,Volume2} from 'lucide-react'
import {request} from './Directory.jsx'

const api=(path,body)=>request(null,path,body?'POST':'GET',body,path==='/account/signin'?60000:10000)
const args=new URLSearchParams(location.hash.slice(1))
const first=args.get('first'), invitation=args.get('member')
function clearHash(){history.replaceState(null,'',location.pathname+location.search)}
export function Members({Studio,setup}){
  const [user,setUser]=useState(null),[ready,setReady]=useState(false)
  const [groups,setGroups]=useState([]),[selected,select]=useState(null)
  const [joining,join]=useState(!!invitation),[create,register]=useState(!!(first||invitation))
  const [message,notify]=useState(''),[busy,setBusy]=useState(false),[occupied,occupy]=useState(false)
  const [offer,show]=useState(null),[answer,setAnswer]=useState(null)
  const [offline,network]=useState(false),[audible,sound]=useState(false)
  const audio=useRef(null),ignored=useRef(new Set())
  function enable(){
    try{
      const ctx=audio.current??=new AudioContext()
      ctx.resume().then(()=>sound(ctx.state==='running')).catch(()=>sound(false))
    }catch{}
  }
  function reset(){
    setUser(null);select(null);show(null);setGroups([]);occupy(false);setAnswer(null);network(false)
    ignored.current.clear()
  }
  useEffect(()=>{
    api('/account/me').then(setUser).catch(e=>{if(e.status!==401)notify(e.message)}).finally(()=>setReady(true))
    window.addEventListener('pointerdown',enable,{once:true})
    return ()=>{window.removeEventListener('pointerdown',enable);audio.current?.close()}
  },[])
  useEffect(()=>{
    if(!user || occupied || joining)return
    let done=false,timer
    async function check(){
      try{
        const [calls,list]=await Promise.all([api('/account/incoming'),api('/demo/groups')])
        if(done)return
        setGroups(list);network(false)
        show(calls.find(c=>!ignored.current.has(c.id))||null)
      }catch(e){
        if(done)return
        if(e.status===401){reset();notify('Sign in again to receive calls.');return}
        network(true);show(null)
      }finally{if(!done)timer=setTimeout(check,3000)}
    }
    check()
    return ()=>{done=true;clearTimeout(timer)}
  },[user,occupied,joining])
  function dismiss(call){ignored.current.add(call.id);show(null)}
  useEffect(()=>{
    if(!offer || occupied)return
    function ring(){
      const ctx=audio.current
      if(ctx?.state!=='running')return
      for(const delay of [0,.22]){
        const o=ctx.createOscillator(),g=ctx.createGain(),t=ctx.currentTime+delay
        o.frequency.value=delay?660:523
        g.gain.setValueAtTime(.001,t);g.gain.exponentialRampToValueAtTime(.09,t+.02)
        g.gain.exponentialRampToValueAtTime(.001,t+.18)
        o.connect(g).connect(ctx.destination);o.start(t);o.stop(t+.19)
      }
    }
    ring()
    const repeat=setInterval(ring,2600),stop=setTimeout(()=>dismiss(offer),offer.recipient?45000:35000)
    return ()=>{clearInterval(repeat);clearTimeout(stop)}
  },[offer?.id,occupied])
  async function run(fn){
    setBusy(true);notify('')
    try{await fn()}catch(e){notify(e.message)}finally{setBusy(false)}
  }
  async function logout(){
    try{await api('/account/logout',{})}catch(e){if(e.status!==401){notify('Sign out failed. Retry when connected.');return}}
    reset();clearHash();location.reload()
  }
  function open(group){select(group);notify('');setAnswer(null)}
  function submit(e){
    e.preventDefault()
    const values=Object.fromEntries(new FormData(e.currentTarget))
    run(async()=>{
      if(!user){
        const profile=await api('/account/signin',{...values,first,create,link:joining?invitation:null})
        register(false);join(false);clearHash();setUser(profile)
      }else if(joining){
        open(await api('/account/join',{link:invitation}));join(false);clearHash()
      }else open(await api('/demo/groups',values))
    })
  }
  if(!ready)return <main className="wrap">Opening CircleUp…</main>
  return <>
    {offer&&!occupied&&<section className="ring" role="alert" aria-label="Incoming group call">
      <div><small>INCOMING {offer.recipient?'PRIVATE ':''}{offer.kind} CALL</small><h2>{offer.title}</h2>
      <p>{offer.caller} is calling · Answer with microphone only</p></div>
      <div className="actions"><button className="red" onClick={()=>run(async()=>{if(offer.recipient)await api('/calls/'+offer.id+'/decline',{});dismiss(offer)})}><PhoneOff/>Decline</button>
      <button className="accept" onClick={()=>{
        dismiss(offer);open({id:offer.gid,name:offer.title,visit:offer.id});setAnswer(offer.id)
      }}><Phone/>Accept</button></div>
    </section>}
    {selected?<Studio key={selected.visit||selected.id} selected={selected} guest={user} setup={setup} back={()=>open(null)}
      logout={reset} answer={answer} answered={()=>setAnswer(null)} occupy={occupy}/>:
    <div className="welcome"><header><div className="wrap row"><b className="brand"><i><AudioLines/></i>CircleUp</b>
    {user&&<button onClick={logout}>Sign out</button>}</div></header>
    <main><small>{user?'SIGNED IN AS '+user.name:first?'PRIVATE SETUP':joining?'GROUP INVITATION':'MEMBER ACCESS'}</small>
    <h1>{!user?create?'Create account':'Sign in':joining?'Join this group?':'Your groups'}</h1>
    {message&&<div role="status">{message}</div>}
    {offline&&<p>Checking connection…</p>}
    {user&&!joining&&<>
      <p>Keep this page open for incoming calls.</p>
      {!audible&&<button onClick={enable}><Volume2/>Enable ringtone</button>}
      {groups.map(g=><button className="entry" key={g.id} onClick={()=>open(g)}><Users/>{g.name}</button>)}
    </>}
    <form onSubmit={submit}>
      {!user?<><label>Username<input required name="name" autoComplete="username" pattern="[A-Za-z0-9_.\-]{3,32}" placeholder="Your unique username"/></label>
        <label>Password<input required name="password" type="password" minLength={12} maxLength={128} autoComplete={create?'new-password':'current-password'} placeholder="At least 12 characters"/></label>
        {create&&<p>Use a new password just for this demo. Your username is visible to other group members.</p>}</>:
        !joining&&<label>Group name<input name="name" required maxLength={64} placeholder="Weekend trip"/></label>}
      <button className="primary" disabled={busy}>{busy?'Please wait…':!user?create?'Create account':'Sign in':joining?'Join group':'Create group'}</button>
    </form>
    {joining&&!user&&<button onClick={()=>register(!create)}>{create?'I already have an account':'Create a new account'}</button>}
    {joining&&user&&<button onClick={()=>{join(false);clearHash()}}>Cancel</button>}
    {first&&user&&<p>Setup complete. Open the public HTTPS address from share.ps1 and sign in there before creating your group.</p>}
    {!user&&!joining&&!first&&<p>New here? Ask a group member for an invitation.</p>}
    </main></div>}
  </>
}
