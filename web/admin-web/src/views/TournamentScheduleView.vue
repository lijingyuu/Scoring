<template>
  <div class="app-shell schedule-shell">
    <AppHeader :nickname="profile?.nickname || '工作台用户'" @logout="logout" />

    <main class="content schedule-content">
      <!-- 顶部信息栏 -->
      <div class="schedule-topbar">
        <div class="topbar-left">
          <button class="ghost-action small back-btn" type="button" @click="goBack">
            &larr; 返回赛事概览
          </button>
          <div class="tournament-title-row">
            <h1 class="tournament-title">{{ tournament?.name || '赛事赛程' }}</h1>
            <span v-if="tournament" class="sport-badge">{{ sportLabel }}</span>
            <span v-if="tournament" class="status-badge" :class="`status-${tournament?.status ?? 0}`">
              {{ statusLabel }}
            </span>
          </div>
          <div v-if="tournament" class="tournament-meta-row">
            <span v-if="identityBadge" class="meta-item">{{ identityBadge }}</span>
            <span v-if="tournament?.location" class="meta-item">{{ tournament.location }}</span>
            <span class="meta-item">{{ activeFormatLabel }}</span>
            <span v-if="ruleDetailsLabel" class="meta-item">{{ ruleDetailsLabel }}</span>
          </div>
        </div>

        <div class="topbar-right">
          <button class="ghost-action small" type="button" :disabled="loading" @click="reloadAll">
            {{ loading ? '刷新中…' : '刷新赛程' }}
          </button>
        </div>
      </div>

      <TournamentNav
        v-if="tournament"
        :tournament-id="tournamentId"
        :division-id="activeDivisionId"
        :active="manageExpanded ? 'manage' : 'schedule'"
      />

      <!-- 提示消息 -->
      <div v-if="toastMessage" class="schedule-floating-toast" role="status">
        {{ toastMessage }}
      </div>

      <!-- 错误提示 -->
      <p v-if="overviewError || error" class="error-text schedule-error" role="alert">{{ overviewError || error }} <button type="button" class="text-action" :disabled="loading" @click="reloadAll">重试</button></p>

      <!-- 归档只读横幅 -->
      <div v-if="tournament?.archived" class="archived-banner">
        <span class="archived-banner-icon">🔒</span>
        <span>赛事已归档：所有内容对全员只读，仅赛事创建者可见。取消归档后恢复正常访问。</span>
      </div>

      <!-- 多组别切换栏 -->
      <section v-if="divisions.length > 1" class="panel division-panel">
        <span class="panel-subtitle">组别</span>
        <div class="division-tabs-bar" role="group" aria-label="选择赛程组别">
          <button
            v-for="div in divisions"
            :key="div.divisionId"
            type="button"
            class="division-pill"
            :aria-pressed="String(div.divisionId) === String(activeDivisionId)"
            :class="{ active: String(div.divisionId) === String(activeDivisionId) }"
            @click="switchDivision(div.divisionId)"
          >
            <span class="pill-name">{{ div.name || '未命名组别' }}</span>
            <span v-if="div.playerCount != null" class="pill-count">{{ div.playerCount }} {{ participantUnitText({ ...tournament, ...div }) }}</span>
          </button>
        </div>
      </section>

      <div class="stage-nav-bar" role="group" aria-label="赛程与管理">
        <button
          v-for="stage in stageOptions"
          :key="stage.key"
          type="button"
          class="stage-tab-btn"
          :class="{ active: !rankings && !manageExpanded && currentStage === stage.key }"
          :aria-pressed="!rankings && !manageExpanded && currentStage === stage.key"
          @click="selectStage(stage.key)"
        >{{ stage.label }}</button>
        <button v-if="compact && effectiveTournamentType !== 0" class="stage-tab-btn" type="button"
          :class="{ active: rankings && !manageExpanded }" :aria-pressed="rankings && !manageExpanded"
          @click="selectRankings">排名</button>
        <button
          v-if="compact && manageAreaVisible"
          class="stage-tab-btn manage-tab"
          type="button"
          :class="{ active: manageExpanded }"
          :aria-pressed="manageExpanded"
          @click="setManageView(true)"
        >
          <svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
            <path d="M3 7h4m5 0h9M3 17h9m5 0h4"/><circle cx="9.5" cy="7" r="2.5"/><circle cx="14.5" cy="17" r="2.5"/>
          </svg>
          赛事管理
        </button>
      </div>
      <p class="schedule-updated" aria-live="polite">{{ loading ? '正在更新赛程…' : `更新于 ${updatedAt || '—'}` }}</p>

      <section v-if="manageExpanded && manageAreaVisible" class="panel manage-panel">
        <div class="manage-sections" role="group" aria-label="管理项目">
          <button
            v-for="section in manageSections"
            :key="section.key"
            type="button"
            :aria-pressed="selectedSection === section.key"
            @click="manageSelection = section.key"
          >{{ section.label }}</button>
        </div>
        <div class="manage-stack">
          <!-- 非创建者：两级口令认证入口 -->
          <div v-if="showAuthEntry" v-show="selectedSection === 'auth'" class="manage-block">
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
            v-show="selectedSection === 'referees'"
            :tournament-id="tournamentId"
            :is-creator="isCreator"
            @changed="handleRefereeChanged"
          />

          <!-- 队伍/队员编辑（创建者/赛务管理员） -->
          <TeamManager
            v-if="showTeamManager"
            v-show="selectedSection === 'teams'"
            :tournament-id="tournamentId"
            :is-team-match="isTeamMatch"
            :volleyball="isVolleyball"
            @saved="(name) => showToast(`已保存「${name}」的修改`)"
          />

          <!-- 排名规则查看与修改（多组别跟随组别切换） -->
          <RankingConfigCard
            v-if="showRankingCard"
            v-show="selectedSection === 'ranking'"
            :tournament-id="tournamentId"
            :division-id="activeDivisionId"
            :division-name="activeDivision?.name || ''"
            :sport-type="Number(tournament?.sportType || 0)"
            :participant-type="Number(activeDivisionInfo?.participantType ?? tournament?.participantType ?? 0)"
            :team-match-template="Number(activeDivisionInfo?.teamMatchTemplate ?? tournament?.teamMatchTemplate ?? 0)"
            @config-changed="handleRankingChanged"
          />

          <!-- 归档（创建者专属） -->
          <div v-if="isCreator" v-show="selectedSection === 'archive'" class="manage-block">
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

      <ScheduleFinder
        v-if="!rankings && !manageExpanded && hasAnyData"
        :key="activeDivisionId + '-' + currentStage"
        :knockout="currentStage === 'knockout'"
        :grouped="effectiveTournamentType === 1"
        :matches="bracketMatches"
        :groups="groupsData.groups"
        :players="currentPlayers"
        :is-team-match="isTeamMatch"
        :is-volleyball="isVolleyball"
        :repairable="isTeamRepairTournament"
        @filter="filterActive = $event"
        @click-match="handleMatchClick"
      />

      <!-- 主视图区域 -->
      <div v-if="loading && !hasAnyData" class="panel schedule-loading-panel">
        <p class="muted">正在加载赛程与对阵数据…</p>
      </div>

      <div v-else-if="tournament" v-show="!manageExpanded && !filterActive" class="schedule-main-view" :class="{ 'show-rankings': rankings }">
        <section v-if="mobileBracketMode && bracketMatches.length" class="mobile-round-list panel">
          <button class="ghost-action small" type="button" @click="showDiagram = true">查看完整对阵图</button>
          <div v-for="round in knockoutRounds" :key="round.number" class="mobile-round">
            <h3>{{ round.label }}</h3>
            <MatchCard v-for="match in round.matches" :key="match.id" :match="match"
              :left-name="match.leftName || currentPlayers.find(p => String(p.id) === String(match.leftPlayerId))?.name || '待定'"
              :right-name="match.rightName || currentPlayers.find(p => String(p.id) === String(match.rightPlayerId))?.name || '待定'"
              :is-team-match="isTeamMatch" :is-volleyball="isVolleyball" :repairable="isTeamRepairTournament"
              @click-match="handleMatchClick" />
          </div>
        </section>
        <!-- 赛制 0：纯淘汰赛 -->
        <template v-if="effectiveTournamentType === 0">
          <section v-if="bracketMatches.length" class="panel bracket-panel" :class="{ 'bracket-fullscreen': bracketFullscreen }" v-show="!mobileBracketMode">
            <div class="panel-head">
              <h2>淘汰赛晋级对阵图</h2>

              <span class="muted">拖动平移，滚轮缩放。点击已完赛场次查看战报。</span>
            </div>
            <div v-if="compact" class="diagram-tools">
              <button type="button" class="ghost-action small" @click="showDiagram = false; bracketFullscreen = false">轮次列表</button>
              <button type="button" class="ghost-action small" @click="bracketFullscreen = !bracketFullscreen">{{ bracketFullscreen ? '退出全屏' : '全屏查看' }}</button>
            </div>
            <KnockoutBracket
              :matches="bracketMatches"
              :players="currentPlayers"
              :is-team-match="isTeamMatch"
              :is-volleyball="isVolleyball"
              :repairable="isTeamRepairTournament"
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
              :key="tournamentId + '/' + activeDivisionId"
              :show-qualification="route.query.view === 'qualification'"
              :tournament-id="tournamentId"
              :division-id="activeDivisionId"
              :groups-data="groupsData"
              :standings-data="standingsData"
              :players="currentPlayers"
              :tournament-info="activeDivisionInfo"
              :is-team-match="isTeamMatch"
              :is-volleyball="isVolleyball"
              :repairable="isTeamRepairTournament"
              @click-match="handleMatchClick"
              @switch-to-knockout="activeStage = 'knockout'; rankings = false"
              @refresh-schedule="reloadAll"
            />
          </div>

          <!-- 淘汰赛标签 -->
          <div v-show="activeStage === 'knockout'">
            <section v-if="bracketMatches.length" class="panel bracket-panel" :class="{ 'bracket-fullscreen': bracketFullscreen }" v-show="!mobileBracketMode">
              <div class="panel-head">
                <h2>淘汰赛晋级对阵图</h2>
                <span class="muted">拖动平移，滚轮缩放。点击已完赛场次查看战报。</span>
              </div>
              <div v-if="compact" class="diagram-tools">
              <button type="button" class="ghost-action small" @click="showDiagram = false; bracketFullscreen = false">轮次列表</button>
              <button type="button" class="ghost-action small" @click="bracketFullscreen = !bracketFullscreen">{{ bracketFullscreen ? '退出全屏' : '全屏查看' }}</button>
            </div>
            <KnockoutBracket
                :matches="bracketMatches"
                :players="currentPlayers"
                :is-team-match="isTeamMatch"
                :is-volleyball="isVolleyball"
                :repairable="isTeamRepairTournament"
                @click-match="handleMatchClick"
              />
            </section>
            <div v-else class="panel empty-state">
              <div class="empty-bracket-prompt">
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
            :repairable="isTeamRepairTournament"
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
import { rememberVisit } from '../utils/recentTournaments'
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppHeader from '../components/AppHeader.vue'
import TournamentNav from '../components/TournamentNav.vue'
import ScheduleFinder from '../components/schedule/ScheduleFinder.vue'
import KnockoutBracket from '../components/schedule/KnockoutBracket.vue'
import GroupStageView from '../components/schedule/GroupStageView.vue'
import RoundRobinView from '../components/schedule/RoundRobinView.vue'
import MatchRecordDrawer from '../components/schedule/MatchRecordDrawer.vue'
import MatchCard from '../components/schedule/MatchCard.vue'
import {
  clearToken,
  fetchMe,
  fetchTournamentBracket,
  fetchTournamentDetail,
  fetchTournamentDivisions,
  fetchTournamentGroups,
  fetchTournamentGroupStandings,
} from '../services/api'
import { sportText, participantUnitText, tournamentTypeText } from '../utils/matchFormatters'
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

