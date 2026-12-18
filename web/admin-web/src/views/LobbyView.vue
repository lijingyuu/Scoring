<template>
  <div class="app-shell">
    <AppHeader :nickname="profile?.nickname || '工作台用户'" @logout="logout" />
    <main v-show="!accountOpen" class="content lobby">
      <button v-if="recent" class="recent" @click="router.push('/tournaments/' + recent.id + '/schedule')">
        <span>最近访问</span><strong>{{ recent.name }}</strong><UiIcon name="right" />
      </button>
      <section class="lobby-hero">
        <h1>赛事大厅</h1>
        <form role="search" @submit.prevent="runSearch">
          <UiIcon name="search" :size="20" />
          <input v-model="keyword" type="search" aria-label="全站赛事搜索" placeholder="输入赛事名称或地点，搜索全站赛事" @keydown.esc.prevent="clearSearch" />
          <button type="submit" :disabled="searching">{{ searching ? '搜索中' : '搜索' }}</button>
        </form>
      </section>
      <p v-if="profile && !profile.profileCompleted" class="profile-incomplete-banner">
        请在微信小程序「我的」设置昵称与头像，完善后即可创建赛事。浏览与收藏不受影响。
      </p>
      <section v-if="aiImportEnabled" class="panel ai-import-entry">
        <h2>AI 一键建赛</h2>
        <p class="muted entry-hint">
          上传秩序册（Excel / 文字版 PDF / DOCX），AI 自动抽取赛制与名单并交叉校验，复核确认后一键建赛；复核草稿 7 天内可续核。
        </p>
        <RouterLink class="secondary-action" to="/ai-import">进入 AI 一键建赛</RouterLink>
      </section>
      <p v-if="error" role="alert" class="error-text">{{ error }}</p>
      <section class="library" aria-label="赛事列表" :aria-busy="loading || searching">
        <div class="library-head">
          <div v-if="searchMode" class="search-result">
            <button type="button" class="text-action" @click="clearSearch">← 返回我的赛事</button>
            <strong>“{{ query }}” 的结果 · {{ searchResults.length }}</strong>
          </div>
          <div v-else class="collections" role="group" aria-label="赛事分类">
            <button v-for="tab in tabs" :key="tab.id" :aria-pressed="current === tab.id" @click="selectTab(tab.id)">
              <UiIcon :name="tab.icon" />{{ tab.label }}
              <span v-if="!loading">{{ tab.items.length }}</span>
            </button>
          </div>
          <div class="filters">
            <select v-model="sport" aria-label="筛选运动项目">
              <option value="">全部项目</option><option value="0">羽毛球</option><option value="1">排球</option>
            </select>
            <select v-model="status" aria-label="筛选赛事状态">
              <option value="">全部状态</option><option value="0">未开始</option><option value="1">进行中</option><option value="2">已结束</option>
            </select>
            <button class="mobile-sort" type="button" :aria-label="descending ? '改为最早创建在前' : '改为最新创建在前'" @click="descending = !descending">{{ descending ? '↓' : '↑' }}</button>
            <button type="button" aria-label="刷新赛事列表" title="刷新赛事列表" :disabled="loading || searching" @click="refresh">
              <UiIcon name="refresh" />
            </button>
          </div>
        </div>
        <p v-if="!searchMode && current === 'archived'" class="archive-note">
          {{ archiveError || '归档赛事仅创建者可见，只能查看。取消归档后将恢复原有访问权限。' }}
        </p>
        <div v-if="loading || searching" class="loading" role="status">正在加载赛事…</div>
        <TournamentTable v-else :items="visibleItems" :empty-text="emptyText" :descending="descending" @sort="descending = !descending">
          <template #actions="{ item }">
            <template v-if="!searchMode && current === 'created' && Number(item.status) !== 2">
              <button v-if="canAdjustDraw(item)" class="text-action" type="button" @click="openDrawSlots(item)">调整签位</button>
              <button v-if="canAdjustGroups(item)" class="text-action" type="button" @click="openGroupAssignments(item)">调整分组</button>
            </template>
            <button v-if="!searchMode && current === 'archived'" class="text-action" type="button" :disabled="unarchiving" @click="askUnarchive(item)">取消归档</button>
          </template>
          <template #empty>
            <button v-if="status || sport" class="secondary-action small" @click="resetFilters">清除筛选</button>
            <RouterLink v-else-if="!searchMode && current === 'created' && !error" class="primary-action" to="/create">创建比赛</RouterLink>
            <button v-else-if="error || (current === 'archived' && archiveError)" class="ghost-action small" @click="refresh">重试</button>
          </template>
        </TournamentTable>
        <footer v-if="filtered.length && !loading && !searching">
          <span aria-live="polite">共 {{ filtered.length }} 场赛事</span>
          <template v-if="pages > 1">
            <button class="ghost-action small" :disabled="page === 1" @click="turnPage(-1)">上一页</button>
            <span>{{ page }} / {{ pages }}</span>
            <button class="ghost-action small" :disabled="page === pages" @click="turnPage(1)">下一页</button>
          </template>
        </footer>
      </section>
    </main>

    <main v-if="accountOpen" class="content lobby">
      <section class="panel personal">
        <UiIcon name="user" :size="34" />
        <h1>{{ profile?.nickname || '工作台用户' }}</h1>
        <p>{{ profile?.profileCompleted ? '资料已完善' : '请在小程序「我的」完善资料' }}</p>
        <button class="ghost-action" @click="logout">退出登录</button>
      </section>
    </main>
    <nav class="phone-tabs" aria-label="工作台导航">
      <button :aria-pressed="!accountOpen" @click="accountOpen = false"><UiIcon name="court"/>赛事大厅</button>
      <RouterLink to="/create"><UiIcon name="plus"/>创建比赛</RouterLink>
      <button :aria-pressed="accountOpen" @click="accountOpen = true"><UiIcon name="user"/>我的</button>
    </nav>
    <ConfirmDialog
      :visible="!!pendingUnarchive"
      title="确认取消归档"
      :message="[
        `确定取消归档「${pendingUnarchive?.name || ''}」吗？`,
        '取消归档后赛事恢复出现在赛事大厅，并按各自权限恢复访问与操作。',
      ]"
      confirm-text="确认恢复"
      :loading="unarchiving"
      :error="unarchiveError"
      @cancel="closeUnarchive"
      @confirm="confirmUnarchive"
    />
  </div>
