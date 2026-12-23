import React,{useState,useEffect} from 'react'
import {AudioLines,ArrowRight,Users,Plus} from 'lucide-react'

export async function request(token,path,method='GET',body,timeout=25000) {
  const headers={'Content-Type':'application/json',Accept:'application/json'}
  headers['X-Circle-App']='1'
  if(token) headers.Authorization='Bearer '+token
  const label=method+' '+path.replace(/[0-9a-f]{8}-[0-9a-f-]{27}/ig,'{id}')
  let r,text
  try {
    r=await fetch('/api/v1'+path,{method,headers,body:body?JSON.stringify(body):undefined,
      signal:AbortSignal.timeout(timeout),cache:'no-store'})
    if(r.status===204)return
    text=await r.text()
  } catch(e) {
    throw Error(label+' • '+(e.name==='TimeoutError'?'Request timed out.':'Connection lost.')+' Check both PowerShell windows.')
  }
  let data
  try { data=JSON.parse(text) }
  catch {
    const kind=text.trimStart().startsWith('<')?'HTML page':'non-JSON reply'
    const hint=location.hostname.endsWith('.trycloudflare.com')
      ? 'Test on the host at http://127.0.0.1:8081 and check the share.ps1 window.'
      : 'Check the Spring Boot window and make sure the correct app is running.'
    throw Error(label+' • HTTP '+r.status+' • Received '+kind+'. '+hint)
  }
  if(r.status===409&&data?.message?.startsWith("You’re already"))throw Error(data.message)
  if(!r.ok)throw Object.assign(new Error(label+' • HTTP '+r.status+' • '+(data?.message||data?.error||'Request failed')),{status:r.status})
  return data
}

export function Directory({Studio,setup}){
  const [access,setAccess]=useState(sessionStorage.getItem("teamCode")||"")
  const link=new URLSearchParams(location.hash.slice(1)).get('guest')
  const invitation=new URLSearchParams(location.hash.slice(1)).get('invite')
  const [guest,setGuest]=useState(()=>link?null:JSON.parse(sessionStorage.getItem('guest')||'null'))
  const [selected,choose]=useState(null),[groups,setGroups]=useState([])
  const [join,switchMode]=useState(!!invitation),[code,setCode]=useState(invitation||'')
  const [title,setTitle]=useState(''),[display,setDisplay]=useState('')
  const [error,notify]=useState(''),[busy,wait]=useState(false)
  function logout(){
    sessionStorage.removeItem('guest');sessionStorage.removeItem('group')
    setGuest(null);choose(null);setGroups([]);setDisplay('');notify('')
  }
  function open(g){
    choose(g);sessionStorage.setItem('group',g.id)
    history.replaceState(null,'',location.pathname+location.search)
    setTitle('');setCode('');switchMode(false);notify('')
  }
  useEffect(()=>{
    if(!guest||selected)return
    let cancelled=false
    request(guest.token,'/demo/groups').then(list=>{
      if(cancelled)return
      setGroups(list)
      const last=list.find(g=>String(g.id)===sessionStorage.getItem('group'))
      if(!invitation&&last)open(last)
    }).catch(e=>{if(!cancelled){if(e.status===401||e.status===403)logout();notify(e.message)}})
    return ()=>{cancelled=true}
  },[guest,selected])
  async function submit(e){
    e.preventDefault();wait(true);notify('')
    try{
      if(link){
        const entry=await request(null,'/demo/enter','POST',{name:display.trim(),link})
        sessionStorage.removeItem('teamCode')
        const member={...entry.guest,limited:true}
        sessionStorage.setItem('guest',JSON.stringify(member))
        setGuest(member)
        open(entry.group)
      }else if(!guest){
        if(setup.team)sessionStorage.setItem('teamCode',access.trim())
        const result=await request(null,'/demo/guests','POST',{name:display.trim()})
        sessionStorage.setItem('guest',JSON.stringify(result));setGuest(result)
      }else{
        const invite=code.trim().split('#invite=').pop()
        if(join&&!/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(invite))throw Error('Paste the invitation link or code.')
        open(await request(guest.token,join?'/demo/groups/join':'/demo/groups','POST',join?{invite}:{name:title.trim()}))
      }
    }catch(e){if(e.status===401||e.status===403)logout();notify(e.message)}finally{wait(false)}
  }
  if(selected)return <Studio setup={setup} key={selected.id} guest={guest} selected={selected} logout={logout}
    back={()=>{sessionStorage.removeItem('group');choose(null)}}/>
  return <div className="welcome">
    <header><div className="wrap row"><b className="brand"><i><AudioLines/></i>CircleUp</b>
      {guest&&<button onClick={logout}>New guest</button>}</div></header>
    <main><small>GROUP CALLS</small>
      <h1>{link?'Group invitation':guest?'Your groups':'Join CircleUp'}</h1>
      <p>{link?'Enter your name to open the group. Your microphone and camera stay off until you choose to join a call.':guest?'Signed in as '+guest.name+' · Guest #'+guest.id:'Use a display name for this tab. Each guest gets a separate identity.'}</p>
      {error&&<div role="status">{error}</div>}
      {guest&&groups.map(g=><button className="entry" key={g.id} onClick={()=>open(g)}>
        <Users/>{g.name} · #{g.id}<ArrowRight/></button>)}
      <form onSubmit={submit}>
        {!guest&&!link&&setup.team&&<label>Team code<input required autoComplete="off" type="password" placeholder="Ask your host" value={access} onChange={e=>setAccess(e.target.value)}/></label>}
        {guest?<><div className="switch">
          <button type="button" aria-pressed={!join} onClick={()=>switchMode(false)}><Plus/>Create</button>
          <button type="button" aria-pressed={join} onClick={()=>switchMode(true)}><Users/>Join</button>
        </div>
        {join?<label>Invitation link or code<input required value={code} onChange={e=>setCode(e.target.value)}/></label>:
        <label>Group name<input required maxLength={64} placeholder="Weekend trip" value={title} onChange={e=>setTitle(e.target.value)}/></label>}</>:
        <label>Display name<input autoFocus required maxLength={48} value={display} onChange={e=>setDisplay(e.target.value)} placeholder="Your name"/></label>}
        <button className="primary" disabled={busy}>{link?'Open group':guest?(join?'Join group':'Create group'):'Continue'}<ArrowRight/></button>
      </form>
      <p>{setup.team?"Team demo":"Local demo"} · Guest access lasts up to 24 hours in this tab.</p>
    </main>
  </div>
}