const loading = ref(true)
const overviewError = ref('')
const error = ref('')
const toastMessage = ref('')
let toastTimer = null

// 战报抽屉状态
const drawerVisible = ref(false)
const selectedMatchId = ref('')

// —— 赛事管理区状态 ——
const manageExpanded = ref(route.query.view === 'manage')
const manageSelection = ref('')
const filterActive = ref(false)
const updatedAt = ref('')
const screenQuery = window.matchMedia('(max-width: 599px)')
const compact = ref(screenQuery.matches)
const showDiagram = ref(false)
const rankings = ref(false)
const mobileBracketMode = computed(() => compact.value && currentStage.value === 'knockout' && !showDiagram.value)
function resizeView() {
  compact.value = screenQuery.matches
  bracketFullscreen.value = false
  rankings.value = false
}
onMounted(() => screenQuery.addEventListener('change', resizeView))
onUnmounted(() => screenQuery.removeEventListener('change', resizeView))
const bracketFullscreen = ref(false)
const knockoutRounds = computed(() => {
  const grouped = new Map()
  for (const match of bracketMatches.value) {
    const n = Number(match.roundNum ?? match.round ?? 1)
    if (!grouped.has(n)) grouped.set(n, [])
    grouped.get(n).push(match)
  }
  return [...grouped].sort((a,b) => a[0]-b[0]).map(([number,matches]) => ({ number, matches, label: `第 ${number} 轮` }))
})
const stageOptions = computed(() => {
  const group = { key: 'group', label: '小组赛' }
  const knockout = { key: 'knockout', label: '淘汰赛' }
  if (effectiveTournamentType.value === 0) return [knockout]
  if (effectiveTournamentType.value === 1) return [group, knockout]
  return [{ key: 'group', label: '循环赛' }]
})
const currentStage = computed(() => effectiveTournamentType.value === 1 ? activeStage.value : stageOptions.value[0].key)


