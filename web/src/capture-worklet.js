class Capture extends AudioWorkletProcessor {
  constructor() {
    super()
    this.data=new Int16Array(1024)
    this.p=0
  }
  process(inputs,outputs) {
    const channel=inputs[0]?.[0]
    // A disconnected or temporarily muted input may have zero channels.
    // Preserve the clock and flush the last partial packet with silence.
    const n=channel?.length || outputs[0]?.[0]?.length || 128
    for (let i=0;i<n;i++) {
        const sample=channel ? channel[i] : 0
        this.data[this.p++]=Math.min(32767,Math.max(-32768,Math.round(sample*32768)))
        if (this.p===1024) {
          this.port.postMessage(this.data,[this.data.buffer])
          this.data=new Int16Array(1024)
          this.p=0
        }
    }
    return true
  }
}
registerProcessor('mayak-capture',Capture)
