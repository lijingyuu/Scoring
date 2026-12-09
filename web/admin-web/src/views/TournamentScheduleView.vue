<template>
  <div class="app-shell schedule-shell">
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

    <main class="content schedule-content">
      <!-- 顶部信息栏 -->
      <div class="schedule-topbar">
        <div class="topbar-left">
          <button class="ghost-action small back-btn" type="button" @click="goBack">
            &larr; 返回赛事大厅
          </button>
          <div class="tournament-title-row">
            <h1 class="tournament-title">{{ tournament?.name || '赛事赛程' }}</h1>
            <span class="sport-badge">{{ sportLabel }}</span>
            <span class="status-badge" :class="`status-${tournament?.status ?? 0}`">
              {{ statusLabel }}
            </span>
          </div>
          <div class="tournament-meta-row">
            <span v-if="tournament?.location" class="meta-item">📍 {{ tournament.location }}</span>
            <span class="meta-item">🎯 赛制：{{ activeFormatLabel }}</span>
            <span v-if="ruleDetailsLabel" class="meta-item">📏 规则：{{ ruleDetailsLabel }}</span>
          </div>
        </div>

        <div class="topbar-right">
          <button class="ghost-action small" type="button" :disabled="loading" @click="reloadAll">
            {{ loading ? '刷新中…' : '刷新赛程' }}
          </button>
        </div>
      </div>

      <!-- 提示消息 -->
      <div v-if="toastMessage" class="schedule-floating-toast">
        {{ toastMessage }}
      </div>

      <!-- 错误提示 -->
      <p v-if="error" class="error-text schedule-error">{{ error }}</p>

      <!-- 归档只读横幅 -->
      <div v-if="tournament?.archived" class="archived-banner">
        <span class="archived-banner-icon">🔒</span>
        <span>赛事已归档：所有内容对全员只读，仅赛事创建者可见。取消归档后恢复正常访问。</span>
      </div>

      <!-- 赛事管理区（渐进披露：按权限分块渲染，收进统一入口） -->
      <section v-if="manageAreaVisible" class="panel manage-panel">
        <div class="panel-head compact manage-panel-head">
          <div class="manage-title-row">
            <h2>赛事管理</h2>
            <span v-if="identityBadge" class="sport-badge" :class="{ 'role-scorer': identityRole === 'SCORER' }">
              {{ identityBadge }}
            </span>
            <span v-if="tournament?.archived" class="status-badge status-0">已归档</span>
          </div>
          <button class="ghost-action small" type="button" @click="manageExpanded = !manageExpanded">
            {{ manageExpanded ? '收起' : '展开管理' }}
          </button>
        </div>

        <div v-show="manageExpanded" class="manage-stack">
          <!-- 非创建者：两级口令认证入口 -->
          <div v-if="showAuthEntry" class="manage-block">
            <div class="manage-block-head">
              <h3>口令认证</h3>
              <span class="muted">持有本赛事裁判口令可解锁对应权限</span>
            </div>
            <p class="muted manage-desc">
              输入现场执裁密码解锁现场记分；输入赛务编排密码解锁赛务编排（出线裁定、生成淘汰赛、裁判管理等）。
            </p>
            <button class="secondary-action small" type="button" @click="openAuthModal">口令认证</button>
          </div>

          <!-- 裁判管理（创建者/赛务管理员） -->
          <RefereeManager
            v-if="showRefereeManager"
            :tournament-id="tournamentId"
            :is-creator="isCreator"
            @changed="handleRefereeChanged"
          />

          <!-- 队伍/队员编辑（创建者/赛务管理员） -->
          <TeamManager
            v-if="showTeamManager"
            :tournament-id="tournamentId"
            :is-team-match="isTeamMatch"
            :volleyball="isVolleyball"
            @saved="(name) => showToast(`已保存「${name}」的修改`)"
          />

          <!-- 排名规则查看与修改（多组别跟随组别切换） -->
          <RankingConfigCard
            v-if="showRankingCard"
            :tournament-id="tournamentId"
            :division-id="activeDivisionId"
            :division-name="activeDivision?.name || ''"
            :sport-type="Number(tournament?.sportType || 0)"
            :participant-type="Number(activeDivisionInfo?.participantType ?? tournament?.participantType ?? 0)"
            :team-match-template="Number(activeDivisionInfo?.teamMatchTemplate ?? tournament?.teamMatchTemplate ?? 0)"
            @config-changed="handleRankingChanged"
          />

          <!-- 归档（创建者专属） -->
          <div v-if="isCreator" class="manage-block">
            <div class="manage-block-head">
              <h3>{{ tournament?.archived ? '取消归档' : '归档赛事' }}</h3>
              <span class="muted">创建者专属</span>
            </div>
            <template v-if="!tournament?.archived">
              <p class="muted manage-desc">
                归档后赛事对全员只读、仅创建者可见，并从赛事大厅常规列表隐藏。
              </p>
              <p v-if="!canArchive" class="muted archive-reason">
                {{ archiveDisabledReason }}
              </p>
              <button
                class="secondary-action small"
                type="button"
                :disabled="!canArchive || archiving"
                @click="archiveConfirmVisible = true"
              >
                {{ archiving ? '归档中…' : '归档赛事' }}
              </button>
            </template>
            <template v-else>
              <p class="muted manage-desc">取消归档后赛事恢复到赛事大厅，并按各自权限恢复访问。</p>
              <button
                class="secondary-action small"
                type="button"
                :disabled="archiving"
                @click="unarchiveConfirmVisible = true"
              >
                {{ archiving ? '恢复中…' : '取消归档' }}
              </button>
            </template>
          </div>
        </div>
      </section>

      <!-- 多组别切换栏 -->
      <section v-if="divisions.length > 1" class="panel division-panel">
        <div class="panel-head compact">
          <span class="panel-subtitle">选择赛程组别</span>
          <span class="muted">共 {{ divisions.length }} 个组别</span>
        </div>
        <div class="division-tabs-bar">
          <button
            v-for="div in divisions"
            :key="div.divisionId"
            type="button"
            class="division-pill"
            :class="{ active: String(div.divisionId) === String(activeDivisionId) }"
            @click="switchDivision(div.divisionId)"
          >
            <span class="pill-name">{{ div.name || '未命名组别' }}</span>
            <span v-if="div.playerCount" class="pill-count">{{ div.playerCount }}人</span>
          </button>
        </div>
      </section>

      <!-- 阶段选项卡（仅小组+淘汰赛有效） -->
      <div v-if="effectiveTournamentType === 1" class="stage-nav-bar">
        <button
          type="button"
          class="stage-tab-btn"
          :class="{ active: activeStage === 'group' }"
          @click="activeStage = 'group'"
        >
          小组赛阶段
        </button>
        <button
          type="button"
          class="stage-tab-btn"
          :class="{ active: activeStage === 'knockout' }"
          @click="activeStage = 'knockout'"
        >
          淘汰赛阶段
          <span v-if="isKnockoutGenerated" class="tab-dot" />
        </button>
      </div>

      <!-- 主视图区域 -->
      <div v-if="loading && !hasAnyData" class="panel schedule-loading-panel">
        <p class="muted">正在加载赛程与对阵数据…</p>
      </div>

      <div v-else class="schedule-main-view">
        <!-- 赛制 0：纯淘汰赛 -->
        <template v-if="effectiveTournamentType === 0">
          <section v-if="bracketMatches.length" class="panel bracket-panel">
            <div class="panel-head">
              <h2>淘汰赛晋级对阵图</h2>
              <span class="muted">支持鼠标拖拽平移与滚轮缩放，点击已完赛场次查看赛后战报</span>
            </div>
            <KnockoutBracket
              :matches="bracketMatches"
              :players="currentPlayers"
              :is-team-match="isTeamMatch"
              :is-volleyball="isVolleyball"
              @click-match="handleMatchClick"
            />
          </section>
          <div v-else class="panel empty-state">
            暂无淘汰赛对阵数据
          </div>
        </template>

        <!-- 赛制 1：小组 + 淘汰赛 -->
        <template v-else-if="effectiveTournamentType === 1">
          <!-- 小组赛标签 -->
          <div v-show="activeStage === 'group'">
            <GroupStageView
              :tournament-id="tournamentId"
              :division-id="activeDivisionId"
              :groups-data="groupsData"
              :standings-data="standingsData"
              :players="currentPlayers"
              :tournament-info="activeDivisionInfo"
              :is-team-match="isTeamMatch"
              :is-volleyball="isVolleyball"
              @click-match="handleMatchClick"
              @switch-to-knockout="activeStage = 'knockout'"
              @refresh-schedule="reloadAll"
            />
          </div>

          <!-- 淘汰赛标签 -->
          <div v-show="activeStage === 'knockout'">
            <section v-if="bracketMatches.length" class="panel bracket-panel">
              <div class="panel-head">
                <h2>淘汰赛晋级对阵图</h2>
                <span class="muted">支持鼠标拖拽平移与滚轮缩放，点击已完赛场次查看赛后战报</span>
              </div>
              <KnockoutBracket
                :matches="bracketMatches"
                :players="currentPlayers"
                :is-team-match="isTeamMatch"
                :is-volleyball="isVolleyball"
                @click-match="handleMatchClick"
              />
            </section>
            <div v-else class="panel empty-state">
              <div class="empty-bracket-prompt">
                <span class="prompt-icon">📋</span>
                <h3>淘汰赛尚未生成</h3>
                <p>待小组赛全部完赛并决出出线名单后，淘汰赛对阵将在此展示。</p>
                <button
                  class="ghost-action small"
                  type="button"
                  @click="activeStage = 'group'"
                >
                  &larr; 返回查看小组赛积分与赛程
                </button>
              </div>
            </div>
          </div>
        </template>

        <!-- 赛制 2：循环赛 -->
        <template v-else-if="effectiveTournamentType === 2">
          <RoundRobinView
            :groups-data="groupsData"
            :standings-data="standingsData"
            :players="currentPlayers"
            :tournament-info="activeDivisionInfo"
            :is-team-match="isTeamMatch"
            :is-volleyball="isVolleyball"
            @click-match="handleMatchClick"
          />
        </template>
      </div>
    </main>

    <!-- 赛后战报抽屉 -->
    <MatchRecordDrawer
      v-model:visible="drawerVisible"
      :match-id="selectedMatchId"
      :tournament-name="tournament?.name"
      :participant-type="activeDivisionInfo?.participantType ?? tournament?.participantType"
      :team-match-template="activeDivisionInfo?.teamMatchTemplate ?? tournament?.teamMatchTemplate"
      @refresh="loadScheduleData"
    />

    <!-- 口令认证弹窗 -->
    <div v-if="authModalVisible" class="modal-overlay" @click.self="closeAuthModal">
      <section class="message-modal" role="dialog" aria-modal="true">
        <h2>口令认证</h2>
        <p class="muted">输入该赛事的现场执裁密码或赛务编排密码；与任一级匹配即获得对应角色授权。</p>
        <label>
          <span>赛事口令</span>
          <input
            v-model="authPassword"
            type="password"
            autocomplete="off"
            :disabled="authLoading"
            @keyup.enter="submitAuth"
          />
        </label>
        <p v-if="authError" class="error-text">{{ authError }}</p>
        <div class="message-modal-actions">
          <button class="ghost-action" type="button" :disabled="authLoading" @click="closeAuthModal">取消</button>
          <button
            class="secondary-action"
            type="button"
            :disabled="authLoading || !authPassword"
            @click="submitAuth"
          >
            {{ authLoading ? '验证中…' : '验证并授权' }}
          </button>
        </div>
      </section>
    </div>

    <!-- 归档/取消归档确认 -->
    <ConfirmDialog
      :visible="archiveConfirmVisible"
      title="确认归档赛事"
      :message="[
        '归档后本场赛事对全员只读，仅你（创建者）可见。',
        '已归档赛事将从赛事大厅常规列表隐藏，可在「赛事大厅 → 已归档」中找到并取消归档。',
      ]"
      danger
      confirm-text="确认归档"
      :loading="archiving"
      :error="archiveError"
      @cancel="archiveConfirmVisible = false"
      @confirm="confirmArchive"
    />

    <ConfirmDialog
      :visible="unarchiveConfirmVisible"
      title="确认取消归档"
      message="取消归档后，赛事恢复出现在赛事大厅，并按各自权限恢复访问与操作。确定恢复吗？"
      confirm-text="确认恢复"
      :loading="archiving"
      :error="archiveError"
      @cancel="unarchiveConfirmVisible = false"
      @confirm="confirmUnarchive"
    />
  </div>
