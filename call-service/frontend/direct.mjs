// Run after the Spring Boot app starts. Chrome generates synthetic devices for two users.
import {chromium} from 'playwright-core'
const media = !process.argv.includes('--api')
const group = Date.now()
const url = (process.env.CALL_ORIGIN||'http://127.0.0.1:8081')+'/?group='+group+(media?'':'&mode=api')
const browser = await chromium.launch({
  ...(process.env.CHROME_PATH ? {executablePath:process.env.CHROME_PATH} : {channel:'chrome'}),
  args:['--no-sandbox','--disable-gpu','--use-fake-device-for-media-stream','--use-fake-ui-for-media-stream','--autoplay-policy=no-user-gesture-required']
})
const host=await browser.newPage(), guest=await browser.newPage({viewport:{width:390,height:844},isMobile:true,hasTouch:true})
const click=(page,name)=>page.getByRole('button',{name,exact:true}).click({timeout:20000})
async function checkMedia(page){
  await page.waitForFunction(()=>document.querySelectorAll('video').length===2 &&
      [...document.querySelectorAll('video,audio')].every(el=>el.readyState>=2 && el.currentTime>0) &&
      document.querySelector('audio')?.srcObject?.getAudioTracks().some(t=>t.readyState==='live'))
}
try {
  await host.goto(url)
  await host.getByLabel('Display name').fill('Riya')
  await click(host,'Continue')
  await host.getByLabel('Group name').fill('Study '+group)
  await click(host,'Create group')
  await host.getByText('Open guest tab').waitFor()
  await guest.goto(await host.getByText('Open guest tab').getAttribute('href'))
  if(await guest.getByLabel('Team code').count()) throw Error('Unexpected team code field')
  await guest.getByLabel('Display name').fill('Arjun')
  await click(guest,'Open group')
  await host.locator('select option').filter({hasText:'Arjun'}).waitFor({state:'attached'})
  await host.locator('select').selectOption({index:1})
  await click(host,'Call Arjun')
  await guest.getByText('Incoming private call').waitFor()
  if(media)await guest.getByLabel('Join with my camera on').check()
  await click(guest,'Accept')
  await host.getByText('Participants · 2/2').waitFor()
  await host.locator('.person').filter({hasText:'Arjun'}).waitFor()
  await guest.locator('.person').filter({hasText:'Riya'}).waitFor()
  if(media) {
    await Promise.all([host,guest].map(checkMedia))
    await click(guest,'Stop video')
    await host.locator('video').first().waitFor()
    await host.waitForFunction(()=>document.querySelectorAll('video').length===1)
    await click(guest,'Start video')
    await checkMedia(host)
  }
  await click(guest,'Mute')
  await click(guest,'Unmute')
  await click(host,'End for everyone')
  await guest.getByText('The call has ended.').or(guest.getByText('Media disconnected.',{exact:false})).first().waitFor()
  await host.locator('.record').first().waitFor()
  await host.reload()
  await host.locator('.record').first().waitFor()
  await click(host,'My groups')
  await host.getByLabel('Group name').fill('Second group')
  await click(host,'Create group')
  await host.getByText('Second group',{exact:true}).waitFor()
  if(await host.locator('.record').count()) throw Error('Unexpected history in a new group')
  console.log('PASS',media?'LiveKit audio/video':'API only','group',group)
} catch(error) {
  for(const p of [host,guest]) console.error(await p.locator('[role=status]').allTextContents())
  throw error
} finally {
  if(await host.getByRole('button',{name:'End for everyone'}).isVisible()) {
    await click(host,'End for everyone').catch(()=>{})
  }
  await browser.close()
}
