// Android uses this same DSP via JNI. The WebAssembly instance is intentionally
// isolated from DOM, storage, network and all cryptographic state.
export async function makeModem(wasm, mask = 15, trace) {
  const { instance } = await WebAssembly.instantiate(wasm, { env: {
    sin: Math.sin, cos: Math.cos, exp: Math.exp, atan2: Math.atan2, trace
  } })
  const m = instance.exports
  const samples = new Int16Array(m.memory.buffer, m.samples(), 266688)
  const packet = new Uint8Array(m.memory.buffer, m.packet(), 51)
  m.init(mask)
  return {
    reset: m.init,
    activity: m.activity,
    encode(bytes, mode) {
      if (!(bytes instanceof Uint8Array) || bytes.length !== 48 || !Number.isInteger(mode) || mode < 0 || mode > 4)
        throw new RangeError('Требуется кадр из 48 байт и корректный профиль')
      packet.set(bytes)
      return samples.slice(0, m.send(mode))
    },
    feed(pcm) {
      const results = []
      for (let i = 0; i < pcm.length; i += 4096) {
        const part = pcm.subarray(i, i + 4096)
        samples.set(part)
        m.listen(part.length)
        while (m.read()) results.push({
          wire: packet.slice(0, 48), mode: packet[48], quality: packet[49],
          combined: !!packet[50], offset: m.shift() / 10
        })
      }
      return results
    }
  }
}
