<template>
  <div class="app-shell">
    <AppHeader :nickname="profile?.nickname || '赛事用户'" @logout="logout" />
    <main v-show="!accountOpen" class="content lobby">
      <div v-if="showSummary" class="title-bar">
        <h1>赛事大厅</h1>
        <RouterLink class="primary-action" to="/create"><UiIcon name="plus" />创建赛事</RouterLink>
      </div>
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
      <p v-if="workbenchError && !searchMode" class="archive-note" role="status">{{ workbenchError }}
        <button class="text-action" type="button" @click="loadHome">重试</button>
      </p>
      <WorkbenchAttention v-if="showSummary && managing && !loading && !workbenchError" :items="collection.items" />
      <p v-if="favoriteError" class="error-text" role="alert">{{ favoriteError }}</p>
      <p v-if="error" role="alert" class="error-text">{{ error }}</p>
      <section class="library" aria-label="赛事列表" :aria-busy="loading || searching">
        <div class="library-head">
          <div v-if="searchMode" class="search-result">
            <button type="button" class="text-action" @click="clearSearch">← 返回赛事大厅</button>
            <strong>“{{ query }}” 的结果 · {{ searchResults.length }}</strong>
          </div>
          <div v-else class="collections" role="group" aria-label="赛事分类">
            <button v-for="tab in tabs" :key="tab.id" :aria-pressed="current === tab.id" @click="selectTab(tab.id)">
              <UiIcon :name="tab.icon" />{{ tab.label }}
              <span v-if="!loading">{{ tab.items.length }}</span>
            </button>
          </div>
        </div>
        <div class="list-tools">
          <form role="search" @submit.prevent="runSearch">
            <UiIcon name="search" :size="20" />
            <input v-model="keyword" type="search" :disabled="loading" aria-label="全站赛事搜索" placeholder="输入赛事名称或地点，搜索全站赛事" @keydown.esc.prevent="clearSearch" />
            <button type="submit" :disabled="searching">{{ searching ? '搜索中' : '搜索' }}</button>
          </form>
          <div class="filters">
            <select v-model="sport" aria-label="筛选运动项目">
              <option value="">全部项目</option><option value="0">羽毛球</option><option value="1">排球</option>
            </select>
            <select v-model="status" aria-label="筛选赛事状态">
              <option value="">全部状态</option>
              <template v-if="managing && !workbenchError">
                <option value="pending">待处理</option><option value="active">进行中</option>
                <option value="ready">待开始</option><option value="finished">已结束</option>
              </template>
              <template v-else>
                <option value="0">未开始</option><option value="1">赛程开放</option><option value="2">已结束</option>
              </template>
            </select>
            <select v-model="sort" aria-label="赛事排序">
              <option v-if="!searchMode && current === 'recent'" value="recent">最近访问</option>
              <option v-if="managing && !workbenchError" value="priority">关注优先</option>
              <option value="latest">最新创建</option><option value="earliest">最早创建</option>
            </select>
            <button type="button" aria-label="刷新赛事列表" title="刷新赛事列表" :disabled="loading || searching || favoriteBusy" @click="refresh">
              <UiIcon name="refresh" />
            </button>
          </div>
        </div>
        <p v-if="!searchMode && current === 'archived'" class="archive-note">
          {{ archiveError || '归档赛事仅创建者可见，只能查看。取消归档后将恢复原有访问权限。' }}
        </p>
        <div v-if="loading || searching" class="loading" role="status">正在加载赛事…</div>
        <TournamentTable v-else :items="visibleItems" :empty-text="emptyText" :descending="descending" :priority-sort="sort === 'priority' || sort === 'recent'"
          :allow-favorite="searchMode || current !== 'archived'" :favorite-busy="favoriteBusy"
          @sort="sort = sort === 'latest' ? 'earliest' : 'latest'" @choose="choosing = $event" @favorite="toggleFavorite">
          <template #actions="{ item }">
            <template v-if="!searchMode && item.role">
              <button v-if="item.recommendedTarget === 'CHOOSE'" class="text-action" type="button" @click="choosing = item">选择组别</button>
              <RouterLink v-else class="text-action" :to="entryRoute(item)">{{ actionText(item) }}</RouterLink>
            </template>
            <template v-if="!searchMode && (item.role === 'CREATOR' || current === 'created') && Number(item.status) !== 2">
              <button v-if="canAdjustDraw(item)" class="text-action" type="button" @click="openDrawSlots(item)">调整签位</button>
              <button v-if="canAdjustGroups(item)" class="text-action" type="button" @click="openGroupAssignments(item)">调整分组</button>
            </template>
            <button v-if="!searchMode && current === 'archived'" class="text-action" type="button" :disabled="unarchiving" @click="askUnarchive(item)">取消归档</button>
          </template>
          <template #empty>
            <button v-if="status || sport" class="secondary-action small" @click="resetFilters">清除筛选</button>
            <RouterLink v-else-if="managing && !error && current !== 'assisted'" class="primary-action" to="/create">创建比赛</RouterLink>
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
        <h1>{{ profile?.nickname || '赛事用户' }}</h1>
        <p>{{ profile?.profileCompleted ? '资料已完善' : '请在小程序「我的」完善资料' }}</p>
        <button class="ghost-action" @click="logout">退出登录</button>
      </section>
    </main>
    <nav class="phone-tabs" aria-label="赛事大厅导航">
      <button :aria-pressed="!accountOpen" @click="accountOpen = false"><UiIcon name="court"/>赛事大厅</button>
      <RouterLink to="/create"><UiIcon name="plus"/>创建比赛</RouterLink>
      <button :aria-pressed="accountOpen" @click="accountOpen = true"><UiIcon name="user"/>我的</button>
    </nav>
    <DivisionEntryDialog v-if="choosing" :item="choosing" @close="choosing = null" />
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
  fetchTournamentDetail,
  searchTournaments,
  unarchiveTournament,
} from '../services/api'
import { recentIds } from '../utils/recentTournaments'
import { fetchWorkbench, setFavorite } from '../services/workbench'
import { actionText, entryRoute, needsAttention, urgency } from '../utils/workbench'
import WorkbenchAttention from '../components/workbench/WorkbenchAttention.vue'
import DivisionEntryDialog from '../components/workbench/DivisionEntryDialog.vue'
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
const managed = ref([])
const showSummary = false
const current = ref('recent')
const recent = ref([])
const workbenchError = ref('')
const choosing = ref(null)
const favoriteBusy = ref(false)
const favoriteError = ref('')
const loading = ref(true)
const searching = ref(false)
const archiveError = ref('')
const query = ref('')
const status = ref('')
const sport = ref('')
const sort = ref('recent')
const descending = computed(() => sort.value !== 'earliest')
const page = ref(1)
const pageSize = 12
const searchResults = ref([])
const keyword = ref('')
const searchMode = ref(false)
const error = ref('')

