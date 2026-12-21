<script setup lang="ts">
import { ref, reactive, computed, onMounted, onUnmounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ScreenCapture, captureSrc, isAndroid } from '../native'
import { registerNativeFile } from '../db/storage'

const props = defineProps<{ id: string }>()
const route = useRoute()
const router = useRouter()
const emit = defineEmits<{ (e: 'toast', msg: string): void }>()

const kind = computed(() => (route.query.kind === 'video' ? 'video' : 'still'))
const src = captureSrc(props.id, kind.value, 0)
const frames = ref(1)

const imgEl = ref<HTMLImageElement>()
const nat = reactive({ w: 0, h: 0 })
const rect = reactive({ x: 0, y: 0, w: 0, h: 0 })
const busy = ref('')
const missing = ref(false)

const MIN = 8

function resetRect() {
  rect.w = Math.round(nat.w * 0.6)
  rect.h = Math.round(nat.h * 0.6)
  rect.x = Math.round((nat.w - rect.w) / 2)
  rect.y = Math.round((nat.h - rect.h) / 2)
}

function onImgLoad() {
  const el = imgEl.value
  if (!el) return
  nat.w = el.naturalWidth
  nat.h = el.naturalHeight
  resetRect()
  requestAnimationFrame(updateDisp)
}

onMounted(() => {
  window.addEventListener('resize', onResize)
  if (!isAndroid) return
  ScreenCapture.captureInfo({ id: props.id, kind: kind.value })
    .then((info) => (frames.value = info.frames))
    .catch(() => {
      /* 尺寸从图片本身也能拿到 */
    })
})
onUnmounted(() => window.removeEventListener('resize', onResize))

// ---------- 框选（图片像素坐标） ----------

type Mode = 'none' | 'draw' | 'move' | 'nw' | 'ne' | 'sw' | 'se'
let mode: Mode = 'none'
let start = { x: 0, y: 0 }
let base = { x: 0, y: 0, w: 0, h: 0 }

function toImg(e: PointerEvent) {
  const r = imgEl.value!.getBoundingClientRect()
  return { x: ((e.clientX - r.left) * nat.w) / r.width, y: ((e.clientY - r.top) * nat.h) / r.height }
}

function hitTest(p: { x: number; y: number }): Mode {
  const r = imgEl.value!.getBoundingClientRect()
  const hit = (26 * nat.w) / r.width
  const corners: [Mode, number, number][] = [
    ['nw', rect.x, rect.y],
    ['ne', rect.x + rect.w, rect.y],
    ['sw', rect.x, rect.y + rect.h],
    ['se', rect.x + rect.w, rect.y + rect.h],
  ]
  for (const [m, cx, cy] of corners) if (Math.abs(p.x - cx) <= hit && Math.abs(p.y - cy) <= hit) return m
  if (p.x >= rect.x && p.x <= rect.x + rect.w && p.y >= rect.y && p.y <= rect.y + rect.h) return 'move'
  return 'none'
}

const clamp = (v: number, lo: number, hi: number) => Math.max(lo, Math.min(hi, v))

function onDown(e: PointerEvent) {
  if (!nat.w) return
  const p = toImg(e)
  p.x = clamp(p.x, 0, nat.w)
  p.y = clamp(p.y, 0, nat.h)
  mode = hitTest(p)
  if (mode === 'none') mode = 'draw'
  start = p
  base = { ...rect }
  if (mode === 'draw') Object.assign(rect, { x: p.x, y: p.y, w: 0, h: 0 })
  ;(e.currentTarget as HTMLElement).setPointerCapture(e.pointerId)
}

function onMove(e: PointerEvent) {
  if (mode === 'none') return
  const p = toImg(e)
  p.x = clamp(p.x, 0, nat.w)
  p.y = clamp(p.y, 0, nat.h)
  const dx = p.x - start.x
  const dy = p.y - start.y
  switch (mode) {
    case 'draw':
      rect.x = Math.min(start.x, p.x)
      rect.y = Math.min(start.y, p.y)
      rect.w = Math.abs(dx)
      rect.h = Math.abs(dy)
      break
    case 'move':
      rect.x = clamp(base.x + dx, 0, nat.w - base.w)
      rect.y = clamp(base.y + dy, 0, nat.h - base.h)
      break
    case 'nw':
      rect.x = clamp(base.x + dx, 0, base.x + base.w - MIN)
      rect.y = clamp(base.y + dy, 0, base.y + base.h - MIN)
      rect.w = base.x + base.w - rect.x
      rect.h = base.y + base.h - rect.y
      break
    case 'ne':
      rect.y = clamp(base.y + dy, 0, base.y + base.h - MIN)
      rect.w = clamp(base.w + dx, MIN, nat.w - base.x)
      rect.h = base.y + base.h - rect.y
      break
    case 'sw':
      rect.x = clamp(base.x + dx, 0, base.x + base.w - MIN)
      rect.w = base.x + base.w - rect.x
      rect.h = clamp(base.h + dy, MIN, nat.h - base.y)
      break
    case 'se':
      rect.w = clamp(base.w + dx, MIN, nat.w - base.x)
      rect.h = clamp(base.h + dy, MIN, nat.h - base.y)
      break
  }
}

