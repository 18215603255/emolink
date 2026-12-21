<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { listStickers, stickerUrl, toggleFavorite, setTags, removeStickers, formatBytes } from '../db/storage'
import { shareSticker, copySticker, isAndroid } from '../native'
import type { Sticker } from '../types'

const props = defineProps<{ id: string }>()
const emit = defineEmits<{ (e: 'toast', msg: string): void }>()
const router = useRouter()

const sticker = ref<Sticker | null>(null)
const tagInput = ref('')
const editingTags = ref(false)

const typeLabel = computed(() =>
  sticker.value?.type === 'gif' ? 'GIF 动图' : sticker.value?.type === 'video' ? '视频' : '图片',
)

onMounted(async () => {
  sticker.value = (await listStickers()).find((s) => s.id === props.id) ?? null
})

async function send() {
  try {
    await shareSticker(sticker.value!)
  } catch {
    /* 用户取消分享 */
  }
}

async function copy() {
  try {
    await copySticker(sticker.value!)
    emit('toast', '已复制，去聊天框长按粘贴')
  } catch (e) {
    emit('toast', (e as Error).message || '复制失败')
  }
}

async function fav() {
  await toggleFavorite(sticker.value!.id)
  sticker.value!.favorite = sticker.value!.favorite ? 0 : 1
}

async function saveTags() {
  const tags = tagInput.value.split(/[\s,，#]+/).filter(Boolean)
  await setTags(sticker.value!.id, tags)
  sticker.value!.tags = tags
  editingTags.value = false
  emit('toast', '标签已保存')
}

async function remove() {
  if (!confirm('删除这个表情？')) return
  await removeStickers([sticker.value!.id])
  emit('toast', '已删除')
  router.replace('/')
}
</script>

<template>
  <div v-if="sticker" class="wrap">
    <div class="top">
      <button class="icon" @click="router.back()">‹</button>
      <span class="meta">{{ typeLabel }}<template v-if="sticker.width"> · {{ sticker.width }}×{{ sticker.height }}</template> · {{ formatBytes(sticker.size) }}</span>
      <button class="icon" :class="{ on: sticker.favorite }" @click="fav">★</button>
    </div>

    <div class="stage">
      <video v-if="sticker.type === 'video'" :src="stickerUrl(sticker)" controls autoplay loop muted playsinline />
      <img v-else :src="stickerUrl(sticker)" />
    </div>

    <div class="tags">
      <template v-if="!editingTags">
        <span v-for="t in sticker.tags" :key="t" class="tag"># {{ t }}</span>
        <button class="ghost small" @click="editingTags = true; tagInput = sticker!.tags.join(' ')">＋ 标签</button>
      </template>
      <div v-else class="tagEdit">
        <input v-model="tagInput" type="text" placeholder="多个标签用空格分隔" @keyup.enter="saveTags" />
        <button class="primary" @click="saveTags">保存</button>
      </div>
    </div>

    <div class="bar">
      <button class="primary" @click="send">发送</button>
      <button v-if="isAndroid && sticker.type !== 'video'" @click="copy">复制</button>
      <button class="danger" @click="remove">删除</button>
    </div>
  </div>
  <div v-else class="empty">表情不存在</div>
</template>

<style scoped>
.wrap { display: flex; flex-direction: column; min-height: 100%; }
.top { display: flex; align-items: center; gap: 10px; padding: 12px; padding-top: calc(12px + env(safe-area-inset-top)); }
.top .icon { font-size: 22px; width: 40px; height: 40px; display: grid; place-items: center; border-radius: 12px; background: var(--card); }
.top .icon.on { color: #facc15; }
.meta { flex: 1; color: var(--muted); font-size: 13px; }
.stage { flex: 1; display: grid; place-items: center; padding: 16px; min-height: 50vh; }
.stage img, .stage video { max-width: 100%; max-height: 70vh; border-radius: 12px; background: var(--card); }
.tags { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; padding: 0 16px 16px; }
.tag { background: var(--card2); padding: 4px 10px; border-radius: 999px; font-size: 13px; color: var(--accent2); }
.small { padding: 4px 10px; font-size: 13px; }
.tagEdit { display: flex; gap: 8px; width: 100%; }
</style>
