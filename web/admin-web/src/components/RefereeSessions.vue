<template>
  <section class="sessions" v-if="error || active.length">
    <h2>现场执裁</h2>
    <p v-if="error" role="alert">执裁状态同步失败，已暂停释放操作。<button @click="refresh">重试</button></p>
    <article v-for="row in active" :key="row.id">
      <strong>{{ row.left }} 对 {{ row.right }}</strong>
      <span>{{ row.label }} · {{ row.live.refereeName || '执裁人姓名暂缺' }}</span>
      <IdleRelease :tournament-id="tournamentId" :row="row" :offline="offline || error" @refresh="refresh" />
    </article>
  </section>
</template>

<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { fetchRefereeSessions } from '../services/api'
import IdleRelease from './IdleRelease.vue'

const props = defineProps({ tournamentId: String, divisionId: String, rows: Array, offline: Boolean })
const emit = defineEmits(['permission-denied'])
const sessions = ref([])
const error = ref(false)
const active = computed(() => {
  const byId = new Map(sessions.value.map(s => [String(s.matchId), s]))
  return props.rows.filter(row => byId.has(row.id) && row.left && row.right && row.state !== '已完赛')
    .map(row => ({ ...row, live: byId.get(row.id) }))
})

let timer
let request
async function refresh() {
  clearTimeout(timer)
  request?.abort()
  const current = request = new AbortController()
  if (document.hidden) return
  const deadline = setTimeout(() => current.abort(), 8000)
  try {
    const data = await fetchRefereeSessions(props.tournamentId, props.divisionId, current.signal)
    if (request !== current) return
    if (!Array.isArray(data)) throw new Error('执裁数据不完整')
    sessions.value = data
    error.value = false
  } catch (e) {
    if (request !== current) return
    if (e.status && e.status < 500) {
      sessions.value = []
      // 400/401/403/404/409 可能意味着权限被撤销；由看板用赛事详情统一核实后清理，避免误判普通业务错误。
      if ([400, 401, 403, 404, 409].includes(e.status)) emit('permission-denied')
    }
    error.value = true
  } finally {
    clearTimeout(deadline)
    if (request === current && !document.hidden) timer = setTimeout(refresh, 5000)
  }
}
onMounted(() => {
  document.addEventListener('visibilitychange', refresh)
  refresh()
})
onUnmounted(() => {
  document.removeEventListener('visibilitychange', refresh)
  clearTimeout(timer)
  request?.abort()
  request = null
})
</script>

<style scoped>
.sessions { margin-bottom: 20px; overflow-wrap: anywhere; }
h2 { font-size: 18px; margin: 0 0 12px; }
article { background: var(--surface); border: 1px solid var(--line); border-radius: 14px; padding: 16px 18px 0; margin-bottom: 12px; }
span { display: block; color: var(--muted); font-size: 14px; margin: 6px 0 12px; }
button { cursor: pointer; border: 0; background: transparent; color: inherit; text-decoration: underline; }
</style>
