import { build, transform } from 'esbuild'
import { createHash } from 'node:crypto'
import { readFileSync, writeFileSync, mkdirSync, copyFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { buildModem } from './modem-build.mjs'

process.chdir(fileURLToPath(new URL('.',import.meta.url)))
const file=path=>readFileSync(path,'utf8').replace(/\r\n/g,'\n')
const bundle=async(entry,define={})=>(await build({
  entryPoints:['src/'+entry],bundle:true,format:'iife',platform:'browser',target:'es2020',
  write:false,charset:'utf8',minify:true,legalComments:'none',define
})).outputFiles[0].text
const sha256=s=>createHash('sha256').update(s).digest('base64')
const wasm=readFileSync(buildModem()).toString('base64url')
const [modem,music,css]=await Promise.all([
  bundle('dsp-worker.mjs'),bundle('music-worker.mjs'),
  transform(['style','dialog','responsive'].map(name=>file('src/'+name+'.css')).join('\n'),
    {loader:'css',minify:true,charset:'utf8'})
])
const licenses=[
  'jsQR 1.4.0 · Cosmo Wolfe and contributors · https://github.com/cozmo/jsQR\n'+file('node_modules/jsqr/LICENSE'),
  'qrcode-generator 2.0.4 · MIT License · Copyright (c) 2009 Kazuhiko Arase\n'+file('vendor/undertone/LICENSE').split('\n').slice(4).join('\n'),
  'Undertone · music.js and parts of air.js, modified for Mayak and used for audio postcards. '+
    'Upstream https://github.com/sparkyniner/undertone at 62cf0597a30726c69a4654c7ccccee65dc96bcb9.\n'+file('vendor/undertone/LICENSE')
].join('\n\n')
const code=await bundle('app.mjs',Object.fromEntries(Object.entries({
  MAYAK_WASM:wasm,MAYAK_DSP_WORKER:modem,MAYAK_MUSIC_WORKER:music,
  MAYAK_WORKLET:file('src/capture-worklet.js'),MAYAK_NOTICES:licenses
}).map(([key,value])=>[key,JSON.stringify(value)])))
const template=file('src/shell.html').replace('__STYLE__',()=>css.code)
function document(offline) {
  const script=code+(offline?'':"\nif('serviceWorker' in navigator)navigator.serviceWorker.register('./sw.js').catch(()=>{});")
  if(/<\/script/i.test(script)) throw Error('unescaped closing script')
  return template.replace('__MANIFEST__',offline?'':'<link rel="manifest" href="./manifest.webmanifest">')
    .replaceAll('__HASH__',sha256(script)).replace('__SCRIPT__',()=>script)
}
mkdirSync('dist/site',{recursive:true})
const html=document(false)
writeFileSync('dist/site/index.html',html)
writeFileSync('dist/guest.html',document(true))
writeFileSync('dist/NOTICES.txt',licenses)
for (const name of ['mark.svg','manifest.webmanifest']) copyFileSync('src/'+name,'dist/site/'+name)
writeFileSync('dist/site/sw.js',file('src/sw.js').replace('__VERSION__',sha256(html).slice(0,16)))
console.log('Mayak 2: '+Math.round(Buffer.byteLength(html)/1024)+' KiB, Android + portable guest + offline site')