</template>

<script setup>
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import ThemeSwitcher from '../components/ThemeSwitcher.vue'
import KnockoutBracket from '../components/schedule/KnockoutBracket.vue'
import GroupStageView from '../components/schedule/GroupStageView.vue'
import RoundRobinView from '../components/schedule/RoundRobinView.vue'
import MatchRecordDrawer from '../components/schedule/MatchRecordDrawer.vue'
import {
  clearToken,
  fetchMe,
  fetchTournamentBracket,
  fetchTournamentDetail,
  fetchTournamentDivisions,
  fetchTournamentGroups,
  fetchTournamentGroupStandings,
} from '../services/api'
import { sportText, tournamentTypeText } from '../utils/matchFormatters'
import RefereeManager from '../components/manage/RefereeManager.vue'
import TeamManager from '../components/manage/TeamManager.vue'
import RankingConfigCard from '../components/manage/RankingConfigCard.vue'
import ConfirmDialog from '../components/manage/ConfirmDialog.vue'
import {
  archiveTournament,
  authenticateTournamentReferee,
  unarchiveTournament,
} from '../services/api'

const route = useRoute()
const router = useRouter()

const tournamentId = computed(() => String(route.params.id || ''))

const profile = ref(null)
const tournament = ref(null)
const divisions = ref([])
const activeDivisionId = ref('')
const activeStage = ref('group') // 'group' | 'knockout'

