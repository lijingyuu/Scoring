<template>
  <div class="app-shell overview-shell">
    <AppHeader :nickname="profile?.nickname || '工作台用户'" @logout="logout" />
    <main class="content overview-content">
      <div class="overview-topbar">
        <RouterLink class="back-link" to="/lobby"><UiIcon name="right" :size="15" />赛事大厅</RouterLink>
        <div class="overview-title-row">
          <h1>{{ tournament?.name || '赛事概览' }}</h1>
          <span v-if="!showingLive && !unknownDivision && scheduleBadge" class="schedule-state">{{ scheduleBadge }}</span>
        </div>
        <div v-if="tournament" class="overview-meta">
          <span v-if="tournament.location"><UiIcon name="pin" :size="15" />{{ tournament.location }}</span>
          <span>{{ sportLabel }}</span>
          <span v-if="participantCount !== null">{{ participantCount }} {{ participantUnit }}</span>
          <span>{{ identityBadge }}</span>
        </div>
      </div>

      <TournamentNav v-if="tournament" :tournament-id="tournamentId" :division-id="activeDivisionId"
        :active="showingLive ? 'live' : 'overview'" />

      <div v-if="baseError || divisionsError" class="error-text overview-error" role="alert">
        <span>{{ baseError || divisionsError }}</span>
        <button type="button" class="text-action" :disabled="baseLoading" @click="loadOverview">重试</button>
      </div>
      <div v-if="tournament?.archived" class="archived-banner" role="status">
        <UiIcon name="archive" :size="18" />
        赛事已归档，当前仅可查看。创建者可在赛事管理中恢复。
      </div>

      <section v-if="divisions.length > 1" class="overview-divisions" aria-label="选择概览组别">
        <div class="division-buttons" role="group" aria-label="组别">
          <button v-for="division in divisions" :key="String(division.divisionId)" type="button"
            class="overview-division-button" :aria-pressed="String(division.divisionId) === activeDivisionId"
            @click="switchDivision(division.divisionId)">{{ divisionName(division) }}</button>
        </div>
      </section>

      <div v-if="baseLoading" class="panel section-empty" role="status">正在加载赛事…</div>
      <template v-else-if="tournament && !unknownDivision">
        <div v-if="divisionError && !showingLive" class="error-text overview-error" role="alert">
          <span>{{ divisionError }}</span>
          <button type="button" class="text-action" :disabled="divisionLoading" @click="loadDivisionData">重试</button>
        </div>
        <section v-if="showingLive && !canViewLive" class="panel live-access" role="status">
          <h2>{{ tournament.archived ? '已归档赛事的现场看板已关闭' : (liveAccessNotice || '现场看板仅限创建者和赛务管理员查看') }}</h2>
          <p v-if="!tournament.archived">当前身份为{{ identityBadge }}。{{ liveAccessNotice ? '如需继续管理，请让赛事创建者重新授权。' : '如有赛务管理口令，可在赛事管理中验证身份。' }}</p>
          <RouterLink v-if="!tournament.archived" class="primary-action" :to="{ ...scheduleRoute, query: { ...scheduleRoute.query, view: 'manage' } }">前往赛事管理</RouterLink>
          <RouterLink class="text-action" :to="scheduleRoute">查看赛程与排名</RouterLink>
        </section>
        <TournamentLiveBoard v-else-if="showingLive" :key="tournamentId + '/' + activeDivisionId"
          :tournament-id="tournamentId" :division-id="activeDivisionId" :schedule-route="scheduleRoute"
          :tournament-type="tournamentType" :point-mode="pointMode"
          :show-sessions="showRefereeSessions"
          :can-manage-knockout="!!tournament.canManageKnockout"
          :expected-knockout="expectedKnockoutMatches" @generated="loadOverview" @access-denied="handleLiveAccessDenied"
          :tournament-name="tournament.name" :division-name="divisionName(activeDivision)"
          :sport-label="sportLabel" />
        <template v-else>
          <section class="format-hero" aria-label="赛制摘要">
            <div class="format-steps">
              <template v-for="(step, index) in formatSteps" :key="step.label">
                <span v-if="index" class="format-arrow" aria-hidden="true"><UiIcon name="arrow" :size="25" /></span>
                <div class="format-step">
                  <span class="format-step-label">{{ step.label }}</span>
                  <strong>{{ step.value }}</strong>
                  <small v-if="step.hint">{{ step.hint }}</small>
                </div>
              </template>
            </div>
            <BadmintonCourt v-if="Number(tournament.sportType) === 0" />
          </section>

          <div class="overview-layout">
            <div class="overview-primary">
              <section class="panel overview-section">
                <div class="section-head">
                  <h2>{{ firstRoundTitle }}</h2>
                  <RouterLink class="schedule-link" :to="scheduleRoute">
                    查看完整赛程<UiIcon name="right" :size="16" />
                  </RouterLink>
                </div>
                <div v-if="divisionLoading" class="section-empty group-loading" role="status">正在读取对阵…</div>
                <div v-else-if="firstRoundGroups.length" class="overview-groups">
                  <section v-for="group in firstRoundGroups" :key="group.key" class="overview-group-card">
                    <div class="overview-group-head">
                      <h3>{{ group.name }}</h3>
                      <span>{{ group.players.length }} {{ participantUnit }}<template v-if="group.roundNum !== null"> · 第 {{ group.roundNum }} 轮</template></span>
                    </div>
                    <div v-if="group.matches.length" class="overview-group-matches">
                      <div v-for="match in group.matches" :key="String(match.id ?? match.matchId)" class="overview-match-row">
                        <span class="player-name left">{{ playerName(group, match.leftPlayerId) }}</span>
                        <span class="versus">VS</span>
                        <span class="player-name right">{{ playerName(group, match.rightPlayerId) }}</span>
                      </div>
                    </div>
                    <p v-else-if="!group.byes.length" class="section-empty">暂无首轮对阵</p>
                    <p v-if="group.byes.length" class="bye-list">轮空晋级 · {{ group.byes.join('、') }}</p>
                  </section>
                </div>
                <div v-else class="section-empty">
                  {{ groupError || bracketError ? '对阵暂时无法加载' : '暂无首轮对阵' }}
                </div>
              </section>
              <section class="panel overview-section rules-section">
                <div class="section-head"><h2>竞赛规则</h2></div>
                <div v-if="ruleRows.length" class="rule-list">
                  <div v-for="row in ruleRows" :key="row.key" class="rule-row">
                    <strong>{{ row.label }}</strong>
                    <span>{{ row.text }}</span>
                  </div>
                </div>
                <div v-else class="section-empty">{{ divisionLoading ? '正在加载规则…' : '暂无规则摘要' }}</div>
              </section>
            </div>

            <aside class="panel overview-side" aria-labelledby="preflight-title">
              <div class="section-head"><h2 id="preflight-title">赛前核对</h2></div>
              <ul class="check-list">
                <li class="participant-check">
                  <span class="check-icon"><UiIcon :name="participantCount ? 'check' : 'dash'" /></span>
                  <span>参赛名单</span>
                  <strong>{{ participantCount === null ? (divisionLoading ? '加载中' : '暂缺') : `${participantCount} ${participantUnit}` }}</strong>
                </li>
                <li class="schedule-check">
                  <span class="check-icon"><UiIcon :name="!divisionLoading && !scheduleLoadError && generatedMatchCount ? 'check' : 'dash'" /></span>
                  <span>{{ scheduleCheckLabel }}</span><strong>{{ scheduleCheckText }}</strong>
                </li>
                <li v-if="canLoadReferees" class="referee-check">
                  <span class="check-icon"><UiIcon :name="refereeCount ? 'check' : 'dash'" /></span>
                  <span>已授权裁判</span>
                  <strong v-if="!refereeError">{{ refereeLoading ? '加载中' : `${refereeCount} 人` }}</strong>
                  <button v-else type="button" class="text-action check-retry" :disabled="refereeLoading" @click="loadReferees">重试</button>
                </li>
              </ul>
              <p v-if="refereeError" class="side-note error-note" role="alert">裁判名单加载失败，请重试</p>
              <div v-if="generatedMatchCount && !divisionLoading && !divisionError" class="completion-summary">
                <span>已完赛 {{ completedMatchCount }} 场</span><span>共 {{ generatedMatchCount }} 场</span>
                <progress :value="completedMatchCount" :max="generatedMatchCount" aria-label="完赛进度" />
              </div>
              <p v-else-if="partialGroupTotal !== null" class="side-note">小组赛已完赛 {{ partialGroupProgress }} / {{ partialGroupTotal }} 场</p>
              <RouterLink class="primary-action overview-primary-action" :to="scheduleRoute">
                进入完整赛程<UiIcon name="arrow" :size="19" />
              </RouterLink>
            </aside>
          </div>
        </template>
      </template>
      <div v-else-if="!baseError && !unknownDivision" class="panel section-empty">暂无赛事信息</div>
    </main>
  </div>
