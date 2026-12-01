import { computed, reactive, ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import { showUiToast } from '@/composables/useUiToast'
import { useScoreAnnouncer } from '@/composables/useScoreAnnouncer'

/**
 * 排球记分板本地样张控制器（仅 demo 构建使用）。
 * 生产构建走 features/volleyball-scoreboard 的真实控制器。
 */

const LEFT_MEMBERS = [
  { id: 'L1', name: '张伟', jerseyNumber: 1, captain: true },
  { id: 'L2', name: '王强', jerseyNumber: 4 },
  { id: 'L3', name: '李娜', jerseyNumber: 7 },
  { id: 'L4', name: '赵敏', jerseyNumber: 9 },
  { id: 'L5', name: '陈晨', jerseyNumber: 11 },
  { id: 'L6', name: '刘洋', jerseyNumber: 12 },
  { id: 'L7', name: '孙悦', jerseyNumber: 15 },
  { id: 'L8', name: '周涛', jerseyNumber: 18 },
]

const RIGHT_MEMBERS = [
  { id: 'R1', name: '林峰', jerseyNumber: 2, captain: true },
  { id: 'R2', name: '黄磊', jerseyNumber: 3 },
  { id: 'R3', name: '吴迪', jerseyNumber: 5 },
  { id: 'R4', name: '徐静', jerseyNumber: 6 },
  { id: 'R5', name: '马超', jerseyNumber: 8 },
  { id: 'R6', name: '朱琳', jerseyNumber: 10 },
  { id: 'R7', name: '胡兵', jerseyNumber: 13 },
  { id: 'R8', name: '郭敏', jerseyNumber: 16 },
]

const COURT_LABELS = ['4号位', '3号位', '2号位', '5号位', '6号位', '1号位']
const LEFT_ORDER = [3, 0, 4, 1, 5, 2]
const RIGHT_ORDER = [2, 5, 1, 4, 0, 3]

function rotateCourt(court, direction = 'clockwise') {
  const next = court.slice()
  const source = direction === 'counterclockwise'
    ? [5, 0, 1, 2, 3, 4]
    : [1, 2, 3, 4, 5, 0]
  source.forEach((from, to) => {
    next[to] = court[from]
  })
  return next
}

export function useDemoVolleyballScoreboardController() {
  const leftTeam = reactive({ id: 'vb-left', name: '计算机队', members: LEFT_MEMBERS.map((item) => ({ ...item })) })
  const rightTeam = reactive({ id: 'vb-right', name: '电子队', members: RIGHT_MEMBERS.map((item) => ({ ...item })) })

  const info = reactive({
    bestOf: 5,
    gamesToWin: 3,
    pointsToWin: 25,
    decidingPointsToWin: 15,
    enableDeuce: true,
    capPoint: 99,
    forceFullGames: false,
  })

  const tournamentId = ref('mock-t-2')
  const matchId = ref('mock-vb-1')
  const pageQuery = reactive({})
  const loading = ref(false)
  const isError = ref(false)
  const errorText = ref('')
  const lockDenied = ref(false)
  const lockDeniedMessage = ref('')
  const isReadOnly = ref(false)
  const lineupReady = ref(true)

  const leftScore = ref(0)
  const rightScore = ref(0)
  const leftGameWins = ref(0)
  const rightGameWins = ref(0)
  const currentGameNo = ref(1)
  const gameScores = ref([])
  const serveSide = ref('left')
  const leftTimeouts = ref(2)
  const rightTimeouts = ref(2)

  const leftCourt = ref(['L1', 'L2', 'L3', 'L4', 'L5', 'L6'])
  const rightCourt = ref(['R1', 'R2', 'R3', 'R4', 'R5', 'R6'])

  const leftLiberoSetup = reactive({ libero1Id: '', libero2Id: '', pairIndexes: [] })
  const rightLiberoSetup = reactive({ libero1Id: '', libero2Id: '', pairIndexes: [] })
  const leftLiberoRuntime = reactive({ activeLiberoId: '', role1SlotIndex: -1, role2SlotIndex: -1 })
  const rightLiberoRuntime = reactive({ activeLiberoId: '', role1SlotIndex: -1, role2SlotIndex: -1 })

  const leftCaptainMemberId = ref('L1')
  const rightCaptainMemberId = ref('R1')
  const captainPromptQueue = ref([])
  const captainCandidateMemberId = ref('')
  const selectedBench = reactive({ side: '', memberId: '' })
  const pendingDecision = ref('')
  const pendingRetireSide = ref('')

  const finalGameSideSwitchPending = ref(false)
  const finalGameSideSwitchHandled = ref(false)
  const canKeepCurrentDisplaySide = ref(false)
  const isTransitioningToNextGame = ref(false)
  const transitionSyncError = ref('')
  const matchEnded = ref(false)
  const retiredSide = ref('')
  const winnerName = ref('')
  const resetMatchCountdown = ref(0)

  const historyStack = ref([])
  const isScoreMuted = ref(false)

  const { announceScore, destroyScoreAnnouncer, toggleMuted } = useScoreAnnouncer()

  const isLocked = computed(() => !!retiredSide.value || matchEnded.value)
  const isDecidingGame = computed(() => Number(currentGameNo.value) === Number(info.bestOf))
  const currentTargetPoints = computed(() => (
    isDecidingGame.value ? Number(info.decidingPointsToWin || 15) : Number(info.pointsToWin || 25)
  ))
  const finalGameSideSwitchThreshold = computed(() => Math.ceil(currentTargetPoints.value / 2))
  const isFinalGameSideSwitchPromptActive = computed(() => finalGameSideSwitchPending.value)
  const captainPromptSide = computed(() => captainPromptQueue.value[0] || '')
  const isCaptainPromptActive = computed(() => captainPromptQueue.value.length > 0)
  const canAdjustStartingRotation = computed(() => (
    !isLocked.value && !isReadOnly.value && leftScore.value === 0 && rightScore.value === 0
  ))
  const canResetMatch = computed(() => isLocked.value && resetMatchCountdown.value === 0)
  const leftTeamName = computed(() => leftTeam.name)
  const rightTeamName = computed(() => rightTeam.name)

  const captainPromptCandidates = computed(() => {
    const side = captainPromptSide.value
    if (!side) return []
    const court = side === 'left' ? leftCourt.value : rightCourt.value
    const team = side === 'left' ? leftTeam : rightTeam
    return court
      .map((memberId, index) => ({ member: team.members.find((item) => item.id === memberId), index }))
      .filter((item) => item.member)
      .map((item) => ({ memberId: item.member.id, name: item.member.name, jerseyNumber: item.member.jerseyNumber, positionLabel: COURT_LABELS[item.index] }))
  })

  const settlementWinnerSide = computed(() => {
    if (retiredSide.value) return retiredSide.value === 'left' ? 'right' : 'left'
    return leftGameWins.value >= rightGameWins.value ? 'left' : 'right'
  })
  const settlementWinnerTeamName = computed(() => (
    settlementWinnerSide.value === 'right' ? rightTeam.name : leftTeam.name
  ))
  const settlementLoserTeamName = computed(() => (
    settlementWinnerSide.value === 'right' ? leftTeam.name : rightTeam.name
  ))
  const settlementScoreText = computed(() => (
    settlementWinnerSide.value === 'right'
      ? `${rightGameWins.value} : ${leftGameWins.value}`
      : `${leftGameWins.value} : ${rightGameWins.value}`
  ))
  const settlementScoreSummary = computed(() => (
    gameScores.value.map((item) => `${item.leftScore}:${item.rightScore}`).join('  ')
  ))

  const lockGuard = reactive({
    maskMode: '',
    maskTitle: '',
    maskMessage: '',
    maskScore: null,
    retryDisabled: false,
    retrying: false,
  })

  function teamOf(side) {
    return side === 'left' ? leftTeam : rightTeam
  }

  function courtOf(side) {
    return side === 'left' ? leftCourt : rightCourt
  }

  function captainOf(side) {
    return side === 'left' ? leftCaptainMemberId : rightCaptainMemberId
  }

  function isCurrentCaptain(side, memberId) {
    return !!memberId && captainOf(side).value === memberId
  }

  function isLiberoMember(side, memberId) {
    const setup = side === 'left' ? leftLiberoSetup : rightLiberoSetup
    return !!memberId && (setup.libero1Id === memberId || setup.libero2Id === memberId)
  }

  function canSelectBenchPlayer(side, memberId) {
    const court = courtOf(side).value
    if (court.includes(memberId)) return false
    return teamOf(side).members.some((item) => item.id === memberId)
  }

  function getPlayerState(side, memberId) {
    if (courtOf(side).value.includes(memberId)) return 'ON_COURT'
    if (isLiberoMember(side, memberId)) return 'LIBERO'
    return 'BENCH_FREE'
  }

  function snapshot() {
    return {
      leftScore: leftScore.value,
      rightScore: rightScore.value,
      leftGameWins: leftGameWins.value,
      rightGameWins: rightGameWins.value,
      currentGameNo: currentGameNo.value,
      gameScores: gameScores.value.map((item) => ({ ...item })),
      serveSide: serveSide.value,
      leftTimeouts: leftTimeouts.value,
      rightTimeouts: rightTimeouts.value,
      leftCourt: leftCourt.value.slice(),
      rightCourt: rightCourt.value.slice(),
      leftCaptain: leftCaptainMemberId.value,
      rightCaptain: rightCaptainMemberId.value,
    }
  }

  function restore(snap) {
    leftScore.value = snap.leftScore
    rightScore.value = snap.rightScore
    leftGameWins.value = snap.leftGameWins
    rightGameWins.value = snap.rightGameWins
    currentGameNo.value = snap.currentGameNo
    gameScores.value = snap.gameScores
    serveSide.value = snap.serveSide
    leftTimeouts.value = snap.leftTimeouts
    rightTimeouts.value = snap.rightTimeouts
    leftCourt.value = snap.leftCourt
    rightCourt.value = snap.rightCourt
    leftCaptainMemberId.value = snap.leftCaptain
    rightCaptainMemberId.value = snap.rightCaptain
    finalGameSideSwitchPending.value = false
    finalGameSideSwitchHandled.value = false
  }

  function checkSetWon(myScore, opponentScore) {
    const target = currentTargetPoints.value
    if (!info.enableDeuce) return myScore >= target
    return myScore >= target && myScore - opponentScore >= 2
  }

  function finishSet() {
    const winner = leftScore.value > rightScore.value ? 'left' : 'right'
    gameScores.value = [
      ...gameScores.value,
      { gameNo: currentGameNo.value, leftScore: leftScore.value, rightScore: rightScore.value, winnerSide: winner },
    ]
    if (winner === 'left') leftGameWins.value += 1
    else rightGameWins.value += 1
    serveSide.value = winner
    finalGameSideSwitchPending.value = false
    finalGameSideSwitchHandled.value = false

    const won = leftGameWins.value >= Number(info.gamesToWin || 3)
      || rightGameWins.value >= Number(info.gamesToWin || 3)
    if (won) {
      matchEnded.value = true
      winnerName.value = winner === 'left' ? leftTeam.name : rightTeam.name
      return
    }
    currentGameNo.value += 1
    leftScore.value = 0
    rightScore.value = 0
    leftTimeouts.value = 2
    rightTimeouts.value = 2
    // 与真实控制器一致：每局结束交换场地（第 2 局起）
    swapDisplaySides()
  }

  function addScore(side) {
    if (isReadOnly.value || isLocked.value || !lineupReady.value || isTransitioningToNextGame.value) return false
    if (pendingDecision.value || isCaptainPromptActive.value || finalGameSideSwitchPending.value) return false
    if (side !== 'left' && side !== 'right') return false

    historyStack.value.push(snapshot())
    const isServiceOver = serveSide.value !== side
    if (side === 'left') leftScore.value += 1
    else rightScore.value += 1

    if (isServiceOver) {
      const court = side === 'left' ? leftCourt : rightCourt
      court.value = rotateCourt(court.value, 'clockwise')
    }
    serveSide.value = side

    const myScore = side === 'left' ? leftScore.value : rightScore.value
    const opponentScore = side === 'left' ? rightScore.value : leftScore.value
    const gamePoint = checkSetWon(myScore + 1, opponentScore)
    const matchPoint = gamePoint && (
      (side === 'left' ? leftGameWins.value : rightGameWins.value) + 1 >= Number(info.gamesToWin || 3)
    )
    void announceScore(side, myScore, opponentScore, {
      isServiceOver,
      isGamePoint: gamePoint && !matchPoint,
      isMatchPoint: matchPoint,
    })

    if (
      isDecidingGame.value
      && !finalGameSideSwitchHandled.value
      && myScore === finalGameSideSwitchThreshold.value
    ) {
      finalGameSideSwitchHandled.value = true
      finalGameSideSwitchPending.value = true
      canKeepCurrentDisplaySide.value = false
      setTimeout(() => {
        canKeepCurrentDisplaySide.value = true
      }, 5000)
      return true
    }

    if (checkSetWon(myScore, opponentScore)) finishSet()
    return true
  }

  function undo() {
    if (isReadOnly.value || isLocked.value || !historyStack.value.length) return false
    const snap = historyStack.value.pop()
    if (snap) restore(snap)
    return true
  }

  function requestTimeout(side) {
    if (!side) {
      if (isReadOnly.value || isLocked.value) return false
      pendingDecision.value = 'choose-timeout-side'
      return false
    }
    const remaining = side === 'left' ? leftTimeouts.value : rightTimeouts.value
    if (remaining <= 0) return false
    historyStack.value.push(snapshot())
    if (side === 'left') leftTimeouts.value -= 1
    else rightTimeouts.value -= 1
    pendingDecision.value = ''
    return true
  }

  function requestRetire(side) {
    if (isReadOnly.value || isLocked.value) return false
    pendingRetireSide.value = side
    pendingDecision.value = 'confirm-retire'
    return true
  }

  function confirmRetire() {
    if (pendingDecision.value !== 'confirm-retire') return false
    const side = pendingRetireSide.value
    retiredSide.value = side
    const winner = side === 'left' ? 'right' : 'left'
    if (winner === 'left') leftGameWins.value = Math.max(leftGameWins.value, Number(info.gamesToWin || 3))
    else rightGameWins.value = Math.max(rightGameWins.value, Number(info.gamesToWin || 3))
    winnerName.value = winner === 'left' ? leftTeam.name : rightTeam.name
    pendingDecision.value = ''
    pendingRetireSide.value = ''
    return true
  }

  function cancelDecision() {
    pendingDecision.value = ''
    pendingRetireSide.value = ''
    return true
  }

  function selectBench(side, memberId) {
    if (!canSelectBenchPlayer(side, memberId)) return false
    if (selectedBench.side === side && selectedBench.memberId === memberId) {
      selectedBench.side = ''
      selectedBench.memberId = ''
      return true
    }
    selectedBench.side = side
    selectedBench.memberId = memberId
    return true
  }

  function handleCourtSlot(side, dataIndex) {
    if (!selectedBench.memberId || selectedBench.side !== side) return false
    if (isReadOnly.value || isLocked.value) return false
    const court = courtOf(side)
    const outgoing = court.value[dataIndex]
    const incoming = selectedBench.memberId
    if (!outgoing || !incoming) return false

    historyStack.value.push(snapshot())
    const next = court.value.slice()
    next[dataIndex] = incoming
    court.value = next

    const captain = captainOf(side)
    if (captain.value === outgoing) {
      captain.value = ''
      captainPromptQueue.value = [...captainPromptQueue.value, side]
      captainCandidateMemberId.value = ''
    }

    selectedBench.side = ''
    selectedBench.memberId = ''
    return true
  }

  function confirmCaptainSelection() {
    const side = captainPromptSide.value
    if (!side || !captainCandidateMemberId.value) return false
    if (side === 'left') leftCaptainMemberId.value = captainCandidateMemberId.value
    else rightCaptainMemberId.value = captainCandidateMemberId.value
    captainPromptQueue.value = captainPromptQueue.value.slice(1)
    captainCandidateMemberId.value = ''
    return true
  }

  function keepCurrentDisplaySide() {
    if (!canKeepCurrentDisplaySide.value) return false
    finalGameSideSwitchPending.value = false
    return true
  }

  function swapDisplaySides() {
    const left = leftTeam.members
    const right = rightTeam.members
    leftTeam.members = right
    rightTeam.members = left
    const leftName = leftTeam.name
    leftTeam.name = rightTeam.name
    rightTeam.name = leftName

    const leftId = leftTeam.id
    leftTeam.id = rightTeam.id
    rightTeam.id = leftId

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
    const timeouts = leftTimeouts.value
    leftTimeouts.value = rightTimeouts.value
    rightTimeouts.value = timeouts
    const court = leftCourt.value
    leftCourt.value = rightCourt.value
    rightCourt.value = court
    const captain = leftCaptainMemberId.value
    leftCaptainMemberId.value = rightCaptainMemberId.value
    rightCaptainMemberId.value = captain
    serveSide.value = serveSide.value === 'left' ? 'right' : 'left'
  }

  function confirmDisplaySideSwitch() {
    finalGameSideSwitchPending.value = false
    swapDisplaySides()
    return true
  }

  function rotateStartingLineup(side, direction = 'clockwise') {
    if (!canAdjustStartingRotation.value) return false
    const court = side === 'left' ? leftCourt : rightCourt
    court.value = rotateCourt(court.value, direction)
    return true
  }

  function rotateCourtAction(side, direction = 'clockwise') {
    return rotateStartingLineup(side, direction)
  }

  function resetMatch() {
    if (!canResetMatch.value) return false
    leftScore.value = 0
    rightScore.value = 0
    leftGameWins.value = 0
    rightGameWins.value = 0
    currentGameNo.value = 1
    gameScores.value = []
    serveSide.value = 'left'
    leftTimeouts.value = 2
    rightTimeouts.value = 2
    leftCourt.value = ['L1', 'L2', 'L3', 'L4', 'L5', 'L6']
    rightCourt.value = ['R1', 'R2', 'R3', 'R4', 'R5', 'R6']
    leftCaptainMemberId.value = 'L1'
    rightCaptainMemberId.value = 'R1'
    matchEnded.value = false
    retiredSide.value = ''
    winnerName.value = ''
    historyStack.value = []
    finalGameSideSwitchPending.value = false
    finalGameSideSwitchHandled.value = false
    return true
  }

  function syncAndBack() {
    showUiToast('结算已同步')
    setTimeout(() => {
      // 样张与真实控制器一致：结算后直接进入战报
      uni.redirectTo({ url: '/pages/volleyball/record?mock=1' })
    }, 600)
  }

  function retryNextLineup() {
    transitionSyncError.value = ''
  }

  function toggleScoreMuted() {
    toggleMuted()
    isScoreMuted.value = !isScoreMuted.value
  }

  function loadMatch() {
    return true
  }

  function handlePageUnload() {
    destroyScoreAnnouncer()
  }

  onLoad(() => {
    leftTeam.members = LEFT_MEMBERS.map((item) => ({ ...item }))
    rightTeam.members = RIGHT_MEMBERS.map((item) => ({ ...item }))
  })

  return {
    tournamentId,
    matchId,
    info,
    pageQuery,
    loading,
    isError,
    errorText,
    lockGuard,
    lockDenied,
    lockDeniedMessage,
    isReadOnly,
    isLocked,
    leftTeam,
    rightTeam,
    leftScore,
    rightScore,
    leftGameWins,
    rightGameWins,
    currentGameNo,
    gameScores,
    serveSide,
    leftTimeouts,
    rightTimeouts,
    leftCourt,
    rightCourt,
    leftLiberoSetup,
    rightLiberoSetup,
    leftLiberoRuntime,
    rightLiberoRuntime,
    leftCaptainMemberId,
    rightCaptainMemberId,
    captainPromptQueue,
    captainCandidateMemberId,
    captainPromptSide,
    isCaptainPromptActive,
    selectedBench,
    pendingDecision,
    pendingRetireSide,
    lineupReady,
    finalGameSideSwitchPending,
    isFinalGameSideSwitchPromptActive,
    canKeepCurrentDisplaySide,
    isTransitioningToNextGame,
    transitionSyncError,
    canAdjustStartingRotation,
    canResetMatch,
    resetMatchCountdown,
    matchEnded,
    retiredSide,
    winnerName,
    settlementWinnerSide,
    settlementWinnerTeamName,
    settlementLoserTeamName,
    settlementScoreText,
    settlementScoreSummary,
    isScoreMuted,
    leftTeamName,
    rightTeamName,
    currentTargetPoints,
    isDecidingGame,
    finalGameSideSwitchThreshold,
    captainPromptCandidates,
    isCurrentCaptain,
    canSelectBenchPlayer,
    isLiberoMember,
    getPlayerState,
    historyStack,
    state: {
      tournamentId,
      matchId,
      info,
      pageQuery,
      loading,
      isError,
      errorText,
      lockGuard,
      lockDenied,
      lockDeniedMessage,
      isReadOnly,
      isLocked,
      leftTeam,
      rightTeam,
      leftScore,
      rightScore,
      leftGameWins,
      rightGameWins,
      currentGameNo,
      gameScores,
      serveSide,
      leftTimeouts,
      rightTimeouts,
      leftCourt,
      rightCourt,
      leftLiberoSetup,
      rightLiberoSetup,
      leftLiberoRuntime,
      rightLiberoRuntime,
      leftCaptainMemberId,
      rightCaptainMemberId,
      captainPromptQueue,
      captainCandidateMemberId,
      captainPromptSide,
      isCaptainPromptActive,
      selectedBench,
      pendingDecision,
      pendingRetireSide,
      lineupReady,
      finalGameSideSwitchPending,
      isFinalGameSideSwitchPromptActive,
      canKeepCurrentDisplaySide,
      isTransitioningToNextGame,
      transitionSyncError,
      canAdjustStartingRotation,
      canResetMatch,
      resetMatchCountdown,
      matchEnded,
      retiredSide,
      winnerName,
      settlementWinnerSide,
      settlementWinnerTeamName,
      settlementLoserTeamName,
      settlementScoreText,
      settlementScoreSummary,
      isScoreMuted,
    },
    actions: {
      loadMatch,
      addScore,
      undo,
      requestTimeout,
      requestRetire,
      confirmRetire,
      cancelDecision,
      selectBench,
      handleCourtSlot,
      confirmCaptainSelection,
      keepCurrentDisplaySide,
      confirmDisplaySideSwitch,
      rotateStartingLineup,
      rotateCourt: rotateCourtAction,
      resetMatch,
      syncAndBack,
      retryNextLineup,
      toggleScoreMuted,
      onUnload: handlePageUnload,
    },
  }
}