const bracketData = ref({ matches: [], players: [] })
const groupsData = ref({ groups: [] })
const standingsData = ref({ groups: [] })

const loading = ref(false)
const error = ref('')
const toastMessage = ref('')
let toastTimer = null

// 战报抽屉状态
const drawerVisible = ref(false)
const selectedMatchId = ref('')

// —— 赛事管理区状态 ——
const manageExpanded = ref(false)

// 口令认证（非创建者）
const authModalVisible = ref(false)
const authPassword = ref('')
const authLoading = ref(false)
const authError = ref('')

// 归档/取消归档（创建者）
const archiveConfirmVisible = ref(false)
const unarchiveConfirmVisible = ref(false)
const archiving = ref(false)
const archiveError = ref('')

const isTeamMatch = computed(() => {
  return Number(tournament.value?.participantType) === 1
})

/** 团体赛修补口径：羽毛球团体（苏杯=1/自定义=3）父场未完赛也允许打开战报抽屉做子项修补（后端作废/判定均要求父场未完赛） */
const isTeamRepairTournament = computed(() => {
  // 多组别赛事的赛制字段可能在组别级：与模板里传给抽屉的 props 同一口径（组别优先，赛事兜底）
  const participantType = Number(activeDivisionInfo.value?.participantType ?? tournament.value?.participantType ?? 0)
  const teamMatchTemplate = Number(activeDivisionInfo.value?.teamMatchTemplate ?? tournament.value?.teamMatchTemplate ?? 0)
  return Number(tournament.value?.sportType) === 0
    && participantType === 1
    && [1, 3].includes(teamMatchTemplate)
})

