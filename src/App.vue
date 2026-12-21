<script setup lang="ts">
import { ref } from 'vue'

const toast = ref('')
let timer: number | undefined
function show(msg: string) {
  toast.value = msg
  clearTimeout(timer)
  timer = window.setTimeout(() => (toast.value = ''), 1800)
}
defineExpose({ show })
</script>

<template>
  <router-view v-slot="{ Component }">
    <component :is="Component" @toast="show" />
  </router-view>
  <div v-if="toast" class="toast">{{ toast }}</div>
</template>
