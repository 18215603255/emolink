/**
 * 本地存储层：图片文件存 App 私有目录 stickers/，元数据存 index.json。
 * 在安卓和浏览器上行为一致（Capacitor Filesystem）。
 */
import { Capacitor } from '@capacitor/core'
import { Filesystem, Directory, Encoding } from '@capacitor/filesystem'
import type { Sticker, StickerType } from '../types'

const INDEX = 'index.json'
const DIR = 'stickers'

let cache: Sticker[] | null = null

async function ensureDir() {
  try {
    await Filesystem.mkdir({ path: DIR, directory: Directory.Data, recursive: true })
  } catch {
    /* 已存在 */
  }
}

async function loadIndex(): Promise<Sticker[]> {
  if (cache) return cache
  try {
    const r = await Filesystem.readFile({ path: INDEX, directory: Directory.Data, encoding: Encoding.UTF8 })
    cache = JSON.parse(r.data as string) as Sticker[]
  } catch {
    cache = []
  }
  return cache!
}

async function saveIndex() {
  await Filesystem.writeFile({
    path: INDEX,
    data: JSON.stringify(cache ?? []),
    directory: Directory.Data,
    encoding: Encoding.UTF8,
  })
}

// ---------- 工具 ----------

export function bytesToBase64(bytes: ArrayBuffer): string {
  const u8 = new Uint8Array(bytes)
  let bin = ''
  const chunk = 0x8000
  for (let i = 0; i < u8.length; i += chunk) {
    bin += String.fromCharCode.apply(null, Array.from(u8.subarray(i, i + chunk)))
  }
  return btoa(bin)
}

export async function sha256(bytes: ArrayBuffer): Promise<string> {
  const digest = await crypto.subtle.digest('SHA-256', bytes)
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, '0'))
    .join('')
}

/** 根据文件头识别类型与扩展名 */
export function sniff(bytes: ArrayBuffer): { type: StickerType; ext: string } | null {
  const u8 = new Uint8Array(bytes)
  const head = (n: number) => Array.from(u8.subarray(0, n))
  const ascii = (n: number) => String.fromCharCode(...head(n))
  const equals = (a: number[], b: number[]) => a.every((v, i) => v === b[i])

  if (ascii(3) === 'GIF') return { type: 'gif', ext: 'gif' }
  if (equals(head(8), [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a])) return { type: 'image', ext: 'png' }
  if (equals(head(3), [0xff, 0xd8, 0xff])) return { type: 'image', ext: 'jpg' }
  if (ascii(4) === 'RIFF' && ascii(12).slice(8) === 'WEBP') return { type: 'image', ext: 'webp' }
  // mp4 / webm（抖音可能分享视频）
  if (ascii(4) === 'RIFF' && ascii(12).slice(4) === 'WEBM') return { type: 'video', ext: 'webm' }
  if (u8.length > 12 && ascii(4) === '\x00\x00\x00\x18') return { type: 'video', ext: 'mp4' }
  if (ascii(4) === '\x00\x00\x00\x20') return { type: 'video', ext: 'mp4' }
  if (u8.length > 12 && u8[4] === 0x66 && u8[5] === 0x74 && u8[6] === 0x79 && u8[7] === 0x70) return { type: 'video', ext: 'mp4' }
  return null
}

function probeDimensions(file: string): Promise<{ width: number; height: number }> {
  return new Promise((resolve) => {
    const img = new Image()
    const url = Capacitor.convertFileSrc(file)
    const done = () => resolve({ width: img.naturalWidth || 0, height: img.naturalHeight || 0 })
    img.onload = done
    img.onerror = () => resolve({ width: 0, height: 0 })
    img.src = url
  })
}

// ---------- 对外 API ----------

export async function listStickers(): Promise<Sticker[]> {
  await loadIndex()
  return [...cache!].sort((a, b) => b.created_at - a.created_at)
}

export function stickerUrl(s: Sticker): string {
  return Capacitor.convertFileSrc(s.file)
}

export interface AddResult {
  sticker: Sticker
  duplicate: boolean
}

/** 把二进制内容保存为新表情（自动去重） */
export async function addStickerFromBytes(bytes: ArrayBuffer, tags: string[] = []): Promise<AddResult> {
  const kind = sniff(bytes)
  if (!kind) throw new Error('不支持的文件格式')
  const hash = await sha256(bytes)
  const list = await loadIndex()
  const dup = list.find((s) => s.hash === hash)
  if (dup) return { sticker: dup, duplicate: true }

  await ensureDir()
  const id = hash.slice(0, 12) + '_' + Date.now().toString(36)
  const file = `${DIR}/${id}.${kind.ext}`
  await Filesystem.writeFile({ path: file, data: bytesToBase64(bytes), directory: Directory.Data })

  const dims = kind.type === 'video' ? { width: 0, height: 0 } : await probeDimensions(file)
  const sticker: Sticker = {
    id,
    file,
    type: kind.type,
    width: dims.width,
    height: dims.height,
    size: bytes.byteLength,
    hash,
    created_at: Date.now(),
    favorite: 0,
    tags,
  }
  cache!.unshift(sticker)
  await saveIndex()
  return { sticker, duplicate: false }
}

/** 原生层已经把文件写到 stickers/ 目录，这里只登记（可附带尺寸） */
export async function registerNativeFile(file: string, hash: string, size: number, dims?: { width: number; height: number }): Promise<AddResult> {
  const list = await loadIndex()
  const dup = list.find((s) => s.hash === hash)
  if (dup) return { sticker: dup, duplicate: true }
  const ext = file.split('.').pop() ?? ''
  const type: StickerType = ext === 'gif' ? 'gif' : ext === 'mp4' || ext === 'webm' ? 'video' : 'image'
  const d = type === 'video' ? { width: 0, height: 0 } : dims && dims.width ? dims : await probeDimensions(file)
  const sticker: Sticker = {
    id: hash.slice(0, 12) + '_' + Date.now().toString(36),
    file,
    type,
    width: d.width,
    height: d.height,
    size,
    hash,
    created_at: Date.now(),
    favorite: 0,
    tags: [],
  }
  cache!.unshift(sticker)
  await saveIndex()
  return { sticker, duplicate: false }
}

export async function toggleFavorite(id: string): Promise<void> {
  const s = cache!.find((x) => x.id === id)
  if (!s) return
  s.favorite = s.favorite ? 0 : 1
  await saveIndex()
}

export async function setTags(id: string, tags: string[]): Promise<void> {
  const s = cache!.find((x) => x.id === id)
  if (!s) return
  s.tags = tags.map((t) => t.trim()).filter(Boolean)
  await saveIndex()
}

export async function removeStickers(ids: string[]): Promise<void> {
  const targets = cache!.filter((s) => ids.includes(s.id))
  cache = cache!.filter((s) => !ids.includes(s.id))
  await saveIndex()
  for (const s of targets) {
    try {
      await Filesystem.deleteFile({ path: s.file, directory: Directory.Data })
    } catch {
      /* 文件可能已不存在 */
    }
  }
}

export async function storageSummary(): Promise<{ count: number; bytes: number }> {
  const list = await loadIndex()
  return { count: list.length, bytes: list.reduce((a, s) => a + s.size, 0) }
}

export function formatBytes(n: number): string {
  if (n < 1024) return `${n} B`
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KB`
  return `${(n / 1024 / 1024).toFixed(1)} MB`
}