const isVolleyball = computed(() => {
  return Number(tournament.value?.sportType) === 1
})

const sportLabel = computed(() => {
  return sportText(tournament.value)
})

const statusLabel = computed(() => {
  const s = Number(tournament.value?.status ?? 0)
  if (s === 2) return '已结束'
  if (s === 1) return '进行中'
  return '未开始'
})

const activeDivision = computed(() => {
  if (!activeDivisionId.value || !divisions.value.length) return null
  return divisions.value.find((d) => String(d.divisionId) === String(activeDivisionId.value)) || null
})

const effectiveTournamentType = computed(() => {
  if (activeDivision.value && activeDivision.value.tournamentType != null) {
    return Number(activeDivision.value.tournamentType)
  }
  return Number(tournament.value?.tournamentType ?? 0)
})

const activeFormatLabel = computed(() => {
  return tournamentTypeText(effectiveTournamentType.value)
})

const ruleDetailsLabel = computed(() => {
  const bestOf = tournament.value?.bestOf || activeDivision.value?.bestOf
  const points = tournament.value?.pointsToWin || activeDivision.value?.pointsToWin
  if (bestOf && points) {
    return `${bestOf}局${tournament.value?.gamesToWin || Math.ceil(bestOf / 2)}胜，每局${points}分`
  }
  return ''
})

