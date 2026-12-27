"use strict";
// Produce 100 ms of signed little-endian PCM at a time. Drop partial speech on release.
class SpeechBlocks extends AudioWorkletProcessor {
  constructor() {
    super();
    this.block = new DataView(new ArrayBuffer(3200));
    this.port.onmessage = ({data}) => {
      this.sequence = data;
      this.offset = 0;
    };
  }
  process(inputs) {
    const channel = inputs[0]?.[0];
    if (!channel || !this.sequence) return true;
    for (const sample of channel) {
      this.block.setInt16(this.offset, Math.max(-32768, Math.min(32767, sample * 32768)), true);
      this.offset += 2;
      if (this.offset === this.block.byteLength) {
        const bytes = this.block.buffer;
        this.port.postMessage({bytes, sequence: this.sequence}, [bytes]);
        this.block = new DataView(new ArrayBuffer(3200));
        this.offset = 0;
      }
    }
    return true;
  }
}
registerProcessor("speech-blocks", SpeechBlocks);
