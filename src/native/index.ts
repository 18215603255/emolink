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
