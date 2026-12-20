<template>
  <main ref="screen" class="projection" @pointermove="reveal" @pointerdown="reveal" @keydown="reveal">
    <header>
      <div class="brand"><img src="/eunomia.svg" alt="">Eunomia</div>
      <strong>{{ snapshot?.tournamentName || '赛事大屏' }}</strong>
      <span class="division">{{ snapshot?.divisionName }}</span>
      <span v-if="snapshot" class="indicator" :class="{ stale: status === 'offline' }">
        {{ status === 'offline' ? '同步中断' : headline }}
      </span>
    </header>

    <div v-if="!snapshot" class="notice" role="status">{{ notice }}</div>
    <section v-else-if="isScore" class="boards" :class="'n' + rows.length">
      <DisplayMatch v-for="row in rows" :key="row.displayKey" :hero="rows.length === 1" :row="row" :final="layout.kind === 'final'" />
    </section>
    <DisplayStage v-else :rows="rows" :title="layout.title" :ranks="layout.kind === 'ranks'" :league="snapshot.stage === 'LEAGUE'" />

    <footer v-if="snapshot">
      <span>{{ stages[snapshot.stage] }}　<template v-if="snapshot.progress.total">已完赛　{{ snapshot.progress.finished }} / {{ snapshot.progress.total }}</template></span>
      <span v-if="pages > 1">第 {{ index + 1 }} / {{ pages }} 页</span>
      <span v-else-if="layout.bronze?.winnerSide">季军　{{ layout.bronze[layout.bronze.winnerSide + 'Name'] }}</span>
      <span v-else-if="layout.kind === 'live' && rows.some(r => r.serveSide)" class="serve">
        <svg viewBox="0 0 24 24"><path d="M4 17a3 3 0 0 0 4 4l2-2-5-5z" fill="currentColor"/><path d="m7 12 5-10 10 9-10 6zM9 14l6-9m-4 11 8-8" fill="none" stroke="currentColor" stroke-width="1.8"/></svg>发球方
      </span>
      <span :class="{ stale: status === 'offline' }">{{ status === 'offline' ? '上次同步' : '数据更新' }}　{{ updated }}</span>
    </footer>
    <nav v-if="status !== 'denied'" :class="{ shown: controls }" aria-label="投影控制">
      <RouterLink v-if="!fullscreen && snapshot" :to="back">返回现场</RouterLink>
      <button type="button" @click="toggle">{{ fullscreen ? '退出全屏' : '进入全屏' }}</button>
      <span v-if="hint">{{ hint }}</span>
    </nav>
  </main>
</template>

<script setup>
import { computed, onUnmounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import DisplayMatch from '../components/display/DisplayMatch.vue'
import DisplayStage from '../components/display/DisplayStage.vue'
import { useTournamentDisplay } from '../composables/useTournamentDisplay'
import { displayLayout, stages } from '../utils/displayLayout'

const route = useRoute()
const { snapshot, status } = useTournamentDisplay(route)
const back = computed(() => ({ path: '/tournaments/' + encodeURIComponent(route.params.id),
  query: { view: 'live', divisionId: route.query.divisionId } }))
const layout = computed(() => displayLayout(snapshot.value))
const isScore = computed(() => ['live', 'final'].includes(layout.value.kind))
const headline = computed(() => layout.value.title === '首轮对阵' ? '赛前' : layout.value.title)
const notice = computed(() => ({ denied: '展示已停止', offline: '暂时无法同步赛况', loading: '正在同步赛况…' })[status.value])
const updated = computed(() => String(snapshot.value?.serverTime).match(/\d\d:\d\d:\d\d/)?.[0] || '—')
const perPage = computed(() => layout.value.kind === 'ranks' ? 8 : 6)
const pages = computed(() => Math.ceil(layout.value.rows.length / perPage.value))
const index = ref(0)
const rows = computed(() => layout.value.rows.slice(index.value * perPage.value, (index.value + 1) * perPage.value))
let rotation
watch([pages, () => layout.value.kind, () => route.fullPath], () => {
  clearInterval(rotation)
  index.value = 0
  if (pages.value > 1) rotation = setInterval(() => {
    if (!document.hidden && status.value === 'ok') index.value = (index.value + 1) % pages.value
  }, 12000)
}, { immediate: true })

const screen = ref(null)
const controls = ref(true)
const fullscreen = ref(false)
const hint = ref('')
let hide
function reveal() {
  controls.value = true
  clearTimeout(hide)
  hide = setTimeout(() => { controls.value = false }, 2700)
}
function changed() {
  fullscreen.value = !!document.fullscreenElement
  if (fullscreen.value) controls.value = false
  else reveal()
}
async function toggle(event) {
  event.currentTarget.blur()
  try {
    if (document.fullscreenElement) await document.exitFullscreen()
    else await screen.value.requestFullscreen()
  } catch { hint.value = '浏览器未允许全屏' }
}
document.addEventListener('fullscreenchange', changed)
reveal()
onUnmounted(() => {
  clearTimeout(hide)
  clearInterval(rotation)
  document.removeEventListener('fullscreenchange', changed)
})
</script>

<style scoped src="./tournament-display.css"></style>
