// Simulate one tunnel outage without needing a real cloud account.
import {chromium} from 'playwright-core'
import assert from 'node:assert/strict'
const browser=await chromium.launch(process.env.CHROME_PATH?{executablePath:process.env.CHROME_PATH}:{channel:'chrome'})
const p=await browser.newPage()
const click=name=>p.getByRole('button',{name,exact:true}).click({timeout:10000})
try {
  await p.addInitScript(()=>{
    const original=window.setTimeout.bind(window)
    window.setTimeout=(cb,ms,...args)=>original(cb,ms===20000?1000:ms,...args)
  })
  await p.route('**/assets/media-*.js',r=>r.fulfill({contentType:'text/javascript',body:
    'export const tracks=()=>({online:true,muted:false}); export const connect=async()=>({state:"connected",localParticipant:{isMicrophoneEnabled:true,isCameraEnabled:false,async setCameraEnabled(on){this.isCameraEnabled=on}},disconnect(){}})'}))
  await p.route('**/token',r=>r.fulfill({json:{token:'demo'}}))
  let pulses=0
  await p.route('**/heartbeat',r=>r.fulfill(++pulses===1?{status:530,contentType:'text/html',body:'Tunnel unavailable'}:{status:204}))
  await p.goto('http://127.0.0.1:8081')
  if(process.env.CIRCLEUP_TEAM_CODE) await p.getByLabel('Team code').fill(process.env.CIRCLEUP_TEAM_CODE)
  let tokens=0,starts=0
  p.on('request',req=>{
    if(req.url().endsWith('/token'))tokens++
    if(req.method()==='POST'&&req.url().endsWith('/calls'))starts++
  })
  await p.getByLabel('Display name').fill('Recovery')
  await click('Continue')
  await p.getByLabel('Group name').fill('Recovery test')
  await click('Create group')
  await click('Audio')
  await click('Start call')
  const warning=p.getByText(/server connection interrupted/i)
  await warning.waitFor({timeout:9000})
  await warning.waitFor({state:'hidden',timeout:10000})
  assert(pulses>1)
  assert(await p.getByText('Participants · 1/15').isVisible())
  await click('Start video')
  await p.getByText('LiveKit · video call').waitFor({timeout:5000})
  await click('Stop video')
  await p.getByText('LiveKit · audio call').waitFor({timeout:5000})
  assert.equal(tokens,1)
  assert.equal(starts,1)
  console.log('PASS simulated camera on and off during audio call with one token and one start')
  await click('End for everyone')
  await p.locator('.record').first().waitFor()
  console.log('PASS 530 followed by 204: warning cleared and call stayed open')
}finally{await browser.close()}
