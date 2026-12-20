<template>
  <view class="page" :style="pageStyle">
    <view class="state-layer" v-if="loading">
      <text class="state-text">正在获取赛程...</text>
    </view>

    <view class="state-layer" v-else-if="isError">
      <text class="state-text state-error">网络请求失败</text>
      <button class="retry-btn" @click="fetchData(tournamentId)">重新加载</button>
    </view>

    <template v-else>
      <view class="header">
        <view class="header-top">
          <view class="header-left">
            <text class="back-btn safe-back-btn" @click="goBack">返回</text>
            <text class="header-title">{{ info?.name || '赛程' }}</text>
          </view>
          <text class="header-status" :class="'status-' + info?.status">{{ statusLabels[info?.status] ?? '' }}</text>
        </view>
        <text class="header-location" v-if="info?.location">{{ info.location }}</text>
        <text class="header-rule">{{ ruleText }}</text>
        <text class="header-hint" v-if="!matches?.length">暂无比赛数据</text>
        <!-- 组别切换按钮（隐藏，不在具体赛程页展示） -->
        <scroll-view class="division-bar" scroll-x v-if="false && divisions.length > 1">
          <view
            v-for="d in divisions"
            :key="d.divisionId"
            class="division-chip"
            :class="{ active: String(d.divisionId) === String(divisionId) }"
            @click="switchDivision(d)"
          >{{ d.name }}</view>
        </scroll-view>
      </view>

      <view
        v-if="matches?.length"
        class="bracket-viewport-shell"
      >
        <movable-area
          class="bracket-viewport"
          scale-area
          @touchstart="handleBracketTouchStart"
          @touchmove="handleBracketTouchMove"
          @touchend="handleBracketTouchEnd"
          @touchcancel="handleBracketTouchCancel"
        >
          <movable-view
            class="bracket-movable"
            :class="{ 'bracket-gesture-blocking': isBracketGestureBlocking }"
            :direction="bracketMoveDirection"
            scale
            :animation="false"
            :scale-min="minScale"
            :scale-max="maxScale"
            :scale-value="bracketScale"
            :x="bracketX"
            :y="bracketY"
            :style="toRpxStyle({ width: bracketLayout.width, height: bracketLayout.height })"
            @change="handleBracketMove"
            @scale="handleBracketScale"
          >
            <view
              class="bracket-board"
              :style="toRpxStyle({ width: bracketLayout.width, height: bracketLayout.height })"
            >
              <view
                v-for="round in bracketLayout.rounds"
                :key="round.roundNum"
                class="bracket-round-title"
                :style="toRpxStyle({ left: round.left })"
              >
                第{{ round.roundNum }}轮
              </view>
              <view
                v-for="segment in bracketLayout.segments"
                :key="segment.id"
                class="bracket-connector"
                :class="'connector-' + segment.axis"
                :style="toRpxStyle({ left: segment.left, top: segment.top, width: segment.width, height: segment.height })"
              />
              <view
                v-for="node in bracketLayout.nodes"
                :key="node.id"
                class="match-node"
                :style="toRpxStyle({ left: node.left, top: node.top })"
              >
                <view class="match-role-label" v-if="isThirdPlaceMatch(node.match)">季军赛</view>
                <MatchCard
                  class="bracket-match-card"
                  :style="{
                    height: `${bracketLayout.cardHeight || 128}rpx`,
                    minHeight: `${bracketLayout.cardHeight || 128}rpx`,
                  }"
                  :court-no="node.match.courtNo" :match-id="node.match.id"
                  :left-name="getKnockoutPlayerName(node.match, 'left')"
                  :right-name="getKnockoutPlayerName(node.match, 'right')"
                  :status="node.match.status ?? 0"
                  :score-text="getScoreText(node.match)"
                  :winner-side="getWinnerSide(node.match)"
                  :retired-side="node.match.retiredSide ?? ''"
                  :is-team-match="isTeamTournament && !isVolleyball"
                  :is-volleyball="isVolleyball"
                  @click-card="() => handleMatchClick(node.match)"
                />
              </view>
            </view>
          </movable-view>
        </movable-area>
        <button class="bracket-refresh-btn" @tap.stop="handleManualRefresh"></button>
        <view class="bracket-controls">
          <button class="bracket-control-btn wide" @tap.stop="fitBracketToOverview">总览</button>
          <button class="bracket-control-btn wide" @tap.stop="resetBracketView">100%</button>
          <view class="bracket-zoom-group">
            <view class="bracket-zoom-indicator">{{ bracketScalePercent }}</view>
            <view class="bracket-zoom-buttons">
              <button class="bracket-control-btn" @tap.stop="zoomOutBracket">-</button>
              <button class="bracket-control-btn" @tap.stop="zoomInBracket">+</button>
            </view>
          </view>
        </view>
      </view>
    </template>
  </view>
