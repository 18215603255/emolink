export type StickerType = 'gif' | 'image' | 'video'

export interface Sticker {
  id: string
  /** 相对 Directory.Data 的路径，例如 stickers/xxx.gif */
  file: string
  type: StickerType
  width: number
  height: number
  size: number
  /** 内容 sha256，用于去重 */
  hash: string
  created_at: number
  favorite: 0 | 1
  tags: string[]
}
