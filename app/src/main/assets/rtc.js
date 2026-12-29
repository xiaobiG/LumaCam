"use strict";
// Reuse the paired page's canvas and controls. Audio is never requested by fallback or resume.
window.rtc = (() => {
  const button = $("lowLatency"), sound = $("liveSound"), note = $("rtcNote");
  let session;
  const supported = typeof RTCPeerConnection === "function" && window.isSecureContext;
  $("rtcPanel").hidden = !supported;
  function send(c, action, body = "") {
    return fetch("/rtc/" + action, {
      method: "POST", cache: "no-store", keepalive: action === "end",
      headers: {"X-LumaCam":"1", "X-Luma-RTC": c.id}, body
    });
  }
  function close() {
    const c = session;
    if (!c) return;
    session = null;
    clearInterval(c.heartbeat);
    clearTimeout(c.stall);
    c.pc.close();
    c.video.pause();
    c.video.srcObject?.getTracks().forEach(t => t.stop());
    c.video.srcObject = null;
    c.video.remove();
    send(c, "end").catch(() => {});
    button.textContent = "低延迟视频";
    button.classList.remove("active");
    sound.hidden = $("talkPanel").hidden;
    if (linked) intercom.offer();
    note.textContent = "WebRTC · 本地直连";
    $("metrics").textContent = "等待画面";
  }
  function fail(c) {
    if (c !== session) return;
    close();
    note.textContent = "直连中断或忙碌，已切回普通画面";
    if (linked && !paused && !document.hidden) play();
  }

  async function start(audio) {
    if (!supported || !linked || document.hidden) return;
    if (session) { close(); play(); return; }
    if (paused) return;
    let pc;
    try { pc = new RTCPeerConnection({iceServers: [], bundlePolicy:"max-bundle"}); }
    catch { note.textContent = "浏览器不支持 WebRTC"; return; }
    stop();
    intercom.hide();
    sound.hidden = true;
    const video = document.createElement("video");
    const id = Array.from(crypto.getRandomValues(new Uint8Array(16)), v => v.toString(16).padStart(2,"0")).join("");
    const c = session = {id, pc, video};
    video.playsInline = true;
    video.muted = !audio;
    video.hidden = true;
    document.body.appendChild(video);
    const media = new MediaStream();
    video.srcObject = media;
    button.textContent = "切回普通画面";
    button.classList.add("active");
    note.textContent = audio ? "请求视频和手机声音…" : "请求低延迟画面…";
    status("WebRTC 连接中");
    $("metrics").textContent = "正在协商直连";
    pc.ontrack = e => {
      if (session !== c) return;
      media.addTrack(e.track);
      if (e.track.kind === "video") video.play().catch(() => fail(c));
    };
    pc.onconnectionstatechange = () => {
      if (["failed","disconnected","closed"].includes(pc.connectionState)) fail(c);
    };
    c.stall = setTimeout(() => fail(c), 13500);
    let lastTime = -1, frames = 0, since = performance.now();
    function draw() {
      if (session !== c) return;
      if (video.readyState >= 2 && video.videoWidth && video.currentTime !== lastTime) {
        lastTime = video.currentTime;
        const canvas = $("frame");
        if (canvas.width !== video.videoWidth || canvas.height !== video.videoHeight) {
          canvas.width = video.videoWidth;
          canvas.height = video.videoHeight;
        }
        ctx.drawImage(video, 0, 0);
        if (!c.playing) {
          c.playing = true;
          $("metrics").textContent = canvas.width+" × "+canvas.height+"  ·  WebRTC";
          since = performance.now();
          $("capture").disabled = false;
          lastFrame = true;
          note.textContent = audio ? "WebRTC · 正在收听手机" : "WebRTC · 静音";
          status("低延迟画面", true);
        }
        $("clock").textContent = new Date().toLocaleTimeString("zh-CN",{hour12:false});
        clearTimeout(c.stall);
        c.stall = setTimeout(() => fail(c), 6000);
        frames++;
        const now = performance.now();
        if (now - since > 1000) {
          $("metrics").textContent = canvas.width+" × "+canvas.height+"  ·  "+Math.round(frames*1000/(now-since))+" fps  ·  WebRTC";
          frames = 0; since = now;
        }
      }
      if (video.requestVideoFrameCallback) video.requestVideoFrameCallback(draw);
      else requestAnimationFrame(draw);
    }
    draw();
    try {
      pc.addTransceiver("video",{direction:"recvonly"});
      if (audio) pc.addTransceiver("audio",{direction:"recvonly"});
      const offer = await pc.createOffer();
      await pc.setLocalDescription(offer);
      if (c !== session) return;
      // The original offer contains no gathered candidates. The browser initiates ICE.
      const res = await send(c, audio ? "audio" : "video", offer.sdp);
      if (!res.ok) throw Error();
      const sdp = await res.text();
      if (c !== session) { send(c,"end").catch(()=>{}); return; }
      await pc.setRemoteDescription({type:"answer",sdp});
      if (c !== session) return;
      c.heartbeat = setInterval(async () => {
        if (c.checking || c !== session) return;
        c.checking = true;
        try { if (!(await send(c,"keep")).ok) fail(c); }
        catch { fail(c); }
        finally { c.checking = false; }
      },2000);
    } catch { fail(c); }
  }
  button.onclick = () => start(false);
  sound.onclick = () => start(true);
  window.addEventListener("pagehide", close);
  return {close};
})();
