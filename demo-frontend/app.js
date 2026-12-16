/* The UI calls the same REST endpoints as Postman. Tokens live only in this tab. */
'use strict';
const el = id => document.getElementById(id);
const ROOT = '/api/v1';
const sample = {latitude:12.3456, longitude:76.5432};
let auth = null, live = null, busy = false;
const selected = () => el('groups').value;
const groupPath = id => ROOT+'/groups/'+encodeURIComponent(id);
const sessionPath = id => ROOT+'/location-sessions/'+encodeURIComponent(id);

function log(method, route, status) {
  const safe = route.replace(/(\/invitations\/)[^/]+/,'$1[token]');
  const item = document.createElement('li');
  for (const value of [method,safe,String(status)]) {
    const column = document.createElement('span');
    column.textContent = value;
    item.append(column);
  }
  item.lastChild.className = 'status'+(Number(status)>=400 || !Number(status) ? ' warn' : '');
  el('trace').prepend(item);
  while(el('trace').children.length>40) el('trace').lastChild.remove();
}
async function api(method,route,{body,token,expected}={}) {
  const headers = {Accept:'application/json'};
  if (token) headers.Authorization = 'Bearer '+token;
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  let response;
  try { response = await fetch(route,{method,headers,body:body === undefined ? undefined : JSON.stringify(body),signal:AbortSignal.timeout(14000)}); }
  catch { log(method,route,'offline'); throw Error('Could not reach the local gateway. Check that CircleUp is running.'); }
  log(method,route,response.status);
  const data = response.status===204 ? null : await response.json().catch(()=>null);
  if (expected ? !expected.includes(response.status) : !response.ok) {
    const hint = data?.code==='gateway_unreachable' ? 'Start the API gateway on port 8080.' :
      response.status===401 ? 'Check your login or sign in again.' :
      response.status===403 ? 'Your account does not have permission.' :
      response.status===409 ? 'This may already exist. Try a different demo value.' :
      response.status===400 ? 'Check the form values.' : 'See the HTTP status in the trace.';
    throw Error(method+' returned '+response.status+'. '+hint);
  }
  return data;
}
const mine = (method,route,opts={}) => api(method,route,{...opts,token:auth?.accessToken});
function controls() {
  el('demo').disabled=busy;
  document.querySelectorAll('#account button:not(#logout)').forEach(b=>b.disabled=busy);
  document.querySelectorAll('.protected').forEach(b=>b.disabled=busy||!auth);
  document.querySelectorAll('.needs-group').forEach(b=>b.disabled=busy||!auth||!selected());
  el('groups').disabled=busy||!auth;
  el('stop').disabled=busy||!auth||!live;
  el('share').disabled ||= Boolean(live);
}
async function run(fn) {
  if(busy) return;
  busy=true; controls();
  try { await fn(); } catch(error) { el('notice').textContent=error.message; }
  finally { busy=false; controls(); }
}
function on(id,fn) {el(id).addEventListener('click',()=>run(fn));}
const notice = text => {el('notice').textContent=text;};
async function login(info,register) {
  if(register) await api('POST',ROOT+'/auth/register',{body:info});
  return api('POST',ROOT+'/auth/login',{body:{email:info.email,password:info.password}});
}
async function loadGroups(pick=selected()) {
  const value=await mine('GET',ROOT+'/groups');
  const rows=Array.isArray(value) ? value : value?.groups ?? [];
  const select=el('groups');
  select.replaceChildren(new Option(rows.length?'Choose a group':'No groups yet',''));
  for (const g of rows) {
    const id=g.groupId ?? g.id;
    if (id) select.add(new Option(g.name ?? id,id));
  }
  if ([...select.options].some(o=>o.value===pick)) select.value=pick;
}
el('groups').addEventListener('change',controls);
el('account').addEventListener('submit',e=>{
  e.preventDefault();
  const register=e.submitter?.value==='register';
  const info=Object.fromEntries(new FormData(e.target));
  run(async()=>{
    if(auth || live) {notice('Sign out before switching accounts.'); return;}
    auth=await login(info,register);
    const me=await mine('GET',ROOT+'/users/me');
    el('profile').textContent='Signed in as '+(me.displayName ?? info.email)+'.';
    e.target.elements.password.value='';
    await loadGroups();
    notice('Signed in. Create a group to continue.');
  });
});
on('logout',async()=>{
  if(live) {await mine('DELETE',sessionPath(live)); live=null;}
  await mine('POST',ROOT+'/auth/logout',{body:{refreshToken:auth.refreshToken}});
  auth=null;
  el('profile').textContent='Not signed in.';
  el('position').textContent='No point loaded.';
  el('groups').replaceChildren(new Option('Sign in first',''));
  notice('Signed out. The refresh token was revoked.');
});
el('create').addEventListener('submit',e=>{
  e.preventDefault();
  run(async()=>{
    const group=await mine('POST',ROOT+'/groups',{body:{name:e.target.elements.name.value.trim()}});
    await loadGroups(group.groupId);
    e.target.reset();
    notice('Group created. Now try the sample point.');
  });
});
on('reload',async()=>{await loadGroups();notice('Groups refreshed.');});
on('share',async()=>{
  const session=await mine('POST',groupPath(selected())+'/location-sessions',{body:{durationMinutes:3}});
  live=session.id;
  await mine('PUT',sessionPath(live),{body:sample});
  notice('Sample point shared for three minutes. Try Read latest.');
});
on('latest',async()=>{
  const points=await mine('GET',groupPath(selected())+'/locations');
  el('position').textContent=points.length ? points.map(p=>p.latitude+', '+p.longitude).join(' · ') : 'No active points in this group.';
  notice('Latest group locations loaded.');
});
on('stop',async()=>{await mine('DELETE',sessionPath(live));live=null;el('position').textContent='Sharing stopped.';notice('The backend removed your live point.');});
on('policy',async()=>{
  const result=await mine('GET',ROOT+'/admin/policies',{expected:[200,403]});
  notice(Array.isArray(result)?'Admin policy access granted.':'403 is expected for regular users. The backend enforced the admin role.');
});
el('clear').addEventListener('click',()=>el('trace').replaceChildren());