</template>

<script setup>
import { computed, ref } from 'vue'
import { onLoad, onShareAppMessage, onShareTimeline, onShow } from '@dcloudio/uni-app'
import { guardProfileBeforeAction } from '@/store/auth'
import { navigateBackOrHome } from '@/utils/back-navigation'
import { request } from '@/utils/request'
import { buildShareAppMessage, buildShareTimeline } from '@/utils/share'
import MatchCard from '@/components/MatchCard.vue'
import { buildLineupUrl, buildMatchQuery } from '@/pages/volleyball/match-state'
import { buildKnockoutBracketLayout, getKnockoutParticipantName, toRpxStyle } from './knockout-bracket-layout'
import { buildIndividualRecordUrl, buildTeamRecordUrl as buildTeamRecordPageUrl } from './tournament-navigation'
import { useKnockoutBracketViewport } from './use-knockout-bracket-viewport'

// ???????????????????????? util?
// ????????????mp-weixin ????????/???????
// "utils/base-page-layout.js is not defined" ? ENOENT??????????
function buildBasePortraitPageStyle(extraTopRpx = 0) {
  let safeTopPx = 0
  try {
    const info = typeof uni.getWindowInfo === "function"
      ? uni.getWindowInfo()
      : uni.getSystemInfoSync()
    const safeInsetTop = Number(info?.safeAreaInsets?.top)
    if (Number.isFinite(safeInsetTop) && safeInsetTop > 0) {
      safeTopPx = safeInsetTop
    } else {
      const statusBarHeight = Number(info?.statusBarHeight)
      if (Number.isFinite(statusBarHeight) && statusBarHeight > 0) {
        safeTopPx = statusBarHeight
      }
    }
  } catch (_) {
    // noop
  }

  let extraTopPx = 0
  if (extraTopRpx > 0) {
    extraTopPx = Math.round(extraTopRpx / 2)
    try {
      if (typeof uni?.upx2px === "function") {
        const px = Number(uni.upx2px(extraTopRpx))
        if (Number.isFinite(px) && px > 0) {
          extraTopPx = px
        }
      }
    } catch (_) {
      // noop
    }
  }

  return {
    boxSizing: "border-box",
    paddingTop: `${safeTopPx + extraTopPx}px`,
  }
}

const pageStyle = buildBasePortraitPageStyle()

const statusLabels = {
  0: '未开始',
  1: '进行中',
  2: '已结束',
}

const loading = ref(true)
const isError = ref(false)
const tournamentId = ref('')
const divisionId = ref('')
const divisions = ref([])
const info = ref({})
const players = ref([])
const matches = ref([])
const shareTitle = computed(() => info.value?.name ? `查看赛程：${info.value.name}` : 'Eunomia 赛事赛程')
const sharePath = computed(() => (
  tournamentId.value
    ? '/pages/tournament/bracket?id=' + encodeURIComponent(tournamentId.value)
      + (divisionId.value ? '&divisionId=' + divisionId.value : '')
    : '/pages/index/index'
))

onShareAppMessage(() =>
  buildShareAppMessage({ title: () => shareTitle.value, path: () => sharePath.value }),
)

onShareTimeline(() =>
  buildShareTimeline({ title: () => shareTitle.value, path: () => sharePath.value }),
)

const playerMap = computed(() => {
  const map = new Map()
  for (const player of Array.isArray(players.value) ? players.value : []) {
    if (player?.id) {
      map.set(player.id, player.name)
    }
  }
  return map
})