const isKnockoutGenerated = computed(() => {
  if (activeDivision.value) return !!activeDivision.value.knockoutGenerated
  return !!tournament.value?.knockoutGenerated
})

const activeDivisionInfo = computed(() => {
  return {
    ...(tournament.value || {}),
    ...(activeDivision.value || {}),
  }
})

// —— 赛事管理区权限态（均源自 detail VO，后端已按角色过滤） ——
const isCreator = computed(() => !!tournament.value?.creator)
const isArchived = computed(() => !!tournament.value?.archived)

const identityRole = computed(() => {
  if (isCreator.value) return 'CREATOR'
  return tournament.value?.refereeRole || ''
})

const identityBadge = computed(() => {
  if (identityRole.value === 'CREATOR') return '创建者'
  if (identityRole.value === 'ADMIN') return '赛务管理员'
  if (identityRole.value === 'SCORER') return '现场执裁'
  return ''
})

/** 归档后仅创建者能进入本页；非归档赛事所有人都可见管理区（至少含口令认证入口） */
const manageAreaVisible = computed(() => {
  return !!tournament.value && (!isArchived.value || isCreator.value)
})

const showAuthEntry = computed(() => !isArchived.value && !isCreator.value)

const showRefereeManager = computed(() => {
  return !isArchived.value && (!!tournament.value?.canManageReferees || isCreator.value)
})

const showTeamManager = computed(() => {
  return !isArchived.value && (isCreator.value || tournament.value?.refereeRole === 'ADMIN')
})

/** 排名规则仅小组赛/循环赛有意义；纯淘汰赛无小组积分概念 */
const showRankingCard = computed(() => {
  if (isArchived.value) return false
  const type = effectiveTournamentType.value
  return type === 1 || type === 2
})

const canArchive = computed(() => Number(tournament.value?.status) === 2)

const archiveDisabledReason = computed(() => {
  const s = Number(tournament.value?.status ?? 0)
  if (s === 1) return '赛事进行中：需全部场次完赛（状态变为「已结束」）后才能归档。'
  if (s === 0) return '赛事尚未开始：需全部场次完赛（状态变为「已结束」）后才能归档。'
  return ''
})

const currentPlayers = computed(() => {
  const list = []
  const seen = new Set()
  const addPlayer = (p) => {
    const id = String(p?.id ?? p?.playerId ?? '')
    const name = p?.name ?? p?.playerName ?? ''
    if (id && !seen.has(id)) {
      seen.add(id)
      list.push({ id, name, ...p })
    }
  }
  for (const p of bracketData.value?.players || []) addPlayer(p)
  for (const g of groupsData.value?.groups || []) {
    for (const p of g?.players || []) addPlayer(p)
  }
  for (const g of standingsData.value?.groups || []) {
    for (const s of g?.standings || []) addPlayer({ id: s.playerId, name: s.playerName, ...s })
  }
  return list
})

