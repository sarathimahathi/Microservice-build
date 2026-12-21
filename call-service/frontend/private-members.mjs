import {chromium} from 'playwright-core'
import assert from 'node:assert/strict'
const browser=await chromium.launch({executablePath:process.env.CHROME_PATH})
const home=(process.env.MEMBER_ORIGIN??'http://localhost:8081')+'/?mode=api'
const a=await browser.newPage({ignoreHTTPSErrors:process.env.TEST_LOCAL_TLS==='true'}),b=await browser.newPage({ignoreHTTPSErrors:process.env.TEST_LOCAL_TLS==='true',viewport:{width:390,height:844},isMobile:true})
const click=(p,name)=>p.getByRole('button',{name,exact:true}).click({timeout:65000})
const wait=(p,name)=>p.getByText(name,{exact:true}).first().waitFor({timeout:65000})
const form=async(p,name,create=true)=>{
  await p.getByLabel('Username').fill(name)
  await p.getByLabel('Password').fill('sample-only-pass-2026')
  await click(p,create?'Create account':'Sign in')
  await wait(p,'Your groups')
}
try{
 for(const p of [a,b]){
  p.on('pageerror',e=>console.log(e.message))
  p.on('response',r=>{if(r.status()>=400)console.log(new URL(r.url()).pathname,r.status())})
 }
 await a.goto(home+'#first='+process.env.CIRCLEUP_FIRST)
 await form(a,'alice')
 await a.getByLabel('Group name').fill('Friends')
 await click(a,'Create group')
 await wait(a,'Friends')
 const link=await a.evaluate(async()=>{let r=await fetch('/api/v1/demo/groups/1/link',{method:'POST',headers:{'X-Circle-App':'1'}});return (await r.json()).link})
 assert(link)
 await b.goto(home+'#member='+link)
 await form(b,'ben')
 await b.reload()
 await wait(b,'Friends')
 console.log('PASS account return')
 await a.locator('option').filter({hasText:'ben'}).waitFor({state:'attached'})
 await a.locator('select').selectOption({index:1})
 await click(a,'Call ben')
 await click(b,'Decline')
 await wait(a,'The call has ended.')
 await click(a,'Call ben')
 await click(b,'Accept')
 await wait(b,'Participants · 2/2')
 await click(b,'Leave')
 await wait(a,'The call has ended.')
 console.log('PASS private member decline, accept and leave')
}finally{await browser.close()}