on('demo',async()=>{
  el('trace').replaceChildren();
  const id=crypto.randomUUID().slice(0,12);
  const person = who => ({email:'studio-'+who.toLowerCase()+'-'+id+'@example.test',password:crypto.randomUUID()+'Aa1!',dateOfBirth:'2000-01-15',displayName:'Studio '+who});
  const sessions=[];
  let sharing=null, ownerToken;
  try {
    notice('1 of 4 · Registering two fictional users and signing them in…');
    const owner=await login(person('Owner'),true); sessions.push(owner); ownerToken=owner.accessToken;
    const member=await login(person('Member'),true); sessions.push(member);
    const asOwner=(method,route,opts={})=>api(method,route,{...opts,token:ownerToken});
    const asMember=(method,route,opts={})=>api(method,route,{...opts,token:member.accessToken});
    await asOwner('GET',ROOT+'/users/me');
    notice('2 of 4 · Creating a group and accepting an invitation…');
    const group=await asOwner('POST',ROOT+'/groups',{body:{name:'Studio demo '+id}});
    const base=groupPath(group.groupId);
    await asMember('GET',base,{expected:[403,404]});
    const invite=await asOwner('POST',base+'/invitations',{body:{channel:'LINK'}});
    await asMember('POST',ROOT+'/invitations/'+encodeURIComponent(invite.token)+'/accept');
    await asMember('GET',base);
    notice('3 of 4 · Sharing a sample point and reading it as the invited member…');
    const session=await asOwner('POST',base+'/location-sessions',{body:{durationMinutes:3}});
    sharing=sessionPath(session.id);
    await asOwner('PUT',sharing,{body:sample});
    const points=await asMember('GET',base+'/locations');
    if(!points.some(p=>Number(p.latitude)===sample.latitude && Number(p.longitude)===sample.longitude)) throw Error('The member did not receive the expected sample point.');
    await asOwner('DELETE',sharing);sharing=null;
    const after=await asMember('GET',base+'/locations');
    if(after.length) throw Error('The sample point remained visible after stopping.');
    notice('4 of 4 · Confirming regular users cannot read admin policies…');
    await asOwner('GET',ROOT+'/admin/policies',{expected:[403]});
    notice('Demo passed. The invited member saw the sample point, then it disappeared. The admin request was correctly denied.');
  } finally {
    if(sharing) await api('DELETE',sharing,{token:ownerToken}).catch(()=>{});
    await Promise.allSettled(sessions.map(s=>api('POST',ROOT+'/auth/logout',{body:{refreshToken:s.refreshToken}})));
  }
});
api('GET','/actuator/health').then(v=>{
  el('health').textContent=v?.status==='UP'?'● Gateway online':'Gateway status unknown';
  el('health').classList.add(v?.status==='UP'?'ok':'bad');
}).catch(()=>{el('health').textContent='Gateway offline';el('health').classList.add('bad');});
controls();