const isVolleyball = computed(() => Number(info.value?.sportType || 0) === 1)
const isTeamTournament = computed(() => Number(info.value?.participantType || 0) === 1)
const isRelayTournament = computed(() => Number(info.value?.teamMatchTemplate || 0) === 2)
const canOperateMatches = computed(() => info.value?.canOperateMatches === true)
const isArchived = computed(() => info.value?.archived === true)

const rule = computed(() => ({
  bestOf: Number(info.value?.bestOf || 3),
  gamesToWin: Number(info.value?.gamesToWin || 2),
  pointsToWin: Number(info.value?.pointsToWin || 21),
  decidingPointsToWin: info.value?.decidingPointsToWin == null ? null : Number(info.value.decidingPointsToWin),
  enableDeuce: info.value?.enableDeuce !== false,
  capPoint: Number(info.value?.capPoint || 30),
}))

const thirdPlaceRule = computed(() => ({
  bestOf: Number(info.value?.thirdPlaceBestOf || rule.value.bestOf),
  gamesToWin: Number(info.value?.thirdPlaceGamesToWin || rule.value.gamesToWin),
  pointsToWin: Number(info.value?.thirdPlacePointsToWin || rule.value.pointsToWin),
  decidingPointsToWin: info.value?.thirdPlaceDecidingPointsToWin == null ? rule.value.decidingPointsToWin : Number(info.value.thirdPlaceDecidingPointsToWin),
  enableDeuce: info.value?.thirdPlaceEnableDeuce == null ? rule.value.enableDeuce : info.value.thirdPlaceEnableDeuce !== false,
  capPoint: Number(info.value?.thirdPlaceCapPoint || rule.value.capPoint),
}))

const ruleText = computed(() => {
  const roundRuleText = info.value?.roundRuleEnabled === true ? ' / 分轮规则已启用' : ''
  if (isVolleyball.value) {
    const matchText = rule.value.bestOf === 5 ? '五局三胜' : '三局两胜'
    const decidingPoints = rule.value.decidingPointsToWin || 15
    const deuceText = rule.value.enableDeuce ? '领先2分' : '无追分'
    return `排球 / ${matchText} / 常规局${rule.value.pointsToWin}分 / 决胜局${decidingPoints}分 / ${deuceText}${roundRuleText}`
  }
  const matchText = rule.value.bestOf === 5
    ? '五局三胜'
    : rule.value.bestOf === 1
      ? '一局定胜负'
      : '三局两胜'
  const deuceText = rule.value.enableDeuce ? `${rule.value.capPoint}分封顶` : '无追分'
  return `${matchText} / ${rule.value.pointsToWin}分 / ${deuceText}${roundRuleText}`
})

const isDoublesTournament = computed(() => {
  if (isTeamTournament.value || isVolleyball.value) return false
  return Array.isArray(players.value) && players.value.some((p) => typeof p?.name === 'string' && p.name.includes('/'))
})
const cardHeight = computed(() => (isDoublesTournament.value ? 144 : 128))
const bracketLayout = computed(() => buildKnockoutBracketLayout(matches.value, { cardHeight: cardHeight.value }))
const {
  x: bracketX,
  y: bracketY,
  scale: bracketScale,
  scalePercent: bracketScalePercent,
  minScale,
  maxScale,
  moveDirection: bracketMoveDirection,
  fitToOverview: fitBracketToOverview,
  resetView: resetBracketView,
  zoomIn: zoomInBracket,
  zoomOut: zoomOutBracket,
  handleMove: handleBracketMove,
  handleScale: handleBracketScale,
  handleTouchStart: handleBracketTouchStart,
  handleTouchMove: handleBracketTouchMove,
  handleTouchEnd: handleBracketTouchEnd,
  handleTouchCancel: handleBracketTouchCancel,
  shouldSuppressTap: shouldSuppressBracketTap,
  isGestureBlocking: isBracketGestureBlocking,
} = useKnockoutBracketViewport(bracketLayout)

function getPlayerName(id) {
  if (!id) return '待定'
  return playerMap.value.get(id) || '待定'
}

function getKnockoutPlayerName(match, side) {
  return getKnockoutParticipantName({ match, side, playerMap: playerMap.value })
}