</template>

<script setup>
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { RouterLink, useRouter, onBeforeRouteLeave } from 'vue-router'
import {
  clearToken,
  fetchArchivedTournaments,
  fetchCreatedTournaments,
  fetchFavoriteTournaments,
  fetchMe,
  searchTournaments,
  unarchiveTournament,
} from '../services/api'
import TournamentTable from '../components/TournamentTable.vue'
import UiIcon from '../components/UiIcon.vue'
import AppHeader from '../components/AppHeader.vue'
import ConfirmDialog from '../components/manage/ConfirmDialog.vue'

const aiImportEnabled = import.meta.env.VITE_AI_IMPORT_ENABLED === 'true'

const router = useRouter()
const profile = ref(null)
const created = ref([])
const favorites = ref([])
const archived = ref([])
const current = ref('created')
const loading = ref(true)
const searching = ref(false)
const archiveError = ref('')
const query = ref('')
const status = ref('')
const sport = ref('')
const descending = ref(true)
const page = ref(1)
const pageSize = 12
const searchResults = ref([])
const keyword = ref('')
const searchMode = ref(false)
const error = ref('')

const pendingUnarchive = ref(null)
const unarchiving = ref(false)
const unarchiveError = ref('')

const tabs = computed(() => [
  { id: 'created', icon: 'trophy', label: '我创建的', items: created.value, empty: '还没有创建赛事' },
  { id: 'favorites', icon: 'star', label: '我收藏的', items: favorites.value, empty: '还没有收藏赛事' },
  { id: 'archived', icon: 'archive', label: '已归档', items: archived.value, empty: '暂无归档赛事' },
])
const collection = computed(() => tabs.value.find(tab => tab.id === current.value))
const filtered = computed(() => {
  const items = searchMode.value ? searchResults.value : collection.value.items
  return items.filter(item =>
    (!sport.value || String(item.sportType ?? 0) === sport.value) &&
    (!status.value || String(item.status ?? 0) === status.value)
  ).sort((a, b) => String(a.createTime || '').localeCompare(String(b.createTime || '')) * (descending.value ? -1 : 1))
})
const pages = computed(() => Math.max(1, Math.ceil(filtered.value.length / pageSize)))
const visibleItems = computed(() => filtered.value.slice((page.value - 1) * pageSize, page.value * pageSize))
const emptyText = computed(() => {
  if (error.value || (!searchMode.value && current.value === 'archived' && archiveError.value)) return '赛事列表加载失败'
  if (status.value || sport.value) return '没有符合筛选条件的赛事'
  return searchMode.value ? '没有找到匹配的赛事，请换个关键词' : collection.value.empty
})
watch([sport, status, descending], () => { page.value = 1 })
watch(pages, max => { page.value = Math.min(page.value, max) })
function turnPage(delta) {
  page.value += delta
  document.querySelector('.library')?.scrollIntoView({ block: 'start' })
}
function resetFilters() {
  status.value = ''
  sport.value = ''
  page.value = 1
}
function selectTab(id) {
  current.value = id
  resetFilters()
}
function refresh() {
  if (searchMode.value) {
    keyword.value = query.value
    runSearch()
  } else loadHome()
}
async function loadHome() {
  loading.value = true
  archiveError.value = ''
  error.value = ''
  searchMode.value = false
  try {
    const [me, createdList, favoriteList, archivedList] = await Promise.all([
      fetchMe(),
      fetchCreatedTournaments(),
      fetchFavoriteTournaments(),
      // 归档读取失败不影响其他列表。
      fetchArchivedTournaments().catch(() => { archiveError.value = '归档列表读取失败，请刷新重试。'; return [] }),
    ])
    profile.value = me
    created.value = createdList || []
    favorites.value = favoriteList || []
    archived.value = archivedList || []
  } catch (err) {
    error.value = err?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

let searchSequence = 0
async function runSearch() {
  const term = keyword.value.trim()
  if (!term) return clearSearch()
  const request = ++searchSequence
  searching.value = true
  error.value = ''
  query.value = term
  searchMode.value = true
  resetFilters()
  try {
    const data = await searchTournaments(term)
    if (request === searchSequence) searchResults.value = data || []
  } catch (err) {
    if (request !== searchSequence) return
    searchResults.value = []
    error.value = err?.message || '搜索失败'
  } finally {
    if (request === searchSequence) searching.value = false
  }
}

function clearSearch() {
  searchSequence++
  keyword.value = ''
  error.value = ''
  searching.value = false
  searchMode.value = false
  resetFilters()
}

function logout() {
  clearToken()
  router.replace('/login')
}

/** 纯淘汰(0) 与 小组+淘汰(1) 赛事提供手写签表调整入口；精确的 drawMode/淘汰赛是否已生成在页面内过滤。
 *  多组别赛事的下沉 tournamentType 只是首个组别的占位值，各组别赛制各异，入口全部放开、由页面内过滤兜底。 */
function canAdjustDraw(item) {
  if (Number(item.divisionCount || 1) > 1) return true
  const type = Number(item.tournamentType)
  return type === 0 || type === 1
}

/** 小组+淘汰赛事提供手写分组调整入口；精确的 drawMode 在页面内过滤（多组别同上放开） */
function canAdjustGroups(item) {
  if (Number(item.divisionCount || 1) > 1) return true
  return Number(item.tournamentType) === 1
}

function openDrawSlots(item) {
  router.push(`/tournaments/${item.id}/draw-slots`)
}

function openGroupAssignments(item) {
  router.push(`/tournaments/${item.id}/group-assignments`)
}

// —— 取消归档（功能 7） ——
function askUnarchive(item) {
  unarchiveError.value = ''
  pendingUnarchive.value = item
}

function closeUnarchive() {
  if (unarchiving.value) return
  pendingUnarchive.value = null
  unarchiveError.value = ''
}

async function confirmUnarchive() {
  if (!pendingUnarchive.value || unarchiving.value) return
  unarchiving.value = true
  unarchiveError.value = ''
  try {
    await unarchiveTournament(pendingUnarchive.value.id)
    archived.value = archived.value.filter((item) => item.id !== pendingUnarchive.value.id)
    pendingUnarchive.value = null
    await loadHome()
  } catch (err) {
    unarchiveError.value = err?.message || '取消归档失败'
  } finally {
    unarchiving.value = false
  }
}

const accountOpen = ref(false)
const recent = ref(null)
const phoneQuery = window.matchMedia('(max-width:599px)')
function resetAccount() { accountOpen.value = false }
function storageKey() { return 'eunomia.last.' + profile.value.id }
onBeforeRouteLeave(to => {
  if (!profile.value?.id) return
  const id = to.params.id
  try {
    if (id && to.path.endsWith('/schedule')) localStorage.setItem(storageKey(), String(id))
    const state = { current: current.value, status: status.value, sport: sport.value, descending: descending.value,
      page: page.value, y: window.scrollY, query: searchMode.value ? query.value : '' }
    if (id) sessionStorage.setItem(storageKey(), JSON.stringify(state))
  } catch { /* 浏览器禁用存储时仍允许跳转 */ }
})
onMounted(async () => {
  phoneQuery.addEventListener('change', resetAccount)
  await loadHome()
  if (!profile.value?.id) return
  try {
    const id = localStorage.getItem(storageKey())
    recent.value = [...created.value, ...favorites.value].find(item => String(item.id) === id)
    const state = JSON.parse(sessionStorage.getItem(storageKey()))
    sessionStorage.removeItem(storageKey())
    if (!state || !tabs.value.some(t => t.id === state.current)) return
    current.value = state.current
    if (state.query) { keyword.value = state.query; await runSearch() }
    status.value = state.status
    sport.value = state.sport
    descending.value = state.descending
    await nextTick()
    page.value = Math.min(state.page, pages.value)
    await nextTick()
    window.scrollTo(0, state.y)
  } catch { /* 没有可恢复的本机状态 */ }
})
onUnmounted(() => phoneQuery.removeEventListener('change', resetAccount))
</script>

<style scoped>
.lobby { max-width: 1480px; }
.lobby-hero {
  position: relative;
  isolation: isolate;
  overflow: hidden;
  background: linear-gradient(112deg,#063d33,#005343 58%,#037c62);
  border-radius: 18px;
  padding: 30px 38px 32px;
  margin-bottom: 24px;
}
.lobby-hero::before {
  content: '';
  position: absolute;
  z-index: -1;
  inset: 0;
  background: url('../assets/court.svg') right top / auto 136% no-repeat;
  mask-image: linear-gradient(to left, black 28%, transparent 65%);
}
h1 { color: white; font-size: 28px; margin-bottom: 17px; }
form {
  display: flex;
  align-items: center;
  gap: 10px;
  border-radius: 10px;
  padding: 5px 5px 5px 15px;
  max-width: min(500px,58%);
  color: #536f68;
  background: white;
}
form:focus-within { box-shadow: 0 0 0 3px #ccfa8e; }
form input { flex: 1; padding: 0; box-shadow: none; border: 0; min-height: 36px; font-size: 14px; color: #12372e; background: white; color-scheme: light; }
form input::placeholder { color: #637671; }
form button { padding: 0 24px; min-height: 36px; border: 0; border-radius: 7px; color: white; font-weight: 600; font-size: 14px; background: #00694f; }
form button:hover { background: #005641; }
.library { background: var(--panel-solid); border: 1px solid var(--line); border-radius: 15px; box-shadow: 0 3px 10px rgb(15 57 48 / 3%); }
.library-head, .collections, .filters, .collections button, .search-result, footer { display: flex; align-items: center; }
.library-head { padding: 0 22px; justify-content: space-between; flex-wrap: wrap; border-bottom: 1px solid var(--line); gap: 0 12px; }
.collections { gap: 26px; }
.collections button {
  gap: 7px;
  min-height: 68px;
  padding: 0;
  position: relative;
  border: 0;
  background: transparent;
  color: var(--muted);
  font-weight: 600;
}
.collections button[aria-pressed=true], .collections button:hover { color: var(--accent); }
.collections button[aria-pressed=true]::before { content: ''; position: absolute; inset: auto 0 -1px; height: 3px; border-radius: 4px; background: var(--accent); }
.collections span { font-size: 12px; padding: 1px 7px; border-radius: 6px; background: var(--panel-strong); }
.collections [aria-pressed=true] span { background: rgba(var(--accent-rgb),.1); }
.filters { gap: 10px; padding-block: 12px; }
.filters select, .filters button { border-radius: 8px; border: 1px solid var(--line); height: 36px; min-height: 36px; color: var(--text); font-size: 14px; }
.filters select { width: auto; padding: 0 8px; }
.filters button { display: grid; place-items: center; width: 36px; background: none; }
.filters button:hover { color: var(--accent); background: var(--panel-strong); }
.search-result { gap: 18px; padding-block: 14px; overflow-wrap: anywhere; }
.search-result button { flex-shrink: 0; }
.profile-incomplete-banner, .archive-note { background: var(--warn-bg); color: var(--warn-ink); padding: 12px 22px; font-size: 14px; }
.profile-incomplete-banner { margin-bottom: 16px; border-radius: 12px; }
footer { padding: 14px 22px; gap: 12px; font-size: 13px; color: var(--muted); }
footer span:first-child { margin-right: auto; }
.loading { padding: 52px; text-align: center; color: var(--muted); }
.ai-import-entry .entry-hint { margin-block: 10px; }
@media(min-width: 1021px) { .filters .mobile-sort { display: none; } }
@media(max-width: 830px) {
  .library-head { padding-inline: 16px; }
  .collections { width: 100%; }
  .collections button { min-height: 54px; }
  .lobby-hero { padding: 24px; }
  form { max-width: 74%; }
}
@media(max-width: 590px) {
  .lobby-hero { padding: 18px 14px; margin-bottom: 16px; }
  .lobby-hero::before { background-position: right top; background-size: auto 94%; mask-image: linear-gradient(to left, black, transparent 74%); }
  h1 { font-size: 23px; }
  form { max-width: 100%; gap: 5px; padding-left: 10px; }
  form input { font-size: 13px; }
  form button { padding-inline: 12px; }
  .collections { gap: 6px; justify-content: space-between; }
  .collections button { gap: 4px; font-size: 14px; }
  .collections button svg { display: none; }
  .collections span { padding-inline: 4px; }
  .filters { width: 100%; gap: 5px; }
  .filters select { font-size: 13px; padding: 0 1px; }
  .filters select { flex: 1; }
  .library-head, footer { padding-inline: 12px; }
}
.phone-tabs,.recent { display:none; }
.personal { display:grid; gap:16px; justify-items:center; padding-block:40px; }
@media(max-width:599px) {
  .lobby { padding-bottom:calc(90px + env(safe-area-inset-bottom)); }
  .phone-tabs { position:fixed; inset:auto 0 0; z-index:30; display:flex; padding:6px 8px calc(6px + env(safe-area-inset-bottom)); background:var(--panel-solid); border-top:1px solid var(--line); }
  .phone-tabs > * { flex:1; display:grid; justify-items:center; align-content:center; gap:3px; color:var(--muted); font-size:13px; background:none; border:0; min-height:50px; }
  .phone-tabs [aria-pressed=true] { color:var(--accent); font-weight:700; }
  .recent { display:flex; align-items:center; width:100%; gap:10px; min-height:48px; padding:10px; background:var(--panel-solid); border:1px solid var(--line); color:var(--text); border-radius:10px; margin-bottom:12px; }
  .recent span { color:var(--accent); font-size:13px; flex:none; }
  .recent strong { overflow:hidden; white-space:nowrap; text-overflow:ellipsis; margin-right:auto; }
  .lobby-hero { padding:12px; }
  .lobby-hero h1 { margin-bottom:10px; font-size:20px; }
  .lobby-hero button,.filters button { min-height:44px; }
}
</style>
