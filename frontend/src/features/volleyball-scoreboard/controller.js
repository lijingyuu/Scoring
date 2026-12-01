import { onLoad, onUnload, onBackPress } from '@dcloudio/uni-app'
import { getCurrentInstance, getCurrentScope, onScopeDispose, onUnmounted } from 'vue'
import { useScoreboard } from '@/pages/volleyball/composables/useScoreboard'

/** 页面内走 onUnmounted；无头 effectScope 下退化为 onScopeDispose，避免空实例警告。 */
function registerUnmount(callback) {
  if (getCurrentInstance()) {
    onUnmounted(callback)
    return
  }
  if (getCurrentScope()) onScopeDispose(callback)
}

/**
 * 排球记分板无头控制器（pages/volleyball/scoreboard）。
 *
 * 只负责页面生命周期与页面级接线：解析路由、加载/错误/执裁锁状态由
 * `useScoreboard` 的语义状态直接暴露。比分状态机、换人/自由人/队长、换边、
 * 撤销/恢复、结算与下一局流转全部保留在 `useScoreboard` 中。
 *
 * 不包含任何组件、模板、样式或布局状态。
 */
export function useVolleyballScoreboardController() {
  const scoreboard = useScoreboard()

  function onLoadHandler(options = {}) {
    return scoreboard.handlePageLoad(options)
  }

  function onShow() {
    // 记分页没有需要在重新可见时补做的事：锁心跳与事件冲刷由状态机自身维护。
    return false
  }

  function onBackPressHandler() {
    return scoreboard.handleBackPress()
  }

  function onUnmountHandler() {
    scoreboard.handlePageUnmount()
  }

  function onUnloadHandler() {
    return scoreboard.handlePageUnload()
  }

  onLoad(onLoadHandler)
  registerUnmount(onUnmountHandler)
  onUnload(onUnloadHandler)
  onBackPress(onBackPressHandler)

  return {
    // 兼容无头 fuzzer：语义状态与动作直接平铺（含 ref/computed）
    ...scoreboard,
    state: {
      tournamentId: scoreboard.tournamentId,
      matchId: scoreboard.matchId,
      info: scoreboard.info,
      pageQuery: scoreboard.pageQuery,
      loading: scoreboard.loading,
      isError: scoreboard.isError,
      errorText: scoreboard.errorText,
      lockGuard: scoreboard.lockGuard,
      lockDenied: scoreboard.lockDenied,
      lockDeniedMessage: scoreboard.lockDeniedMessage,
      isReadOnly: scoreboard.isReadOnly,
      isLocked: scoreboard.isLocked,
      leftTeam: scoreboard.leftTeam,
      rightTeam: scoreboard.rightTeam,
      leftScore: scoreboard.leftScore,
      rightScore: scoreboard.rightScore,
      leftGameWins: scoreboard.leftGameWins,
      rightGameWins: scoreboard.rightGameWins,
      currentGameNo: scoreboard.currentGameNo,
      gameScores: scoreboard.gameScores,
      serveSide: scoreboard.serveSide,
      leftTimeouts: scoreboard.leftTimeouts,
      rightTimeouts: scoreboard.rightTimeouts,
      leftCourt: scoreboard.leftCourt,
      rightCourt: scoreboard.rightCourt,
      leftLiberoSetup: scoreboard.leftLiberoSetup,
      rightLiberoSetup: scoreboard.rightLiberoSetup,
      leftLiberoRuntime: scoreboard.leftLiberoRuntime,
      rightLiberoRuntime: scoreboard.rightLiberoRuntime,
      leftCaptainMemberId: scoreboard.leftCaptainMemberId,
      rightCaptainMemberId: scoreboard.rightCaptainMemberId,
      captainPromptQueue: scoreboard.captainPromptQueue,
      captainCandidateMemberId: scoreboard.captainCandidateMemberId,
      captainPromptSide: scoreboard.captainPromptSide,
      isCaptainPromptActive: scoreboard.isCaptainPromptActive,
      selectedBench: scoreboard.selectedBench,
      pendingDecision: scoreboard.pendingDecision,
      pendingRetireSide: scoreboard.pendingRetireSide,
      lineupReady: scoreboard.lineupReady,
      finalGameSideSwitchPending: scoreboard.finalGameSideSwitchPending,
      isFinalGameSideSwitchPromptActive: scoreboard.isFinalGameSideSwitchPromptActive,
      canKeepCurrentDisplaySide: scoreboard.canKeepCurrentDisplaySide,
      isTransitioningToNextGame: scoreboard.isTransitioningToNextGame,
      transitionSyncError: scoreboard.transitionSyncError,
      canAdjustStartingRotation: scoreboard.canAdjustStartingRotation,
      canResetMatch: scoreboard.canResetMatch,
      resetMatchCountdown: scoreboard.resetMatchCountdown,
      matchEnded: scoreboard.matchEnded,
      retiredSide: scoreboard.retiredSide,
      winnerName: scoreboard.winnerName,
      settlementWinnerSide: scoreboard.settlementWinnerSide,
      settlementWinnerTeamName: scoreboard.settlementWinnerTeamName,
      settlementLoserTeamName: scoreboard.settlementLoserTeamName,
      settlementScoreText: scoreboard.settlementScoreText,
      settlementScoreSummary: scoreboard.settlementScoreSummary,
      isScoreMuted: scoreboard.isScoreMuted,
    },
    actions: {
      onLoad: onLoadHandler,
      onShow,
      onBackPress: onBackPressHandler,
      onUnmounted: onUnmountHandler,
      onUnload: onUnloadHandler,
      loadMatch: scoreboard.loadMatch,
      addScore: scoreboard.addScore,
      undo: scoreboard.undo,
      requestTimeout: scoreboard.requestTimeout,
      requestRetire: scoreboard.requestRetire,
      confirmRetire: scoreboard.confirmRetire,
      cancelDecision: scoreboard.cancelDecision,
      selectBench: scoreboard.selectBench,
      handleCourtSlot: scoreboard.handleCourtSlot,
      confirmCaptainSelection: scoreboard.confirmCaptainSelection,
      keepCurrentDisplaySide: scoreboard.keepCurrentDisplaySide,
      confirmDisplaySideSwitch: scoreboard.confirmDisplaySideSwitch,
      rotateStartingLineup: scoreboard.rotateStartingLineup,
      rotateCourt: scoreboard.rotateCourt,
      resetMatch: scoreboard.resetMatch,
      syncAndBack: scoreboard.syncAndBack,
      retryNextLineup: scoreboard.retryNextLineup,
      toggleScoreMuted: scoreboard.toggleScoreMuted,
      applyState: scoreboard.applyState,
      persistState: scoreboard.persistState,
      buildSnapshot: scoreboard.buildSnapshot,
      goToNextLineup: scoreboard.goToNextLineup,
      finishGame: scoreboard.finishGame,
      settleAllLiberoStates: scoreboard.settleAllLiberoStates,
      settleTeamLibero: scoreboard.settleTeamLibero,
    },
    onLoad: onLoadHandler,
    onShow,
    onBackPress: onBackPressHandler,
    onUnmounted: onUnmountHandler,
    onUnload: onUnloadHandler,
  }
}