const pendingUnarchive = ref(null)
const unarchiving = ref(false)
const unarchiveError = ref('')

const managing = computed(() => !searchMode.value && ['created', 'assisted'].includes(current.value))
const tabs = computed(() => [
  { id: 'recent', icon: 'clock', label: '最近访问', items: recent.value, empty: '暂无访问记录，打开赛事后会显示在这里' },
  { id: 'created', icon: 'trophy', label: '我创建的', items: created.value, empty: '还没有创建赛事' },
  !workbenchError.value && { id: 'assisted', icon: 'user', label: '我协管的', items: managed.value.filter(item => item.role === 'ADMIN'), empty: '暂无协管赛事' },
  { id: 'favorites', icon: 'star', label: '收藏', items: favorites.value, empty: '还没有收藏赛事' },
  { id: 'archived', icon: 'archive', label: '已归档', items: archived.value, empty: '暂无归档赛事' },
].filter(Boolean))
const collection = computed(() => tabs.value.find(tab => tab.id === current.value) || tabs.value[0])
function matchesStatus(item) {
  switch (status.value) {
    case 'pending': return urgency(item) < 3
    case 'active': return needsAttention(item)
    case 'ready': return ['READY', 'CLAIMED'].includes(item.state)
    case 'finished': return item.state === 'FINISHED'
    default: return !status.value || String(item.status) === status.value
  }
}
const filtered = computed(() => {
  const items = searchMode.value ? searchResults.value : collection.value.items
  const results = items.filter(item =>
    (!sport.value || String(item.sportType ?? 0) === sport.value) &&
    matchesStatus(item)
  )
  if (sort.value === 'recent') return results
  return results.sort((a, b) => (sort.value === 'priority' && urgency(a) - urgency(b)) || String(a.createTime || '').localeCompare(String(b.createTime || '')) * (descending.value ? -1 : 1))
})
const pages = computed(() => Math.max(1, Math.ceil(filtered.value.length / pageSize)))
const visibleItems = computed(() => filtered.value.slice((page.value - 1) * pageSize, page.value * pageSize))
const emptyText = computed(() => {
  if (error.value || (!searchMode.value && current.value === 'archived' && archiveError.value)) return '赛事列表加载失败'
  if (status.value || sport.value) return '没有符合筛选条件的赛事'
  return searchMode.value ? '没有找到匹配的赛事，请换个关键词' : collection.value.empty
})
watch([sport, status, sort], () => { page.value = 1 })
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
  sort.value = id === 'recent' ? 'recent' : managing.value && !workbenchError.value ? 'priority' : 'latest'
  resetFilters()
}
function refresh() {
  if (searchMode.value) {
    keyword.value = query.value
    runSearch()
  } else loadHome()
}
let homeRequest
async function loadHome() {
  homeRequest?.abort()
  const request = new AbortController()
  homeRequest = request
  loading.value = true
  choosing.value = null
  managed.value = []
  created.value = []
  favorites.value = []
  archived.value = []
  recent.value = []
  archiveError.value = workbenchError.value = favoriteError.value = error.value = ''
  searchMode.value = false
  try {
    const [me, board, favoriteList, archivedList] = await Promise.allSettled([
      fetchMe(), fetchWorkbench(request.signal), fetchFavoriteTournaments(), fetchArchivedTournaments(),
    ])
    if (request.signal.aborted) return
    if (me.status === 'rejected') throw me.reason
    profile.value = me.value
    favorites.value = favoriteList.value || []
    archived.value = archivedList.value || []
    if (archivedList.status === 'rejected') archiveError.value = '归档列表读取失败，请刷新重试。'
    if (favoriteList.status === 'rejected') favoriteError.value = '收藏列表读取失败，请刷新重试。'
    if (board.status === 'fulfilled') {
      if (managing.value && ['0', '1', '2'].includes(status.value)) status.value = ''
      managed.value = board.value.items
      created.value = managed.value.filter(item => item.role === 'CREATOR')
    } else {
      workbenchError.value = board.reason?.status === 403
        ? '暂无管理摘要权限，仍可查看原有列表。' : '管理摘要暂时不可用，仍可查看原有列表。'
      if (managing.value) selectTab('created')
      if (sort.value === 'priority') sort.value = 'latest'
      const items = await fetchCreatedTournaments()
      if (request.signal.aborted) return
      created.value = items || []
    }
    const ids = recentIds(profile.value.id)
    const known = new Map([...favorites.value, ...created.value, ...managed.value].map(item => [String(item.id), item]))
    // 搜索打开的公开赛事可能不在个人列表中，重新检查可见性，不缓存赛事详情。
    const visits = await Promise.all(ids.map(async id => {
      if (known.has(id)) return known.get(id)
      const detail = await fetchTournamentDetail(id).catch(() => null)
      if (!detail || detail.archived) return null
      // 普通详情的 divisions 不含管理进度，不能当作工作台摘要。
      const { divisions, ...item } = detail
      return { ...item, divisionCount: divisions?.length }
    }))
    if (request.signal.aborted) return
    recent.value = visits.filter(item => item && !item.archived)
    if (!recent.value.length && current.value === 'recent') selectTab('created')
  } catch (err) {
    if (!request.signal.aborted) error.value = err?.message || '加载失败'
  } finally {
    if (!request.signal.aborted) loading.value = false
  }
}