function getScoreText(match) {
  if (!match) return '待开赛'

  if (match.status === 2) {
    const hasLeft = !!match.leftPlayerId
    const hasRight = !!match.rightPlayerId
    if (hasLeft !== hasRight) return '轮空晋级'
    return match.scoreDisplay || '已完赛'
  }

  if (match.status === 1) {
    return match.scoreDisplay || '进行中'
  }

  if (match.leftPlayerId && match.rightPlayerId) {
    return '待开赛'
  }
  return '等待选手'
}

function getWinnerSide(match) {
  if (!match?.winnerId) return ''
  if (match.winnerId === match.leftPlayerId) return 'left'
  if (match.winnerId === match.rightPlayerId) return 'right'
  return ''
}

function hasCompleteParticipants(match) {
  return !!match?.leftPlayerId && !!match?.rightPlayerId
}

function isSettledMatch(match) {
  const status = Number(match?.status || 0)
  return status === 2 || status === 3 || !!match?.winnerId
}

function isThirdPlaceMatch(match) {
  return Number(match?.matchRole ?? match?.match_role ?? 0) === 1
}

function buildMatchParams(match) {
  const matchRule = ruleForMatch(match)
  return {
    tournamentId: tournamentId.value,
    matchId: match.id,
    divisionId: divisionId.value,
    leftName: getPlayerName(match.leftPlayerId),
    rightName: getPlayerName(match.rightPlayerId),
    bestOf: matchRule.bestOf,
    gamesToWin: matchRule.gamesToWin,
    pointsToWin: matchRule.pointsToWin,
    decidingPointsToWin: matchRule.decidingPointsToWin || '',
    enableDeuce: matchRule.enableDeuce ? '1' : '0',
    capPoint: matchRule.capPoint,
  }
}

function ruleForMatch(match) {
  if (isThirdPlaceMatch(match)) {
    return thirdPlaceRule.value
  }
  if (info.value?.roundRuleEnabled === true && Array.isArray(info.value?.roundRules)) {
    const stageType = Number(match?.stageType ?? 1)
    const roundNum = stageType === 0 ? 0 : Number(match?.roundNum || 1)
    const found = info.value.roundRules.find((item) => Number(item.stageType) === stageType && Number(item.roundNum) === roundNum)
    if (found) {
      return {
        bestOf: Number(found.bestOf || rule.value.bestOf),
        gamesToWin: Number(found.gamesToWin || rule.value.gamesToWin),
        pointsToWin: Number(found.pointsToWin || rule.value.pointsToWin),
        decidingPointsToWin: found.decidingPointsToWin == null ? null : Number(found.decidingPointsToWin),
        enableDeuce: found.enableDeuce !== false,
        capPoint: Number(found.capPoint || rule.value.capPoint),
      }
    }
  }
  return rule.value
}

function goBack() {
  // 分享卡片直达本页时页面栈只有本页，navigateBack 无效，需回退到首页
  navigateBackOrHome()
}

function buildTeamMatchUrl(match) {
  return (isRelayTournament.value ? '/pages/tournament/team-lineup' : '/pages/tournament/team-match')
    + '?tournamentId='
    + encodeURIComponent(tournamentId.value)
    + '&matchId='
    + encodeURIComponent(match.id)
    + (divisionId.value ? '&divisionId=' + encodeURIComponent(divisionId.value) : '')
}

function buildTeamRecordUrl(match) {
  return buildTeamRecordPageUrl({
    tournamentId: tournamentId.value,
    matchId: match.id,
    isRelayTemplate: isRelayTournament.value,
    divisionId: divisionId.value,
  })
}

function buildIndividualMatchRecordUrl(match) {
  return buildIndividualRecordUrl({
    tournamentId: tournamentId.value,
    matchId: match.id,
    divisionId: divisionId.value,
  })
}

function openScoreboard(match) {
  const params = buildMatchParams(match)
  const query = buildMatchQuery(params)
  const page = isVolleyball.value
    ? buildLineupUrl(params)
    : isTeamTournament.value
      ? buildTeamMatchUrl(match)
      : '/pages/scoreboard/index?' + query
  uni.navigateTo({ url: page })
}

function openMatchRecord(match) {
  uni.navigateTo({
    url: '/pages/volleyball/record?tournamentId=' + encodeURIComponent(tournamentId.value)
      + '&matchId=' + encodeURIComponent(match.id)
      + (divisionId.value ? '&divisionId=' + encodeURIComponent(divisionId.value) : ''),
  })
}