const manageSections = computed(() => [
  showTeamManager.value && { key: 'teams', label: isTeamMatch.value ? '队伍与队员' : '选手名单' },
  showRefereeManager.value && { key: 'referees', label: '裁判管理' },
  showAuthEntry.value && { key: 'auth', label: '口令认证' },
  showRankingCard.value && { key: 'ranking', label: '排名规则' },
  isCreator.value && { key: 'archive', label: tournament.value.archived ? '取消归档' : '归档赛事' },
].filter(Boolean))
const selectedSection = computed(() => manageSections.value.find(s => s.key === manageSelection.value)?.key ?? manageSections.value[0]?.key)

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
  return Number(activeDivisionInfo.value?.participantType) === 1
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
  return sportText(activeDivisionInfo.value)
})

const statusLabel = computed(() => {
  const s = Number(tournament.value?.status ?? 0)
  if (s === 2) return '已结束'
  if (isKnockoutGenerated.value || hasAnyData.value) return '赛程已生成'
  return s === 1 ? '赛程状态待确认' : '未开始'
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
  const config = effectiveTournamentType.value === 0 ? bracketData.value : groupsData.value
  if (config?.roundRuleEnabled || config?.thirdPlaceEnabled || config?.roundRules?.length) return '分赛段规则'
  const bestOf = activeDivision.value?.bestOf ?? tournament.value?.bestOf
  const points = activeDivision.value?.pointsToWin ?? tournament.value?.pointsToWin
  if (bestOf && points) {
    return `${bestOf}局${activeDivision.value?.gamesToWin ?? tournament.value?.gamesToWin ?? Math.ceil(bestOf / 2)}胜，每局${points}分`
  }
  return ''
})

