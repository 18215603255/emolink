import { Capacitor, registerPlugin } from '@capacitor/core'
import { Share } from '@capacitor/share'
import { Clipboard } from '@capacitor/clipboard'
import { Filesystem, Directory } from '@capacitor/filesystem'
import { stickerUrl } from '../db/storage'
import type { Sticker } from '../types'

interface ShareReceiverPlugin {
  getPending(): Promise<{ files: SharedFile[] }>
  addListener(event: 'shared', cb: (data: { files: SharedFile[] }) => void): Promise<{ remove: () => Promise<void> }>
}

export interface SharedFile {
  /** 相对 Directory.Data 的路径 */
  file: string
  hash: string
  size: number
}

export const ShareReceiver = registerPlugin<ShareReceiverPlugin>('ShareReceiver', {
  web: () => ({ getPending: async () => ({ files: [] }), addListener: async () => ({ remove: () => {} }) }),
})

export const isAndroid = Capacitor.getPlatform() === 'android'

// ---------- 屏幕抓取（抖音等不允许分享表情的 App，用悬浮球截图 / 录屏来"保存"） ----------

export interface CaptureResult {
  id: string
  /** still = 单张截图，video = 录制的帧序列（可导出 GIF） */
  kind: 'still' | 'video'
  frames: number
}

export interface NativeStickerFile {
  file: string
  hash: string
  size: number
  width: number
  height: number
}

interface Rect {
  x: number
  y: number
  width: number
  height: number
}

interface ScreenCapturePlugin {
  hasOverlayPermission(): Promise<{ granted: boolean }>
  requestOverlayPermission(): Promise<void>
  isCapturing(): Promise<{ capturing: boolean }>
  startCapture(): Promise<{ capturing: boolean }>
  stopCapture(): Promise<void>
  getPendingCapture(): Promise<CaptureResult | null>
  captureInfo(o: { id: string; kind: 'still' | 'video' }): Promise<{ width: number; height: number; frames: number }>
  saveCrop(o: { id: string; rect: Rect }): Promise<NativeStickerFile>
  encodeGif(o: { id: string; rect: Rect; fps: number }): Promise<NativeStickerFile>
  discardCapture(o: { id: string; kind: 'still' | 'video' }): Promise<void>
  addListener(event: 'captured', cb: (r: CaptureResult) => void): Promise<{ remove: () => Promise<void> }>
}

export const ScreenCapture = registerPlugin<ScreenCapturePlugin>('ScreenCapture', {
  web: () => ({
    hasOverlayPermission: async () => ({ granted: false }),
    requestOverlayPermission: async () => {},
    isCapturing: async () => ({ capturing: false }),
    startCapture: async () => ({ capturing: false }),
    stopCapture: async () => {},
    getPendingCapture: async () => null,
    captureInfo: async () => ({ width: 0, height: 0, frames: 0 }),
    saveCrop: async () => {
      throw new Error('仅安卓支持')
    },
    encodeGif: async () => {
      throw new Error('仅安卓支持')
    },
    discardCapture: async () => {},
    addListener: async () => ({ remove: () => {} }),
  }),
})

/** 截图 / 录制帧在 WebView 中的访问地址（位于 App 私有目录 captures/） */
export function captureSrc(id: string, kind: 'still' | 'video', frame = 0) {
  const p = kind === 'video' ? `captures/${id}/f_${String(frame).padStart(3, '0')}.jpg` : `captures/${id}.png`
  return Capacitor.convertFileSrc(p)
}

/** 调起系统分享面板，把表情发到微信 / QQ / 抖音等任意 App */
export async function shareSticker(...items: Sticker[]) {
  if (!items.length) return
  await Share.share({
    title: 'Emolink',
    text: '',
    files: items.map(stickerUrl),
    dialogTitle: '发送到…',
  })
}

/** 复制图片到剪贴板（安卓 13+ 支持图片剪贴板） */
export async function copySticker(s: Sticker) {
  if (s.type === 'video') throw new Error('视频暂不支持复制')
  const r = await Filesystem.readFile({ path: s.file, directory: Directory.Data })
  const mime = s.file.endsWith('.png') ? 'image/png' : s.file.endsWith('.webp') ? 'image/webp' : s.file.endsWith('.gif') ? 'image/gif' : 'image/jpeg'
  // 浏览器端 readFile 返回 Blob，安卓端返回 base64 字符串
  const base64 =
    typeof r.data === 'string'
      ? r.data
      : await new Promise<string>((resolve, reject) => {
          const fr = new FileReader()
          fr.onload = () => resolve(String(fr.result).split(',')[1] ?? '')
          fr.onerror = () => reject(new Error('读取文件失败'))
          fr.readAsDataURL(r.data as Blob)
        })
  await Clipboard.write({ image: `data:${mime};base64,${base64}` })
}

/** 从相册选图（浏览器 / 安卓 WebView 都会调起系统选择器） */
export function pickImages(multiple = true): Promise<File[]> {
  return new Promise((resolve, reject) => {
    const input = document.createElement('input')
    input.type = 'file'
    input.accept = 'image/*,video/*'
    input.multiple = multiple
    input.onchange = () => resolve(Array.from(input.files ?? []))
    input.onerror = () => reject(new Error('选择文件失败'))
    input.click()
  })
}