function guardOperateMatch() {
  if (canOperateMatches.value) return true
  uni.showToast({ title: '请先录入裁判身份后再开始执裁', icon: 'none' })
  return false
}

async function handleMatchClick(match) {
  if (shouldSuppressBracketTap()) return
  if (!match?.id) return

  if (!hasCompleteParticipants(match)) {
    uni.showToast({ title: '对阵未完整，不能执裁', icon: 'none' })
    return
  }

  if (isArchived.value) {
    if (isVolleyball.value && Number(match.status || 0) === 2) {
      openMatchRecord(match)
      return
    }
    if (isTeamTournament.value && isSettledMatch(match)) {
      uni.navigateTo({ url: buildTeamRecordUrl(match) })
      return
    }
    if (!isVolleyball.value && isSettledMatch(match)) {
      uni.navigateTo({ url: buildIndividualMatchRecordUrl(match) })
      return
    }
    uni.showToast({ title: '已归档，只读查看', icon: 'none' })
    return
  }

  if (isSettledMatch(match) && !isVolleyball.value) {
    if (isTeamTournament.value) {
      uni.navigateTo({ url: buildTeamRecordUrl(match) })
      return
    }
    uni.navigateTo({ url: buildIndividualMatchRecordUrl(match) })
    return
  }

  if (isVolleyball.value && Number(match.status || 0) === 2) {
    openMatchRecord(match)
    return
  }

  if (!guardOperateMatch()) return
  if (!(await guardProfileBeforeAction('请先完善个人资料，再进入记分'))) return

  openScoreboard(match)
}

function apiBase() {
  return divisionId.value
    ? '/api/v1/tournaments/' + tournamentId.value + '/divisions/' + divisionId.value
    : '/api/v1/tournaments/' + tournamentId.value
}

let fetchSeq = 0

/** 过期响应只丢弃、不写状态：序号已变更时直接 return */
function isStaleFetch(seq) {
  return seq != null && seq !== fetchSeq
}

function fetchDivisions(seq) {
  return request('/api/v1/tournaments/' + tournamentId.value + '/divisions', { method: 'GET', silent: true })
    .then((list) => {
      if (isStaleFetch(seq)) return
      divisions.value = Array.isArray(list) ? list : []
    })
    .catch(() => {})
}

function switchDivision(d) {
  if (String(divisionId.value) === String(d.divisionId)) return
  divisionId.value = d.divisionId
  fetchData(tournamentId.value)
}

async function fetchData(tid, options = {}) {
  if (!tid) return
  const silent = !!options.silent
  const seq = ++fetchSeq
  loading.value = !silent
  isError.value = false
  fetchDivisions(seq)

  try {
    const data = await request(apiBase() + '/bracket', { method: 'GET' })
    if (isStaleFetch(seq)) return
    if (!data) {
      isError.value = true
      return
    }
    if (!divisionId.value && data?.divisionId) divisionId.value = data.divisionId
    info.value = {
      id: data.id,
      name: data.name,
      location: data.location,
      status: data.status,
      archived: data.archived,
      sportType: data.sportType,
      participantType: data.participantType,
      teamMatchTemplate: data.teamMatchTemplate,
      tournamentType: data.tournamentType,
      knockoutRounds: data.knockoutRounds,
      bestOf: data.bestOf,
      gamesToWin: data.gamesToWin,
      pointsToWin: data.pointsToWin,
      decidingPointsToWin: data.decidingPointsToWin,
      enableDeuce: data.enableDeuce,
      capPoint: data.capPoint,
      thirdPlaceEnabled: data.thirdPlaceEnabled,
      thirdPlaceBestOf: data.thirdPlaceBestOf,
      thirdPlaceGamesToWin: data.thirdPlaceGamesToWin,
      thirdPlacePointsToWin: data.thirdPlacePointsToWin,
      thirdPlaceDecidingPointsToWin: data.thirdPlaceDecidingPointsToWin,
      thirdPlaceEnableDeuce: data.thirdPlaceEnableDeuce,
      thirdPlaceCapPoint: data.thirdPlaceCapPoint,
      roundRuleEnabled: data.roundRuleEnabled,
      roundRules: Array.isArray(data.roundRules) ? data.roundRules : [],
      refereeGranted: data.refereeGranted,
      canOperateMatches: data.canOperateMatches,
      canManageKnockout: data.canManageKnockout,
      refereeRole: data.refereeRole,
    }
    players.value = Array.isArray(data.players) ? data.players : []
    matches.value = Array.isArray(data.matches) ? data.matches : []
    return true
  } catch (_) {
    if (isStaleFetch(seq)) return
    isError.value = true
    return false
  } finally {
    if (!isStaleFetch(seq)) loading.value = false
  }
}

