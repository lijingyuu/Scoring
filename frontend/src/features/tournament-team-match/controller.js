/**
 * 团体赛对阵（pages/tournament/team-match）无头控制器。
 *
 * 保留：路由参数、对阵数据加载、执裁锁与会话、项目开赛、提前结算、
 * 名单/战报跳转、返回导航、续裁提示语义状态。
 * 不保留：模板布局、样式、状态文案/按钮文案等纯展示内容。
 */
import { computed, reactive } from 'vue'
import {
  acquireMatchLockWithRetry,
  createMatchLockToken,
  loadMatchLockToken,
  matchLockHeader,
  releaseMatchLock,
  saveMatchLockToken,
  startMatchLockHeartbeat,
} from '@/utils/match-lock'
import { useLockGuard } from '@/composables/use-lock-guard'
import { guardProfileBeforeAction } from '@/store/auth'
import { navigateBackOrHome } from '@/utils/back-navigation'
import { request } from '@/utils/request'
import { buildMatchQuery } from '@/utils/query'
import { requireMatchOperator } from '@/utils/match-guard'
import { buildTeamRecordUrl, navigateToTournamentSchedule } from '@/pages/tournament/tournament-navigation'

export function useTournamentTeamMatchController() {
  const state = reactive({
    tournamentId: '',
    matchId: '',
    divisionId: '',
    detail: { leftTeam: {}, rightTeam: {}, items: [] },
    loading: true,
    error: '',
    loadedOnce: false,
    /** 正在发起「开始比赛」的项目编码（并发占位，不代表 UI loading） */
    pendingItemCode: '',
    settling: false,
    /** 从子记分板返回后待处理的跳转 */
    returningFromChildScoreboard: false,
    sessionLockToken: '',
    readOnly: false,
    readOnlyReason: '',
    /** '' | 'confirm-resume' | 'confirm-early-settlement' */
    pendingDecision: '',
    resumeNoticeAcknowledged: false,
    lock: null,
  })

  state.sortedItems = computed(() => {
    const items = Array.isArray(state.detail?.items) ? state.detail.items : []
    return [...items].sort((a, b) => Number(a.displayOrder || 0) - Number(b.displayOrder || 0))
  })
  state.leftTeamWins = computed(
    () => state.sortedItems.filter((item) => item.winnerSide === 'left').length,
  )
  state.rightTeamWins = computed(
    () => state.sortedItems.filter((item) => item.winnerSide === 'right').length,
  )
  state.totalItemCount = computed(() => state.sortedItems.length)
  state.winThreshold = computed(() => Math.floor(state.totalItemCount / 2) + 1)
  state.allItemsFinished = computed(() => {
    const items = state.sortedItems
    return items.length > 0 && items.every((item) => item.winnerSide === 'left' || item.winnerSide === 'right')
  })
  state.parentMatchFinished = computed(() => {
    const status = Number(state.detail?.matchStatus || 0)
    return status === 2 || status === 3 || state.detail?.winnerSide === 'left' || state.detail?.winnerSide === 'right'
  })
  state.canSettleEarly = computed(() => (
    Number(state.detail?.stageType || 0) === 1
    && Number(state.detail?.tournamentType || 0) !== 2
    && !state.parentMatchFinished
    && !state.allItemsFinished
    && (state.leftTeamWins >= state.winThreshold || state.rightTeamWins >= state.winThreshold)
  ))
  state.hasSavedProgress = computed(() => {
    if (state.parentMatchFinished) return false
    const items = Array.isArray(state.detail?.items) ? state.detail.items : []
    return items.some((item) => {
      const leftMembers = Array.isArray(item?.leftMembers) ? item.leftMembers : []
      const rightMembers = Array.isArray(item?.rightMembers) ? item.rightMembers : []
      return Number(item?.status || 0) > 0
        || !!item?.childMatchId
        || !!item?.winnerSide
        || leftMembers.length > 0
        || rightMembers.length > 0
    })
  })

  function itemReady(item) {
    const count = Number(item?.playerCount || 1)
    return Array.isArray(item?.leftMembers) && item.leftMembers.length === count
      && Array.isArray(item?.rightMembers) && item.rightMembers.length === count
  }

  let stopHeartbeat = null

  function stopMatchLockHeartbeat() {
    if (!stopHeartbeat) return
    stopHeartbeat()
    stopHeartbeat = null
  }

  function enterReadOnly(reason = '执裁权已丢失') {
    stopMatchLockHeartbeat()
    if (state.readOnly) return
    state.readOnly = true
    state.readOnlyReason = reason
    void lockGuard.showLost()
  }

  // 抢锁成功后的会话副作用（进入成功与遮罩重试成功共用）
  function beginLockSession(result) {
    if (result?.kicked === true) {
      uni.showToast({ title: '已在其他设备打开该比赛，本设备已接管执裁', icon: 'none', duration: 2500 })
    }
    state.readOnly = false
    state.readOnlyReason = ''
    stopMatchLockHeartbeat()
    saveMatchLockToken(state.matchId, state.sessionLockToken)
    stopHeartbeat = startMatchLockHeartbeat(state.matchId, state.sessionLockToken, () => {
      enterReadOnly()
    })
  }

  async function setupMatchLock() {
    // 锁 token 持久化：同一设备重进复用同一执裁会话标识
    state.sessionLockToken = loadMatchLockToken(state.matchId) || createMatchLockToken()
    try {
      const result = await lockGuard.acquireGuarded(
        () => acquireMatchLockWithRetry(state.matchId, state.sessionLockToken),
      )
      if (result?.canceled === true) {
        lockGuard.showDenied('已取消顶替，当前账号另一台设备正在执裁')
        return false
      }
      if (result?.success === true) {
        beginLockSession(result)
        return true
      }
      lockGuard.showDenied('当前团体赛正由其他设备操作，暂时无法取得执裁权')
      return false
    } catch (_) {
      lockGuard.showDenied('暂时无法取得执裁权，请稍后再试')
      return false
    }
  }

  const lockGuard = useLockGuard({
    getMatchId: () => state.matchId,
    getLockToken: () => state.sessionLockToken,
    acquire: () => acquireMatchLockWithRetry(state.matchId, state.sessionLockToken),
    onRetrySuccess: async (result) => {
      // 重抢成功必须重新拉取服务端数据，绝不能带遮罩期间的旧内存状态继续操作
      beginLockSession(result)
      await fetchDetail()
    },
    onBack: () => goBack(),
  })
  state.lock = {
    mode: lockGuard.maskMode,
    title: lockGuard.maskTitle,
    message: lockGuard.maskMessage,
    score: lockGuard.maskScore,
    retryDisabled: lockGuard.retryDisabled,
    retrying: lockGuard.retrying,
  }

  function matchLockRequestOptions(extra = {}) {
    return {
      ...extra,
      header: {
        ...(extra.header || {}),
        ...matchLockHeader(state.sessionLockToken),
      },
    }
  }

  function maybePromptEarlySettlement() {
    if (state.readOnly || !state.canSettleEarly || state.pendingDecision) return
    state.pendingDecision = 'confirm-early-settlement'
  }

  function acceptEarlySettlement() {
    if (state.pendingDecision !== 'confirm-early-settlement') return
    state.pendingDecision = ''
    return settleTeamMatch()
  }

  function declineEarlySettlement() {
    if (state.pendingDecision !== 'confirm-early-settlement') return
    state.pendingDecision = ''
  }

  function acknowledgeResume() {
    if (state.pendingDecision !== 'confirm-resume') return
    state.pendingDecision = ''
    afterResume()
  }

  /** 续裁提示确认后的后续流程（从子记分板返回的跳转 + 提前结算提示） */
  function afterResume() {
    const shouldReturnAfterChild = state.returningFromChildScoreboard
    state.returningFromChildScoreboard = false
    if (shouldReturnAfterChild && state.parentMatchFinished) {
      openTeamRecord()
      return
    }
    maybePromptEarlySettlement()
  }

  async function settleTeamMatch() {
    if (state.readOnly || state.settling || state.pendingDecision === 'confirm-resume') return
    state.settling = true
    try {
      await request(
        '/api/v1/matches/' + state.matchId + '/team-match/settle',
        matchLockRequestOptions({ method: 'PUT' }),
      )
      stopMatchLockHeartbeat()
      openTeamRecord()
    } finally {
      state.settling = false
    }
  }

  function returnToTournamentSchedule() {
    navigateToTournamentSchedule({
      pages: typeof getCurrentPages === 'function' ? getCurrentPages() : [],
      tournamentId: state.tournamentId,
      tournamentType: state.detail?.tournamentType,
      divisionId: state.divisionId,
      uniApi: uni,
    })
  }

  function goBack() {
    navigateBackOrHome()
    return true
  }

  function openScoreboard(params) {
    const query = buildMatchQuery(params)
    state.returningFromChildScoreboard = true
    uni.navigateTo({
      url: '/pages/scoreboard/index?' + query,
      fail: () => {
        state.returningFromChildScoreboard = false
      },
    })
  }

  async function editLineup() {
    if (state.readOnly || state.pendingDecision === 'confirm-resume') return
    if (!(await guardProfileBeforeAction('请先完善个人资料，再填写对阵名单'))) return
    stopMatchLockHeartbeat()
    await releaseMatchLock(state.matchId, state.sessionLockToken)
    uni.navigateTo({
      url: '/pages/tournament/team-lineup?tournamentId=' + encodeURIComponent(state.tournamentId)
        + '&matchId=' + encodeURIComponent(state.matchId)
        // 带上组别：名单页保存后若栈内比赛页未命中需 redirect 新建，否则新页面会丢组别
        + (state.divisionId ? '&divisionId=' + encodeURIComponent(state.divisionId) : ''),
      fail: () => {
        void setupMatchLock()
      },
    })
  }

  function openTeamRecord() {
    uni.navigateTo({
      url: buildTeamRecordUrl({
        tournamentId: state.tournamentId,
        matchId: state.matchId,
        divisionId: state.divisionId,
      }),
    })
  }

  async function fetchDetail() {
    if (!state.matchId) return
    state.loading = !state.loadedOnce
    state.error = ''
    try {
      const data = await request('/api/v1/matches/' + state.matchId + '/team-lineup', { method: 'GET' })
      state.detail = data || { leftTeam: {}, rightTeam: {}, items: [] }
      state.loadedOnce = true
      if (!state.readOnly && !state.resumeNoticeAcknowledged && state.hasSavedProgress) {
        state.resumeNoticeAcknowledged = true
        state.pendingDecision = 'confirm-resume'
        return
      }
      afterResume()
    } catch (error) {
      state.error = error?.message || '加载团体赛失败'
    } finally {
      state.loading = false
    }
  }

  async function startItem(item) {
    if (state.readOnly || state.pendingDecision === 'confirm-resume') return
    if (state.parentMatchFinished && !item.childMatchId) {
      uni.showToast({ title: '团体赛已结束', icon: 'none' })
      return
    }
    if (!itemReady(item)) {
      uni.showToast({ title: '请先完成该项目对阵名单', icon: 'none' })
      return
    }
    if (!(await guardProfileBeforeAction('请先完善个人资料，再进入记分'))) return
    if (state.pendingItemCode) return
    state.pendingItemCode = item.itemCode
    try {
      const data = await request(
        '/api/v1/matches/' + state.matchId + '/team-items/' + item.itemCode + '/start',
        matchLockRequestOptions({ method: 'PUT' }),
      )
      openScoreboard({
        matchId: data.childMatchId,
        source: 'teamMatch',
        leftName: data.leftName,
        rightName: data.rightName,
        bestOf: data.bestOf || 3,
        gamesToWin: data.gamesToWin || 2,
        pointsToWin: data.pointsToWin || 21,
        decidingPointsToWin: data.decidingPointsToWin || '',
        enableDeuce: data.enableDeuce === false ? '0' : '1',
        capPoint: data.capPoint || 30,
        // 双打子项带上成员名单与人数：记分牌据此进入双打沙盘模式（开局录入站位）。
        playerCount: Number(item.playerCount || 1) === 2 ? 2 : '',
        leftMembers: Number(item.playerCount || 1) === 2
          ? JSON.stringify((Array.isArray(item.leftMembers) ? item.leftMembers : []).map((member) => member?.name).filter(Boolean))
          : '',
        rightMembers: Number(item.playerCount || 1) === 2
          ? JSON.stringify((Array.isArray(item.rightMembers) ? item.rightMembers : []).map((member) => member?.name).filter(Boolean))
          : '',
      })
    } finally {
      state.pendingItemCode = ''
    }
  }

  async function onLoad(options = {}) {
    state.tournamentId = options?.tournamentId || ''
    state.matchId = options?.matchId || ''
    state.divisionId = options?.divisionId || ''
    if (!state.matchId) {
      state.loading = false
      state.error = '缺少比赛ID'
      uni.showToast({ title: '缺少比赛ID', icon: 'none' })
      return
    }
    if (!(await guardProfileBeforeAction('请先完善个人资料，再进入团体赛操作'))) {
      navigateBackOrHome()
      return
    }

    const allowed = await requireMatchOperator(state.matchId)
    if (!allowed) {
      setTimeout(() => navigateBackOrHome(), 1500)
      return
    }
    // 首抢失败（拒绝遮罩）不加载任何数据；重试成功由 onRetrySuccess 重新拉取
    if (!(await setupMatchLock())) return
    fetchDetail()
  }

  async function onShow() {
    // 遮罩期间不自动重抢：重新取锁必须由遮罩按钮走「顶替确认」链路
    if (state.loadedOnce && !lockGuard.maskMode.value) {
      if (!stopHeartbeat) {
        const acquired = await setupMatchLock()
        if (!acquired) return
      }
      fetchDetail()
    }
  }

  function onBackPress() {
    return goBack()
  }

  function onUnload() {
    stopMatchLockHeartbeat()
    lockGuard.stop()
    void releaseMatchLock(state.matchId, state.sessionLockToken)
  }

  return {
    state,
    actions: {
      fetchDetail,
      retry: fetchDetail,
      startItem,
      itemReady,
      settleTeamMatch,
      acceptEarlySettlement,
      declineEarlySettlement,
      acknowledgeResume,
      editLineup,
      openTeamRecord,
      returnToTournamentSchedule,
      goBack,
      retryLock: lockGuard.retry,
      backFromLock: lockGuard.back,
      onUnload,
    },
    onLoad,
    onShow,
    onBackPress,
  }
}