const canViewLiveBoard = computed(() => (isCreator.value || tournament.value?.refereeRole === 'ADMIN')
  && !isArchived.value
  && Number(tournament.value?.sportType) === 0
  && Number(activeDivisionInfo.value?.participantType ?? 0) === 0
  && Number(activeDivision.value?.entryPlayerCount) === 1
  && !!activeDivisionId.value)

const isKnockoutGenerated = computed(() => !!activeDivisionInfo.value.knockoutGenerated)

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
  return !!tournament.value && (!activeDivisionId.value || !!activeDivision.value) && (!isArchived.value || isCreator.value)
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
  router.push({
    path: `/tournaments/${encodeURIComponent(tournamentId.value)}`,
    query: activeDivisionId.value ? { divisionId: activeDivisionId.value } : {},
  })
}

function logout() {
  clearToken()
  router.replace('/login')
}

function handleMatchClick(match) {
  if (!match) return
  const s = Number(match.status ?? 0)
  const hasBothSides = String(match.leftPlayerId ?? '').trim() !== '' && String(match.rightPlayerId ?? '').trim() !== ''
  if (s === 2 || s === 3 || (isTeamRepairTournament.value && hasBothSides)) {
    // 已完赛：打开赛后战报抽屉；羽毛球团体父场未完赛也放行（子项「标记双方退赛」等修补入口）
    selectedMatchId.value = String(match.id ?? match.matchId ?? '')
    drawerVisible.value = true
  } else {
    // 未开赛或进行中：提示网页端边界
    const leftName = match.leftName || currentPlayers.value.find(p => String(p.id) === String(match.leftPlayerId))?.name || '待定'
    const rightName = match.rightName || currentPlayers.value.find(p => String(p.id) === String(match.rightPlayerId))?.name || '待定'
    showToast(`${leftName} vs ${rightName} 尚未完赛。${canViewLiveBoard.value ? '可在现场看板查看执裁状态与比分。' : '完赛后可查看战报。'}`)
  }
}

