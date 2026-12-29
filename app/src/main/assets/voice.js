"use strict";
window.intercom = (() => {
  const el = id => document.getElementById(id);
  const panel = el("talkPanel"), toggle = el("joinTalk"), speak = el("speak"), label = el("talkState");
  let call, version = 0;

  const post = (path, body = "", signal) => fetch("/talk/" + path, {
    method: "POST", body, signal, headers: {"X-LumaCam": "1"},
    cache: "no-store", keepalive: path === "end"
  });

  function press(on) {
    const c = call;
    if (!c?.active || on === c.sending) return;
    c.sending = on;
    c.next = null;
    c.track.enabled = on;
    c.node.port.postMessage(on ? ++c.sequence : 0);
    speak.setAttribute("aria-pressed", String(on));
    speak.textContent = on ? "松开收听" : "按住说话";
    label.textContent = on ? "正在向手机发送语音" : "正在收听手机 · 本端静音";
  }

  function leave(message = "已退出对讲") {
    const c = call;
    if (!c) return;
    press(false);
    call = null;
    clearTimeout(c.timer);
    clearTimeout(c.watchdog);
    c.abort.abort();
    c.track?.stop();
    c.node?.disconnect();
    c.input?.disconnect();
    c.context?.close().catch(() => {});
    if (c.started) post("end").catch(() => {});
    toggle.textContent = "加入对讲";
    speak.hidden = true;
    label.textContent = message;
  }

  function play(c, block) {
    if (c.sending || !block.byteLength) return;
    if (block.byteLength > 3200 || block.byteLength % 2) throw Error();
    const ctx = c.context, samples = new DataView(block);
    if (c.until > ctx.currentTime + 0.25) return;
    const buffer = ctx.createBuffer(1, block.byteLength / 2, 16000);
    const out = buffer.getChannelData(0);
    for (let i = 0; i < out.length; ++i) out[i] = samples.getInt16(i * 2, true) / 32768;
    const src = ctx.createBufferSource();
    src.buffer = buffer;
    src.connect(ctx.destination);
    const at = Math.max(ctx.currentTime + 0.01, c.until);
    src.start(at);
    c.until = at + buffer.duration;
  }

  // Keep just the newest captured block. Never replay queued speech after releasing the button.
  async function exchange(c) {
    if (call !== c) return;
    const start = performance.now();
    const data = c.next;
    c.next = null;
    try {
      const result = await post("pcm", data || "", c.abort.signal);
      if (!result.ok) throw Error();
      const bytes = await result.arrayBuffer();
      if (call !== c) return;
      play(c, bytes);
      clearTimeout(c.watchdog);
      c.watchdog = setTimeout(() => { if (call === c) leave("对讲连接超时"); }, 3800);
      c.timer = setTimeout(() => exchange(c), Math.max(0, 100 - (performance.now() - start)));
    } catch {
      if (call === c) leave("对讲已中断，请检查手机设置");
    }
  }

  async function join() {
    if (document.hidden || panel.hidden || call) return;
    toggle.textContent = "取消";
    label.textContent = "请允许浏览器使用麦克风";
    const c = call = {abort: new AbortController(), sequence: 0, until: 0, sending: false};
    try {
      c.context = new AudioContext({sampleRate: 16000});
      await c.context.resume();
      if (call !== c) return;
      await c.context.audioWorklet.addModule("/pcm.js");
      if (call !== c) return;
      const media = await navigator.mediaDevices.getUserMedia({
        audio: {echoCancellation: true, noiseSuppression: true, channelCount: 1}, video: false
      });
      if (call !== c) {
        media.getTracks().forEach(track => track.stop());
        return;
      }
      c.track = media.getAudioTracks()[0];
      c.track.enabled = false;
      c.track.onended = () => { if (call === c) leave("麦克风不可用"); };
      c.node = new AudioWorkletNode(c.context, "speech-blocks");
      c.input = c.context.createMediaStreamSource(media);
      c.input.connect(c.node).connect(c.context.destination);
      c.node.port.onmessage = ({data}) => {
        if (call === c && c.sending && data.sequence === c.sequence) c.next = data.bytes;
      };
      label.textContent = "正在连接手机";
      c.started = true;
      c.watchdog = setTimeout(() => { if (call === c) leave("对讲连接超时"); }, 3800);
      const result = await post("start", "", c.abort.signal);
      if (call !== c) return;
      if (!result.ok) {
        c.started = false;
        leave(result.status === 409 ? "对讲正忙或手机麦克风不可用" : "手机未允许对讲");
        return;
      }
      c.active = true;
      toggle.textContent = "退出对讲";
      speak.hidden = false;
      label.textContent = "正在收听手机 · 本端静音";
      exchange(c);
    } catch {
      if (call === c) leave("无法加入，请检查麦克风权限及浏览器的安全连接要求");
    }
  }

  toggle.onclick = () => call ? leave() : join();
  speak.onpointerdown = e => {
    if (e.button !== 0 || !e.isPrimary) return;
    speak.setPointerCapture(e.pointerId);
    press(true);
  };
  speak.onpointerup = speak.onlostpointercapture = speak.onpointercancel = speak.onblur = () => press(false);
  speak.oncontextmenu = e => e.preventDefault();
  speak.onkeydown = speak.onkeyup = e => {
    if (e.code !== "Space" && e.code !== "Enter") return;
    e.preventDefault();
    if (!e.repeat) press(e.type === "keydown");
  };
  window.addEventListener("blur", () => press(false));
  window.addEventListener("pagehide", () => leave());
  document.addEventListener("visibilitychange", () => { if (document.hidden) leave(); });

  return {
    async offer() {
      const id = ++version;
      try {
        const res = await fetch("/talk", {cache: "no-store"});
        if (id === version && res.status === 204) {
          label.textContent = "加入后可收听手机，按住说话时才发送你的声音";
          panel.hidden = false;
          el("liveSound").hidden = false;
        }
      } catch { /* Video remains available without intercom. */ }
    },
    hide() { ++version; leave(); panel.hidden = true; el("liveSound").hidden = true; },
    leave
  };
})();
