// Isolated emulator only. The sharing sheet must be open.
// The PIN stays in memory and is never included in screenshots, console output or traces.
const {chromium}=require('playwright');
const {execFileSync,spawn}=require('node:child_process');
const {createHash,X509Certificate}=require('node:crypto');
const fs=require('node:fs'),http=require('node:http'),net=require('node:net'),tls=require('node:tls');
const dir=process.argv[2], serial=process.env.LUMA_EMULATOR, relay=Number(process.env.LUMA_RELAY);
if(!/^emulator-\d+$/.test(serial)||!relay||!dir) throw Error("Supply emulator, loopback relay and output directory");
function adb(...args){return execFileSync('adb',['-s',serial,...args],{timeout:45000,encoding:'utf8',stdio:['ignore','pipe','ignore']});}
let step='Get the emulator sharing panel';
const check=(ok)=>{if(!ok)throw Error(step);};
function panel(){
  for(let attempt=0;attempt<5;attempt++){
    const xml=adb('exec-out','uiautomator','dump','/dev/tty');
    if(xml.includes('dev.lumacam.app')&&xml.includes('https://10.0.2.')&&xml.includes('</hierarchy>'))return xml;
  }
  throw Error('UI unavailable');
}
async function test(){
  const ui=panel();
  check(ui.includes('dev.lumacam.app'));
  const pin=ui.match(/text="(\d{4}) (\d{4})"/);
  const hash=ui.match(/text="([A-F0-9]{32})(?:&#10;|\n|&#xA;)([A-F0-9]{32})"/);
  const url=ui.match(/text="(https:\/\/10\.0\.2\.\d{1,3}:8443)"/)?.[1];
  step='Read code from active dialog';check(pin);
  step='Read fingerprint';check(hash);
  step='Read address';check(url);
  step='Check app certificate fingerprint';
  const cert=await new Promise((resolve,reject)=>{
    const s=tls.connect({host:'127.0.0.1',port:relay,rejectUnauthorized:false},()=>{
      resolve(new X509Certificate(s.getPeerCertificate().raw));s.end();
    });
    s.on('error',reject);s.setTimeout(12000,()=>s.destroy(new Error('Timeout')));
  });
  check(cert.fingerprint256.replaceAll(':','')===hash[1]+hash[2]);
  const spki=createHash('sha256').update(cert.publicKey.export({format:'der',type:'spki'})).digest('base64');
  const proxy=http.createServer((req,res)=>{res.writeHead(403);res.end()});
  proxy.on('connect',(req,s,head)=>{
    if(req.url!==url.slice(8)){s.destroy();return;}
    const upstream=net.connect(relay,'127.0.0.1',()=>{
      s.write('HTTP/1.1 200 Connection Established\r\n\r\n');
      if(head.length)upstream.write(head);s.pipe(upstream);upstream.pipe(s);
    });
    s.on('error',()=>upstream.destroy());upstream.on('error',()=>s.destroy());
  });
  await new Promise(r=>proxy.listen(0,'127.0.0.1',r));
  const mappings=new Map();
  const bridges=[];
  let browser;
  try{
    step='Open the real HTTPS viewer';
    browser=await chromium.launch({headless:true,args:['--ignore-certificate-errors-spki-list='+spki,
         '--use-fake-ui-for-media-stream','--use-fake-device-for-media-stream'],
       proxy:{server:'http://127.0.0.1:'+proxy.address().port}});
    const page=await browser.newPage({viewport:{width:1300,height:880}});
    if(process.env.LUMA_TEST_RTC==='1'){
      // AVD NAT cannot route a desktop browser directly to a guest host candidate.
      // Map only this emulator's UDP port to loopback for the duration of the test.
      await page.exposeFunction('mapGuestPort',async port=>{
        if(!Number.isInteger(port)||port<1024||port>65535)throw Error('Invalid test port');
        if(!mappings.has(port)){
          const local=Number(process.env.LUMA_ICE_PORT)+mappings.size;
          if(!Number.isInteger(local)||local<1024||local>65535||mappings.size>5)throw Error('Invalid relay');
          const guest=new URL(url).hostname;
          check(adb('emu','redir','add','udp:'+local+':'+local).includes('OK'));
          mappings.set(port,local);
          const child=spawn('adb',['-s',serial,'shell',
            'toybox nc -u -l -s 10.0.2.15 -p '+local+' -w 12 -W 5 toybox nc -u -s '+guest+' -W 5 '+guest+' '+port],{stdio:'ignore'});
          bridges.push(child);
          await new Promise(resolve=>setTimeout(resolve,300));
          check(child.exitCode===null);
        }
        return mappings.get(port);
      });
      await page.addInitScript(guest=>{
        const original=RTCPeerConnection.prototype.setRemoteDescription;
        RTCPeerConnection.prototype.setRemoteDescription=async function(answer){
          window.testReceiver=this;
          const lines=answer.sdp.split('\r\n');
          for(let i=0;i<lines.length;i++){
            if(!lines[i].startsWith('a=candidate:')) continue;
            const parts=lines[i].split(' ');
            if(parts[4]!==guest || parts[7]!=='host'||parts[2].toLowerCase()!=='udp')throw Error('Unexpected candidate');
            parts[4]='127.0.0.1';
            parts[5]=String(await window.mapGuestPort(Number(parts[5])));
            lines[i]=parts.join(' ');
          }
          return original.call(this,{type:answer.type,sdp:lines.join('\r\n')});
        };
      },new URL(url).hostname);
    }
    const errors=[];
    page.on('pageerror',()=>errors.push(1));
    const get=path=>page.evaluate(async p=>(await fetch(p)).status,path);
    await page.goto(url,{timeout:35000});
    await page.waitForSelector('#pin');
    await page.screenshot({path:dir+'/viewer-login.png'});
    step='Reject unauthenticated snapshot and video';
    const request=path=>page.evaluate(async p=>(await fetch(p,{method:'POST',headers:{'X-LumaCam':'1'}})).status,path);
    check(await get('/still')===401 && await get('/live')===401);
    step='Reject unauthenticated voice';
    check(await get('/talk')===401 && await request('/talk/start')===401);
    step='Reject unauthenticated WebRTC';
    check(await request('/rtc/video')===401);
    step='Enter one-time code';
    await page.locator('#pin').fill(pin[1]+pin[2]);await page.locator('#connect').click();
    step='Receive live JPEGs';
    await page.waitForFunction(()=>document.querySelector('#metrics').textContent.includes('fps'),null,{timeout:30000});
    const dims=await page.locator('#frame').evaluate(c=>[c.width,c.height]);
    check(dims[0]>0&&dims[1]>0);
    await page.screenshot({path:dir+'/viewer-live.png'});
    step='Authorized snapshot and replay check';
    check(await get('/still')===200);
    const replay=await page.evaluate(async code=>(await fetch('/pair',{method:'POST',body:code,headers:{'X-LumaCam':'1'}})).status,pin[1]+pin[2]);
    check(replay===401);
    if(process.env.LUMA_TEST_RTC==='1'){
      const hasAudio=process.env.LUMA_TEST_TALK==='1';
      step='Reject missing WebRTC authorization and unowned sessions';
      const rtcRequest=(action,body='')=>page.evaluate(async ([a,b])=>
        (await fetch('/rtc/'+a,{method:'POST',body:b,headers:{'X-LumaCam':'1','X-Luma-RTC':'0'.repeat(32)}})).status,
        [action,body]);
      check(await rtcRequest('keep')===409 && await rtcRequest('video','invalid')===400);
      if(!hasAudio)check(!await page.locator('#liveSound').isVisible() && await rtcRequest('audio','invalid')===403);
      for(const mode of (hasAudio?['video','audio']:['video'])){
        step='WebRTC offer '+mode;
        const response=page.waitForResponse(r=>r.url().endsWith('/rtc/'+mode));
        await page.locator(mode==='video'?'#lowLatency':'#liveSound').click();
        const res=await response;
        step='WebRTC answer '+mode+' '+res.status();
        check(res.ok());
        step='WebRTC receive '+mode;
        let summary=[],ready=false;
        for(let attempt=0;attempt<70&&!ready;attempt++){
          const state=await page.evaluate(async()=>{
            const pc=window.testReceiver;
            const rows=pc?Array.from((await pc.getStats()).values()).filter(x=>x.type==='inbound-rtp')
              .map(x=>[x.kind,x.kind==='video'?x.framesDecoded:x.packetsReceived,x.frameWidth,x.frameHeight]):[];
            return [pc?.connectionState, rows, document.querySelector('#state').textContent==='低延迟画面'];
          });
          const [connection,rows,shown]=state;
          const video=rows.find(x=>x[0]==='video'),audio=rows.find(x=>x[0]==='audio');
          ready=connection==='connected'&&!!video&&video[1]>=10&&shown&&(mode==='audio'?audio?.[1]>3:!audio);
          summary=rows;
          if(!ready)await new Promise(resolve=>setTimeout(resolve,200));
        }
        check(ready);
        console.log('PASS WebRTC receive',mode,JSON.stringify(summary));
        await page.screenshot({path:dir+'/rtc-'+mode+'.png'});
        step='Check WebRTC session ownership and microphone exclusivity';
        check(await rtcRequest('keep')===409 && await rtcRequest('end')===204);
        if(mode==='audio')check(await request('/talk/start')===409);
        const keep=await page.waitForResponse(r=>r.url().endsWith('/rtc/keep'),{timeout:7000});
        check(keep.status()===204);
        step='WebRTC exit and JPEG resume';
        const end=page.waitForResponse(r=>r.url().endsWith('/rtc/end'));
        if(mode==='audio'){
          // Simulate a rejected keepalive. The direct channel must close on its own.
          await page.route('**/rtc/keep',route=>route.fulfill({status:409}),{times:1});
        }else await page.locator('#lowLatency').click();
        check((await end).ok());
        await page.waitForFunction(()=>document.querySelector('#state').textContent==='实时画面');
        check(await page.evaluate(()=>window.testReceiver.connectionState==='closed'));
        if(mode==='audio')check((await page.locator('#rtcNote').textContent()).includes('已切回普通画面'));
      }
      console.log('PASS WebRTC authorization / session isolation / close / JPEG resume');
    }
    step='Pause, save a JPEG and resume';
    await page.locator('#pause').click();
    check(await page.locator('#state').textContent()==='已暂停');
    const [image]=await Promise.all([page.waitForEvent('download'),page.locator('#capture').click()]);
    await image.saveAs(dir+'/viewer-shot.jpg');
    check(fs.statSync(dir+'/viewer-shot.jpg').size>1000);
    await page.locator('#pause').click();
    await page.waitForFunction(()=>document.querySelector('#state').textContent==='实时画面');
    await page.setViewportSize({width:390,height:844});
    await page.screenshot({path:dir+'/viewer-mobile.png'});
    if(process.env.LUMA_TEST_TALK==='1'){
      step='Require explicit call and reject missing request header';
      check(await get('/talk')===204 && await request('/talk/pcm')===409);
      check(await page.evaluate(async()=>(await fetch('/talk/start',{method:'POST'})).status)===403);
      const join=page.locator('#joinTalk'),ptt=page.locator('#speak');
      const incoming=()=>page.waitForResponse(r=>r.url().endsWith('/talk/pcm')&&r.status()===200&&Number(r.headers()['content-length'])>0,{timeout:12000});
      // Read the new code before opening the audio channel. Synchronous adb calls
      // would otherwise block the local proxy long enough for the phone to hang up.
      step='Pair an independent second browser';
      await page.locator('#pause').click();
      const other=await browser.newPage();
      await other.goto(url);
      const otherCode=panel().match(/text="(\d{4}) (\d{4})"/);
      check(otherCode);
      await other.locator('#pin').fill(otherCode[1]+otherCode[2]);
      await other.locator('#connect').click();
      await other.waitForSelector('#joinTalk:visible');
      await other.locator('#pause').click();
      await page.bringToFront();
      await page.locator('#pause').click();
      await page.waitForFunction(()=>document.querySelector('#state').textContent==='实时画面');
      step='Receive mobile PCM after joining';
      const started=page.waitForResponse(r=>r.url().endsWith('/talk/start'),{timeout:15000});
      await join.click();
      check((await started).status()===204);
      step='Receive a nonempty phone audio block';
      await incoming();
      check(await ptt.isVisible() && await request('/talk/start')===409);
      step='Second viewer cannot start or read another call';
      const results=await other.evaluate(async()=>{
        const status=async path=>(await fetch('/talk/'+path,{method:'POST',headers:{'X-LumaCam':'1'}})).status;
        return [await status('start'), await status('pcm'), await status('end')];
      });
      check(results.join(',')==='409,409,204');
      step='Second viewer cannot hang up another call';
      await incoming();
      await other.evaluate(()=>fetch('/bye',{method:'POST',headers:{'X-LumaCam':'1'}}).then(r=>r.status));
      await other.close();
      step='Refuse malformed audio blocks';
      check(await page.evaluate(async()=>(await fetch('/talk/pcm',{method:'POST',body:'bad',headers:{'X-LumaCam':'1'}})).status)===400);
      step='Push to talk with synthetic audio';
      await ptt.scrollIntoViewIfNeeded();
      const rect=await ptt.boundingBox();
      const sent=page.waitForResponse(r=>r.url().endsWith('/talk/pcm')&&r.status()===200&&
        r.request().postDataBuffer()?.length===3200&&r.request().postDataBuffer().some(byte=>byte!==0),{timeout:12000});
      await page.mouse.move(rect.x+rect.width/2,rect.y+rect.height/2);
      await page.mouse.down();await sent;await page.mouse.up();
      step='Release to listen';
      await incoming();
      check(await ptt.getAttribute('aria-pressed')==='false');
      await page.screenshot({path:dir+'/viewer-intercom.png'});
      step='Hang up closes the microphone session';
      const end=page.waitForResponse(r=>r.url().endsWith('/talk/end'));
      await join.click();
      check((await end).status()===204 && await request('/talk/pcm')===409 && !await ptt.isVisible());
      console.log('PASS intercom authorization / single speaker / PCM receive / non-silent synthetic PTT / release / hang up');
    }else{
      step='Reject voice when not enabled';
      check(await get('/talk')===403 && await request('/talk/start')===403 && !await page.locator('#talkPanel').isVisible());
      console.log('PASS intercom disabled by default');
    }
    step='Invalidate cookie on disconnected client';
    const bye=page.waitForResponse(r=>r.url().endsWith('/bye'));
    await page.locator('#exit').click();
    check((await bye).status()===204&&await get('/still')===401);
    if(process.env.LUMA_TEST_BACKGROUND==='1'){
      step='Foreground-only share';
      const next=panel().match(/text="(\d{4}) (\d{4})"/);
      check(next);
      // A hidden status from an old login must not count as a live viewer.
      const live=page.waitForResponse(r=>r.url().endsWith('/live')&&r.status()===200);
      await page.locator('#pin').fill(next[1]+next[2]);await page.locator('#connect').click();
      await live;
      await page.waitForFunction(()=>!document.querySelector('#viewer').hidden&&
        document.querySelector('#state').textContent==='实时画面'&&
        document.querySelector('#metrics').textContent.includes('fps'));
      if(process.env.LUMA_TEST_TALK==='1') {
        step='Explicitly rejoin after fresh pairing';
        await page.locator('#joinTalk').click();
        await page.waitForSelector('#speak:visible');
      }
      step='Phone Home and viewer disconnect';
      adb('shell','input','keyevent','3');
      await page.waitForFunction(()=>document.querySelector('#state').textContent.includes('连接中断'),null,{timeout:25000});
      check(!await page.locator('#speak').isVisible());
      step='HTTPS port after live video disconnect';
      const result=adb('shell','toybox nc -z -w 1 '+url.split('/')[2].split(':')[0]+' 8443 >/dev/null 2>&1 && echo active || echo closed');
      check(result.trim()==='closed');
      step='Android Home transition';
      let foreground=false;
      for(let i=0;i<25;i++){
        const focus=adb('shell','dumpsys','window').split('\n').find(l=>l.includes('mCurrentFocus='));
        if(focus&&focus.includes('Window{')&&!focus.includes('dev.lumacam.app')){foreground=true;break;}
        await new Promise(resolve=>setTimeout(resolve,200));
      }
      check(foreground);
      console.log('PASS active viewer disconnected and HTTPS listener closed on Home');
    }
    step='Browser page errors';check(!errors.length);
    console.log('PASS HTTPS / pinned certificate / 401 before pairing / live '+dims.join('x')+' / reject replay / JPEG / pause / resume / revoke');
  }finally{
    if(browser)await browser.close();proxy.close();
    for(const child of bridges)child.kill();
    for(const port of mappings.values())adb('emu','redir','del','udp:'+port);
  }
}
test().then(()=>process.exit(0)).catch(e=>{console.error('FAIL',step,e.name);process.exit(1);});