</template>

<script setup>
import { rememberVisit } from '../utils/recentTournaments'
import { computed, onUnmounted, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import AppHeader from '../components/AppHeader.vue'
import TournamentNav from '../components/TournamentNav.vue'
import BadmintonCourt from '../components/BadmintonCourt.vue'
import TournamentLiveBoard from '../components/TournamentLiveBoard.vue'
import UiIcon from '../components/UiIcon.vue'
import {
  clearToken,
  fetchMe,
  fetchTournamentBracket,
  fetchTournamentDetail,
  fetchTournamentDivisions,
  fetchTournamentGroups,
  fetchTournamentReferees,
} from '../services/api'
import { sportText, isAutomaticBye, participantUnitText } from '../utils/matchFormatters'
import { groupMatchesByRound, groupName } from '../utils/groupStandings'

const route = useRoute()
const router = useRouter()
const tournamentId = computed(() => String(route.params.id || ''))

const profile = ref(null)
const tournament = ref(null)
const divisions = ref([])
const activeDivisionId = ref('')
const groupsData = ref(null)
const bracketData = ref(null)
const baseLoading = ref(true)
const divisionLoading = ref(false)
const baseError = ref('')
const divisionsError = ref('')
const groupError = ref('')
const bracketError = ref('')
const refereeCount = ref(null)
const refereeLoading = ref(false)
const refereeError = ref('')
const liveAccessNotice = ref('')

let overviewRequestId = 0
let divisionRequestId = 0
let refereeRequestId = 0

const activeDivision = computed(() => {
  return divisions.value.find((division) => String(division.divisionId) === activeDivisionId.value) || null
})
const activeDivisionInfo = computed(() => ({ ...(tournament.value || {}), ...(activeDivision.value || {}) }))
const canViewLive = computed(() => !tournament.value?.archived &&
  (isCreator.value || tournament.value?.refereeRole === 'ADMIN'))
const showRefereeSessions = computed(() => {
  if (Number(tournament.value?.sportType) === 1) return true
  const team = Number(activeDivisionInfo.value.participantType ?? 0) === 1
  return team ? Number(tournament.value?.teamMatchTemplate) === 2 : Number(activeDivision.value?.entryPlayerCount) === 2
})
const pointMode = computed(() => !!activeDivisionId.value &&
  Number(tournament.value?.sportType) === 0 && Number(activeDivisionInfo.value?.participantType ?? 0) === 0 &&
  Number(activeDivision.value?.entryPlayerCount) === 1)
const showingLive = computed(() => route.query.view === 'live')
const tournamentType = computed(() => Number(activeDivisionInfo.value.tournamentType ?? 0))
const needsGroups = computed(() => tournamentType.value === 1 || tournamentType.value === 2)
const groups = computed(() => Array.isArray(groupsData.value?.groups) ? groupsData.value.groups : [])
const unknownDivision = computed(() => !!route.query.divisionId && !activeDivision.value && !divisions.value.length)
const bracketMatches = computed(() => (bracketData.value?.matches || []).filter(m => !isAutomaticBye(m)))
const groupMatchList = computed(() => groups.value.flatMap((group) => Array.isArray(group?.matches) ? group.matches : []))
const bracketExpected = computed(() => tournamentType.value === 0 || (tournamentType.value === 1 && !!activeDivisionInfo.value.knockoutGenerated))
const generatedMatchCount = computed(() => {
  if (groupError.value || (bracketExpected.value && bracketError.value)) return null
  return groupMatchList.value.length + bracketMatches.value.length
})
const completedMatchCount = computed(() => {
  if (generatedMatchCount.value === null) return null
  return [...groupMatchList.value, ...bracketMatches.value].filter((match) => [2, 3].includes(Number(match?.status))).length
})
const partialGroupTotal = computed(() => tournamentType.value === 1 && bracketExpected.value && !!bracketError.value && groupsData.value && !groupError.value
  ? groupMatchList.value.length : null)
const partialGroupProgress = computed(() => partialGroupTotal.value === null ? null
  : groupMatchList.value.filter((match) => [2, 3].includes(Number(match?.status))).length)
const divisionError = computed(() => [groupError.value, bracketError.value].filter(Boolean).join('；'))
const scheduleLoadError = computed(() => needsGroups.value ? groupError.value : bracketError.value)

const isCreator = computed(() => !!(tournament.value?.creator || tournament.value?.isCreator))
const identityBadge = computed(() => {
  if (isCreator.value) return '创建者'
  if (tournament.value?.refereeRole === 'ADMIN') return '赛务管理员'
  if (tournament.value?.refereeRole === 'SCORER') return '现场执裁'
  return '赛事访客'
})
const canLoadReferees = computed(() => {
  return !!tournament.value && !tournament.value.archived && (isCreator.value || !!tournament.value.canManageReferees)
})

const sportLabel = computed(() => sportText(activeDivisionInfo.value))
const participantUnit = computed(() => participantUnitText(activeDivisionInfo.value))
const participantCount = computed(() => {
  if (divisionLoading.value) return null
  const ids = new Set()
  const collect = (players) => {
    for (const player of players || []) {
      const id = String(player?.id ?? player?.playerId ?? '')
      if (id) ids.add(id)
    }
  }
  if (needsGroups.value) {
    for (const group of groups.value) collect(group?.players)
  } else {
    collect(bracketData.value?.players)
  }
  if (ids.size) return ids.size
  const summaryCount = Number(activeDivision.value?.playerCount)
  if (activeDivision.value?.playerCount != null && Number.isFinite(summaryCount) && summaryCount >= 0) return summaryCount
  if ((groupsData.value && !groupError.value) || (bracketData.value && !bracketError.value)) return 0
  return null
})

const scheduleRoute = computed(() => ({
  path: `/tournaments/${encodeURIComponent(tournamentId.value)}/schedule`,
  query: activeDivisionId.value ? { divisionId: activeDivisionId.value } : {},
}))
const scheduleBadge = computed(() => {
  if (divisionLoading.value) return ''
  if (Number(tournament.value?.status) === 2) return '已结束'
  if (generatedMatchCount.value === null) return tournamentType.value === 1 && groupsData.value && !groupError.value ? '小组赛程已生成' : '赛程信息暂不可用'
  if (generatedMatchCount.value > 0) {
    return tournamentType.value === 1 && !bracketMatches.value.length ? '小组赛程已生成' : '赛程已生成'
  }
  return divisionError.value ? '赛程信息暂不可用' : '赛程待生成'
})
const scheduleCheckLabel = computed(() => {
  if (tournamentType.value === 0) return '淘汰赛场次'
  if (tournamentType.value === 2) return '循环赛场次'
  return '小组赛场次'
})
const scheduleCheckText = computed(() => {
  if (divisionLoading.value) return '加载中'
  if (scheduleLoadError.value) return '暂未加载'
  const count = tournamentType.value === 0 ? bracketMatches.value.length : groupMatchList.value.length
  return `${count} 场`
})

const groupCount = computed(() => {
  if (groups.value.length) return groups.value.length
  const configured = Number(activeDivisionInfo.value.groupCount ?? 0)
  return Number.isFinite(configured) && configured > 0 ? configured : 0
})
const groupStageValue = computed(() => {
  if (divisionLoading.value) return '读取中…'
  if (groupError.value || !groupsData.value) return '分组暂不可用'
  if (!groupCount.value) return groupsData.value.groups?.length === 0 ? '尚未生成分组' : '分组信息暂缺'
  if (!groups.value.length) return `${groupCount.value} 个小组`
  const sizes = groups.value.map((group) => Array.isArray(group?.players) ? group.players.length : 0)
  if (sizes.every((size) => size === sizes[0])) return `${groupCount.value} 组 × ${sizes[0]} ${participantUnit.value}`
  const total = sizes.reduce((sum, size) => sum + size, 0)
  return `${groupCount.value} 组 · 共 ${total} ${participantUnit.value}`
})
const groupStageHint = computed(() => {
  if (groupError.value) return '分组对阵暂未加载'
  if (!groupsData.value) return '正在读取分组'
  return `${groupMatchList.value.length} 场循环对阵`
})
const qualifiersPerGroup = computed(() => {
  return Number(groupsData.value?.qualifiersPerGroup ?? activeDivisionInfo.value.qualifiersPerGroup ?? 0) || 0
})
const knockoutSlots = computed(() => {
  return Number(groupsData.value?.knockoutSlots ?? bracketData.value?.knockoutSlots ?? activeDivisionInfo.value.knockoutSlots ?? 0) || 0
})
const thirdPlaceEnabled = computed(() => !!(activeDivision.value?.thirdPlaceEnabled ?? (divisions.value.length <= 1 ? tournament.value?.thirdPlaceEnabled : false)))
const expectedKnockoutMatches = computed(() => {
  if (knockoutSlots.value < 2) return 0
  return knockoutSlots.value - 1 + (thirdPlaceEnabled.value && knockoutSlots.value >= 4 ? 1 : 0)
})
const knockoutRoundNames = computed(() => {
  if (knockoutSlots.value < 2) return ''
  const names = []
  const rounds = Math.log2(knockoutSlots.value)
  for (let round = 1; round <= rounds; round += 1) {
    const from = knockoutSlots.value / (2 ** (round - 1))
    names.push(from === 2 ? '决赛' : from === 4 ? '半决赛' : `${from} 进 ${from / 2}`)
  }
  if (thirdPlaceEnabled.value && knockoutSlots.value >= 4) names.push('季军赛')
  return names.join(' / ')
})
const knockoutValue = computed(() => {
  if (bracketMatches.value.length) return `已生成 ${bracketMatches.value.length} 场`
  if (bracketExpected.value && bracketError.value) return '淘汰赛暂不可用'
  if (bracketExpected.value && !bracketData.value) return '正在读取淘汰赛'
  if (expectedKnockoutMatches.value) return `预计 ${expectedKnockoutMatches.value} 场`
  return bracketError.value ? '暂未加载' : '尚未生成'
})
const knockoutHint = computed(() => {
  if (bracketMatches.value.length) return thirdPlaceEnabled.value ? '对阵已生成 · 含季军赛' : '对阵已生成'
  return knockoutRoundNames.value || '按当前赛制配置估算'
})
const formatSteps = computed(() => {
  if (tournamentType.value === 1) {
    return [
      { label: '小组循环', value: groupStageValue.value, hint: groupStageHint.value },
      {
        label: '晋级规则',
        value: qualifiersPerGroup.value ? `每组前 ${qualifiersPerGroup.value} 名` : '按排名规则晋级',
        hint: qualifiersPerGroup.value && groupCount.value ? `预计 ${qualifiersPerGroup.value * groupCount.value} ${participantUnit.value}晋级` : '',
      },
      { label: '淘汰赛', value: knockoutValue.value, hint: knockoutHint.value },
    ]
  }
  if (tournamentType.value === 2) {
    return [
      { label: '循环赛', value: groupStageValue.value, hint: groupStageHint.value },
      { label: '最终排名', value: '按排名规则', hint: '本赛制不设置淘汰赛' },
    ]
  }
  return [
    { label: '淘汰赛', value: knockoutValue.value, hint: knockoutHint.value },
    {
      label: '完赛进度',
      value: completedMatchCount.value === null ? '赛程进度暂不可用' : `已完赛 ${completedMatchCount.value} 场`,
      hint: generatedMatchCount.value ? `共 ${generatedMatchCount.value} 场已生成` : '对阵生成后显示进度',
    },
  ]
})

const firstRoundGroups = computed(() => {
  const makeEntry = (group, index, knockout = false) => {
    const players = Array.isArray(group?.players) ? group.players : []
    const rounds = groupMatchesByRound(group?.matches)
    const firstRound = rounds[0]
    const groupNo = group?.groupNo ?? group?.group_no
    const playerNames = new Map()
    for (const player of players) {
      const id = String(player?.id ?? player?.playerId ?? '')
      const name = String(player?.name ?? player?.playerName ?? '').trim()
      if (id && name) playerNames.set(id, name)
    }
    return {
      key: knockout ? 'knockout' : String(groupNo ?? index),
      name: knockout ? '淘汰赛' : groupName(groupNo),
      players,
      playerNames,
      roundNum: firstRound?.roundNum ?? null,
      matches: (firstRound?.matches ?? []).filter(match => !isAutomaticBye(match)),
      byes: (firstRound?.matches ?? []).filter(isAutomaticBye).map(match => playerNames.get(String(match.winnerId)) || '待定'),
    }
  }
  if (needsGroups.value) return groups.value.map((group, index) => makeEntry(group, index))
  if (bracketData.value) return [makeEntry(bracketData.value, 0, true)]
  return []
})
const firstRoundTitle = computed(() => {
  if (tournamentType.value === 0) return '淘汰赛首轮'
  if (tournamentType.value === 2) return '循环赛首轮'
  return '分组与首轮对阵'
})
function playerName(group, id) {
  const key = String(id ?? '').trim()
  return key ? group.playerNames.get(key) || '待定' : '待定'
}

const CN_NUMBERS = ['零', '一', '两', '三', '四', '五', '六', '七', '八', '九']
function formatRule(rule) {
  if (!rule) return ''
  const bestOf = Number(rule.bestOf ?? 0)
  const gamesToWin = Number(rule.gamesToWin ?? (bestOf > 0 ? Math.floor(bestOf / 2) + 1 : 0))
  const points = Number(rule.pointsToWin ?? 0)
  const parts = []
  if (bestOf === 1) parts.push('一局定胜负')
  else if (bestOf > 0) parts.push(rule.forceFullGames ? '打满三局' : `${CN_NUMBERS[bestOf] || bestOf}局${CN_NUMBERS[gamesToWin] || gamesToWin}胜`)
  if (points > 0) parts.push(`${points} 分制`)
  const decidingPoints = Number(rule.decidingPointsToWin ?? 0)
  if (decidingPoints > 0 && decidingPoints !== points) parts.push(`决胜局 ${decidingPoints} 分`)
  const capPoint = Number(rule.capPoint ?? 0)
  if (rule.enableDeuce === true && capPoint > points && points > 0) parts.push(`${capPoint} 分封顶`)
  return parts.join(' · ')
}
const ruleRows = computed(() => {
  if (divisionLoading.value) return []
  const source = groupsData.value || bracketData.value
  if (!source) return []
  const info = { ...activeDivision.value, ...source }
  const rows = []
  const roundRules = Array.isArray(info.roundRules) ? info.roundRules : []
  for (const [index, entry] of roundRules.entries()) {
    const text = formatRule(entry)
    if (!text) continue
    const stageType = Number(entry?.stageType)
    const roundNum = Number(entry?.roundNum ?? 0)
    rows.push({
      key: `${stageType}-${roundNum}-${index}`,
      label: stageType === 0 ? '小组赛' : `淘汰赛第 ${roundNum} 轮`,
      text,
    })
  }
  if (!rows.length && !info.roundRuleEnabled) {
    const text = formatRule(info)
    if (text) {
      rows.push({
        key: 'base',
        label: tournamentType.value === 1 ? '小组赛与淘汰赛' : tournamentType.value === 2 ? '循环赛' : '淘汰赛',
        text,
      })
    }
  }
  if (thirdPlaceEnabled.value && (info.thirdPlaceBestOf || info.thirdPlacePointsToWin)) {
    const text = formatRule({ bestOf: info.thirdPlaceBestOf, gamesToWin: info.thirdPlaceGamesToWin, pointsToWin: info.thirdPlacePointsToWin, decidingPointsToWin: info.thirdPlaceDecidingPointsToWin, enableDeuce: info.thirdPlaceEnableDeuce, capPoint: info.thirdPlaceCapPoint })
    if (text) rows.push({ key: 'third-place', label: '季军赛', text })
  }
  return rows
})

function divisionName(division) {
  return division?.name || division?.divisionName || '未命名组别'
}
function resolveDivisionId(value) {
  const queryValue = String(Array.isArray(value) ? value[0] ?? '' : value ?? '')
  const match = divisions.value.find((division) => String(division.divisionId) === queryValue)
  return String(match?.divisionId ?? divisions.value[0]?.divisionId ?? (divisionsError.value && queryValue ? queryValue : ''))
}
function switchDivision(divisionId) {
  const next = String(divisionId)
  if (next === activeDivisionId.value) return
  router.push({ query: { ...route.query, divisionId: next } })
}
function logout() {
  clearToken()
  router.replace('/login')
}

async function loadOverview() {
  const id = tournamentId.value
  if (!id) return
  const requestId = ++overviewRequestId
  divisionRequestId += 1
  refereeRequestId += 1
  baseLoading.value = true
  divisionLoading.value = false
  baseError.value = ''
  divisionsError.value = ''
  groupError.value = ''
  bracketError.value = ''
  refereeError.value = ''
  refereeCount.value = null
  tournament.value = null
  divisions.value = []
  activeDivisionId.value = ''
  groupsData.value = null
  bracketData.value = null

  const [meResult, detailResult, divisionResult] = await Promise.allSettled([
    fetchMe(),
    fetchTournamentDetail(id),
    fetchTournamentDivisions(id),
  ])
  if (requestId !== overviewRequestId) return

  profile.value = meResult.status === 'fulfilled' ? meResult.value : null
  if (detailResult.status === 'rejected' || !detailResult.value) {
    baseError.value = detailResult.status === 'rejected' ? detailResult.reason?.message || '赛事信息加载失败' : '未找到赛事信息'
    baseLoading.value = false
    return
  }
  tournament.value = detailResult.value
  rememberVisit(profile.value?.id, tournament.value)
  if (detailResult.value.creator || detailResult.value.refereeRole === 'ADMIN') liveAccessNotice.value = ''
  const fromDetail = detailResult.value.divisions
  divisions.value = Array.isArray(divisionResult.value) && divisionResult.value.length
    ? divisionResult.value : Array.isArray(fromDetail) ? fromDetail : []
  if (unknownDivision.value) divisionsError.value = '无法确认所选组别，请重试'
  activeDivisionId.value = resolveDivisionId(route.query.divisionId)
  if (route.query.divisionId && activeDivision.value && activeDivisionId.value !== String(route.query.divisionId)) {
    router.replace({ query: { ...route.query, divisionId: activeDivisionId.value } })
  }
  baseLoading.value = false
  if (!unknownDivision.value && !showingLive.value) await Promise.all([loadDivisionData(), loadReferees()])
}

async function handleLiveAccessDenied() {
  liveAccessNotice.value = '当前账号已无现场管理权限，请联系赛事创建者。'
  await loadOverview()
}

async function loadDivisionData() {
  if (!tournament.value || unknownDivision.value) {
    groupError.value = '无法确认所选组别，请重试'
    return
  }
  const requestId = ++divisionRequestId
  const id = tournamentId.value
  const divisionId = activeDivisionId.value
  const type = tournamentType.value
  const info = { ...activeDivisionInfo.value }
  const shouldLoadGroups = type === 1 || type === 2
  const shouldLoadBracket = type === 0 || (type === 1 && !!info.knockoutGenerated)
  divisionLoading.value = true
  groupError.value = ''
  bracketError.value = ''
  groupsData.value = null
  bracketData.value = null

  const [groupResult, bracketResult] = await Promise.allSettled([
    shouldLoadGroups ? fetchTournamentGroups(id, divisionId) : Promise.resolve(null),
    shouldLoadBracket ? fetchTournamentBracket(id, divisionId) : Promise.resolve(null),
  ])
  if (requestId !== divisionRequestId) return

  if (shouldLoadGroups) {
    if (groupResult.status === 'fulfilled') groupsData.value = groupResult.value || { groups: [] }
    else groupError.value = groupResult.reason?.message || '分组与循环对阵加载失败'
  }
  if (shouldLoadBracket) {
    if (bracketResult.status === 'fulfilled') bracketData.value = bracketResult.value || { matches: [], players: [] }
    else bracketError.value = bracketResult.reason?.message || '淘汰赛对阵加载失败'
  }
  divisionLoading.value = false
}

async function loadReferees() {
  const requestId = ++refereeRequestId
  refereeError.value = ''
  refereeCount.value = null
  if (!canLoadReferees.value) {
    refereeLoading.value = false
    return
  }
  refereeLoading.value = true
  try {
    const list = await fetchTournamentReferees(tournamentId.value)
    if (requestId !== refereeRequestId) return
    if (!Array.isArray(list)) throw new Error('裁判授权数据格式异常')
    refereeCount.value = list.length
  } catch (error) {
    if (requestId === refereeRequestId) refereeError.value = error?.message || '裁判授权信息加载失败'
  } finally {
    if (requestId === refereeRequestId) refereeLoading.value = false
  }
}

watch(tournamentId, () => {
  liveAccessNotice.value = ''
  loadOverview()
}, { immediate: true })
watch(showingLive, (live, previous) => {
  if (!live && previous && tournament.value && !baseLoading.value) loadOverview()
})
watch(() => route.query.divisionId, (value) => {
  if (!tournament.value || baseLoading.value) return
  const next = resolveDivisionId(value)
  if (value && next && activeDivision.value && next !== String(value)) {
    router.replace({ query: { ...route.query, divisionId: next } })
  }
  if (next === activeDivisionId.value) return
  activeDivisionId.value = next
  if (!showingLive.value) loadDivisionData()
})
onUnmounted(() => {
  overviewRequestId += 1
  divisionRequestId += 1
  refereeRequestId += 1
})
</script>

<style scoped>
.overview-shell { --overview-width: 1440px; }
.live-access { padding: 28px; display: flex; flex-wrap: wrap; gap: 16px; align-items: center; }
.live-access h2, .live-access p { width: 100%; margin: 0; }
.live-access h2 { font-size: 20px; }
.live-access p { color: var(--muted); }
.overview-shell:has(.live-board) { --overview-width: 1600px; }
.bye-list { margin: 4px 16px 16px; color: var(--muted); font-size: 14px; }
.overview-shell :deep(.app-header) { padding-inline: max(var(--gutter), calc((100% - var(--overview-width)) / 2 + var(--gutter))); }
.overview-content { max-width: var(--overview-width); padding-top: 18px; }
.overview-topbar { margin-bottom: 14px; }
.back-link, .overview-meta span, .schedule-link, .archived-banner { display: inline-flex; align-items: center; gap: 5px; }
.back-link { min-height: 32px; margin-bottom: 5px; font-size: 14px; color: var(--muted); }
.back-link svg { transform: rotate(180deg); }
.back-link:hover { color: var(--accent); }
.overview-title-row { display: flex; align-items: center; flex-wrap: wrap; gap: 6px 16px; }
.overview-title-row h1 { min-width: 0; font-size: clamp(24px, 2.2vw, 32px); line-height: 1.32; overflow-wrap: anywhere; letter-spacing: -.015em; }
.schedule-state { padding: 4px 11px; border-radius: 6px; font-weight: 650; font-size: 13px; background: rgba(var(--accent-rgb), .085); color: var(--accent); }
.overview-meta { display: flex; flex-wrap: wrap; align-items: center; margin-top: 9px; gap: 5px 15px; font-size: 14px; color: var(--muted); }
.overview-meta span { min-width: 0; overflow-wrap: anywhere; }
.overview-meta span + span::before { content: ''; height: 12px; width: 1px; background: var(--line); margin-right: 10px; }
.overview-error { display: flex; justify-content: space-between; align-items: center; gap: 12px; }
.overview-error .text-action, .check-retry { flex-shrink: 0; min-height: 40px; }
.archived-banner { margin-bottom: 16px; font-size: 14px; color: var(--muted); }
.division-buttons { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 16px; }
.overview-division-button { min-height: 36px; padding-inline: 16px; border-radius: 8px; border: 1px solid var(--line); background: var(--panel); color: var(--text); overflow-wrap: anywhere; }
.overview-division-button:hover, .overview-division-button[aria-pressed="true"] { border-color: var(--accent); color: var(--accent); }
.overview-division-button[aria-pressed="true"] { font-weight: 700; background: rgba(var(--accent-rgb), .08); }

.format-hero {
  position: relative;
  display: flex;
  align-items: center;
  min-height: 116px;
  padding: 16px 26px;
  margin-bottom: 20px;
  overflow: hidden;
  border-radius: 14px;
  color: #fff;
  background: linear-gradient(118deg, transparent 64%, #00bc7615 64%, #00bc760a 77%, transparent 77%),
    radial-gradient(ellipse 46% 190% at 86% 70%, #00805d, transparent),
    linear-gradient(102deg, #063a30, #005840 56%, #053d34);
}
.format-hero:has(.court-illustration) { padding-right: clamp(220px, 23vw, 330px); }
.format-steps { position: relative; z-index: 1; display: flex; align-items: center; gap: clamp(12px, 2.2vw, 36px); width: 100%; }
.format-step { flex: 1; display: grid; gap: 2px; min-width: 0; }
.format-step-label { font-size: 15px; font-weight: 600; }
.format-step strong { font-size: clamp(21px, 1.85vw, 26px); line-height: 1.3; font-weight: 750; color: #e1ff74; overflow-wrap: anywhere; }
.format-step small { font-size: 13px; color: #d1ede3; line-height: 1.45; overflow-wrap: anywhere; }
.format-arrow { color: #addecf; display: flex; }
.court-illustration { position: absolute; width: min(23vw, 275px); height: 100%; right: 2%; top: 0; }

.overview-layout { display: grid; grid-template-columns: minmax(0, 2fr) minmax(290px, 1fr); gap: 20px; align-items: start; }
.overview-primary { display: grid; gap: 18px; min-width: 0; }
.overview-section.panel, .overview-side.panel { min-width: 0; margin: 0; padding: 18px 22px 22px; border-radius: 14px; }
.section-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; min-height: 36px; }
.section-head h2 { font-size: 20px; line-height: 1.4; }
.schedule-link { color: var(--accent); font-size: 14px; font-weight: 650; min-height: 38px; }
.schedule-link:hover { text-decoration: underline; text-underline-offset: 4px; }
.overview-groups { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 280px), 1fr)); gap: 16px; padding-top: 14px; }
.overview-group-card { min-width: 0; border-radius: 10px; border: 1px solid var(--line); overflow: hidden; }
.overview-group-head { display: flex; align-items: center; justify-content: space-between; padding: 10px 18px; background: rgba(var(--accent-rgb), .055); }
.overview-group-head h3 { font-size: 17px; color: var(--accent); }
.overview-group-head span { font-size: 13px; color: var(--muted); }
.overview-group-matches { padding: 0 16px; }
.overview-match-row { display: grid; grid-template-columns: minmax(0,1fr) 50px minmax(0,1fr); align-items: center; min-height: 58px; padding-block: 8px; }
.overview-match-row + .overview-match-row, .rule-row + .rule-row, .check-list li + li { border-top: 1px solid var(--line); }
.player-name { font-size: 16px; font-weight: 600; color: var(--heading); overflow-wrap: anywhere; text-align: center; }
.versus { color: var(--accent); font-weight: 800; font-size: 13px; font-style: italic; text-align: center; letter-spacing: .04em; }
.section-empty { padding: 28px 16px; text-align: center; font-size: 14px; color: var(--muted); }
.rules-section.panel { padding-block: 14px; }
.rule-list { margin-top: 8px; }
.rule-row { display: grid; grid-template-columns: minmax(120px, .75fr) minmax(0, 3fr); align-items: baseline; gap: 16px; padding-block: 10px; }
.rule-row strong { color: var(--heading); font-weight: 650; }
.rule-row span { color: var(--text); overflow-wrap: anywhere; }
.check-list { margin: 9px 0 0; padding: 0; list-style: none; }
.check-list li { display: grid; grid-template-columns: 25px 1fr auto; align-items: center; gap: 12px; min-height: 56px; }
.check-icon { display: grid; place-items: center; width: 23px; height: 23px; border-radius: 50%; background: rgba(var(--success-rgb), .1); color: var(--success); }
.check-list strong { color: var(--heading); font-size: 16px; }
.side-note { font-size: 13px; margin-block: 6px; }
.error-note { color: var(--danger); }
.completion-summary { display: grid; grid-template-columns: 1fr auto; gap: 9px; padding-top: 14px; border-top: 1px solid var(--line); font-size: 14px; color: var(--muted); }
.completion-summary progress { grid-column: 1 / -1; width: 100%; border: 0; border-radius: 6px; height: 6px; overflow: hidden; background: var(--panel-strong); }
.completion-summary progress::-webkit-progress-bar { background: transparent; }
.completion-summary progress::-webkit-progress-value { background: var(--accent); border-radius: 6px; }
.overview-primary-action { display: flex; justify-content: center; align-items: center; gap: 14px; width: 100%; min-height: 48px; margin-top: 22px; border-radius: 9px; font-size: 16px; }

@media(max-width: 1000px) {
  .format-hero:has(.court-illustration) { padding-right: 20px; }
  .court-illustration { display: none; }
  .overview-layout { gap: 14px; }
  .overview-group-matches { padding: 0 10px; }
}
@media(max-width: 780px) {
  .overview-layout { grid-template-columns: minmax(0,1fr); }
  .overview-side { order: -1; }
}
@media(max-width: 599px) {
  .overview-content { padding-top: 6px; }
  .overview-topbar { margin-bottom: 8px; }
  .back-link { min-height: 42px; font-size: 13px; margin-bottom: 0; }
  .overview-title-row { gap: 6px 10px; }
  .overview-title-row h1 { font-size: 22px; }
  .overview-meta { font-size: 12px; gap: 4px 10px; }
  .overview-meta span + span::before { margin-right: 5px; }
  .schedule-state { padding: 3px 7px; font-size: 12px; }
  .division-buttons { flex-wrap: nowrap; overflow-x: auto; padding: 3px; }
  .overview-division-button { flex: none; min-height: 44px; }
  .format-hero { min-height: 0; padding: 15px 18px; margin-bottom: 14px; }
  .format-steps { display: grid; gap: 10px; }
  .format-step { grid-template-columns: 76px minmax(0,1fr); align-items: baseline; gap: 0 12px; }
  .format-step-label { font-size: 13px; }
  .format-step strong { font-size: 19px; }
  .format-step small { grid-column: 2; font-size: 12px; }
  .format-arrow { display: none; }
  .overview-primary { gap: 14px; }
  .overview-section.panel, .overview-side.panel { padding: 12px 15px 16px; }
  .section-head h2 { font-size: 17px; }
  .schedule-link { font-size: 13px; min-height: 44px; }
  .overview-groups { padding-top: 6px; gap: 12px; }
  .overview-match-row { grid-template-columns: minmax(0,1fr) 32px minmax(0,1fr); }
  .player-name { font-size: 15px; }
  .check-list { margin-top: 3px; }
  .check-list li { min-height: 46px; }
  .completion-summary { padding-top: 9px; gap: 6px; }
  .overview-primary-action { margin-top: 15px; }
  .rule-row { grid-template-columns: minmax(100px,.65fr) minmax(0,1.35fr); gap: 9px; font-size: 14px; }
}
@media(min-width: 350px) and (max-width: 599px) {
  .format-hero:has(.court-illustration) { padding-right: min(35%, 158px); }
  .format-hero .court-illustration { display: block; width: min(32%, 140px); right: 3%; }
  .format-step { grid-template-columns: 62px minmax(0, 1fr); column-gap: 7px; }
}
@media(min-width: 781px) and (max-height: 800px) {
  .overview-content { padding-top: 9px; }
  .overview-topbar { margin-bottom: 9px; }
  .overview-section.panel, .overview-side.panel { padding: 12px 18px 16px; }
  .overview-match-row { min-height: 51px; }
  .check-list li { min-height: 49px; }
  .overview-primary-action { margin-top: 16px; }
}
</style>
