<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { storageSummary, formatBytes, listStickers, removeStickers, addStickerFromBytes } from '../db/storage'
import { pickImages, isAndroid, shareSticker } from '../native'

const emit = defineEmits<{ (e: 'toast', msg: string): void }>()
const summary = ref({ count: 0, bytes: 0 })

async function refresh() {
  summary.value = await storageSummary()
}
onMounted(refresh)

async function importFromGallery() {
  const files = await pickImages()
  let added = 0
  for (const f of files) {
    const r = await addStickerFromBytes(await f.arrayBuffer())
    if (!r.duplicate) added++
  }
  await refresh()
  emit('toast', `导入 ${added} 个表情`)
}

/** 备份：把全部表情通过系统分享一次性发到「文件」/「保存到相册」/网盘等任意目标 */
async function exportAll() {
  const list = await listStickers()
  if (!list.length) return emit('toast', '没有可导出的表情')
  if (list.length > 30) return emit('toast', '一次最多导出 30 个，请分批导出')
  try {
    await shareSticker(...list)
  } catch {
    /* 取消 */
  }
}

async function clearAll() {
  if (!confirm('确定删除全部表情？此操作不可恢复')) return
  if (!confirm('再次确认：真的要清空吗？')) return
  await removeStickers((await listStickers()).map((s) => s.id))
  await refresh()
  emit('toast', '已清空')
}
</script>

<template>
  <div class="header">
    <button class="icon" @click="$router.back()">‹</button>
    <h1>设置</h1>
  </div>

  <main class="page">
    <section class="card">
      <h3>存储</h3>
      <p class="muted">共 {{ summary.count }} 个表情，占用 {{ formatBytes(summary.bytes) }}。所有数据仅保存在本机，卸载 App 会一并删除。</p>
    </section>

    <section class="card">
      <h3>导入</h3>
      <button class="primary" @click="importFromGallery">从相册导入</button>
      <p class="muted small">微信聊天里的表情需先长按「保存到手机」，再从这里导入。</p>
    </section>

    <section class="card">
      <h3>备份</h3>
      <button @click="exportAll">导出全部（通过分享）</button>
      <p class="muted small">分享到「文件」App 或网盘即可备份；换机后从相册重新导入。</p>
    </section>

    <section class="card">
      <h3>危险操作</h3>
      <button class="danger" @click="clearAll">清空全部表情</button>
    </section>

    <p class="muted small center">Emolink v0.1 · 本地表情包图库</p>
  </main>
</template>

<style scoped>
.page { display: flex; flex-direction: column; gap: 12px; padding-bottom: 24px; }
.card { background: var(--card); border-radius: var(--radius); padding: 14px; display: flex; flex-direction: column; gap: 10px; }
.card h3 { font-size: 15px; }
.muted { color: var(--muted); font-size: 13px; line-height: 1.6; }
.small { font-size: 12px; }
.center { text-align: center; }
</style>
