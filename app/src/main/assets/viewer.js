"use strict";
if(location.hash)history.replaceState(null,"",location.pathname);
const $=id=>document.getElementById(id), ctx=$('frame').getContext('2d');
for(let i=0;i<128;i++){
  const x=i*4.1, d=Math.min(x,520-x), near=i%3===0;
  const y=near ? 420+d*.5 : 304+d*.31;
  if(d>(near?185:134)) continue;
  const tree=document.createElementNS("http://www.w3.org/2000/svg","use");
  tree.setAttribute("href","#tree");
  const size=(near?2:0.75)*(.3+Math.sin(i*4081)**2);
  tree.setAttribute("transform","translate("+x+" "+(y-size*35)+") scale("+size+")");
  $(near?'foreground':'trees').append(tree);
}
let controller, paused=false, linked=false, lastFrame=false, timer, generation=0, mirrored=false;
const post=(path,body="")=>fetch(path,{method:"POST",body,headers:{"X-LumaCam":"1"},cache:"no-store"});
function status(s,ok=false){$('state').textContent=s;$('led').classList.toggle('on',ok);}
function stop(){
  window.rtc?.close();
  ++generation; clearTimeout(timer); controller?.abort(); controller=null;
}
function login(error=""){
  linked=false;stop();intercom.hide();paused=false;lastFrame=false;status("等待连接");
  $('frame').width=0;$('viewer').hidden=true;$('login').hidden=false;
  $('clock').textContent="";$('metrics').textContent="等待画面";
  $('error').textContent=error;$('pin').value="";$('screen').classList.remove("max");
  if(document.fullscreenElement)document.exitFullscreen();
}
function enter(){
  linked=true;$('login').hidden=true;$('viewer').hidden=false;
  $('pin').value="";$('capture').disabled=true;togglePause(false);intercom.offer();
}
$('form').onsubmit=async e=>{
  e.preventDefault();$('connect').disabled=true;$('error').textContent="";
  try{
    const r=await post("/pair",$('pin').value);$('pin').value="";
    if(r.ok) enter();
    else $('error').textContent=r.status===429?"尝试次数过多，稍后请使用手机上的新码。":"配对失败，请查看手机上的最新配对码。";
  }catch{ $('error').textContent="连接中断，请确认手机仍在分享。"; }
  finally{$('connect').disabled=false;}
};
// Decode complete JPEGs only. Never build a playback queue on a slow viewer.
async function play(){
  stop();
  if(!linked||paused||document.hidden)return;
  status("正在连接");controller=new AbortController();const id=generation;
  const decoder=new TextDecoder();
  let frameCount=0,bytes=0,start=performance.now(),buffer=new Uint8Array(0);
  try{
    const r=await fetch("/live",{cache:"no-store",signal:controller.signal});
    if(r.status===401){login("连接已过期，请重新配对。");return;}
    if(!r.ok)throw Error();
    const reader=r.body.getReader();
    while(id===generation){
      const {done,value}=await reader.read();if(done)throw Error();
      const data=new Uint8Array(buffer.length+value.length);data.set(buffer);data.set(value,buffer.length);buffer=data;
      if(buffer.length>8000000)throw Error();
      let latest;
      while(buffer.length){
        const head=decoder.decode(buffer.subarray(0,300)),end=head.indexOf("\r\n\r\n");
        if(end===-1)break;
        const length=Number(/Content-Length: (\d+)/i.exec(head)?.[1]);
        if(!length)throw Error();
        const offset=end+4;
        if(buffer.length<offset+length+2)break;
        latest=buffer.subarray(offset,offset+length);
        buffer=buffer.subarray(offset+length+2);bytes+=length;
      }
      if(!latest)continue;
      const image=await createImageBitmap(new Blob([latest],{type:"image/jpeg"}));
      if(id!==generation){image.close();return;}
      if($('frame').width!==image.width||$('frame').height!==image.height){
        $('frame').width=image.width;$('frame').height=image.height;
      }
      ctx.drawImage(image,0,0);image.close();
      $('capture').disabled=false;lastFrame=true;status("实时画面",true);
      $('clock').textContent=new Date().toLocaleTimeString('zh-CN',{hour12:false});
      if (!frameCount && $("metrics").textContent==="等待画面") $("metrics").textContent=$("frame").width+" × "+$("frame").height+"  ·  JPEG";
      frameCount++;
      const dt=performance.now()-start;
      if(dt>1000){
        $('metrics').textContent=$('frame').width+" × "+$('frame').height+"  ·  "+Math.round(frameCount*1000/dt)+" fps  ·  "+Math.round(bytes/dt)+" KB/s";
        frameCount=bytes=0;start=performance.now();
      }
    }
  }catch{
    if(id===generation){
      intercom.leave();status("连接中断，正在重试");timer=setTimeout(play,2600);
    }
  }
}
function togglePause(value){
  $("lowLatency").disabled=$("liveSound").disabled=value;
  paused=value;$('pause').querySelector('span').textContent=paused?"继续":"暂停";
  $('pause').querySelector('use').setAttribute('href',paused?"#play":"#hold");
  if(paused){intercom.leave();stop();status("已暂停");}else play();
}
$('pause').onclick=()=>togglePause(!paused);
$('exit').onclick=async()=>{login();try{await post("/bye");}catch{$('error').textContent="未能通知手机，请在手机端停止分享。";}};
$('mirror').onclick=()=>{mirrored=!mirrored;$('frame').style.transform=mirrored?"scaleX(-1)":"";$('mirror').classList.toggle('active',mirrored);};
$('capture').onclick=()=>{if(!lastFrame)return;$('frame').toBlob(blob=>{
  if(!blob)return;const a=document.createElement("a");a.href=URL.createObjectURL(blob);
  a.download="LumaCam-"+Date.now()+".jpg";a.click();setTimeout(()=>URL.revokeObjectURL(a.href),3000);
},"image/jpeg",.95);};
$('expand').onclick=async()=>{try{await $('screen').requestFullscreen();}catch{$('screen').classList.add('max');}};
$('screen').onclick=()=>{if(document.fullscreenElement)document.exitFullscreen();$('screen').classList.remove('max');};
document.addEventListener('visibilitychange',()=>{if(linked&&!paused)document.hidden?stop():play();});
fetch('/state',{cache:'no-store'}).then(r=>{if(r.ok&&!linked)enter();}).catch(()=>{});
