/**
 * 团体接力记分（pages/tournament/team-relay）无头控制器。
 *
 * 保留：路由参数、名单/目标分加载、比分状态机（加分/撤销/换段/换边）、
 * 事件上云管道与恢复仲裁、本地缓存、执裁锁与会话、结算提交、名单/战报跳转、
 * 续裁提示与「开局是否换边」「段末是否换边」的用户决策语义状态。
 * 不保留：记分板布局/样式、遮罩卡片、结算卡、比分语音开关按钮等纯展示内容。
 */
import { computed, reactive, ref } from 'vue'
import { guardProfileBeforeAction } from '@/store/auth'
import { navigateBackOrHome } from '@/utils/back-navigation'
import { request } from '@/utils/request'
import { useScoreAnnouncer } from '@/composables/useScoreAnnouncer'
import { requireMatchOperator } from '@/utils/match-guard'
import { resolveSettlementWinnerSide } from '@/utils/settlement-winner'
import {
  acquireMatchLockWithRetry,
  clearMatchLockToken,
  createMatchLockToken,
  loadMatchLockToken,
  matchLockHeader,
  releaseMatchLock,
  saveMatchLockToken,
  startMatchLockHeartbeat,
} from '@/utils/match-lock'
import { createMatchEventPipeline } from '@/pages/scoreboard/match-events'
import {
  RELAY_ACTION_EVENT_MAP,
  RELAY_HISTORY_ACTIONS,
  buildRelayRecoveredState,
  decideRelayEntrySource,
} from '@/pages/tournament/relay-recovery'
import { useLockGuard } from '@/composables/use-lock-guard'

