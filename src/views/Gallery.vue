<script setup lang="ts">
import { ref, computed, onMounted, onUnmounted } from 'vue'
import { useRouter } from 'vue-router'
import { listStickers, removeStickers, stickerUrl, registerNativeFile, addStickerFromBytes } from '../db/storage'
import { pickImages, ShareReceiver, isAndroid, shareSticker } from '../native'
import type { Sticker } from '../types'

const emit = defineEmits<{ (e: 'toast', msg: string): void }>()
const router = useRouter()

const stickers = ref<Sticker[]>([])
const loading = ref(true)
const query = ref('')
const activeTag = ref<string>('') // '' 全部, '__fav' 收藏
const selecting = ref(false)
const selected = ref<Set<string>>(new Set())

const allTags = computed(() => {
  const set = new Set<string>()
  stickers.value.forEach((s) => s.tags.forEach((t) => set.add(t)))
  return [...set].sort()
})

const filtered = computed(() => {
  let list = stickers.value
  if (activeTag.value === '__fav') list = list.filter((s) => s.favorite)
  else if (activeTag.value) list = list.filter((s) => s.tags.includes(activeTag.value))
  const q = query.value.trim().toLowerCase()
  if (q) list = list.filter((s) => s.tags.some((t) => t.toLowerCase().includes(q)))
  return list
})

async function refresh() {
  loading.value = true
  stickers.value = await listStickers()
  loading.value = false
}

async function handleShared(files: { file: string; hash: string; size: number }[]) {
  if (!files.length) return
  let added = 0
  let dup = 0
  for (const f of files) {
    const r = await registerNativeFile(f.file, f.hash, f.size)
    r.duplicate ? dup++ : added++
  }
  await refresh()
  emit('toast', dup ? `已存在 ${dup} 个，新增 ${added} 个` : `已保存 ${added} 个表情`)
}

let removeListener: (() => void) | undefined

onMounted(async () => {
  await refresh()
  if (isAndroid) {
    const sub = await ShareReceiver.addListener('shared', (e) => handleShared(e.files))
    removeListener = () => { void sub.remove() }
    const pending = await ShareReceiver.getPending()
    await handleShared(pending.files)
  }
})
onUnmounted(() => removeListener?.())

// 文件选择器无法在安卓 WebView 中可靠地触发 onchange 两次，因此每次重建
async function importFromGallery() {
  try {
    const files = await pickImages()
    let added = 0
    let dup = 0
    for (const f of files) {
      const buf = await f.arrayBuffer()
      const r = await addStickerFromBytes(buf)
      r.duplicate ? dup++ : added++
    }
    await refresh()
    emit('toast', files.length ? `导入 ${added} 个${dup ? `，跳过重复 ${dup} 个` : ''}` : '未选择文件')
  } catch (e) {
    emit('toast', (e as Error).message)
  }
}

function tap(s: Sticker) {
  if (selecting.value) {
    const next = new Set(selected.value)
    next.has(s.id) ? next.delete(s.id) : next.add(s.id)
    selected.value = next
  } else {
    router.push(`/detail/${s.id}`)
  }
}

function longPress(s: Sticker) {
  if (!selecting.value) {
    selecting.value = true
    selected.value = new Set([s.id])
  }
}

function toggleSelectAll() {
  if (selected.value.size === filtered.value.length) selected.value = new Set()
  else selected.value = new Set(filtered.value.map((s) => s.id))
}

async function deleteSelected() {
  if (!selected.value.size) return
  if (!confirm(`删除选中的 ${selected.value.size} 个表情？`)) return
  await removeStickers([...selected.value])
  selected.value = new Set()
  selecting.value = false
  await refresh()
  emit('toast', '已删除')
}

async function sendSelected() {
  const list = stickers.value.filter((s) => selected.value.has(s.id))
  if (list.length) await shareSticker(...list)
}