let manualRefreshing = false

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms))
}

async function handleManualRefresh() {
  if (!tournamentId.value || loading.value || manualRefreshing) return
  manualRefreshing = true
  try {
    const [ok] = await Promise.all([fetchData(tournamentId.value, { silent: true }), sleep(500)])
    if (ok) uni.showToast({ title: '已刷新', icon: 'none' })
  } finally {
    manualRefreshing = false
  }
}

onLoad((options) => {
  const tid = options?.id || ''
  if (!tid) {
    uni.showToast({ title: '缺少赛事ID', icon: 'none' })
    loading.value = false
    isError.value = true
    return
  }
  tournamentId.value = tid
  divisionId.value = options?.divisionId || ''
  fetchData(tid)
})

onShow(() => {
  if (tournamentId.value) {
    fetchData(tournamentId.value)
  }
})
</script>

<style scoped>
.page {
  height: 100vh;
  min-height: 100vh;
  background: #1a2a3a;
  color: #ffffff;
  display: flex;
  flex-direction: column;
}

.state-layer {
  flex: 1;
  display: flex;
  flex-direction: column;
  justify-content: center;
  align-items: center;
  gap: 24rpx;
  padding: 40rpx;
}

.state-text {
  font-size: 30rpx;
  color: rgba(255, 255, 255, 0.6);
}

.state-error {
  color: #ff8c00;
}

.retry-btn {
  width: 280rpx;
  height: 72rpx;
  line-height: 72rpx;
  border-radius: 12rpx;
  border: none;
  background: #ff8c00;
  color: #1a2a3a;
  font-size: 28rpx;
  font-weight: 700;
}

.retry-btn::after {
  border: none;
}

.header {
  padding: 0 28rpx 16rpx;
  flex-shrink: 0;
}

.division-bar {
  margin-top: 16rpx;
  white-space: nowrap;
  width: 100%;
  box-sizing: border-box;
}

.division-chip {
  display: inline-flex;
  align-items: center;
  height: 60rpx;
  line-height: 60rpx;
  padding: 0 28rpx;
  margin-right: 14rpx;
  border-radius: 999rpx;
  background: rgba(255, 255, 255, 0.08);
  color: rgba(255, 255, 255, 0.72);
  font-size: 24rpx;
}

.division-chip.active {
  background: #ff8c00;
  color: #1a2a3a;
  font-weight: 700;
}

.header-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.header-left {
  display: flex;
  align-items: center;
  gap: 16rpx;
  min-width: 0;
}

.back-btn {
  font-size: 26rpx;
  color: #ff8c00;
  padding: 6rpx 12rpx;
  flex-shrink: 0;
}

