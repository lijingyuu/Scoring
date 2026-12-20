<template>
  <p v-if="offline && !router.currentRoute.value.meta.display" class="offline-alert" role="status">网络已断开，当前数据可能过期。请联网后刷新再提交。</p>
  <RouterView />
</template>

<script setup>
import { RouterView, useRouter } from 'vue-router'
import { setUnauthorizedHandler } from './services/api'

import { ref, onUnmounted } from 'vue'
const offline = ref(!navigator.onLine)
function connectionChanged() { offline.value = !navigator.onLine }
window.addEventListener('online', connectionChanged)
window.addEventListener('offline', connectionChanged)
onUnmounted(() => {
  window.removeEventListener('online', connectionChanged)
  window.removeEventListener('offline', connectionChanged)
})
const router = useRouter()
setUnauthorizedHandler(() => {
  if (!router.currentRoute.value.meta.display) router.replace('/login')
})
</script>

<style scoped>
.offline-alert { padding:10px; text-align:center; background:var(--warn-bg); color:var(--warn-ink); }
</style>
