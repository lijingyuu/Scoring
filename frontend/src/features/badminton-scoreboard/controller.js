import { computed, reactive, ref, watch } from 'vue'
import { guardProfileBeforeAction } from '@/store/auth'
import { navigateBackOrHome } from '@/utils/back-navigation'
import { request as defaultRequest } from '@/utils/request'
import { useScoreAnnouncer } from '@/composables/useScoreAnnouncer'
import { useLockGuard } from '@/composables/use-lock-guard'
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
import { buildIndividualRecordUrl } from '@/pages/tournament/tournament-navigation'
import { useScoreboardState } from '@/pages/scoreboard/use-scoreboard-state'
import { createMatchEventPipeline } from '@/pages/scoreboard/match-events'
import {
  buildRecoveredState,
  decideEntrySource,
  resolveEntryTeamNames,
} from '@/pages/scoreboard/badminton-recovery'
import { parseCourtMembersParam } from '@/pages/scoreboard/court-position'

/**
 * 羽毛球记分板无头控制器（pages/scoreboard/index 的全部页面级业务）
 *
 * 从旧页面 <script setup> 中抽离：路由参数、执裁权锁（获取/心跳/释放/重试/丢失）、
 * 事件上云管道、本地与服务端恢复仲裁、比分状态机对接、自动结算与结算同步、
 * 退赛/换边/撤销/规则/双打站位等业务动作、权限与只读原因。
 *
 * 不持有任何视觉状态：没有弹窗开关、样式、布局测量或展示格式化。需要用户裁决的
 * 环节以语义状态暴露：
 * - pendingDecision：'game-end' | 'final-game-side-switch' | 'court-placement' |
 *   'next-game-court-placement'
 * - pendingConfirmation：'retire' | 'reset'，配 confirmPendingConfirmation()
 *
 * 依赖注入（options）用于无头测试：request、guardProfileBeforeAction、
 * requireMatchOperator、navigateBackOrHome、acquireMatchLockWithRetry、
 * releaseMatchLock、startMatchLockHeartbeat、锁 token 读写、createAnnouncer、
 * createLockGuard、now、autoSettlementDelayMs。
 */
