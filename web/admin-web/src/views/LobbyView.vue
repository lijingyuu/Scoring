<template>
  <div class="app-shell">
    <header class="app-header">
      <RouterLink class="brand-link" to="/lobby">
        <strong>Eunomia</strong>
      </RouterLink>
      <nav class="app-nav">
        <RouterLink to="/lobby">赛事大厅</RouterLink>
        <RouterLink to="/create">创建比赛</RouterLink>
      </nav>
      <div class="account-area">
        <ThemeSwitcher />
        <div class="user-pill">{{ profile?.nickname || '工作台用户' }}</div>
        <button class="ghost-action small" @click="logout">退出登录</button>
      </div>
    </header>

    <!-- §9-5：新微信用户在 Web 端无完善资料入口，创建必被拒——给明确引导而非死路 -->
    <p v-if="profile && !profile.profileCompleted" class="profile-incomplete-banner">
      你的账号还未完善资料：请打开微信小程序「我的」页设置昵称与头像，完成后即可在此创建赛事（浏览与收藏不受影响）。
    </p>
    <main class="content">
      <section class="toolbar">
        <input v-model.trim="keyword" placeholder="输入赛事名称或地点搜索全站赛事" @keyup.enter="runSearch" />
        <button class="secondary-action" @click="runSearch">搜索</button>
        <button class="ghost-action" @click="loadHome">刷新我的赛事</button>
      </section>

      <p v-if="error" class="error-text">{{ error }}</p>

      <section v-if="searchMode" class="panel">
        <div class="panel-head">
          <h2>搜索结果</h2>
          <button class="ghost-action small" @click="clearSearch">返回我的赛事</button>
        </div>
        <TournamentTable :items="searchResults" empty-text="没有匹配的赛事" />
      </section>

      <template v-else>
        <!-- AI 一键建赛入口卡（V35 资格门：未开通账号保留入口卡但不可进入，让用户知道功能存在） -->
        <section class="panel ai-import-entry">
          <div class="panel-head">
            <h2>AI 一键建赛</h2>
            <span v-if="aiImportLocked" class="entry-badge">未开通</span>
          </div>
          <p class="muted entry-hint">
            上传秩序册（Excel / 文字版 PDF / DOCX），AI 自动抽取赛制与名单并交叉校验，复核确认后一键建赛；复核草稿 7 天内可续核。
          </p>
          <RouterLink v-if="!aiImportLocked" class="secondary-action" to="/ai-import">进入 AI 一键建赛</RouterLink>
          <p v-else class="entry-locked">该功能按账号开放，当前账号暂未开通资格。</p>
        </section>

        <section class="panel">
          <div class="panel-head">
            <h2>我创建的赛事</h2>
          </div>
          <TournamentTable :items="created" empty-text="还没有创建赛事">
            <!-- 纯淘汰(type0)/小组+淘汰(type1) 赛事开赛前可手动调整；组别筛选在实际页面内完成 -->
            <template #actions="{ item }">
              <button v-if="canAdjustDraw(item)" class="text-action" type="button" @click="openDrawSlots(item)">
                调整签位
              </button>
              <button v-if="canAdjustGroups(item)" class="text-action" type="button" @click="openGroupAssignments(item)">
                调整分组
              </button>
            </template>
          </TournamentTable>
        </section>

        <section class="panel">
          <div class="panel-head">
            <h2>我收藏的赛事</h2>
          </div>
          <TournamentTable :items="favorites" empty-text="还没有收藏赛事" />
        </section>

        <!-- 已归档：仅创建者本人可见的折叠区，列表内可取消归档 -->
        <section v-if="archived.length" class="panel archived-panel">
          <div class="panel-head">
            <h2>已归档</h2>
            <button class="ghost-action small" type="button" @click="archivedExpanded = !archivedExpanded">
              {{ archivedExpanded ? '收起' : `展开（${archived.length} 场）` }}
            </button>
          </div>
          <p v-show="archivedExpanded" class="muted archived-hint">
            已归档赛事对全员只读，仅你（创建者）可见；取消归档后恢复到「我创建的赛事」。
          </p>
          <TournamentTable v-show="archivedExpanded" :items="archived" empty-text="暂无归档赛事">
            <template #actions="{ item }">
              <button class="text-action" type="button" :disabled="unarchiving" @click="askUnarchive(item)">
                取消归档
              </button>
            </template>
          </TournamentTable>
        </section>
      </template>
    </main>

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
import { computed, onMounted, ref } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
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
import ThemeSwitcher from '../components/ThemeSwitcher.vue'
import ConfirmDialog from '../components/manage/ConfirmDialog.vue'

const router = useRouter()
const profile = ref(null)
/** V35 资格门：/users/me 未回传 aiImportEnabled=true 一律视为未开通（默认拒绝，与后端一致） */
const aiImportLocked = computed(() => !profile.value?.aiImportEnabled)
const created = ref([])
const favorites = ref([])
const archived = ref([])
const archivedExpanded = ref(false)
const searchResults = ref([])
const keyword = ref('')
const searchMode = ref(false)
const error = ref('')

const pendingUnarchive = ref(null)
const unarchiving = ref(false)
const unarchiveError = ref('')

async function loadHome() {
  error.value = ''
  searchMode.value = false
  try {
    const [me, createdList, favoriteList, archivedList] = await Promise.all([
      fetchMe(),
      fetchCreatedTournaments(),
      fetchFavoriteTournaments(),
      // 归档列表仅创建者本人有数据；失败不阻塞主页加载
      fetchArchivedTournaments().catch(() => []),
    ])
    profile.value = me
    created.value = createdList || []
    favorites.value = favoriteList || []
    archived.value = archivedList || []
  } catch (err) {
    error.value = err?.message || '加载失败'
  }
}

async function runSearch() {
  if (!keyword.value) {
    await loadHome()
    return
  }
  error.value = ''
  try {
    searchResults.value = await searchTournaments(keyword.value)
    searchMode.value = true
  } catch (err) {
    error.value = err?.message || '搜索失败'
  }
}

function clearSearch() {
  keyword.value = ''
  searchMode.value = false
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
  } catch (err) {
    unarchiveError.value = err?.message || '取消归档失败'
  } finally {
    unarchiving.value = false
  }
}

onMounted(loadHome)
</script>

<style scoped>
.ai-import-entry .entry-hint {
  margin: 0 0 12px;
  font-size: 13px;
}
.ai-import-entry .entry-badge {
  padding: 2px 8px;
  border: 1px solid var(--line);
  border-radius: 999px;
  font-size: 12px;
  color: var(--muted);
  background: var(--panel-strong);
}
.ai-import-entry .entry-locked {
  margin: 0;
  color: var(--muted);
  font-size: 13px;
}

.profile-incomplete-banner {
  margin: 12px 24px 0;
  padding: 10px 14px;
  border: 1px solid var(--warn-gold);
  background: var(--warn-bg);
  color: var(--warn-ink);
  border-radius: 8px;
  font-size: 14px;
  line-height: 1.6;
}

.archived-panel .panel-head {
  align-items: center;
}

.archived-hint {
  margin-bottom: 12px;
  font-size: 13px;
}
</style>
