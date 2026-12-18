// Deterministic original test signal, generated in memory and never played.
export function recording(seconds,channels=2) {
  let z=7131
  const rnd=()=>((z=(1664525*z+1013904223)>>>0)/4294967296)-.5
  return Array.from({length:channels},(_,ch)=>{
    let low=0
    return Float32Array.from({length:48000*seconds},(_,i)=>{
      const t=i/48000,beat=(t*2)%1,note=[220,329.63,261.63,392][Math.floor(t*2)%4]
      low=low*.62+rnd()*.38
      const chord=Math.sin(6.283185*t*note)+.4*Math.sin(6.283185*t*2.997*note+ch*.1)
      return .21*chord*(1-beat*.64)+.52*low*(1-beat*.38)+.12*rnd()*Math.exp(-beat*14)
    })
  })
}