const bracketMatches = computed(() => {
  return Array.isArray(bracketData.value?.matches) ? bracketData.value.matches : []
})

const hasAnyData = computed(() => {
  return bracketMatches.value.length > 0 || (groupsData.value?.groups?.length ?? 0) > 0
})

function showToast(msg) {
  toastMessage.value = msg
  if (toastTimer) clearTimeout(toastTimer)
  toastTimer = setTimeout(() => {
    toastMessage.value = ''
  }, 3500)
}

function goBack() {
  router.push('/lobby')
}

function logout() {
  clearToken()
  router.replace('/login')
}

function handleMatchClick(match) {
  if (!match) return
  const s = Number(match.status ?? 0)
  const hasBothSides = String(match.leftPlayerId ?? '').trim() !== '' && String(match.rightPlayerId ?? '').trim() !== ''
  if (s === 2 || (isTeamRepairTournament.value && hasBothSides)) {
    // 已完赛：打开赛后战报抽屉；羽毛球团体父场未完赛也放行（子项「标记双方退赛」等修补入口）
    selectedMatchId.value = String(match.id ?? match.matchId ?? '')
    drawerVisible.value = true
  } else {
    // 未开赛或进行中：提示网页端边界
    const leftName = match.leftName || '待定'
    const rightName = match.rightName || '待定'
    showToast(`场次 [${leftName} vs ${rightName}] 尚未完赛。网页端仅提供赛后战报查阅，执裁与计分请使用微信小程序。`)
  }
}

async function loadTournamentOverview() {
  if (!tournamentId.value) return
  try {
    const [me, tData, divList] = await Promise.all([
      fetchMe().catch(() => null),
      fetchTournamentDetail(tournamentId.value),
      fetchTournamentDivisions(tournamentId.value).catch(() => []),
    ])
    profile.value = me
    tournament.value = tData
    divisions.value = Array.isArray(divList) ? divList : []

    // 默认激活组别：优先从 route query 取，其次第一个组别，其次空
    const queryDiv = route.query.divisionId
    if (queryDiv && divisions.value.some((d) => String(d.divisionId) === String(queryDiv))) {
      activeDivisionId.value = String(queryDiv)
    } else if (divisions.value.length) {
      activeDivisionId.value = String(divisions.value[0].divisionId)
    }
  } catch (err) {
    error.value = err?.message || '加载赛事基本信息失败'
  }

  // 默认展开管理区：有管理身份（创建者/已认证裁判）时直接可见，普通访客收起
  const detail = tournament.value
  manageExpanded.value = !!detail && !detail.archived
    && (!!detail.creator || !!detail.refereeRole || !!detail.canManageReferees)
}

let currentRequestId = 0

async function loadScheduleData() {
  if (!tournamentId.value) return
  const reqId = ++currentRequestId
  loading.value = true
  error.value = ''
  const tType = effectiveTournamentType.value
  const divId = activeDivisionId.value

  try {
    if (tType === 0) {
      // 纯淘汰赛：只拉 bracket
      const bRes = await fetchTournamentBracket(tournamentId.value, divId)
      if (reqId !== currentRequestId) return
      bracketData.value = bRes || { matches: [], players: [] }
      groupsData.value = { groups: [] }
      standingsData.value = { groups: [] }
    } else if (tType === 1) {
      // 小组 + 淘汰：并发拉取 groups, standings, bracket
      const [gRes, sRes, bRes] = await Promise.all([
        fetchTournamentGroups(tournamentId.value, divId).catch(() => ({ groups: [] })),
        fetchTournamentGroupStandings(tournamentId.value, divId).catch(() => ({ groups: [] })),
        fetchTournamentBracket(tournamentId.value, divId).catch(() => ({ matches: [], players: [] })),
      ])
      if (reqId !== currentRequestId) return
      groupsData.value = gRes || { groups: [] }
      standingsData.value = sRes || { groups: [] }
      bracketData.value = bRes || { matches: [], players: [] }

      // 若淘汰赛已有对阵且小组已完赛，默认展示淘汰赛标签；否则默认小组赛
      if (bRes?.matches?.length && activeStage.value !== 'knockout' && sRes?.allGroupMatchesFinished) {
        activeStage.value = 'knockout'
      }
    } else if (tType === 2) {
      // 循环赛：拉取 groups 与 standings
      const [gRes, sRes] = await Promise.all([
        fetchTournamentGroups(tournamentId.value, divId).catch(() => ({ groups: [] })),
        fetchTournamentGroupStandings(tournamentId.value, divId).catch(() => ({ groups: [] })),
      ])
      if (reqId !== currentRequestId) return
      groupsData.value = gRes || { groups: [] }
      standingsData.value = sRes || { groups: [] }
      bracketData.value = { matches: [], players: [] }
    }
  } catch (err) {
    if (reqId !== currentRequestId) return
    error.value = err?.message || '加载赛程数据失败'
  } finally {
    if (reqId === currentRequestId) {
      loading.value = false
    }
  }
}