function onUp() {
  if (mode !== 'none' && (rect.w < MIN || rect.h < MIN)) resetRect()
  mode = 'none'
}

// ---------- 保存 ----------

const boxStyle = computed(() => ({
  left: `${disp.left + rect.x * disp.scale}px`,
  top: `${disp.top + rect.y * disp.scale}px`,
  width: `${rect.w * disp.scale}px`,
  height: `${rect.h * disp.scale}px`,
}))

/** 图片在舞台中的实际位置与缩放（截图本身是 720 宽，显示时会缩小） */
const disp = reactive({ left: 0, top: 0, scale: 1 })
const stageEl = ref<HTMLDivElement>()

function updateDisp() {
  const img = imgEl.value
  const stage = stageEl.value
  if (!img || !stage) return
  const a = img.getBoundingClientRect()
  const b = stage.getBoundingClientRect()
  disp.left = a.left - b.left
  disp.top = a.top - b.top
  disp.scale = nat.w ? a.width / nat.w : 1
}

function onResize() {
  updateDisp()
}

async function save(asGif: boolean) {
  if (busy.value) return
  busy.value = asGif ? '正在生成 GIF…' : '正在保存…'
  try {
    const r = { x: Math.round(rect.x), y: Math.round(rect.y), width: Math.round(rect.w), height: Math.round(rect.h) }
    const f = asGif ? await ScreenCapture.encodeGif({ id: props.id, rect: r, fps: 8 }) : await ScreenCapture.saveCrop({ id: props.id, rect: r })
    const reg = await registerNativeFile(f.file, f.hash, f.size, { width: f.width, height: f.height })
    await ScreenCapture.discardCapture({ id: props.id, kind: kind.value })
    emit('toast', reg.duplicate ? '图库里已经有这个表情了' : asGif ? '已保存为 GIF，可在图库发送' : '已保存，可在图库发送')
    router.replace('/')
  } catch (e) {
    emit('toast', (e as Error).message || '保存失败')
  } finally {
    busy.value = ''
  }
}

async function cancel() {
  try {
    await ScreenCapture.discardCapture({ id: props.id, kind: kind.value })
  } catch {
    /* ignore */
  }
  router.replace('/')
}
</script>

<template>
  <div class="crop-page">
    <div class="bar-top">
      <button class="ghost" @click="cancel">取消</button>
      <span class="tip">{{ kind === 'video' ? `录到 ${frames} 帧 · 框选表情区域后生成 GIF` : '拖动框选表情区域' }}</span>
    </div>

    <div ref="stageEl" class="stage">
      <img
        v-if="!missing"
        ref="imgEl"
        :src="src"
        draggable="false"
        @load="onImgLoad"
        @error="missing = true"
        @pointerdown="onDown"
        @pointermove="onMove"
        @pointerup="onUp"
        @pointercancel="onUp"
      />
      <div v-if="missing" class="empty">截图已失效，请重新抓取</div>
      <div v-if="nat.w" class="sel" :style="boxStyle">
        <span class="h nw" /><span class="h ne" /><span class="h sw" /><span class="h se" />
      </div>
    </div>

    <div class="bar">
      <button class="ghost" :disabled="!!busy" @click="resetRect">重置</button>
      <button v-if="kind === 'video'" class="primary" :disabled="!!busy || missing || !nat.w" @click="save(true)">存为 GIF</button>
      <button :class="kind === 'video' ? '' : 'primary'" :disabled="!!busy || missing || !nat.w" @click="save(false)">存为图片</button>
    </div>
    <div v-if="busy" class="busy">{{ busy }}</div>
  </div>
</template>

<style scoped>
.crop-page {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 0;
}
.bar-top {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 12px 6px;
}
.tip {
  color: var(--muted);
  font-size: 13px;
}
.stage {
  flex: 1;
  min-height: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 8px 12px;
  position: relative;
}
.stage img {
  max-width: 100%;
  max-height: 100%;
  display: block;
  touch-action: none;
  user-select: none;
  -webkit-user-drag: none;
  pointer-events: auto;
  border-radius: 6px;
}
.sel {
  position: absolute;
  border: 2px solid var(--accent2);
  box-sizing: border-box;
  box-shadow: 0 0 0 9999px rgba(0, 0, 0, 0.55);
  pointer-events: none;
}
.h {
  position: absolute;
  width: 22px;
  height: 22px;
  border-radius: 50%;
  background: #fff;
  border: 3px solid var(--accent);
}
.h.nw { left: -11px; top: -11px; }
.h.ne { right: -11px; top: -11px; }
.h.sw { left: -11px; bottom: -11px; }
.h.se { right: -11px; bottom: -11px; }
.bar {
  display: flex;
  gap: 10px;
  padding: 10px 12px;
}
.bar button {
  flex: 1;
  padding: 12px;
}
.busy {
  text-align: center;
  color: var(--muted);
  padding-bottom: 12px;
  font-size: 13px;
}
.empty {
  color: var(--muted);
  text-align: center;
}
</style>
