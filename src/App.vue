<script setup lang="ts">
import { ref, onMounted, onUnmounted } from 'vue'
import { useRouter } from 'vue-router'
import { App as CapApp } from '@capacitor/app'
import { ScreenCapture, isAndroid, type CaptureResult } from './native'

const toast = ref('')
let timer: number | undefined
function show(msg: string) {
  toast.value = msg
  clearTimeout(timer)
  timer = window.setTimeout(() => (toast.value = ''), 1800)
}
defineExpose({ show })

const router = useRouter()

/** 悬浮球截图 / 录屏完成后，统一在这里跳到裁剪页 */
async function handleCapture(r: CaptureResult | null) {
  if (!r || !r.id) return
  router.push(`/crop/${r.id}?kind=${r.kind}`)
}

let removeCaptured: (() => void) | undefined
let removeResume: (() => void) | undefined

onMounted(async () => {
  if (!isAndroid) return
  const sub = await ScreenCapture.addListener('captured', handleCapture)
  removeCaptured = () => void sub.remove()
  const resume = await CapApp.addListener('resume', async () => {
    const pending = await ScreenCapture.getPendingCapture()
    if (pending) await handleCapture(pending)
  })
  removeResume = () => void resume.remove()
  // 冷启动（进程被杀后由悬浮球拉起）时领取结果
  const pending = await ScreenCapture.getPendingCapture()
  if (pending) await handleCapture(pending)
})
onUnmounted(() => {
  removeCaptured?.()
  removeResume?.()
})
</script>

<template>
  <router-view v-slot="{ Component }">
    <component :is="Component" @toast="show" />
  </router-view>
  <div v-if="toast" class="toast">{{ toast }}</div>
</template>