async function loadTournamentOverview() {
  if (!tournamentId.value) return
  try {
    const [me, tData, divListResult] = await Promise.all([
      fetchMe().catch(() => null),
      fetchTournamentDetail(tournamentId.value),
      fetchTournamentDivisions(tournamentId.value).catch(() => null),
    ])
    overviewError.value = ''
    profile.value = me
    tournament.value = tData
    rememberVisit(profile.value?.id, tournament.value)
    const detailDivisions = Array.isArray(tData?.divisions) ? tData.divisions : []
    divisions.value = Array.isArray(divListResult) && divListResult.length ? divListResult : detailDivisions

    // 默认激活组别：优先从 route query 取，其次第一个组别，其次空
    const queryDiv = route.query.divisionId || activeDivisionId.value
    if (queryDiv && divisions.value.some((d) => String(d.divisionId) === String(queryDiv))) {
      activeDivisionId.value = String(queryDiv)
    } else if (queryDiv && !divisions.value.length) {
      activeDivisionId.value = String(queryDiv)
      overviewError.value = '无法确认所选组别，请重试'
    } else if (divisions.value.length) {
      activeDivisionId.value = String(divisions.value[0].divisionId)
      if (queryDiv) await router.replace({ query: { ...route.query, divisionId: activeDivisionId.value } })
    } else {
      activeDivisionId.value = ''
    }
  } catch (err) {
    overviewError.value = err?.message || '加载赛事基本信息失败'
  }

  if (!manageAreaVisible.value) manageExpanded.value = false
}

let currentRequestId = 0

async function loadScheduleData(preferKnockout = false, background = false) {
  if (!tournamentId.value) return
  if (activeDivisionId.value && !activeDivision.value) {
    currentRequestId++
    bracketData.value = { matches: [], players: [] }
    groupsData.value = { groups: [] }
    standingsData.value = { groups: [] }
    error.value = '无法确认所选组别，请重试'
    loading.value = false
    return
  }
  const reqId = ++currentRequestId
  loading.value = true
  error.value = ''
  const tType = effectiveTournamentType.value
  const divId = activeDivisionId.value
  const failures = []
  const unavailable = label => () => {
    failures.push(label)
    if (!background) return null
    if (label === '对阵') return groupsData.value
    return label === '积分榜' ? standingsData.value : bracketData.value
  }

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
        fetchTournamentGroups(tournamentId.value, divId).catch(unavailable('对阵')),
        fetchTournamentGroupStandings(tournamentId.value, divId).catch(unavailable('积分榜')),
        fetchTournamentBracket(tournamentId.value, divId).catch(isKnockoutGenerated.value ? unavailable('淘汰赛') : () => null),
      ])
      if (reqId !== currentRequestId) return
      groupsData.value = gRes || { groups: [] }
      standingsData.value = sRes || { groups: [] }
      bracketData.value = bRes || { matches: [], players: [] }

      // 若淘汰赛已有对阵且小组已完赛，默认展示淘汰赛标签；否则默认小组赛
      if (preferKnockout && bRes?.matches?.length && activeStage.value !== 'knockout' && sRes?.allGroupMatchesFinished) {
        activeStage.value = 'knockout'
      }
    } else if (tType === 2) {
      // 循环赛：拉取 groups 与 standings
      const [gRes, sRes] = await Promise.all([
        fetchTournamentGroups(tournamentId.value, divId).catch(unavailable('对阵')),
        fetchTournamentGroupStandings(tournamentId.value, divId).catch(unavailable('积分榜')),
      ])
      if (reqId !== currentRequestId) return
      groupsData.value = gRes || { groups: [] }
      standingsData.value = sRes || { groups: [] }
      bracketData.value = { matches: [], players: [] }
    }
  } catch (err) {
    if (reqId !== currentRequestId) return
    failures.push(err?.message || '加载赛程数据失败')
  } finally {
    if (reqId === currentRequestId) {
      if (failures.length) {
        const reason = tType === 0 ? failures[0] : failures.join('、') + '加载失败'
        error.value = reason + (background ? '。未更新的部分仍显示上次数据。' : '。当前数据不完整。')
      }
      loading.value = false
      if (!error.value && !overviewError.value) updatedAt.value = new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
    }
  }
}

