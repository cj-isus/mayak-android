// Optional experiment. ffmpeg is invoked locally; no files or recording leave the device.
import { execFileSync } from 'node:child_process'
import { recording } from './song-fixture.mjs'
import { composeSong, readSong } from '../src/song.mjs'
import { b64 } from '../src/bytes.mjs'
import { payload } from './channel.mjs'

const ff=(args,input)=>execFileSync(process.env.FFMPEG||'ffmpeg',
  ['-hide_banner','-v','error','-i','pipe:0',...args,'pipe:1'],{input,maxBuffer:64000000})
const t=Number(process.argv[2]||3)
const outcomes={}
for (let i=0;i<t;i++) {
  const wires=[b64(payload(3057+i))]
  const {bytes}=composeSong(recording(21,2),wires)
  for(const [codec,format] of [['aac','adts'],['libmp3lame','mp3']]) {
    for(const bitrate of [64,96,128,192]) {
      const encoded=ff(['-c:a',codec,'-b:a',bitrate+'k','-f',format],bytes)
      const pcm=ff(['-ac','1','-ar','48000','-f','f32le'],encoded)
      const got=readSong([new Float32Array(pcm.buffer,pcm.byteOffset,pcm.byteLength/4)])
      const label=codec+' '+bitrate
      outcomes[label]=(outcomes[label]||0)+Number(got?.[0]===wires[0])
    }
  }
}
console.table(Object.entries(outcomes).map(([format,ok])=>({format,ok,total:t})))
