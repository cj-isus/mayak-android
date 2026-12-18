import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { existsSync, mkdirSync } from 'node:fs'
import { execFileSync } from 'node:child_process'

const here = path.dirname(fileURLToPath(import.meta.url))
const src = path.resolve(here, '../app/src/main/cpp/air')
const sdk = process.env.ANDROID_HOME || process.env.ANDROID_SDK_ROOT ||
  path.join(process.env.USERPROFILE || process.env.HOME, 'Android/Sdk')
const ndk = process.env.ANDROID_NDK_HOME || path.join(sdk, 'ndk/28.2.13676358')
const host = { win32: 'windows', linux: 'linux', darwin: 'darwin' }[process.platform]
const androidCompiler = path.join(ndk, 'toolchains/llvm/prebuilt', host + '-x86_64', 'bin',
  process.platform === 'win32' ? 'clang++.exe' : 'clang++')
const compiler = process.env.WASM_CXX || (existsSync(androidCompiler) ? androidCompiler : 'clang++')
const files = ['transmit', 'fec', 'sync', 'receive', 'equalizer', 'tones', 'wasm']
const api = ['init','packet','samples','send','listen','read','activity','shift']

export function buildModem() {
  const dist = path.join(here, 'dist')
  mkdirSync(dist, { recursive: true })
  const output = path.join(dist, 'air.wasm')
  execFileSync(compiler, [
    '--target=wasm32', '-std=c++17', '-nostdlib', '-O3', '-fno-builtin-memcpy',
    '-fno-builtin-memset', '-fno-exceptions', '-fno-rtti', '-Wall', '-Wextra', '-Werror',
    '-Wl,--no-entry,--export-memory,--allow-undefined,--strip-all,-z,stack-size=524288',
    ...(process.env.MAYAK_TRACE ? ['-DMAYAK_TRACE'] : []),
    ...api.map(s => '-Wl,--export=' + s), '-o', output,
    ...files.map(s => path.join(src, s + '.cpp'))
  ], { stdio: 'inherit' })
  return output
}

if (path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) buildModem()