async function reloadAll() {
  loading.value = true
  const initial = !tournament.value
  await loadTournamentOverview()
  if (tournament.value) {
    const showRanks = route.query.view === 'rankings' && effectiveTournamentType.value !== 0
    await loadScheduleData(initial && !showRanks)
    if (showRanks) selectRankings()
  }
  else loading.value = false
}

function setManageView(expanded) {
  manageExpanded.value = expanded
  if (expanded) {
    rankings.value = false
    filterActive.value = false
  }
  const isManageRoute = route.query.view === 'manage'
  if (isManageRoute === expanded) return
  const query = { ...route.query }
  if (expanded) query.view = 'manage'
  else delete query.view
  router.push({ query })
}

function selectStage(stage) {
  activeStage.value = stage
  rankings.value = false
  showDiagram.value = false
  setManageView(false)
}

function selectRankings() {
  activeStage.value = 'group'
  rankings.value = true
  filterActive.value = false
  setManageView(false)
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
  activeStage.value = 'group'
  activeDivisionId.value = String(divId)
  bracketData.value = { matches: [], players: [] }
  groupsData.value = { groups: [] }
  standingsData.value = { groups: [] }
  loadScheduleData(true)
  router.replace({
    query: { ...route.query, divisionId: String(divId) },
  })
}

watch(() => route.query.view, (value) => {
  manageExpanded.value = value === 'manage'
  if (manageExpanded.value) {
    rankings.value = false
    filterActive.value = false
  }
})
watch(() => route.query.divisionId, (value) => {
  if (!divisions.value.length) return
  const requested = String(value || divisions.value[0].divisionId)
  if (!divisions.value.some((division) => String(division.divisionId) === requested)) {
    const fallbackId = String(divisions.value[0].divisionId)
    router.replace({ query: { ...route.query, divisionId: fallbackId } })
    return
  }
  if (requested === String(activeDivisionId.value)) return
  activeStage.value = 'group'
  activeDivisionId.value = requested
  bracketData.value = { matches: [], players: [] }
  groupsData.value = { groups: [] }
  standingsData.value = { groups: [] }
  loadScheduleData(true)
})
watch(activeDivisionId, () => {
  showDiagram.value = rankings.value = bracketFullscreen.value = false
  document.querySelector('.division-pill.active')?.scrollIntoView({block:'nearest',inline:'center'})
}, {flush:'post'})
watch([currentStage, activeDivisionId, manageExpanded, hasAnyData], () => { filterActive.value = false })
onMounted(reloadAll)
let refreshTimer = null
function safeAutoRefresh() {
  if (!compact.value || loading.value || !navigator.onLine || bracketFullscreen.value || filterActive.value ||
      document.querySelector('.modal-overlay, [role="dialog"]') || document.visibilityState !== 'visible' || document.querySelector('input:focus, textarea:focus, [contenteditable="true"]:focus') || drawerVisible.value || manageExpanded.value || authModalVisible.value || archiveConfirmVisible.value || unarchiveConfirmVisible.value) return
  loadScheduleData(false, true)
}
onMounted(() => { refreshTimer = setInterval(safeAutoRefresh, 60000); document.addEventListener('visibilitychange', safeAutoRefresh) })

onUnmounted(() => {
  if (toastTimer) {
    clearTimeout(toastTimer)
    toastTimer = null
  }
  if (refreshTimer) clearInterval(refreshTimer)
  document.removeEventListener('visibilitychange', safeAutoRefresh)
})
</script>

