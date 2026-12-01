import { computed, reactive, ref } from 'vue'
import { showUiToast } from '@/composables/useUiToast'
import { useScoreAnnouncer } from '@/composables/useScoreAnnouncer'

/**
 * 羽毛球记分板本地样张控制器（仅 demo 构建使用）。
 *
 * 生产构建里 `MOCK_ENABLED=false`，页面会走真实的
 * `useBadmintonScoreboardController`；这里只复刻页面需要的语义状态与动作，
 * 不接后端、不抢执裁锁，用于在没有服务端时验收记分板 UI 与决策流程。
 */

function formatDuration(ms) {
  const total = Math.max(0, Math.floor(ms / 1000))
  const minutes = Math.floor(total / 60)
  const seconds = total % 60
  return `${minutes}分${seconds}秒`
}

export function useDemoScoreboardController() {
  const leftTeam = ref('张伟')
  const rightTeam = ref('李娜')
  const leftScore = ref(0)
  const rightScore = ref(0)
  const leftGameWins = ref(0)
  const rightGameWins = ref(0)
  const currentGameNo = ref(1)
  const gameScores = ref([])
  const serveSide = ref('left')
  const historyStack = ref([])
  const retiredSide = ref('')
  const matchEnded = ref(false)
  const matchStartTime = ref(Date.now())
  const matchDuration = ref('0分0秒')
  const winnerName = ref('')
  const sidesSwapped = ref(false)

  const matchRules = reactive({
    bestOf: 3,
    gamesToWin: 2,
    pointsToWin: 21,
    enableDeuce: true,
    capPoint: 30,
  })

  const lockStatus = ref('granted')
  const lockReason = ref('')
  const entryDenied = ref(false)
  const retryDisabled = ref(false)
  const retrying = ref(false)
  const isReadOnly = ref(false)

  const {
    isMuted: audioMuted,
    toggleMuted,
    announceScore,
    destroyScoreAnnouncer,
  } = useScoreAnnouncer()

  const isDoublesCourt = ref(true)
  const courtMode = ref('doubles')
  const courtPlaced = ref(false)
  const leftCourtMembers = ref(['张伟', '王强'])
  const rightCourtMembers = ref(['李娜', '赵敏'])
  const leftAnchorIndex = ref(0)
  const rightAnchorIndex = ref(0)

  const placementPending = ref(true)
  const nextGamePlacementPending = ref(false)
  const finalSwitchPending = ref(false)
  const finalSwitchHandled = ref(false)
  const gameEndPending = ref(false)

  const pendingConfirmation = ref('')
  const pendingRetireSide = ref('')
  const isSyncingSettlement = ref(false)

  const rulesDraft = reactive({
    bestOf: 3,
    gamesToWin: 2,
    pointsToWin: 21,
    enableDeuce: true,
    capPoint: 30,
  })

  const courtPlacementDraft = reactive({
    serveSide: '',
    leftAnchor: 0,
    rightAnchor: 0,
    courtSwapped: false,
  })

  const isLocked = computed(() => !!retiredSide.value || matchEnded.value)
  const hasPointStarted = computed(() => leftScore.value > 0 || rightScore.value > 0)
  const canLeaveWithoutResult = computed(() => (
    !hasPointStarted.value && !gameScores.value.length && !isLocked.value
  ))
  const rulesLocked = computed(() => (
    isLocked.value || leftScore.value > 0 || rightScore.value > 0 || gameScores.value.length > 0
  ))
  const rulesLockReason = computed(() => (
    rulesLocked.value ? '比赛已开始，不能临场修改规则' : ''
  ))

  const pendingDecision = computed(() => {
    if (gameEndPending.value) return 'game-end'
    if (finalSwitchPending.value) return 'final-game-side-switch'
    if (nextGamePlacementPending.value) return 'next-game-court-placement'
    if (placementPending.value) return 'court-placement'
    return ''
  })

  const canJudge = computed(() => (
    lockStatus.value === 'granted'
    && !isReadOnly.value
    && !isLocked.value
    && !pendingDecision.value
  ))

  const readOnlyReason = computed(() => (isReadOnly.value ? lockReason.value || '只读模式' : ''))
  const finalGameSideSwitchThreshold = computed(() => Math.ceil(matchRules.pointsToWin / 2))

  const canConfirmCourtPlacement = computed(() => (
    nextGamePlacementPending.value || courtPlacementDraft.serveSide !== ''
  ))
  const canSwapCourt = computed(() => (
    isDoublesCourt.value && courtPlaced.value && !isLocked.value && !pendingDecision.value
  ))

  const settlement = computed(() => {
    const winner = retiredSide.value
      ? (retiredSide.value === 'left' ? 'right' : 'left')
      : (leftGameWins.value >= rightGameWins.value ? 'left' : 'right')
    return {
      winnerSide: isLocked.value ? winner : '',
      winnerTeamName: winner === 'right' ? rightTeam.value : leftTeam.value,
      loserTeamName: winner === 'right' ? leftTeam.value : rightTeam.value,
      leftGameWins: leftGameWins.value,
      rightGameWins: rightGameWins.value,
      retiredSide: retiredSide.value,
      matchDuration: matchDuration.value,
      reason: retiredSide.value ? 'retire' : matchEnded.value ? 'finished' : '',
      canSync: isLocked.value,
    }
  })

  function updateDuration() {
    matchDuration.value = formatDuration(Date.now() - matchStartTime.value)
  }

  function swapDisplaySides() {
    const team = leftTeam.value
    leftTeam.value = rightTeam.value
    rightTeam.value = team

    const score = leftScore.value
    leftScore.value = rightScore.value
    rightScore.value = score

    const wins = leftGameWins.value
    leftGameWins.value = rightGameWins.value
    rightGameWins.value = wins

    gameScores.value = gameScores.value.map((game) => ({
      ...game,
      leftScore: game.rightScore,
      rightScore: game.leftScore,
      winnerSide: game.winnerSide === 'left' ? 'right' : 'left',
    }))

    const members = leftCourtMembers.value
    leftCourtMembers.value = rightCourtMembers.value
    rightCourtMembers.value = members

    const anchor = leftAnchorIndex.value
    leftAnchorIndex.value = rightAnchorIndex.value
    rightAnchorIndex.value = anchor

    serveSide.value = serveSide.value === 'left' ? 'right' : 'left'
    sidesSwapped.value = !sidesSwapped.value
  }

  function snapshot() {
    return {
      leftScore: leftScore.value,
      rightScore: rightScore.value,
      leftGameWins: leftGameWins.value,
      rightGameWins: rightGameWins.value,
      currentGameNo: currentGameNo.value,
      serveSide: serveSide.value,
      gameScores: gameScores.value.map((item) => ({ ...item })),
      finalSwitchHandled: finalSwitchHandled.value,
    }
  }

  function restore(snap) {
    leftScore.value = snap.leftScore
    rightScore.value = snap.rightScore
    leftGameWins.value = snap.leftGameWins
    rightGameWins.value = snap.rightGameWins
    currentGameNo.value = snap.currentGameNo
    serveSide.value = snap.serveSide
    gameScores.value = snap.gameScores
    finalSwitchHandled.value = snap.finalSwitchHandled
    gameEndPending.value = false
    finalSwitchPending.value = false
  }

  function checkWinCondition(myScore, opponentScore) {
    const points = Number(matchRules.pointsToWin || 21)
    if (myScore >= Number(matchRules.capPoint || 30)) return true
    if (myScore >= points) {
      if (!matchRules.enableDeuce) return true
      return myScore - opponentScore >= 2
    }
    return false
  }

  function isGamePointScore(myScore, opponentScore) {
    return !checkWinCondition(myScore, opponentScore) && checkWinCondition(myScore + 1, opponentScore)
  }

  function isMatchPointScore(side, myScore, opponentScore) {
    if (!isGamePointScore(myScore, opponentScore)) return false
    const wins = side === 'left' ? leftGameWins.value : rightGameWins.value
    return wins + 1 >= Number(matchRules.gamesToWin || 2)
  }

  function isGameWon() {
    return checkWinCondition(leftScore.value, rightScore.value)
      || checkWinCondition(rightScore.value, leftScore.value)
  }

  function scorePoint(side) {
    if (!canJudge.value) return false
    historyStack.value.push(snapshot())
    const isServiceOver = serveSide.value !== side
    if (side === 'left') leftScore.value += 1
    else rightScore.value += 1
    serveSide.value = side

    const myScore = side === 'left' ? leftScore.value : rightScore.value
    const opponentScore = side === 'left' ? rightScore.value : leftScore.value
    const isMatchPoint = isMatchPointScore(side, myScore, opponentScore)
    const isGamePoint = !isMatchPoint && isGamePointScore(myScore, opponentScore)
    void announceScore(side, myScore, opponentScore, {
      isServiceOver,
      isGamePoint,
      isMatchPoint,
    })

    const reached = Math.max(leftScore.value, rightScore.value)
    if (
      !finalSwitchHandled.value
      && currentGameNo.value === Number(matchRules.bestOf || 3)
      && reached >= finalGameSideSwitchThreshold.value
      && !isGameWon()
    ) {
      finalSwitchHandled.value = true
      finalSwitchPending.value = true
    }

    if (isGameWon()) gameEndPending.value = true
    return true
  }

  function undo() {
    if (!canJudge.value || !historyStack.value.length) return false
    const snap = historyStack.value.pop()
    if (snap) restore(snap)
    return true
  }

  function switchSides() {
    if (!canJudge.value) return false
    swapDisplaySides()
    return true
  }

  function resolveFinalGameSideSwitch(shouldSwitch) {
    finalSwitchPending.value = false
    if (shouldSwitch) swapDisplaySides()
    return true
  }

  function resolveGameEnd() {
    if (!gameEndPending.value) return false
    const winner = leftScore.value > rightScore.value ? 'left' : 'right'
    gameScores.value = [
      ...gameScores.value,
      {
        gameNo: currentGameNo.value,
        leftScore: leftScore.value,
        rightScore: rightScore.value,
        winnerSide: winner,
      },
    ]
    if (winner === 'left') leftGameWins.value += 1
    else rightGameWins.value += 1
    gameEndPending.value = false
    serveSide.value = winner

    if (
      leftGameWins.value >= Number(matchRules.gamesToWin || 2)
      || rightGameWins.value >= Number(matchRules.gamesToWin || 2)
    ) {
      matchEnded.value = true
      winnerName.value = winner === 'left' ? leftTeam.value : rightTeam.value
      updateDuration()
      return true
    }

    currentGameNo.value += 1
    leftScore.value = 0
    rightScore.value = 0
    finalSwitchHandled.value = false
    // 与真实控制器一致：自第 2 局起每局结束交换场地
    if (currentGameNo.value >= 2) swapDisplaySides()
    if (isDoublesCourt.value) {
      courtPlacementDraft.serveSide = serveSide.value
      courtPlacementDraft.leftAnchor = leftAnchorIndex.value
      courtPlacementDraft.rightAnchor = rightAnchorIndex.value
      courtPlacementDraft.courtSwapped = false
      nextGamePlacementPending.value = true
    }
    return true
  }

  function requestRetire(side) {
    if (isReadOnly.value || isLocked.value) return false
    pendingRetireSide.value = side
    pendingConfirmation.value = 'retire'
    return true
  }

  function requestReset() {
    if (isReadOnly.value) return false
    pendingConfirmation.value = 'reset'
    return true
  }

  function cancelPendingConfirmation() {
    pendingConfirmation.value = ''
    pendingRetireSide.value = ''
    return true
  }

  function resetAll() {
    leftScore.value = 0
    rightScore.value = 0
    leftGameWins.value = 0
    rightGameWins.value = 0
    currentGameNo.value = 1
    gameScores.value = []
    historyStack.value = []
    retiredSide.value = ''
    matchEnded.value = false
    winnerName.value = ''
    serveSide.value = 'left'
    matchStartTime.value = Date.now()
    matchDuration.value = '0分0秒'
    finalSwitchHandled.value = false
    finalSwitchPending.value = false
    gameEndPending.value = false
    nextGamePlacementPending.value = false
    courtPlaced.value = false
    placementPending.value = isDoublesCourt.value
    courtPlacementDraft.serveSide = ''
    courtPlacementDraft.leftAnchor = 0
    courtPlacementDraft.rightAnchor = 0
    courtPlacementDraft.courtSwapped = false
  }

  function confirmPendingConfirmation() {
    if (pendingConfirmation.value === 'retire') {
      const side = pendingRetireSide.value
      retiredSide.value = side
      const winner = side === 'left' ? 'right' : 'left'
      if (winner === 'left') leftGameWins.value = Math.max(leftGameWins.value, Number(matchRules.gamesToWin || 2))
      else rightGameWins.value = Math.max(rightGameWins.value, Number(matchRules.gamesToWin || 2))
      winnerName.value = winner === 'left' ? leftTeam.value : rightTeam.value
      updateDuration()
    } else if (pendingConfirmation.value === 'reset') {
      resetAll()
    } else if (pendingConfirmation.value === 'leave') {
      pendingConfirmation.value = ''
      pendingRetireSide.value = ''
      const pages = typeof getCurrentPages === 'function' ? getCurrentPages() : []
      if (pages.length > 1) uni.navigateBack()
      else uni.reLaunch({ url: '/pages/index/index' })
      return true
    }
    pendingConfirmation.value = ''
    pendingRetireSide.value = ''
    return true
  }

  function resetRulesDraft() {
    rulesDraft.bestOf = matchRules.bestOf
    rulesDraft.gamesToWin = matchRules.gamesToWin
    rulesDraft.pointsToWin = matchRules.pointsToWin
    rulesDraft.enableDeuce = matchRules.enableDeuce
    rulesDraft.capPoint = matchRules.capPoint
  }

  function setRulesBestOf(value) {
    const best = [1, 3, 5].includes(Number(value)) ? Number(value) : 3
    rulesDraft.bestOf = best
    rulesDraft.gamesToWin = Math.floor(best / 2) + 1
  }

  function setRulesPoints(value) {
    rulesDraft.pointsToWin = Math.max(1, Math.min(99, Number(value) || 1))
    if (rulesDraft.enableDeuce && rulesDraft.capPoint <= rulesDraft.pointsToWin) {
      rulesDraft.capPoint = Math.min(99, rulesDraft.pointsToWin + 1)
    }
  }

  function setRulesCap(value) {
    const fallback = rulesDraft.enableDeuce ? rulesDraft.pointsToWin + 1 : rulesDraft.pointsToWin
    const min = rulesDraft.enableDeuce ? rulesDraft.pointsToWin + 1 : 1
    rulesDraft.capPoint = Math.max(min, Math.min(99, Number(value) || fallback))
  }

  function setRulesEnableDeuce(enabled) {
    rulesDraft.enableDeuce = !!enabled
  }

  function saveRules() {
    if (isReadOnly.value) return { ok: false, reason: '只读模式，无法修改规则' }
    if (rulesLocked.value) return { ok: false, reason: '比赛已开始，不能临场修改规则' }
    matchRules.bestOf = rulesDraft.bestOf
    matchRules.gamesToWin = rulesDraft.gamesToWin
    matchRules.pointsToWin = rulesDraft.pointsToWin
    matchRules.enableDeuce = rulesDraft.enableDeuce
    matchRules.capPoint = rulesDraft.capPoint
    return { ok: true, reason: '' }
  }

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

  function swapPlacementCourt() {
    courtPlacementDraft.courtSwapped = !courtPlacementDraft.courtSwapped
    const anchor = courtPlacementDraft.leftAnchor
    courtPlacementDraft.leftAnchor = courtPlacementDraft.rightAnchor
    courtPlacementDraft.rightAnchor = anchor
    courtPlacementDraft.serveSide = courtPlacementDraft.serveSide === 'left'
      ? 'right'
      : courtPlacementDraft.serveSide === 'right' ? 'left' : ''
    return courtPlacementDraft.courtSwapped
  }

  function confirmPlacement() {
    if (placementPending.value && !courtPlacementDraft.serveSide) {
      return { ok: false, reason: '请先选择先发球方' }
    }
    if (courtPlacementDraft.courtSwapped) swapDisplaySides()
    leftAnchorIndex.value = courtPlacementDraft.leftAnchor
    rightAnchorIndex.value = courtPlacementDraft.rightAnchor
    if (courtPlacementDraft.serveSide) serveSide.value = courtPlacementDraft.serveSide
    courtPlaced.value = true
    placementPending.value = false
    nextGamePlacementPending.value = false
    matchStartTime.value = Date.now()
    return { ok: true, reason: '' }
  }

  function swapCourtPlayers(side) {
    if (!canSwapCourt.value) return false
    if (side === 'left') leftAnchorIndex.value = 1 - leftAnchorIndex.value
    else if (side === 'right') rightAnchorIndex.value = 1 - rightAnchorIndex.value
    else return false
    showUiToast('站位已交换')
    return true
  }

  function syncAndBack() {
    if (isSyncingSettlement.value) return
    isSyncingSettlement.value = true
    showUiToast('结算已同步')
    setTimeout(() => {
      isSyncingSettlement.value = false
      // 样张与真实控制器一致：结算后直接进入战报
      uni.redirectTo({ url: '/pages/tournament/individual-record?mock=1' })
    }, 700)
  }

  function retryLock() {
    retryDisabled.value = true
    retrying.value = true
    setTimeout(() => {
      retrying.value = false
      lockStatus.value = 'granted'
      lockReason.value = ''
      entryDenied.value = false
      retryDisabled.value = false
      showUiToast('已重新获得执裁权')
    }, 600)
  }

  function backFromLock() {
    const pages = typeof getCurrentPages === 'function' ? getCurrentPages() : []
    if (pages.length > 1) uni.navigateBack()
    else uni.reLaunch({ url: '/pages/index/index' })
  }

  function onLoad(options = {}) {
    const left = String(options?.leftName || '').trim()
    const right = String(options?.rightName || '').trim()
    if (left) {
      leftTeam.value = left
      leftCourtMembers.value = [left, '王强']
    }
    if (right) {
      rightTeam.value = right
      rightCourtMembers.value = [right, '赵敏']
    }
    if (String(options?.playerCount || '') === '1') {
      isDoublesCourt.value = false
      courtMode.value = 'singles'
      placementPending.value = false
      courtPlaced.value = true
    }
    matchStartTime.value = Date.now()
    return true
  }

  function onShow() {}

  function onBackPress() {
    if (pendingDecision.value) {
      showUiToast('请先处理当前弹窗')
      return true
    }
    if (pendingConfirmation.value) {
      cancelPendingConfirmation()
      return true
    }
    if (isReadOnly.value || canLeaveWithoutResult.value) return false
    pendingConfirmation.value = 'leave'
    pendingRetireSide.value = ''
    return true
  }

  function onUnload() {
    destroyScoreAnnouncer()
  }

  function onUnmounted() {
    destroyScoreAnnouncer()
  }

  return {
    state: {
      tournamentId: ref(''),
      divisionId: ref(''),
      source: ref(''),
      matchId: ref('demo-match'),
      routeReady: ref(true),
      lockStatus,
      lockReason,
      entryDenied,
      sameSession: ref(true),
      readOnlyReason,
      canJudge,
      retryDisabled,
      retrying,
      audioMuted,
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
      finalGameSideSwitchThreshold,
      pendingDecision,
      pendingConfirmation,
      pendingRetireSide,
      rulesDraft,
      rulesLockReason,
      courtPlacementDraft,
      canConfirmCourtPlacement,
      canSwapCourt,
      settlement,
      isSyncingSettlement,
    },
    actions: {
      scorePoint,
      undo,
      switchSides,
      toggleMuted,
      requestRetire,
      requestReset,
      cancelPendingConfirmation,
      confirmPendingConfirmation,
      resolveGameEnd,
      resolveFinalGameSideSwitch,
      setPlacementServeSide,
      togglePlacementAnchor,
      swapPlacementCourt,
      confirmPlacement,
      swapCourtPlayers,
      resetRulesDraft,
      setRulesBestOf,
      setRulesPoints,
      setRulesCap,
      setRulesEnableDeuce,
      saveRules,
      syncAndBack,
      retryLock,
      backFromLock,
    },
    onLoad,
    onShow,
    onBackPress,
    onUnload,
    onUnmounted,
  }
}