// 安卓 WebView 的长按不会触发 contextmenu，用 touch 计时实现
let pressTimer: number | undefined
function touchStart(s: Sticker) {
  clearTimeout(pressTimer)
  pressTimer = window.setTimeout(() => longPress(s), 550)
}
function touchEnd() {
  clearTimeout(pressTimer)
}

function exitSelect() {
  selecting.value = false
  selected.value = new Set()
}
</script>

<template>
  <div class="header">
    <h1>Emolink</h1>
    <button class="icon" title="从相册导入" @click="importFromGallery">＋</button>
    <router-link to="/settings" class="icon" style="text-decoration: none">⚙</router-link>
  </div>

  <div style="padding: 0 12px">
    <input v-model="query" type="search" placeholder="搜索标签…" />
  </div>

  <div class="chips">
    <button class="chip" :class="{ active: activeTag === '' }" @click="activeTag = ''">全部 {{ stickers.length }}</button>
    <button class="chip" :class="{ active: activeTag === '__fav' }" @click="activeTag = '__fav'">★ 收藏</button>
    <button v-for="t in allTags" :key="t" class="chip" :class="{ active: activeTag === t }" @click="activeTag = t"># {{ t }}</button>
  </div>

  <main>
    <div v-if="!loading && !filtered.length" class="empty">
      还没有表情<br />
      <template v-if="isAndroid">在 QQ / 抖音里点「分享」→ 选择 Emolink<br />微信图片先保存到相册，再点右上角「＋」导入</template>
      <template v-else>点右上角「＋」导入图片试试</template>
    </div>

    <div class="grid">
      <div
        v-for="s in filtered"
        :key="s.id"
        class="cell"
        :class="{ sel: selected.has(s.id) }"
        @click="tap(s)"
        @contextmenu.prevent="longPress(s)"
        @touchstart.passive="touchStart(s)"
        @touchend.passive="touchEnd"
        @touchmove.passive="touchEnd"
      >
        <video v-if="s.type === 'video'" :src="stickerUrl(s)" preload="metadata" muted playsinline />
        <img v-else :src="stickerUrl(s)" loading="lazy" />
        <span class="badge">{{ s.type === 'gif' ? 'GIF' : s.type === 'video' ? '▶' : '' }}</span>
        <span v-if="s.favorite" class="fav">★</span>
        <span v-if="selecting" class="check" :class="{ on: selected.has(s.id) }">{{ selected.has(s.id) ? '✓' : '' }}</span>
      </div>
    </div>
  </main>

  <div v-if="selecting" class="bar">
    <button class="ghost" @click="exitSelect">取消</button>
    <button @click="toggleSelectAll">{{ selected.size === filtered.length && filtered.length ? '全不选' : '全选' }}</button>
    <button class="primary" :disabled="!selected.size" @click="sendSelected">发送</button>
    <button class="danger" :disabled="!selected.size" @click="deleteSelected">删除</button>
  </div>
</template>

<style scoped>
.grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 6px;
}
.cell {
  position: relative;
  aspect-ratio: 1;
  background: var(--card);
  border-radius: 10px;
  overflow: hidden;
  display: grid;
  place-items: center;
  cursor: pointer;
}
.cell img, .cell video {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}
.cell.sel { outline: 3px solid var(--accent); outline-offset: -3px; }
.badge {
  position: absolute; left: 6px; bottom: 6px;
  font-size: 10px; font-weight: 700; letter-spacing: 0.5px;
  background: #0009; color: #fff; padding: 1px 5px; border-radius: 4px;
}
.badge:empty { display: none; }
.fav { position: absolute; right: 6px; top: 4px; color: #facc15; font-size: 13px; text-shadow: 0 1px 2px #000; }
.check {
  position: absolute; right: 6px; bottom: 6px;
  width: 20px; height: 20px; border-radius: 50%;
  background: #0009; border: 2px solid #fff;
  display: grid; place-items: center; font-size: 12px;
}
.check.on { background: var(--accent); border-color: var(--accent); }
</style>