export function useBadmintonScoreboardController(options = {}) {
  const request = typeof options.request === 'function' ? options.request : defaultRequest
  const guardProfile = typeof options.guardProfileBeforeAction === 'function'
    ? options.guardProfileBeforeAction
    : guardProfileBeforeAction
  const requireOperator = typeof options.requireMatchOperator === 'function'
    ? options.requireMatchOperator
    : requireMatchOperator
  const navigateBack = typeof options.navigateBackOrHome === 'function'
    ? options.navigateBackOrHome
    : navigateBackOrHome
  const acquireLock = typeof options.acquireMatchLockWithRetry === 'function'
    ? options.acquireMatchLockWithRetry
    : acquireMatchLockWithRetry
  const releaseLock = typeof options.releaseMatchLock === 'function'
    ? options.releaseMatchLock
    : releaseMatchLock
  const startHeartbeat = typeof options.startMatchLockHeartbeat === 'function'
    ? options.startMatchLockHeartbeat
    : startMatchLockHeartbeat
  const loadLockToken = typeof options.loadMatchLockToken === 'function'
    ? options.loadMatchLockToken
    : loadMatchLockToken
  const saveLockToken = typeof options.saveMatchLockToken === 'function'
    ? options.saveMatchLockToken
    : saveMatchLockToken
  const clearLockToken = typeof options.clearMatchLockToken === 'function'
    ? options.clearMatchLockToken
    : clearMatchLockToken
  const createAnnouncer = typeof options.createAnnouncer === 'function'
    ? options.createAnnouncer
    : useScoreAnnouncer
  const createLockGuard = typeof options.createLockGuard === 'function'
    ? options.createLockGuard
    : useLockGuard
  const now = typeof options.now === 'function' ? options.now : () => Date.now()
  const autoSettlementDelayMs = Number(options.autoSettlementDelayMs ?? 10000)

  // ==== 路由与页面生命周期 ====
  const tournamentId = ref('')
  const divisionId = ref('')
  const pageSource = ref('')
  const routeReady = ref(false)
  let routeOptions = {}

  // ==== 执裁权会话 ====
  const sessionLockToken = ref('')
  const sameSession = ref(false)
  const lockReady = ref(false)
  const entryDenied = ref(false)
  const entryDeniedMessage = ref('')
  const isSyncingSettlement = ref(false)
  let stopHeartbeat = null
  let autoSettlementTimer = null
  let eventPipeline = null

  const {
    isMuted,
    toggleMuted,
    announceScore,
    destroyScoreAnnouncer,
  } = createAnnouncer()

  const scoreboard = useScoreboardState({
    announceScore,
    onMatchEnded: () => scheduleAutoSettlement(),
    onAction: (descriptor) => {
      eventPipeline?.appendAction(descriptor)
    },
  })

  const {
    matchId,
    leftTeam,
    rightTeam,
    leftScore,
    rightScore,
    leftGameWins,
    rightGameWins,
    currentGameNo,
    gameScores,
    serveSide,
    historyStack,
    retiredSide,
    matchEnded,
    matchStartTime,
    matchDuration,
    winnerName,
    sidesSwapped,
    isReadOnly,
    matchRules,
    isLocked,
    rulesLocked,
    hasPointStarted,
    isFinalGameSideSwitchPromptActive,
    isGameEndPromptActive,
    isPromptActive,
    finalGameSideSwitchThreshold,
    canLeaveWithoutResult,
    applyRules,
    addScore,
    switchSides,
    undo,
    handleFinalGameSideSwitch,
    confirmGameEnd,
    resetMatchState,
    clearCache,
    saveStateToStorage,
    restoreStateFromStorage,
    toOriginalSide,
    toOriginalGame,
    matchEvents,
    nextEventSeq,
    lastSyncedEventSeq,
    readStateCache,
    applyRecoveredState,
    courtMode,
    courtPlaced,
    leftCourtMembers,
    rightCourtMembers,
    leftAnchorIndex,
    rightAnchorIndex,
    isDoublesCourt,
    courtPlacementPending,
    nextGameCourtPlacementPending,
    applyCourtContext,
    setupDoublesCourt,
    confirmNextGameCourtPlacement,
    swapCourtPlayers,
    setFirstServeSide,
  } = scoreboard

  eventPipeline = createMatchEventPipeline({
    events: matchEvents,
    nextEventSeq,
    lastSyncedEventSeq,
    getMatchId: () => matchId.value,
    isReadOnly: () => isReadOnly.value,
    request,
    requestOptions: (extra) => matchLockRequestOptions(extra),
    persist: () => saveStateToStorage(),
    // 离线会话中比赛被管理端 restart 清空：丢弃本地旧一局，防复活旧比分
    onServerEventsCleared: () => {
      clearCache()
      resetMatchState()
      eventPipeline.reset()
      notify('比赛已被重开，本地进度已清零')
    },
  })

  // 执裁锁遮罩守卫：锁不可得（denied）/中途丢失（lost）；重试走「探测 → 顶替确认 →
  // 抢锁 → 全量服务端恢复」。maskMode 是语义锁状态，文案即锁定原因。
  const lockGuard = createLockGuard({
    getMatchId: () => matchId.value,
    getLockToken: () => sessionLockToken.value,
    acquire: () => acquireLock(matchId.value, sessionLockToken.value),
    onRetrySuccess: async (result) => {
      beginLockSession(result)
      await loadMatchState(routeOptions)
    },
    onBack: () => leaveDeniedEntry(),
    buildScore: () => ({
      leftName: leftTeam.value,
      rightName: rightTeam.value,
      leftScore: leftScore.value,
      rightScore: rightScore.value,
    }),
  })

  function notify(message) {
    try {
      uni.showToast({ title: message, icon: 'none' })
    } catch (_) {
      // noop
    }
  }

  function notifyLong(message, duration = 2500) {
    try {
      uni.showToast({ title: message, icon: 'none', duration })
    } catch (_) {
      // noop
    }
  }

  // ==== 语义状态：权限 / 只读 ====
  const lockStatus = computed(() => {
    if (lockGuard.maskMode.value) return lockGuard.maskMode.value
    return lockReady.value ? 'granted' : 'pending'
  })
  const lockReason = computed(() => lockGuard.maskMessage.value || entryDeniedMessage.value || '')
  const readOnlyReason = computed(() => {
    if (isReadOnly.value) return lockReason.value || '执裁权已丢失'
    return ''
  })
  const canJudge = computed(() => lockStatus.value === 'granted'
    && !isReadOnly.value
    && !isLocked.value
    && !isPromptActive.value)

  // ==== 语义状态：需要用户裁决的环节 ====
  const pendingConfirmation = ref('')
  const pendingRetireSide = ref('')

  const pendingDecision = computed(() => {
    if (isGameEndPromptActive.value) return 'game-end'
    if (isFinalGameSideSwitchPromptActive.value) return 'final-game-side-switch'
    if (nextGameCourtPlacementPending.value) return 'next-game-court-placement'
    if (courtPlacementPending.value) return 'court-placement'
    return ''
  })

  // ==== 结算摘要（胜方判定为业务规则） ====
  const settlement = computed(() => {
    const winnerSide = resolveSettlementWinnerSide({
      retiredSide: retiredSide.value,
      leftGameWins: leftGameWins.value,
      rightGameWins: rightGameWins.value,
    })
    return {
      winnerSide,
      winnerTeamName: winnerSide === 'right' ? rightTeam.value : leftTeam.value,
      loserTeamName: winnerSide === 'right' ? leftTeam.value : rightTeam.value,
      leftGameWins: leftGameWins.value,
      rightGameWins: rightGameWins.value,
      retiredSide: retiredSide.value,
      matchDuration: matchDuration.value,
      reason: retiredSide.value ? 'retire' : matchEnded.value ? 'finished' : '',
      canSync: !!matchId.value && !isReadOnly.value && !!winnerSide,
    }
  })

  // ==== 临场规则表单（语义草稿，无弹窗开关） ====
  const rulesDraft = reactive({
    bestOf: 3,
    gamesToWin: 2,
    pointsToWin: 21,
    enableDeuce: true,
    capPoint: 30,
  })
  const rulesLockReason = computed(() => (
    rulesLocked.value ? '比赛已开始，不能临场修改规则' : ''
  ))

  function resetRulesDraft() {
    rulesDraft.bestOf = matchRules.value.bestOf
    rulesDraft.gamesToWin = matchRules.value.gamesToWin
    rulesDraft.pointsToWin = matchRules.value.pointsToWin
    rulesDraft.enableDeuce = matchRules.value.enableDeuce
    rulesDraft.capPoint = matchRules.value.capPoint
    return { ...rulesDraft }
  }

  function setRulesBestOf(bestOf) {
    const value = [1, 3, 5].includes(Number(bestOf)) ? Number(bestOf) : 3
    rulesDraft.bestOf = value
    rulesDraft.gamesToWin = Math.floor(value / 2) + 1
  }

  function setRulesPoints(value) {
    rulesDraft.pointsToWin = Math.max(1, Math.min(99, Number(value) || 1))
    if (rulesDraft.enableDeuce && rulesDraft.capPoint <= rulesDraft.pointsToWin) {
      rulesDraft.capPoint = Math.min(99, rulesDraft.pointsToWin + 1)
    }
  }

  function setRulesCap(value) {
    const fallback = rulesDraft.enableDeuce ? rulesDraft.pointsToWin + 1 : rulesDraft.pointsToWin
    const minCapPoint = rulesDraft.enableDeuce ? rulesDraft.pointsToWin + 1 : 1
    rulesDraft.capPoint = Math.max(minCapPoint, Math.min(99, Number(value) || fallback))
  }

  function setRulesEnableDeuce(enabled) {
    rulesDraft.enableDeuce = !!enabled
  }

  /**
   * 保存临场规则。比赛已开始（rulesLocked）或只读时拒绝，返回 { ok, reason }。
   */
  function saveRules(draft = rulesDraft) {
    if (isReadOnly.value) return { ok: false, reason: readOnlyReason.value || '执裁权已丢失' }
    if (rulesLocked.value) return { ok: false, reason: rulesLockReason.value }
    applyRules({
      bestOf: draft.bestOf,
      gamesToWin: draft.gamesToWin,
      pointsToWin: draft.pointsToWin,
      enableDeuce: draft.enableDeuce,
      capPoint: draft.capPoint,
    })
    // 规则只允许在首分前修改，此时不可能存在局末/决胜局换边待裁决态，
    // 故无需（也无导出可）重置这两类提示位。
    saveStateToStorage()
    return { ok: true, reason: '' }
  }

  // ==== 双打开局 / 局间站位草稿（语义输入，无面板开关） ====
  const courtPlacementDraft = reactive({
    serveSide: '',
    leftAnchor: 0,
    rightAnchor: 0,
    courtSwapped: false,
  })

  watch(nextGameCourtPlacementPending, (pending) => {
    if (!pending) return
    courtPlacementDraft.serveSide = serveSide.value
    courtPlacementDraft.leftAnchor = leftAnchorIndex.value
    courtPlacementDraft.rightAnchor = rightAnchorIndex.value
    courtPlacementDraft.courtSwapped = false
  })

  const canConfirmCourtPlacement = computed(() => (
    nextGameCourtPlacementPending.value || courtPlacementDraft.serveSide !== ''
  ))
  const canSwapCourt = computed(() => isDoublesCourt.value
    && courtPlaced.value
    && !isLocked.value
    && !isPromptActive.value
    && !isReadOnly.value)

  function setPlacementServeSide(side) {
    if (side !== 'left' && side !== 'right') return false
    courtPlacementDraft.serveSide = side
    return true
  }

  function togglePlacementAnchor(side) {
    if (side === 'left') {
      courtPlacementDraft.leftAnchor = 1 - courtPlacementDraft.leftAnchor
      return true
    }
    if (side === 'right') {
      courtPlacementDraft.rightAnchor = 1 - courtPlacementDraft.rightAnchor
      return true
    }
    return false
  }

  // 交换场地：两队连锚点带发球权整体对调（显示坐标翻转，确认时落 swapSides）
  function swapPlacementCourt() {
    courtPlacementDraft.courtSwapped = !courtPlacementDraft.courtSwapped
    const anchor = courtPlacementDraft.leftAnchor
    courtPlacementDraft.leftAnchor = courtPlacementDraft.rightAnchor
    courtPlacementDraft.rightAnchor = anchor
    courtPlacementDraft.serveSide = courtPlacementDraft.serveSide === 'left' ? 'right'
      : courtPlacementDraft.serveSide === 'right' ? 'left' : ''
    return courtPlacementDraft.courtSwapped
  }

  function confirmCourtPlacement() {
    if (!courtPlacementDraft.serveSide) {
      return { ok: false, reason: '请先选择先发球方' }
    }
    const ok = setupDoublesCourt({
      serveSide: courtPlacementDraft.serveSide,
      leftAnchor: courtPlacementDraft.leftAnchor,
      rightAnchor: courtPlacementDraft.rightAnchor,
      swapSides: courtPlacementDraft.courtSwapped,
    })
    return { ok, reason: ok ? '' : '站位确认失败，请重试' }
  }

  function confirmNextGamePlacement() {
    const ok = confirmNextGameCourtPlacement({
      leftAnchor: courtPlacementDraft.leftAnchor,
      rightAnchor: courtPlacementDraft.rightAnchor,
      swapSides: courtPlacementDraft.courtSwapped,
    })
    return { ok, reason: ok ? '' : '站位确认失败，请重试' }
  }

  /** 按当前决策环节分派：首局=开局录入；第 N≥2 局=站位重选。 */
  function confirmPlacement() {
    const result = nextGameCourtPlacementPending.value
      ? confirmNextGamePlacement()
      : confirmCourtPlacement()
    if (!result.ok && result.reason) notify(result.reason)
    return result
  }

  /**
   * 单打挑边：仅第一局第一分前可改（规则上先发球方由挑边决定）。
   */
  function pickFirstServe(side) {
    if (side === serveSide.value) return false
    return setFirstServeSide(side)
  }

  /** 站位纠错（Law 12）与局间重排（Law 11.6）。 */
  function swapSideCourtPlayers(side) {
    return swapCourtPlayers(side)
  }

  // ==== 比分动作 ====
  function scorePoint(side) {
    return addScore(side)
  }

  function undoScores() {
    return undo()
  }

  function switchMatchSides() {
    return switchSides()
  }

  function resolveFinalGameSideSwitch(shouldSwitch) {
    return handleFinalGameSideSwitch(!!shouldSwitch)
  }

  function resolveGameEnd() {
    return confirmGameEnd()
  }

  // ==== 破坏性动作：语义确认 ====
  function requestRetire(side) {
    if (side !== 'left' && side !== 'right') return false
    if (isReadOnly.value || isLocked.value || isPromptActive.value) return false
    pendingConfirmation.value = 'retire'
    pendingRetireSide.value = side
    return true
  }

  function requestReset() {
    if (isReadOnly.value) return false
    pendingConfirmation.value = 'reset'
    pendingRetireSide.value = ''
    return true
  }

  function cancelPendingConfirmation() {
    if (!pendingConfirmation.value) return false
    pendingConfirmation.value = ''
    pendingRetireSide.value = ''
    return true
  }

  function confirmPendingConfirmation() {
    if (pendingConfirmation.value === 'retire') {
      const side = pendingRetireSide.value
      pendingConfirmation.value = ''
      pendingRetireSide.value = ''
      return side === 'left' || side === 'right' ? scoreboard.retire(side) : false
    }
    if (pendingConfirmation.value === 'reset') {
      pendingConfirmation.value = ''
      clearAutoSettlementTimer()
      resetMatchState()
      return true
    }
    if (pendingConfirmation.value === 'leave') {
      pendingConfirmation.value = ''
      pendingRetireSide.value = ''
      navigateBackOrHome()
      return true
    }
    return false
  }

  // ==== 执裁权锁 ====
  function clearAutoSettlementTimer() {
    if (!autoSettlementTimer) return
    clearTimeout(autoSettlementTimer)
    autoSettlementTimer = null
  }

  function scheduleAutoSettlement() {
    clearAutoSettlementTimer()
    if (!matchId.value || !isLocked.value || isReadOnly.value) return
    autoSettlementTimer = setTimeout(() => {
      autoSettlementTimer = null
      void syncAndBack()
    }, autoSettlementDelayMs)
  }

  function stopMatchLockHeartbeat() {
    if (!stopHeartbeat) return
    stopHeartbeat()
    stopHeartbeat = null
  }

  function enterReadOnly() {
    stopMatchLockHeartbeat()
    eventPipeline?.stop()
    if (isReadOnly.value) return
    isReadOnly.value = true
    clearAutoSettlementTimer()
    void lockGuard.showLost()
  }

  /** 首次抢锁失败：拒绝进入（不加载比分数据）。 */
  function denyMatchEntry(message) {
    stopMatchLockHeartbeat()
    isReadOnly.value = true
    entryDenied.value = true
    entryDeniedMessage.value = message
    lockReady.value = false
    clearAutoSettlementTimer()
    eventPipeline?.stop()
    lockGuard.showDenied(message)
  }

  // 抢锁成功后的会话副作用（首次抢锁与遮罩重试共用）
  function beginLockSession(result) {
    sameSession.value = result?.sameSession === true
    if (result?.kicked === true) {
      notifyLong('已在其他设备打开该比赛，本设备已接管执裁')
    }
    isReadOnly.value = false
    entryDenied.value = false
    entryDeniedMessage.value = ''
    lockReady.value = true
    saveLockToken(matchId.value, sessionLockToken.value)
    stopMatchLockHeartbeat()
    stopHeartbeat = startHeartbeat(matchId.value, sessionLockToken.value, () => {
      enterReadOnly()
    })
  }

  async function setupMatchLock() {
    if (!matchId.value) return true
    // token 持久化：同一设备重进可被判为 sameSession，本地续裁优先于服务端重放
    sessionLockToken.value = loadLockToken(matchId.value) || createMatchLockToken()
    entryDenied.value = false
    entryDeniedMessage.value = ''
    try {
      const result = await lockGuard.acquireGuarded(
        () => acquireLock(matchId.value, sessionLockToken.value),
      )
      if (result?.canceled === true) {
        denyMatchEntry('已取消顶替，当前账号另一台设备正在执裁')
        return false
      }
      if (result?.success === true) {
        beginLockSession(result)
        return true
      }
      denyMatchEntry('当前比赛正由其他设备执裁，请稍后再试。')
      return false
    } catch (_) {
      denyMatchEntry('暂时无法取得执裁权，请稍后再试。')
      return false
    }
  }

  function leaveDeniedEntry() {
    navigateBack()
  }

  function matchLockRequestOptions(extra = {}) {
    return {
      ...extra,
      header: {
        ...(extra.header || {}),
        ...matchLockHeader(sessionLockToken.value),
      },
    }
  }

  const retryLock = () => lockGuard.retry()
  const backFromLock = () => lockGuard.back()

  // ==== 进入恢复仲裁 ====
  async function fetchMatchRecord() {
    if (!matchId.value) return null
    try {
      return await request('/api/v1/matches/' + matchId.value + '/record', { method: 'GET', silent: true })
    } catch (_) {
      // 记录接口失败不阻断执裁：退回本地缓存/空局面，事件仍会继续尝试上云
      return null
    }
  }

  /**
   * 进入比赛的数据源仲裁（见 badminton-recovery）：
   * - 服务端无事件 → 本地优先（部署过渡保护）；
   * - 已结算 → 引导战报页，不再重开；
   * - sameSession 且本地已同步水位不低于服务端 → 本地续裁；
   * - 其余（换设备 / 顶锁 / 锁过期 / 本地落后）→ 服务端事件重放。
   */
  async function loadMatchState(options = {}) {
    const record = await fetchMatchRecord()
    // record 拉取失败的会话中服务端状态未知——冲刷前管道会先探测
    eventPipeline.setServerStateConfirmed(record != null)
    let cached = readStateCache()
    const source = decideEntrySource({ record, cached, sameSession: sameSession.value === true })

    applyRules({
      bestOf: Number(options?.bestOf || 3),
      gamesToWin: Number(options?.gamesToWin || 2),
      pointsToWin: Number(options?.pointsToWin || 21),
      enableDeuce: options?.enableDeuce == null ? true : options.enableDeuce !== '0',
      capPoint: Number(options?.capPoint || 30),
    })

    if (source === 'settled') {
      clearCache()
      eventPipeline.reset()
      notify('该场比赛已结算')
      setTimeout(() => leaveToRecord(), 800)
      return source
    }

    if (source === 'restarted') {
      // 该场已被 restart 重开：云端事件被清，本地缓存属于旧的一局，整体丢弃
      clearCache()
      eventPipeline.reset()
      cached = null
    }

    if (source === 'server') {
      const recovered = buildRecoveredState(record)
      if (recovered) {
        applyRecoveredState(recovered)
        eventPipeline.restore({
          events: recovered.events,
          nextEventSeq: recovered.nextEventSeq,
          lastSyncedEventSeq: recovered.lastSyncedEventSeq,
        })
      }
    } else if (source === 'local' && restoreStateFromStorage()) {
      eventPipeline.restore({
        events: matchEvents.value,
        nextEventSeq: nextEventSeq.value,
        lastSyncedEventSeq: lastSyncedEventSeq.value,
      })
    } else {
      // fresh / restarted：路由队名无条件生效并先于落缓存（队名 ref 初始值是真值，
      // 不能用 !leftTeam 守卫）
      const names = resolveEntryTeamNames(
        { leftTeam: leftTeam.value, rightTeam: rightTeam.value },
        options || {},
        { fresh: true },
      )
      leftTeam.value = names.leftTeam
      rightTeam.value = names.rightTeam
      matchStartTime.value = now()
      saveStateToStorage()
    }

    if (source !== 'fresh' && source !== 'restarted') {
      // 恢复路径：恢复出的名字优先，仅恢复名为空时才用路由名兜底
      const names = resolveEntryTeamNames(
        { leftTeam: leftTeam.value, rightTeam: rightTeam.value },
        options || {},
        { fresh: false },
      )
      leftTeam.value = names.leftTeam
      rightTeam.value = names.rightTeam
    }

    // 站位上下文（双打成员/模式）：路由与 record 都只补位，不覆盖已恢复的站位
    applyCourtContextFromRoute(options)
    applyCourtContextFromRecord(record)

    // 刻意不在进入时写 init 基线：首个真实动作的 runtime 自带规则与名称
    if (eventPipeline.hasPendingEvents()) eventPipeline.scheduleFlush(500)
    if (isLocked.value) scheduleAutoSettlement()
    return source
  }

  /** team-match 双打子项经路由带成员名单与 playerCount；已恢复出的站位优先，路由只补位 */
  function applyCourtContextFromRoute(options = {}) {
    if (Number(options?.playerCount || 1) !== 2) return false
    const leftMembers = parseCourtMembersParam(options?.leftMembers)
    const rightMembers = parseCourtMembersParam(options?.rightMembers)
    if (leftMembers.length !== 2 || rightMembers.length !== 2) return false
    return applyCourtContext({ mode: 'doubles', leftMembers, rightMembers })
  }

  /**
   * 个人赛双打：record 详情带 playerCountPerParticipant=2 与双方成员名单。
   * 团体赛子项的 record 成员=全队 roster，不在此判定。
   */
  function applyCourtContextFromRecord(record) {
    if (Number(record?.playerCountPerParticipant || 1) !== 2) return false
    const pickNames = (participant) => (Array.isArray(participant?.members)
      ? participant.members.map((member) => member?.name).filter(Boolean)
      : [])
    const leftMembers = pickNames(record?.left)
    const rightMembers = pickNames(record?.right)
    if (leftMembers.length !== 2 || rightMembers.length !== 2) return false
    return applyCourtContext({ mode: 'doubles', leftMembers, rightMembers })
  }

  // ==== 结算 ====
  async function syncAndBack() {
    clearAutoSettlementTimer()
    if (isReadOnly.value) {
      notify('执裁权已丢失，不能结算比赛')
      return false
    }
    if (isSyncingSettlement.value) return false
    if (!matchId.value) {
      notify('非赛程比赛，无法同步')
      return false
    }

    const currentWinner = settlement.value.winnerSide
    if (!currentWinner) {
      notify('未分出胜负，无法同步')
      return false
    }

    const originalScores = gameScores.value.map(toOriginalGame)
    const sendLeftWins = sidesSwapped.value ? rightGameWins.value : leftGameWins.value
    const sendRightWins = sidesSwapped.value ? leftGameWins.value : rightGameWins.value

    try {
      isSyncingSettlement.value = true
      // 结算前强制冲刷事件：保证服务端在 finish 之前已持有本次执裁的全部事件
      const eventsFlushed = await eventPipeline.flushPendingEventsImmediately()
      if (!eventsFlushed) {
        notifyLong('比赛数据同步失败，请检查网络后重试')
        return false
      }
      await request('/api/v1/matches/' + matchId.value + '/finish', matchLockRequestOptions({
        method: 'PUT',
        data: {
          winnerSide: toOriginalSide(currentWinner),
          leftScore: sidesSwapped.value ? rightScore.value : leftScore.value,
          rightScore: sidesSwapped.value ? leftScore.value : rightScore.value,
          leftGameWins: sendLeftWins,
          rightGameWins: sendRightWins,
          gameScores: originalScores,
          retiredSide: retiredSide.value ? toOriginalSide(retiredSide.value) : null,
        },
      }))
      notify('结算成功')
      stopMatchLockHeartbeat()
      eventPipeline.reset()
      // 结算后立即交还执裁权并清 token，避免残锁阻塞其他裁判
      clearLockToken(matchId.value)
      void releaseLock(matchId.value, sessionLockToken.value)
      clearCache()
      setTimeout(() => leaveToRecord(), 1000)
      return true
    } catch (_) {
      // request handles toast
      return false
    } finally {
      isSyncingSettlement.value = false
    }
  }

  function leaveToRecord() {
    if (pageSource.value === 'teamMatch') {
      navigateBack()
      return
    }
    uni.redirectTo({
      url: buildIndividualRecordUrl({
        tournamentId: tournamentId.value,
        matchId: matchId.value,
        divisionId: divisionId.value,
      }),
    })
  }

  // ==== 页面生命周期 ====
  async function onLoad(options = {}) {
    routeOptions = options || {}
    if (options?.matchId) matchId.value = options.matchId
    if (options?.tournamentId) tournamentId.value = options.tournamentId
    if (options?.divisionId) divisionId.value = options.divisionId
    if (options?.source) pageSource.value = options.source
    routeReady.value = false

    if (!(await guardProfile('请先完善个人资料，再进入记分'))) {
      clearCache()
      navigateBack()
      return false
    }
    const allowed = await requireOperator(matchId.value)
    if (!allowed) {
      clearCache()
      setTimeout(() => navigateBack(), 1500)
      return false
    }
    // 首次抢锁失败即拒绝进入（锁被他人持有时不降级进页面）
    if (!(await setupMatchLock())) return false
    await loadMatchState(routeOptions)
    routeReady.value = true
    return true
  }

  function onShow() {
    // lockReady 未就绪说明首次抢锁还在进行中，绝不并发抢锁
    if (!lockReady.value || !matchId.value || isReadOnly.value || entryDenied.value) return false
    if (lockGuard.maskMode.value) return false
    if (stopHeartbeat || isLocked.value) return false
    // 前后台切换后若心跳已停（执裁权需重新取得），静默重取锁并续传未同步事件
    void setupMatchLock().then((acquired) => {
      if (acquired) eventPipeline.scheduleFlush(200)
    })
    return true
  }

  /** 返回拦截：有未裁决环节 → 拦截；规则编辑/只读/可离开 → 放行语义结果。 */
  function onBackPress() {
    if (isPromptActive.value) {
      notifyLong('请先处理当前弹窗', 2000)
      return true
    }
    if (pendingConfirmation.value) {
      cancelPendingConfirmation()
      return true
    }
    if (isReadOnly.value || canLeaveWithoutResult.value) {
      // 放行离页后必经 onUnload 的「先冲刷后释锁」链，下次进入自动续传
      return false
    }
    // 比赛进行中允许退出：先确认，离页时仍会冲刷事件并释锁，下次进入自动续传
    pendingConfirmation.value = 'leave'
    pendingRetireSide.value = ''
    return true
  }

  const handleBack = onBackPress

  function onUnmounted() {
    clearAutoSettlementTimer()
    stopMatchLockHeartbeat()
    eventPipeline?.stop()
    lockGuard.stop()
    destroyScoreAnnouncer()
  }

  function onUnload() {
    stopMatchLockHeartbeat()
    lockGuard.stop()
    // 先冲刷后释锁：释锁后 PUT /events 必 403，未同步事件必须赶在释锁前上云
    const flushed = eventPipeline ? eventPipeline.flushPendingEventsImmediately() : Promise.resolve()
    const settled = flushed
      .catch(() => {})
      .finally(() => {
        releaseLock(matchId.value, sessionLockToken.value)
        // 释锁后 in-flight 冲刷若失败会 arm 重试定时器（释锁后必 403），补一次 stop 掐断
        eventPipeline?.stop()
      })
    // stop 只清防抖/重试定时器，必须放在冲刷发起之后
    eventPipeline?.stop()
    return settled
  }

  return {
    state: {
      // 路由
      tournamentId,
      divisionId,
      source: pageSource,
      matchId,
      routeReady,
      // 执裁权与权限
      lockStatus,
      lockReason,
      entryDenied,
      sameSession,
      readOnlyReason,
      canJudge,
      retryDisabled: lockGuard.retryDisabled,
      retrying: lockGuard.retrying,
      audioMuted: isMuted,
      // 比分与局面
      leftTeam,
      rightTeam,
      leftScore,
      rightScore,
      leftGameWins,
      rightGameWins,
      currentGameNo,
      gameScores,
      serveSide,
      historyStack,
      retiredSide,
      matchEnded,
      matchDuration,
      winnerName,
      sidesSwapped,
      matchRules,
      matchEvents,
      // 派生业务态
      isReadOnly,
      isLocked,
      rulesLocked,
      hasPointStarted,
      canLeaveWithoutResult,
      isDoublesCourt,
      courtMode,
      courtPlaced,
      leftCourtMembers,
      rightCourtMembers,
      leftAnchorIndex,
      rightAnchorIndex,
      // 决胜局技术换边门槛
      finalGameSideSwitchThreshold,
      // 决策与确认
      pendingDecision,
      pendingConfirmation,
      pendingRetireSide,
      // 规则草稿
      rulesDraft,
      rulesLockReason,
      // 站位草稿
      courtPlacementDraft,
      canConfirmCourtPlacement,
      canSwapCourt,
      // 结算
      settlement,
      isSyncingSettlement,
    },
    actions: {
      onLoad,
      onShow,
      onBackPress,
      onUnmounted,
      onUnload,
      handleBack,
      // 比分
      scorePoint,
      undo: undoScores,
      switchSides: switchMatchSides,
      retire: (side) => scoreboard.retire(side),
      requestRetire,
      requestReset,
      cancelPendingConfirmation,
      confirmPendingConfirmation,
      // 规则
      resetRulesDraft,
      setRulesBestOf,
      setRulesPoints,
      setRulesCap,
      setRulesEnableDeuce,
      saveRules,
      // 双打站位
      setPlacementServeSide,
      togglePlacementAnchor,
      swapPlacementCourt,
      confirmPlacement,
      pickFirstServe,
      swapCourtPlayers: swapSideCourtPlayers,
      // 裁决
      resolveFinalGameSideSwitch,
      resolveGameEnd,
      // 执裁锁
      retryLock,
      backFromLock,
      // 结算与离开
      syncAndBack,
      leaveToRecord,
      // 媒体
      toggleMuted,
    },
    onLoad,
    onShow,
    onBackPress,
    onUnmounted,
    onUnload,
  }
}