export function useTournamentTeamRelayController() {
  // 事件管道要求 Vue ref（读取 .value），故三水位保留独立 ref 并同时暴露到 state
  const matchEvents = ref([])
  const nextEventSeq = ref(1)
  const lastSyncedEventSeq = ref(0)
  const {
    isMuted: isScoreMuted,
    toggleMuted: toggleScoreMuted,
    announceScore,
    destroyScoreAnnouncer,
  } = useScoreAnnouncer()

  const state = reactive({
    tournamentId: '',
    matchId: '',
    divisionId: '',
    detail: { leftTeam: {}, rightTeam: {}, items: [] },
    loading: true,
    error: '',
    loadedOnce: false,
    leftScore: 0,
    rightScore: 0,
    historyStack: [],
    segmentScores: [],
    segmentSwitchPending: false,
    sidesSwapped: false,
    lastScoredSide: '',
    syncing: false,
    synced: false,
    initialSidePromptHandled: false,
    sessionLockToken: '',
    sameSession: false,
    /** '' | 'confirm-initial-side' | 'confirm-resume' */
    pendingDecision: '',
    readOnly: false,
    readOnlyReason: '',
    resumeNoticeAcknowledged: false,
    matchEvents,
    nextEventSeq,
    lastSyncedEventSeq,
    scoreMuted: isScoreMuted,
    lock: null,
  })

  state.items = computed(() => (
    Array.isArray(state.detail.items)
      ? [...state.detail.items].sort((a, b) => Number(a.displayOrder || 0) - Number(b.displayOrder || 0))
      : []
  ))
  state.baseScore = computed(() => Number(state.detail.relayBaseScore || 10))
  state.targetScore = computed(
    () => Number(state.detail.relayTargetScore || state.baseScore * state.items.length),
  )
  state.matchEnded = computed(() => (
    Number(state.detail.matchStatus || 0) === 2
    || (state.targetScore > 0 && (state.leftScore >= state.targetScore || state.rightScore >= state.targetScore))
  ))
  state.scoreLocked = computed(() => (
    state.matchEnded
    || state.syncing
    || state.synced
    || state.segmentSwitchPending
    || state.pendingDecision === 'confirm-initial-side'
    || state.pendingDecision === 'confirm-resume'
  ))
  state.scoreStarted = computed(
    () => state.leftScore > 0 || state.rightScore > 0 || state.segmentScores.length > 0,
  )
  state.currentSegmentIndex = computed(() => {
    if (!state.items.length) return 0
    return Math.min(state.segmentScores.length, state.items.length - 1)
  })
  state.currentSegmentNo = computed(() => state.currentSegmentIndex + 1)
  state.currentSegmentTarget = computed(
    () => Math.min(state.baseScore * state.currentSegmentNo, state.targetScore),
  )
  state.currentItem = computed(() => state.items[state.currentSegmentIndex] || {})
  state.visualLeftSide = computed(() => (state.sidesSwapped ? 'right' : 'left'))
  state.visualRightSide = computed(() => (state.sidesSwapped ? 'left' : 'right'))
  state.settlementWinnerSide = computed(() => resolveSettlementWinnerSide({
    leftGameWins: state.leftScore,
    rightGameWins: state.rightScore,
  }))

  function originalSideOfVisual(visualSide) {
    return visualSide === 'left' ? state.visualLeftSide : state.visualRightSide
  }

  function teamName(side) {
    const team = side === 'left' ? state.detail?.leftTeam : state.detail?.rightTeam
    return team?.name || ''
  }

  function storageKey() {
    return state.matchId
      ? 'team_relay_scoreboard_state_' + state.matchId
      : 'team_relay_scoreboard_state'
  }

  function buildScoreState() {
    return {
      leftScore: state.leftScore,
      rightScore: state.rightScore,
      segmentScores: state.segmentScores.map((item) => ({ ...item })),
      segmentSwitchPending: state.segmentSwitchPending,
      sidesSwapped: state.sidesSwapped,
      lastScoredSide: state.lastScoredSide,
    }
  }

  /**
   * 动作前/后的全量比分快照 → 事件 runtime / prevRuntime（原始坐标）。
   * currentGameNo 承载段号（管道写事件 gameNo 用）；serveSide 借用最近得分方
   * （接力赛无发球权，后端 serveSide 仅接受 left/right）；matchEnded 触发管道立即冲刷。
   */
  function buildEventRuntime(pointSegmentNo) {
    // 段截止那一分先记段比分再构造 runtime，此时 currentSegmentNo 已前移，
    // 须用加分前捕获的段号标注 gameNo
    const segmentNo = Number(pointSegmentNo) > 0 ? Number(pointSegmentNo) : state.currentSegmentNo
    return {
      ...buildScoreState(),
      currentSegmentNo: segmentNo,
      currentGameNo: segmentNo,
      serveSide: state.lastScoredSide === 'right' ? 'right' : 'left',
      matchEnded: state.matchEnded,
    }
  }

  function buildSnapshot() {
    return {
      ...buildScoreState(),
      currentSegmentNo: state.currentSegmentNo,
      historyStack: state.historyStack.map((item) => ({
        ...item,
        segmentScores: Array.isArray(item.segmentScores)
          ? item.segmentScores.map((score) => ({ ...score }))
          : [],
      })),
      synced: state.synced,
      matchEvents: matchEvents.value,
      nextEventSeq: nextEventSeq.value,
      lastSyncedEventSeq: lastSyncedEventSeq.value,
    }
  }

  function applyScoreState(snapshot) {
    state.leftScore = Number(snapshot?.leftScore || 0)
    state.rightScore = Number(snapshot?.rightScore || 0)
    state.segmentScores = Array.isArray(snapshot?.segmentScores)
      ? snapshot.segmentScores.map((item) => ({ ...item }))
      : []
    state.segmentSwitchPending = !!snapshot?.segmentSwitchPending
    state.sidesSwapped = !!snapshot?.sidesSwapped
    state.lastScoredSide = snapshot?.lastScoredSide || ''
  }

  function applySnapshot(snapshot) {
    applyScoreState(snapshot)
    state.historyStack = Array.isArray(snapshot?.historyStack)
      ? snapshot.historyStack.map((item) => ({
          ...item,
          segmentScores: Array.isArray(item.segmentScores)
            ? item.segmentScores.map((score) => ({ ...score }))
            : [],
        }))
      : []
    state.synced = !!snapshot?.synced
    // 本地缓存同时恢复管道水位与未同步事件（进程被杀后重进的续裁数据源）
    matchEvents.value = Array.isArray(snapshot?.matchEvents) ? snapshot.matchEvents : []
    nextEventSeq.value = Number(snapshot?.nextEventSeq || 1)
    lastSyncedEventSeq.value = Number(snapshot?.lastSyncedEventSeq || 0)
  }

  function saveStateToStorage() {
    try {
      uni.setStorageSync(storageKey(), buildSnapshot())
    } catch (error) {
      console.error('save relay cache failed', error)
    }
  }

  function clearStateFromStorage() {
    try {
      uni.removeStorageSync(storageKey())
    } catch (error) {
      console.error('clear relay cache failed', error)
    }
  }

  function restoreStateFromStorage() {
    try {
      const cache = uni.getStorageSync(storageKey())
      if (!cache || typeof cache !== 'object') return
      applySnapshot(cache)
    } catch (error) {
      console.error('restore relay cache failed', error)
    }
  }

  async function fetchMatchRecord() {
    if (!state.matchId) return null
    try {
      return await request('/api/v1/matches/' + state.matchId + '/record', {
        method: 'GET',
        silent: true,
      })
    } catch (_) {
      // 记录接口失败不阻断进入：仲裁按 record=null 处理，绝不产生写动作
      return null
    }
  }

  function readStateCache() {
    try {
      const cache = uni.getStorageSync(storageKey())
      return cache && typeof cache === 'object' ? cache : null
    } catch (_) {
      return null
    }
  }

  function applySettledRecord(record) {
    const match = String(record?.scoreDisplay || '').match(/^(\d+):(\d+)$/)
    if (match) {
      state.leftScore = Number(match[1] || 0)
      state.rightScore = Number(match[2] || 0)
    }
    state.synced = true
  }

  function applyRelayRecoveredState(recovered) {
    applyScoreState(recovered.snapshot)
    // rebuildHistoryStack 返回各撤销动作的 prevRuntime，与本地栈元素同构，可直接继续撤销
    state.historyStack = Array.isArray(recovered.historyStack)
      ? recovered.historyStack.map((item) => ({ ...item }))
      : []
  }

  /**
   * 进入比赛的数据源仲裁与恢复（「局」换「段」）：
   * - settled：已结算 → 记录比分 + 同步态，清本地，不再重开；
   * - restarted：服务端事件被清（restart 重开）→ 丢弃本地旧一局缓存，从 0:0 开始；
   * - server：服务端事件重放（换设备 / 顶锁 / 本地落后）；
   * - local：sameSession 且本地水位不落后 → 本地续裁（含未同步事件）；
   * - fresh：全新开始（刻意不写 init 基线，首个真实动作自带全量快照）。
   */
  async function loadMatchState() {
    const record = await fetchMatchRecord()
    // W2：record 拉取失败（离线）的会话中，服务端状态未知——冲刷 pending 前管道会先探测
    eventPipeline.setServerStateConfirmed(record != null)
    let cached = readStateCache()
    const source = decideRelayEntrySource({
      record,
      cached,
      sameSession: state.sameSession === true,
    })

    if (source === 'settled') {
      clearStateFromStorage()
      eventPipeline.reset()
      if (record) applySettledRecord(record)
      return
    }

    if (source === 'restarted') {
      clearStateFromStorage()
      eventPipeline.reset()
      cached = null
    }

    if (source === 'server' && record) {
      const recovered = buildRelayRecoveredState(record)
      if (recovered) {
        applyRelayRecoveredState(recovered)
        eventPipeline.restore({
          events: recovered.events,
          nextEventSeq: recovered.nextEventSeq,
          lastSyncedEventSeq: recovered.lastSyncedEventSeq,
        })
      }
    } else if (source === 'local' && cached) {
      restoreStateFromStorage()
      eventPipeline.restore({
        events: matchEvents.value,
        nextEventSeq: nextEventSeq.value,
        lastSyncedEventSeq: lastSyncedEventSeq.value,
      })
    }

    if (source !== 'settled' && eventPipeline.hasPendingEvents()) {
      // 恢复出的未同步事件（如退出时防抖窗口内未上云的）尽快续传
      eventPipeline.scheduleFlush(500)
    }
  }

  let stopHeartbeat = null

  function stopMatchLockHeartbeat() {
    if (!stopHeartbeat) return
    stopHeartbeat()
    stopHeartbeat = null
  }

  function enterReadOnly(reason = '执裁权已丢失') {
    stopMatchLockHeartbeat()
    // 锁被接管/超时：停发事件（清防抖与重试定时器）
    eventPipeline.stop()
    if (state.readOnly) return
    state.readOnly = true
    state.readOnlyReason = reason
    void lockGuard.showLost()
  }

  function hasSavedProgress(data) {
    if (Number(data?.matchStatus || 0) === 2 || Number(data?.matchStatus || 0) === 3) return false
    const items = Array.isArray(data?.items) ? data.items : []
    return items.some((item) => {
      const leftMembers = Array.isArray(item?.leftMembers) ? item.leftMembers : []
      const rightMembers = Array.isArray(item?.rightMembers) ? item.rightMembers : []
      return Number(item?.status || 0) > 0
        || !!item?.childMatchId
        || !!item?.winnerSide
        || leftMembers.length > 0
        || rightMembers.length > 0
    })
  }

  // 抢锁成功后的会话副作用（进入成功与遮罩重试成功共用）
  function beginLockSession(result) {
    if (result?.kicked === true) {
      uni.showToast({ title: '已在其他设备打开该比赛，本设备已接管执裁', icon: 'none', duration: 2500 })
    }
    state.sameSession = result?.sameSession === true
    state.readOnly = false
    state.readOnlyReason = ''
    stopMatchLockHeartbeat()
    saveMatchLockToken(state.matchId, state.sessionLockToken)
    stopHeartbeat = startMatchLockHeartbeat(state.matchId, state.sessionLockToken, () => {
      enterReadOnly()
    })
  }

  async function setupMatchLock() {
    // 锁 token 持久化：同一设备重进可被判为 sameSession，从而允许本地续裁优先于服务端重放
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
      lockGuard.showDenied()
      return false
    } catch (_) {
      lockGuard.showDenied('暂时无法取得执裁权，请稍后再试')
      return false
    }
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

  // 「事件上云」管道：800ms 防抖批量上云 / 失败指数退避重试 / 409 按服务端水位重排。
  const eventPipeline = createMatchEventPipeline({
    events: matchEvents,
    nextEventSeq,
    lastSyncedEventSeq,
    getMatchId: () => state.matchId,
    isReadOnly: () => state.readOnly,
    request,
    requestOptions: (extra) => matchLockRequestOptions(extra),
    persist: () => saveStateToStorage(),
    actionEventMap: RELAY_ACTION_EVENT_MAP,
    historyActions: RELAY_HISTORY_ACTIONS,
    // W2：离线会话中比赛被管理端 restart 清空 → 冲刷前探测发现后丢弃本地旧一局，防复活旧比分
    onServerEventsCleared: () => {
      clearStateFromStorage()
      applyScoreState({})
      state.historyStack = []
      state.synced = false
      eventPipeline.reset()
      uni.showToast({ title: '比赛已被重开，本地进度已清零', icon: 'none' })
    },
  })

  // 执裁锁遮罩守卫：锁不可得/中途丢失 → 无锁不可写，重试走顶替确认链路
  const lockGuard = useLockGuard({
    getMatchId: () => state.matchId,
    getLockToken: () => state.sessionLockToken,
    acquire: () => acquireMatchLockWithRetry(state.matchId, state.sessionLockToken),
    onRetrySuccess: async (result) => {
      // 重抢成功必须全量恢复：绝不能带着遮罩期间的旧内存状态续写
      beginLockSession(result)
      await loadMatchState()
      fetchDetail()
    },
    onBack: () => goBack(),
    buildScore: () => ({
      leftName: teamName('left'),
      rightName: teamName('right'),
      leftScore: state.leftScore,
      rightScore: state.rightScore,
    }),
  })
  state.lock = {
    mode: lockGuard.maskMode,
    title: lockGuard.maskTitle,
    message: lockGuard.maskMessage,
    score: lockGuard.maskScore,
    retryDisabled: lockGuard.retryDisabled,
    retrying: lockGuard.retrying,
  }

  function lineupComplete() {
    return (
      state.items.length > 0
      && state.items.every((item) => (
        Array.isArray(item.leftMembers) && item.leftMembers.length === 2
        && Array.isArray(item.rightMembers) && item.rightMembers.length === 2
      ))
    )
  }

  function applySavedScore() {
    const text = state.detail?.scoreDisplay || ''
    const match = text.match(/^(\d+):(\d+)$/)
    if (!match) return
    state.leftScore = Number(match[1] || 0)
    state.rightScore = Number(match[2] || 0)
  }

  async function fetchDetail() {
    if (!state.matchId) return
    state.loading = !state.loadedOnce
    state.error = ''
    try {
      const data = await request(
        '/api/v1/matches/' + state.matchId + '/team-lineup',
        { method: 'GET' },
      )
      state.detail = data || { leftTeam: {}, rightTeam: {}, items: [] }
      if (Number(state.detail.matchStatus || 0) === 2) {
        state.synced = true
        applySavedScore()
        clearStateFromStorage()
        eventPipeline.reset() // 已结算不再发事件（兜底 /record 失败走了本地的竞态）
      }
      state.loadedOnce = true
      if (!state.readOnly && !state.resumeNoticeAcknowledged && hasSavedProgress(state.detail)) {
        state.resumeNoticeAcknowledged = true
        state.pendingDecision = 'confirm-resume'
      }
      if (!lineupComplete()) {
        uni.showToast({ title: '请先完成顺序名单', icon: 'none' })
      } else {
        promptInitialSideSwap()
      }
    } catch (error) {
      state.error = error?.message || '接力赛加载失败'
    } finally {
      state.loading = false
    }
  }

  function promptInitialSideSwap() {
    if (
      state.initialSidePromptHandled
      || state.scoreStarted
      || state.matchEnded
      || state.synced
      || state.pendingDecision
    ) return
    state.initialSidePromptHandled = true
    state.pendingDecision = 'confirm-initial-side'
  }

  function acknowledgeResume() {
    if (state.pendingDecision !== 'confirm-resume') return
    state.pendingDecision = ''
    promptInitialSideSwap()
  }

  function confirmInitialSideSwap(shouldSwap) {
    if (state.readOnly) return
    if (state.pendingDecision !== 'confirm-initial-side') return
    state.pendingDecision = ''
    if (!shouldSwap) return
    const prevRuntime = buildEventRuntime()
    state.sidesSwapped = !state.sidesSwapped
    // 初始换边上云：换设备恢复后 sidesSwapped 镜像不丢（不进撤销栈）
    eventPipeline.appendAction({
      action: 'side_switch',
      runtime: buildEventRuntime(),
      prevRuntime,
    })
    saveStateToStorage()
  }

  function pushHistory() {
    state.historyStack.push(buildScoreState())
  }

  function appendCurrentSegmentScore() {
    const segmentNo = state.currentSegmentNo
    if (state.segmentScores.some((item) => item.segmentNo === segmentNo)) return
    state.segmentScores.push({
      segmentNo,
      leftScore: state.leftScore,
      rightScore: state.rightScore,
    })
  }

  function buildRelaySegmentScores() {
    const scores = state.segmentScores.map((item) => ({ ...item }))
    if (!scores.some((item) => item.segmentNo === state.currentSegmentNo)) {
      scores.push({
        segmentNo: state.currentSegmentNo,
        leftScore: state.leftScore,
        rightScore: state.rightScore,
      })
    }
    return scores.map((item) => {
      const winnerSide = Number(item.leftScore || 0) > Number(item.rightScore || 0) ? 'left' : 'right'
      return {
        gameNo: item.segmentNo,
        leftScore: item.leftScore,
        rightScore: item.rightScore,
        winnerSide,
      }
    })
  }

  function addScore(visualSide) {
    if (state.readOnly) return
    if (state.scoreLocked) return
    if (!lineupComplete()) {
      editLineup()
      return
    }
    const side = originalSideOfVisual(visualSide)
    // 本分所属段号（段截止那一分会先记段比分，currentSegmentNo 随之前移，须提前捕获）
    const pointSegmentNo = state.currentSegmentNo
    const prevRuntime = buildEventRuntime()
    pushHistory()
    if (side === 'left') state.leftScore += 1
    else state.rightScore += 1
    state.lastScoredSide = side

    const myScore = side === 'left' ? state.leftScore : state.rightScore
    const opponentScore = side === 'left' ? state.rightScore : state.leftScore
    const isMatchPoint = myScore < state.targetScore && myScore + 1 >= state.targetScore
    const isGamePoint = !isMatchPoint && myScore < state.currentSegmentTarget && myScore + 1 >= state.currentSegmentTarget
    void announceScore(side, myScore, opponentScore, {
      isGamePoint,
      isMatchPoint,
    })

    if (state.leftScore >= state.targetScore || state.rightScore >= state.targetScore) {
      appendCurrentSegmentScore()
      // 制胜分事件 matchEnded=true → 管道立即冲刷不等防抖，防「最后一分后杀进程丢事件」
      eventPipeline.appendAction({
        action: 'score',
        scoringSide: side,
        runtime: buildEventRuntime(pointSegmentNo),
        prevRuntime,
      })
      saveStateToStorage()
      uni.showToast({ title: '比赛结束', icon: 'success' })
      return
    }

    if (state.leftScore >= state.currentSegmentTarget || state.rightScore >= state.currentSegmentTarget) {
      state.segmentSwitchPending = true
      appendCurrentSegmentScore()
      eventPipeline.appendAction({
        action: 'score',
        scoringSide: side,
        runtime: buildEventRuntime(pointSegmentNo),
        prevRuntime,
      })
      saveStateToStorage()
      return
    }
    eventPipeline.appendAction({
      action: 'score',
      scoringSide: side,
      runtime: buildEventRuntime(pointSegmentNo),
      prevRuntime,
    })
    saveStateToStorage()
  }

  /** 段末用户决策：shouldSwap=true 交换场地，false 保持不换。 */
  function advanceSegment(shouldSwap = true) {
    if (state.readOnly) return
    if (
      !state.segmentSwitchPending
      || state.matchEnded
      || state.pendingDecision === 'confirm-resume'
      || !state.items.length // detail（名单/目标分）未返回时不推进，防段号失真
    ) return

    const prevRuntime = buildEventRuntime()
    state.segmentSwitchPending = false
    if (shouldSwap) {
      state.sidesSwapped = !state.sidesSwapped
    }
    // 段推进不进撤销栈：换边发 side_switch、不换边发 segment_continue
    eventPipeline.appendAction({
      action: shouldSwap ? 'side_switch' : 'segment_continue',
      runtime: buildEventRuntime(),
      prevRuntime,
    })
    saveStateToStorage()
  }

  function undo() {
    if (state.readOnly) return
    if (state.syncing || state.synced || state.pendingDecision === 'confirm-resume') return
    const last = state.historyStack.pop()
    if (!last) return
    applyScoreState(last)
    // 撤销只追加 undo 快照事件（revertToSeq 由管道按撤销栈水位计算），不重写历史
    eventPipeline.appendAction({
      action: 'undo',
      runtime: buildEventRuntime(),
    })
    saveStateToStorage()
  }

  async function syncResult() {
    if (state.readOnly) {
      uni.showToast({ title: '执裁权已丢失，不能结算比赛', icon: 'none' })
      return
    }
    if (state.syncing || state.synced || state.segmentSwitchPending || state.pendingDecision === 'confirm-resume') return
    const winnerSide = state.leftScore > state.rightScore
      ? 'left'
      : state.rightScore > state.leftScore
        ? 'right'
        : ''
    if (!winnerSide) {
      uni.showToast({ title: '未分出胜负', icon: 'none' })
      return
    }
    state.syncing = true
    try {
      // 结算前强制冲刷事件：保证 finish 落库前服务端已持有本次执裁的全部事件。
      // 冲刷失败则中止结算，防「比分不在云端先 finish」造成记录页缺事件。
      const eventsFlushed = await eventPipeline.flushPendingEventsImmediately()
      if (!eventsFlushed) {
        uni.showToast({ title: '比分数据同步失败，请检查网络后重试', icon: 'none', duration: 2500 })
        return
      }
      await request('/api/v1/matches/' + state.matchId + '/finish', matchLockRequestOptions({
        method: 'PUT',
        data: {
          winnerSide,
          leftScore: state.leftScore,
          rightScore: state.rightScore,
          leftGameWins: winnerSide === 'left' ? 1 : 0,
          rightGameWins: winnerSide === 'right' ? 1 : 0,
          gameScores: [
            {
              gameNo: 1,
              leftScore: state.leftScore,
              rightScore: state.rightScore,
              winnerSide,
            },
          ],
          relaySegmentScores: buildRelaySegmentScores(),
        },
      }))
      state.synced = true
      stopMatchLockHeartbeat()
      eventPipeline.reset()
      // 结算后清 token，避免同设备重进被判 sameSession 复活已结算缓存
      clearMatchLockToken(state.matchId)
      // 立即交还执裁权，防 redirect 失败/切后台时残锁阻塞其他裁判
      void releaseMatchLock(state.matchId, state.sessionLockToken)
      clearStateFromStorage()
      uni.showToast({ title: '结算成功', icon: 'success' })
      setTimeout(() => {
        openRelayRecord()
      }, 500)
    } finally {
      state.syncing = false
    }
  }

  function openRelayRecord() {
    uni.redirectTo({
      url: '/pages/tournament/relay-record?tournamentId='
        + encodeURIComponent(state.tournamentId)
        + '&matchId=' + encodeURIComponent(state.matchId)
        + (state.divisionId ? '&divisionId=' + encodeURIComponent(state.divisionId) : ''),
    })
  }

  async function editLineup() {
    if (state.readOnly) return
    if (!(await guardProfileBeforeAction('请先完善个人资料，再填写顺序名单'))) return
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

  function goBack() {
    // 不清本地缓存：未同步事件与水位留在缓存里，下次进入由仲裁决定续传或服务端重放
    navigateBackOrHome()
    return true
  }

  function toggleMuted() {
    toggleScoreMuted()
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
    if (!(await guardProfileBeforeAction('请先完善个人资料，再进入接力赛记分'))) {
      navigateBackOrHome()
      return
    }

    const allowed = await requireMatchOperator(state.matchId)
    if (!allowed) {
      clearStateFromStorage()
      setTimeout(() => navigateBackOrHome(), 1500)
      return
    }
    // 首抢失败（拒绝遮罩）不加载任何数据；重试成功由 onRetrySuccess 走完整恢复链
    if (!(await setupMatchLock())) return
    await loadMatchState()
    fetchDetail()
  }

  async function onShow() {
    // 遮罩期间不自动重抢锁：重抢必须由用户显式点「重新获取执裁权」
    if (state.loadedOnce && !state.readOnly && !lockGuard.maskMode.value) {
      if (!stopHeartbeat) {
        const acquired = await setupMatchLock()
        if (acquired) eventPipeline.scheduleFlush(200)
      }
      fetchDetail()
    }
  }

  function onBackPress() {
    return goBack()
  }

  /** 页面卸载前的完整收尾（先冲刷后释锁，再停管道与语音） */
  function onUnload() {
    stopMatchLockHeartbeat()
    lockGuard.stop()
    // 先冲刷后释锁：释锁后 PUT /events 必 403，未同步事件必须赶在释锁前上云。
    // 冲刷失败释锁照发；未同步事件留在缓存由下次进入续传，75s 租约兜底。
    const flushed = eventPipeline.flushPendingEventsImmediately()
    void flushed
      .catch(() => {})
      .finally(() => {
        releaseMatchLock(state.matchId, state.sessionLockToken)
        // 释锁后 in-flight 冲刷若失败会 arm 重试定时器（释锁后每次必 403），
        // 结算后补一次 stop 掐断；数据兜底仍是本地缓存 + 下次续传
        eventPipeline.stop()
      })
    // stop 只清防抖/重试定时器，必须放在冲刷发起之后
    eventPipeline.stop()
    destroyScoreAnnouncer()
  }

  return {
    state,
    actions: {
      fetchDetail,
      retry: fetchDetail,
      addScore,
      advanceSegment,
      undo,
      syncResult,
      acknowledgeResume,
      confirmInitialSideSwap,
      editLineup,
      openRelayRecord,
      toggleMuted,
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