.header-title {
  font-size: 34rpx;
  font-weight: 700;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.header-status {
  font-size: 22rpx;
  padding: 4rpx 14rpx;
  border-radius: 8rpx;
  flex-shrink: 0;
}

.status-0 {
  background: rgba(255, 255, 255, 0.12);
  color: rgba(255, 255, 255, 0.7);
}

.status-1 {
  background: rgba(255, 140, 0, 0.2);
  color: #ff8c00;
}

.status-2 {
  background: rgba(76, 217, 100, 0.15);
  color: #4cd964;
}

.header-location,
.header-rule {
  display: block;
  font-size: 24rpx;
  color: rgba(255, 255, 255, 0.5);
  margin-top: 6rpx;
}

.header-hint {
  display: block;
  margin-top: 10rpx;
  font-size: 24rpx;
  color: rgba(255, 255, 255, 0.35);
}

.bracket-viewport-shell {
  position: relative;
  flex: 1;
  min-height: 0;
  width: 100%;
  box-sizing: border-box;
  overflow: hidden;
}

.bracket-viewport {
  position: absolute;
  left: 0;
  right: 0;
  top: 0;
  bottom: 0;
  width: 100%;
  height: 100%;
}

.bracket-movable {
  width: 320rpx;
  height: 320rpx;
}

.bracket-board {
  position: relative;
}

.bracket-round-title {
  position: absolute;
  top: 0;
  width: 320rpx;
  font-size: 26rpx;
  font-weight: 700;
  color: #ff8c00;
  padding-bottom: 8rpx;
  border-bottom: 2rpx solid rgba(255, 140, 0, 0.3);
  box-sizing: border-box;
}

.bracket-connector {
  position: absolute;
  background: rgba(255, 255, 255, 0.3);
  pointer-events: none;
}

.connector-horizontal {
  height: 2rpx;
  transform: translateY(-1rpx);
}

.connector-vertical {
  width: 2rpx;
}

.match-node {
  position: absolute;
  width: 320rpx;
}

.match-role-label {
  position: absolute;
  top: -42rpx;
  left: 0;
  padding: 4rpx 14rpx;
  border-radius: 999rpx;
  background: rgba(255, 140, 0, 0.16);
  color: #ffb347;
  font-size: 22rpx;
  font-weight: 700;
}

.bracket-match-card {
  height: 128rpx;
  min-height: 128rpx;
}

.bracket-gesture-blocking .bracket-match-card {
  pointer-events: none;
}

.bracket-controls {
  position: absolute;
  right: 24rpx;
  bottom: 24rpx;
  z-index: 10;
  display: flex;
  align-items: flex-end;
  gap: 8rpx;
  padding: 8rpx;
  border-radius: 16rpx;
  background: rgba(19, 32, 45, 0.82);
  box-shadow: 0 8rpx 24rpx rgba(0, 0, 0, 0.28);
}

.bracket-refresh-btn {
  position: absolute;
  top: 24rpx;
  right: 24rpx;
  width: 72rpx;
  height: 72rpx;
  border-radius: 50%;
  background-color: rgba(19, 32, 45, 0.82);
  background-image: url("data:image/svg+xml;charset=utf-8,%3Csvg%20xmlns%3D%27http%3A%2F%2Fwww.w3.org%2F2000%2Fsvg%27%20viewBox%3D%270%200%2024%2024%27%3E%3Cpath%20fill%3D%27%23ffffff%27%20d%3D%27M17.65%206.35A7.958%207.958%200%200%200%2012%204c-4.42%200-7.99%203.58-7.99%208s3.57%208%207.99%208c3.73%200%206.84-2.55%207.73-6h-2.08A5.99%205.99%200%200%201%2012%2018c-3.31%200-6-2.69-6-6s2.69-6%206-6c1.66%200%203.14.69%204.22%201.78L13%2011h7V4l-2.35%202.35z%27%2F%3E%3C%2Fsvg%3E");
  background-repeat: no-repeat;
  background-position: center;
  background-size: 40rpx 40rpx;
  border: 1rpx solid rgba(255, 255, 255, 0.12);
  padding: 0;
  z-index: 20;
}

.bracket-refresh-btn::after {
  border: none;
}

.bracket-control-btn {
  width: 56rpx;
  height: 56rpx;
  line-height: 56rpx;
  padding: 0;
  border: none;
  border-radius: 10rpx;
  background: rgba(255, 255, 255, 0.12);
  color: #ffffff;
  font-size: 24rpx;
}

.bracket-control-btn.wide {
  width: 82rpx;
  font-size: 22rpx;
}

.bracket-zoom-group {
  position: relative;
  display: flex;
  align-items: center;
  height: 56rpx;
}

.bracket-zoom-indicator {
  position: absolute;
  left: 50%;
  top: -36rpx;
  width: 120rpx;
  height: 32rpx;
  line-height: 32rpx;
  padding: 0 8rpx;
  box-sizing: border-box;
  border-radius: 8rpx;
  background: rgba(255, 140, 0, 0.16);
  color: #ffb347;
  font-size: 20rpx;
  font-weight: 700;
  text-align: center;
  transform: translateX(-50%);
}

.bracket-zoom-buttons {
  display: flex;
  gap: 8rpx;
}

.bracket-control-btn::after {
  border: none;
}
</style>