<style scoped>
.schedule-topbar { align-items: center; }
.schedule-topbar .back-btn {
  min-height: 26px;
  padding: 0;
  border: 0;
  color: var(--muted);
  background: transparent;
}
.schedule-topbar .back-btn:hover { color: var(--accent); }
.topbar-left, .tournament-title, .tournament-meta-row { min-width: 0; overflow-wrap: anywhere; }
.tournament-meta-row { gap: 6px 12px; }
.tournament-meta-row .meta-item {
  display: inline;
  font-size: 14px;
}
.tournament-meta-row .meta-item + .meta-item {
  padding-left: 12px;
  border-left: 1px solid var(--line);
}
.schedule-error { margin: 8px 0; }
.schedule-floating-toast {
  width: max-content;
  max-width: calc(100vw - 32px);
  overflow-wrap: anywhere;
  box-shadow: 0 4px 20px rgba(0,0,0,.12);
}
.schedule-updated { margin: -10px 0 12px; color: var(--muted); font-size: 12px; text-align: right; }
.mobile-round-list, .mobile-bracket-toggle { display: none; }
.schedule-content .division-panel {
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 12px 16px;
}
.division-panel .panel-subtitle { flex-shrink: 0; font-size: 14px; }
.division-tabs-bar { flex-wrap: wrap; padding-bottom: 0; }
.division-pill { white-space: normal; overflow-wrap: anywhere; }
.division-pill.active { box-shadow: none; }
.stage-nav-bar {
  padding-bottom: 0;
  margin: 0 0 16px;
  align-items: center;
  gap: 20px;
}
.stage-tab-btn {
  min-height: 44px;
  padding: 0 4px;
  border: 0;
  border-bottom: 3px solid transparent;
  border-radius: 0;
}
.stage-tab-btn.active { background: transparent; border-bottom-color: currentColor; }
.manage-tab { margin-left: auto; }
.manage-panel {
  display: grid;
  grid-template-columns: 164px minmax(0,1fr);
  align-items: start;
  gap: 24px;
}
.manage-sections { display: grid; gap: 4px; }
.manage-sections button {
  padding: 12px 14px;
  display: block;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--text);
  font-size: 14px;
  text-align: left;
}
.manage-sections button:hover { background: var(--bg); }
.manage-sections button[aria-pressed="true"] {
  background: rgba(var(--accent-rgb), .1);
  color: var(--accent);
  font-weight: 700;
}
.manage-stack {
  min-width: 0;
  padding: 4px 0 6px 24px;
  border-left: 1px solid var(--line);
}
.manage-stack :deep(.manage-block) {
  grid-template-columns: minmax(0, 1fr);
  gap: 14px;
  min-width: 0;
  padding: 0;
  background: none;
  border: none;
}
.manage-stack :deep(.manage-block-head h3) { font-size: 18px; }
.manage-block > button { justify-self: start; }
.manage-stack :deep(.roster-find) {
  display: flex;
  gap: 14px;
  align-items: center;
  font-size: 14px;
}
.manage-stack :deep(.roster-find input) { width: min(320px, 65%); }
.manage-stack :deep(.referee-table) { min-width: 520px; }
.manage-stack :deep(.teams-table) { min-width: 360px; }
.manage-stack :deep(td) { overflow-wrap: anywhere; vertical-align: middle; }
.manage-stack :deep(.table-wrap) { overflow: auto; }
.manage-stack :deep(.manage-block-head .muted) { font-size: 13px; }
.manage-stack :deep(.referee-password-grid) { grid-template-columns: repeat(auto-fit, minmax(min(100%, 224px),1fr)); }
.schedule-main-view :deep(.groups-grid) {
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 510px), 1fr));
  align-items: start;
}
.schedule-main-view :deep(.group-panel) { min-width: 0; gap: 12px; }
.schedule-main-view :deep(.group-panel .panel-head) { margin: 0; }
.schedule-main-view :deep(.panel-head) { flex-wrap: wrap; gap: 8px; }
.schedule-main-view :deep(.standings-table-wrap) { overflow-x: auto; }
.schedule-main-view :deep(.standings-table) { font-variant-numeric: tabular-nums; }
.schedule-main-view :deep(.standings-table :is(th, td)) {
  padding: 10px 8px;
  font-size: 14px;
  vertical-align: middle;
  white-space: nowrap;
}
.schedule-main-view :deep(.standings-table .col-name) {
  position: sticky;
  left: 0;
  min-width: 96px;
  max-width: 208px;
  white-space: normal;
  overflow-wrap: anywhere;
  background: var(--panel-solid, var(--bg-deep));
}
.schedule-main-view :deep(.standing-player-name) {
  display: inline;
  color: var(--heading);
  font-size: 14px;
  font-weight: 600;
}
.schedule-main-view :deep(.group-round-title) { font-size: 14px; color: var(--heading); }
.schedule-main-view :deep(.banner-text p) { font-size: 13px; }
.schedule-main-view :deep(.bracket-viewport) { height: clamp(380px, 60vh, 840px); }
.schedule-main-view :deep(.bracket-controls) { box-shadow: 0 4px 12px rgba(0,0,0,.12); }
.schedule-shell :deep(.round-matches-grid), .schedule-shell :deep(.group-match-cards) {
  grid-template-columns: repeat(auto-fill, minmax(min(100%, 216px), 1fr));
}
@media (max-width: 780px) {
  .schedule-topbar { position: relative; }
  .topbar-right { position: absolute; top: -4px; right: 0; }
  .schedule-topbar .topbar-left { gap: 12px; }
  .tournament-title-row { gap: 6px; }
  .schedule-content .division-panel { gap: 8px; padding: 8px; }
  .division-pill { padding: 6px 10px; }
  .manage-panel { grid-template-columns: minmax(0,1fr); gap: 16px; }
  .manage-stack { padding: 0; border: 0; }
  .manage-sections { display: flex; flex-wrap: wrap; }
  .manage-sections button { padding: 8px; }
  .stage-nav-bar { gap: 12px; }
  .stage-tab-btn { font-size: 14px; }
  .schedule-shell :deep(.member-row),
  .schedule-shell :deep(.team-item-row),
  .schedule-shell :deep(.team-state-actions) { flex-wrap: wrap; }
  .schedule-shell :deep(.member-row input) { min-width: 0; }
  .schedule-shell :deep(.message-modal) { max-width: calc(100vw - 24px); }
  .schedule-shell :deep(.drawer-body) { padding: 14px; }
  .schedule-shell :deep(.bracket-controls) { right: 6px; bottom: 6px; }
}
@media (max-width: 599px) {
  .schedule-content { padding-bottom: calc(78px + env(safe-area-inset-bottom)); }
  .schedule-topbar { padding-top: 8px; }
  .schedule-topbar .back-btn { font-size: 12px; }
  .topbar-right { top: 0; }
  .topbar-right button { min-height: 36px; padding: 0 8px; font-size: 12px; }
  .tournament-title { font-size: 20px; }
  .tournament-meta-row { font-size: 12px; }
  .schedule-content .division-panel { display: block; }
  .division-tabs-bar { display: flex; flex-wrap: nowrap; overflow-x: auto; gap: 8px; }
  .division-pill { flex: 0 0 auto; white-space: nowrap; }
  .stage-nav-bar { position: fixed; z-index: 50; inset: auto 0 0; display: flex; justify-content: space-around; gap: 2px; margin: 0; padding: 6px 8px calc(6px + env(safe-area-inset-bottom)); background: var(--panel-solid, #fff); border-top: 1px solid var(--line); box-shadow: 0 -4px 16px rgba(0,0,0,.08); }
  .stage-tab-btn { flex: 1; min-height: 48px; border: 0; border-radius: 10px; font-size: 13px; }
  .stage-tab-btn.active { background: rgba(var(--accent-rgb),.1); }
  .manage-tab { margin-left: 0; }
  .schedule-updated { margin: 0 0 8px; text-align: left; }
  .schedule-main-view:not(.show-rankings) :deep(.standing-section),
  .schedule-main-view:not(.show-rankings) :deep(.standing-panel),
  .show-rankings :deep(.group-matches-section),
  .show-rankings :deep(.matches-panel) { display:none; }
  .stage-nav-bar .stage-tab-btn { padding-inline:3px; min-width:0; }
  .diagram-tools { display:flex; justify-content:space-between; margin-bottom:8px; }
  .bracket-panel :deep(.bracket-viewport) { touch-action:none; }
  .bracket-fullscreen :deep(.bracket-viewport) { flex:1; min-height:0; height:auto!important; }
  .mobile-round-list { display: grid; gap: 12px; }
  .mobile-round { display: grid; gap: 8px; }
  .mobile-round h3 { margin: 4px 0; }
  .mobile-bracket-toggle { display: inline-flex; }
  .bracket-fullscreen { position: fixed; z-index: 100; inset: 0; display: flex; flex-direction: column; margin: 0; border-radius: 0; padding: 12px; background: var(--bg, white); }
  .bracket-fullscreen .bracket-viewport { flex: 1; height: auto !important; min-height: 0; }
  .schedule-shell :deep(.modal-overlay) { padding: 0; align-items: stretch; }
  .schedule-shell :deep(.message-modal) { width: 100%; max-width: none; max-height: 100dvh; margin: 0; overflow-y: auto; border-radius: 0; }
  .schedule-shell :deep(.drawer-overlay) { padding: 0; }
  .schedule-shell :deep(.drawer-panel) { width: 100%; max-width: none; height: 100dvh; max-height: 100dvh; border-radius: 0; }
  .manage-stack :deep(.table-wrap) { max-width: calc(100vw - 48px); }
}
</style>