async function reloadAll() {
  await loadTournamentOverview()
  await loadScheduleData()
}

// —— 口令认证（功能 2） ——
function openAuthModal() {
  authPassword.value = ''
  authError.value = ''
  authModalVisible.value = true
}

function closeAuthModal() {
  if (authLoading.value) return
  authModalVisible.value = false
  authError.value = ''
}

async function submitAuth() {
  const password = authPassword.value.trim()
  if (!password || authLoading.value) return
  authLoading.value = true
  authError.value = ''
  try {
    const res = await authenticateTournamentReferee(tournamentId.value, password)
    authModalVisible.value = false
    const role = res?.grantRole
    showToast(role === 'ADMIN' ? '验证通过，已获得赛务管理员权限' : '验证通过，已获得现场执裁权限')
    // 重新拉取 detail/赛程，让权限态（裁判管理/编排入口等）即时生效
    await reloadAll()
  } catch (err) {
    authError.value = err?.message || '验证失败'
  } finally {
    authLoading.value = false
  }
}

// —— 排名规则变更后刷新积分榜 ——
async function handleRankingChanged() {
  showToast('排名规则已更新，积分榜已重新计算')
  await loadScheduleData()
}

// —— 裁判管理（移除/改口令）后刷新身份与权限态：仅重拉 detail，不动赛程数据，避免整页闪烁 ——
async function handleRefereeChanged() {
  await loadTournamentOverview()
}

// —— 归档（功能 7，创建者专属） ——
async function confirmArchive() {
  if (archiving.value) return
  archiving.value = true
  archiveError.value = ''
  try {
    await archiveTournament(tournamentId.value)
    archiveConfirmVisible.value = false
    showToast('赛事已归档：全员只读，仅你可见')
    await loadTournamentOverview()
  } catch (err) {
    archiveError.value = err?.message || '归档失败'
  } finally {
    archiving.value = false
  }
}

async function confirmUnarchive() {
  if (archiving.value) return
  archiving.value = true
  archiveError.value = ''
  try {
    await unarchiveTournament(tournamentId.value)
    unarchiveConfirmVisible.value = false
    showToast('已取消归档，赛事恢复正常访问')
    await loadTournamentOverview()
  } catch (err) {
    archiveError.value = err?.message || '取消归档失败'
  } finally {
    archiving.value = false
  }
}

function switchDivision(divId) {
  if (String(divId) === String(activeDivisionId.value)) return
  activeDivisionId.value = String(divId)
  router.replace({
    query: { ...route.query, divisionId: String(divId) },
  })
}

watch(
  () => activeDivisionId.value,
  () => {
    loadScheduleData()
  },
)

onMounted(async () => {
  await loadTournamentOverview()
  await loadScheduleData()
})

onUnmounted(() => {
  if (toastTimer) {
    clearTimeout(toastTimer)
    toastTimer = null
  }
})
</script>