async function toggleFavorite(item) {
  if (favoriteBusy.value || loading.value) return
  favoriteBusy.value = true
  favoriteError.value = ''
  const origin = homeRequest
  const next = !item.favorite
  try {
    await setFavorite(item.id, next)
    if (origin !== homeRequest) return
    const count = Math.max(0, (item.favoriteCount ?? 0) + (next ? 1 : -1))
    for (const list of [managed.value, created.value, searchResults.value, favorites.value, recent.value]) {
      const row = list.find(row => row.id === item.id)
      if (row) Object.assign(row, { favorite: next, favoriteCount: count })
    }
    // 收藏分页独立读取，避免把管理摘要带进普通查看入口。
    const nextList = await fetchFavoriteTournaments()
    if (origin === homeRequest) favorites.value = nextList || []
  } catch (err) {
    if (origin === homeRequest) favoriteError.value = err?.message || '收藏更新失败，请刷新重试。'
  } finally {
    favoriteBusy.value = false
  }
}

let searchSequence = 0
async function runSearch() {
  if (loading.value) return
  const term = keyword.value.trim()
  if (!term) return clearSearch()
  const request = ++searchSequence
  searching.value = true
  error.value = ''
  query.value = term
  searchMode.value = true
  if (['priority', 'recent'].includes(sort.value)) sort.value = 'latest'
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
  if (current.value === 'recent') sort.value = 'recent'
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
const phoneQuery = window.matchMedia('(max-width:599px)')
function resetAccount() { accountOpen.value = false }
function storageKey() { return 'eunomia.last.' + profile.value.id }
onBeforeRouteLeave(to => {
  if (!profile.value?.id) return
  const id = to.params.id
  try {
    const state = { current: current.value, status: status.value, sport: sport.value, sort: sort.value,
      page: page.value, y: window.scrollY, query: searchMode.value ? query.value : '' }
    if (id) sessionStorage.setItem(storageKey(), JSON.stringify(state))
  } catch { /* 浏览器禁用存储时仍允许跳转 */ }
})
onMounted(async () => {
  phoneQuery.addEventListener('change', resetAccount)
  await loadHome()
  if (!profile.value?.id || homeRequest?.signal.aborted) return
  try {
    const state = JSON.parse(sessionStorage.getItem(storageKey()))
    sessionStorage.removeItem(storageKey())
    if (!state || !tabs.value.some(t => t.id === state.current)) return
    selectTab(state.current)
    if (state.query) { keyword.value = state.query; await runSearch() }
    const statuses = managing.value && !workbenchError.value
      ? ['pending', 'active', 'ready', 'finished'] : ['0', '1', '2']
    status.value = statuses.includes(state.status) ? state.status : ''
    sport.value = state.sport
    if (state.sort && (state.sort !== 'priority' || (managing.value && !workbenchError.value))) sort.value = state.sort
    await nextTick()
    page.value = Math.min(state.page, pages.value)
    await nextTick()
    window.scrollTo(0, state.y)
  } catch { /* 没有可恢复的本机状态 */ }
})
onUnmounted(() => {
  homeRequest?.abort()
  phoneQuery.removeEventListener('change', resetAccount)
})
</script>

<style scoped>
.lobby { max-width: 1480px; }
.title-bar, .list-tools { display: flex; align-items: center; justify-content: space-between; gap: 16px; }
.title-bar { margin-bottom: 20px; }
.title-bar .primary-action { display: inline-flex; gap: 6px; align-items: center; border-radius: 9px; }
h1 { color: var(--heading); font-size: 28px; }
.list-tools { padding: 12px 22px; }
form { flex: 1; display: flex; align-items: center; gap: 10px; border-radius: 9px; padding: 3px 4px 3px 12px; max-width: 490px; color: var(--muted); border: 1px solid var(--line); }
form:focus-within { border-color: var(--accent); }
form input:focus { outline: none; box-shadow: none; }
form input { flex: 1; padding: 0; min-width: 0; box-shadow: none; border: 0; min-height: 34px; font-size: 14px; color: var(--text); background: transparent; }
form button { padding: 0 18px; min-height: 34px; border: 0; border-radius: 7px; color: var(--accent); font-weight: 600; font-size: 14px; background: rgba(var(--accent-rgb),.08); }
form button:hover { background: rgba(var(--accent-rgb),.14); }
.library { background: var(--panel-solid); border: 1px solid var(--line); border-radius: 15px; box-shadow: 0 3px 10px rgb(15 57 48 / 3%); }
.library-head, .collections, .filters, .collections button, .search-result, footer { display: flex; align-items: center; }
.library-head { padding: 0 22px; justify-content: space-between; flex-wrap: wrap; border-bottom: 1px solid var(--line); gap: 0 12px; }
.collections { gap: 26px; overflow-x: auto; overflow-y: hidden; scrollbar-width: none; }
.collections::-webkit-scrollbar { display: none; }
.collections button {
  gap: 7px;
  min-height: 56px; white-space: nowrap;
  padding: 0;
  position: relative;
  border: 0;
  background: transparent;
  color: var(--muted);
  font-weight: 600;
}
.collections button[aria-pressed=true], .collections button:hover { color: var(--accent); }
.collections button[aria-pressed=true]::before { content: ''; position: absolute; inset: auto 0 0; height: 3px; border-radius: 4px; background: var(--accent); }
.collections span { font-size: 12px; padding: 1px 7px; border-radius: 6px; background: var(--panel-strong); }
.collections [aria-pressed=true] span { background: rgba(var(--accent-rgb),.1); }
.filters { gap: 10px; }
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
@media(max-width: 860px) {
  .library-head { padding-inline: 14px; }
  .collections { gap: 20px; }
  .collections button { min-height: 54px; }
  .list-tools { flex-direction: column; align-items: stretch; padding: 12px 14px; gap: 10px; }
  form { max-width: 100%; }
  .filters select { flex: 1; min-width: 0; }
}
@media(max-width: 599px) {
  .title-bar { margin-bottom: 14px; }
  h1 { font-size: 23px; }
  form { gap: 5px; padding-left: 10px; }
  form input { font-size: 13px; }
  form button { padding-inline: 12px; }
  .collections { gap: 6px; width: 100%; justify-content: space-between; }
  .collections button { gap: 4px; font-size: 14px; }
  .collections button svg { display: none; }
  .collections span { display: none; }
  .filters { gap: 5px; }
  .filters select { font-size: 13px; padding: 0 1px; min-height: 44px; }
  .filters button { width: 44px; }
  .library-head, footer, .list-tools { padding-inline: 12px; }
}
@media(max-width: 350px) {
  .collections button { font-size: 13px; }
}
@media(min-width: 600px) and (max-width: 820px) {
  .collections { gap: 14px; }
  .collections button svg { display: none; }
}
.phone-tabs { display:none; }
.personal { display:grid; gap:16px; justify-items:center; padding-block:40px; }
@media(max-width:599px) {
  .lobby { padding-bottom:calc(90px + env(safe-area-inset-bottom)); }
  .phone-tabs { position:fixed; inset:auto 0 0; z-index:30; display:flex; padding:6px 8px calc(6px + env(safe-area-inset-bottom)); background:var(--panel-solid); border-top:1px solid var(--line); }
  .phone-tabs > * { flex:1; display:grid; justify-items:center; align-content:center; gap:3px; color:var(--muted); font-size:13px; background:none; border:0; min-height:50px; }
  .phone-tabs [aria-pressed=true] { color:var(--accent); font-weight:700; }
  form button,.filters button { min-height:44px; }
}
</style>
