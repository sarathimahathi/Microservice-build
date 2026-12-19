import React,{useState,useEffect} from 'react'
import {AudioLines,ArrowRight,Users,Plus} from 'lucide-react'

export async function request(token,path,method='GET',body) {
  const headers={'Content-Type':'application/json'}
  if(token) headers.Authorization='Bearer '+token
  const r=await fetch('/api/v1'+path,{method,headers,body:body?JSON.stringify(body):undefined,
    signal:AbortSignal.timeout(12000),cache:'no-store'})
  if(r.status===204)return
  const data=await r.json()
  if(!r.ok)throw Object.assign(new Error(data.message||data.error||'Request failed'),{status:r.status})
  return data
}

export function Directory({Studio}){
  const invitation=new URLSearchParams(location.hash.slice(1)).get('invite')
  const [guest,setGuest]=useState(()=>JSON.parse(sessionStorage.getItem('guest')||'null'))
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
    }).catch(e=>{if(!cancelled){if(e.status===401)logout();notify(e.message)}})
    return ()=>{cancelled=true}
  },[guest,selected])
  async function submit(e){
    e.preventDefault();wait(true);notify('')
    try{
      if(!guest){
        const result=await request(null,'/demo/guests','POST',{name:display.trim()})
        sessionStorage.setItem('guest',JSON.stringify(result));setGuest(result)
      }else{
        const invite=code.trim().split('#invite=').pop()
        if(join&&!/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(invite))throw Error('Paste the invitation link or code.')
        open(await request(guest.token,join?'/demo/groups/join':'/demo/groups','POST',join?{invite}:{name:title.trim()}))
      }
    }catch(e){if(e.status===401)logout();notify(e.message)}finally{wait(false)}
  }
  if(selected)return <Studio key={selected.id} guest={guest} selected={selected} logout={logout}
    back={()=>{sessionStorage.removeItem('group');choose(null)}}/>
  return <div className="welcome">
    <header><div className="wrap row"><b className="brand"><i><AudioLines/></i>CircleUp</b>
      {guest&&<button onClick={logout}>New guest</button>}</div></header>
    <main><small>GROUP CALLS</small>
      <h1>{guest?'Your groups':'Join CircleUp'}</h1>
      <p>{guest?'Signed in as '+guest.name+' · Guest #'+guest.id:'Use a display name for this tab. Each guest gets a separate identity.'}</p>
      {error&&<div role="status">{error}</div>}
      {guest&&groups.map(g=><button className="entry" key={g.id} onClick={()=>open(g)}>
        <Users/>{g.name} · #{g.id}<ArrowRight/></button>)}
      <form onSubmit={submit}>
        {guest?<><div className="switch">
          <button type="button" aria-pressed={!join} onClick={()=>switchMode(false)}><Plus/>Create</button>
          <button type="button" aria-pressed={join} onClick={()=>switchMode(true)}><Users/>Join</button>
        </div>
        {join?<label>Invitation link or code<input required value={code} onChange={e=>setCode(e.target.value)}/></label>:
        <label>Group name<input required maxLength={64} placeholder="Weekend trip" value={title} onChange={e=>setTitle(e.target.value)}/></label>}</>:
        <label>Display name<input autoFocus required maxLength={48} value={display} onChange={e=>setDisplay(e.target.value)} placeholder="Your name"/></label>}
        <button className="primary" disabled={busy}>{guest?(join?'Join group':'Create group'):'Continue'}<ArrowRight/></button>
      </form>
      <p>Local demo · Guest access lasts up to 24 hours in this tab.</p>
    </main>
  </div>
}
