import { vi } from 'vitest'
import { effectScope } from 'vue'
import {
  cloneCourt,
  cloneLiberoRuntime,
  cloneLiberoSetup,
  createEmptyLiberoRuntime,
  createEmptyMatchState,
  normalizeMatchState,
  saveMatchState,
  toggleSide,
} from '@/pages/volleyball/match-state'
import { useScoreboard } from '@/pages/volleyball/composables/useScoreboard'
import { useVolleyballScoreboardController } from '@/features/volleyball-scoreboard/controller'

/**
 * 记分牌无头动作词典（首发页动作见 lineup-flow-fuzzer 的 LINEUP_FLOW_ACTIONS）。
 * 新增用户可见按钮时必须同步此表、
 * 实际动作分派与《测试策略.md》§10.1 清单，三者缺一即为覆盖缺口。
 */
export const VOLLEYBALL_FUZZER_ACTIONS = Object.freeze([
  'SCORE',
  'UNDO',
  'SUBSTITUTION',
  'TIMEOUT',
  'CONFIRM_CAPTAIN',
  'CONFIRM_SIDE_SWITCH',
  'KEEP_CURRENT_SIDE',
  'ROTATE_STARTING_LINEUP',
  'NEXT_GAME_TRANSITION',
  'REENTER_RELOAD',
  'HOSTILE_SUB',
])

/**
 * 确定性伪随机数发生器 (Mulberry32)
 * 只要 seed 一致，产生的所有随机数和动作流 100% 幂等可复现。
 */
export function createPRNG(initialSeed = 123456789) {
  let s = (initialSeed ^ 0xdeadbeef) >>> 0
  return {
    seed: initialSeed,
    next() {
      s = (s + 0x6d2b79f5) | 0
      let t = Math.imul(s ^ (s >>> 15), 1 | s)
      t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t
      return ((t ^ (t >>> 14)) >>> 0) / 4294967296
    },
    randInt(min, max) {
      return Math.floor(this.next() * (max - min + 1)) + min
    },
    choice(arr) {
      if (!arr || !arr.length) return null
      return arr[this.randInt(0, arr.length - 1)]
    },
    randBool(p = 0.5) {
      return this.next() < p
    },
  }
}

/**
 * 随机生成比赛规则与双队花名册大名单
 */
export function generateMatchScenario(prng, matchIndex = 1, options = {}) {
  // §10.4：默认非空绑定；空绑定只能由用例显式 opt-out。
  const bindLibero = options.liberoMode !== 'empty'
  const bestOf = prng.choice([3, 5])
  const gamesToWin = Math.ceil(bestOf / 2)
  const pointsToWin = prng.choice([25, 21])
  const decidingPointsToWin = 15
  const enableDeuce = prng.randBool(0.9) // 90% 开启 Deuce
  const capPoint = prng.choice([30, 99]) // 30 分封顶或 99 无封顶

  function generateTeam(prefix, teamName) {
    const memberCount = prng.randInt(9, 12)
    const members = []
    for (let i = 1; i <= memberCount; i++) {
      members.push({
        id: `${prefix}_${i}`,
        name: `${teamName}-${i}号`,
        jerseyNumber: i,
        captain: i === 1, // 1 号固定为队长
        libero: i === 7 || i === 8, // 7、8 号固定为自由人
      })
    }
    return {
      id: `team_${prefix}`,
      name: teamName,
      members,
    }
  }

  const leftTeam = generateTeam('A', `战队A_${matchIndex}`)
  const rightTeam = generateTeam('B', `战队B_${matchIndex}`)

  // 生成合法首发阵容（前6名非自由人，即 1~6 号）
  // 站位对应 slotIndex 0~5 (分别为 4, 3, 2, 5, 6, 1 号位)
  // 选 2 号位(slot 2) 和 5 号位(slot 3) 作为副攻对角
  const leftStartingCourt = ['A_4', 'A_3', 'A_2', 'A_5', 'A_6', 'A_1']
  const rightStartingCourt = ['B_4', 'B_3', 'B_2', 'B_5', 'B_6', 'B_1']

  const initialServeSide = prng.choice(['left', 'right'])
  // 保持默认场景的随机序列不变：空绑定 opt-out 也消耗同样两次 randBool
  const leftLibero2Id = prng.randBool(0.3) ? 'A_8' : ''
  const rightLibero2Id = prng.randBool(0.3) ? 'B_8' : ''

  return {
    matchId: `match_fuzz_${matchIndex}_${prng.seed}`,
    tournamentId: `tournament_${matchIndex}`,
    rules: {
      bestOf,
      gamesToWin,
      pointsToWin,
      decidingPointsToWin,
      enableDeuce,
      capPoint,
    },
    leftTeam,
    rightTeam,
    initialLineup: {
      leftCourt: leftStartingCourt,
      rightCourt: rightStartingCourt,
      leftLiberoSetup: {
        pairIndexes: bindLibero ? [2, 3] : [], // 副攻对角
        libero1Id: bindLibero ? 'A_7' : '',
        libero2Id: bindLibero ? leftLibero2Id : '',
      },
      rightLiberoSetup: {
        pairIndexes: bindLibero ? [2, 3] : [],
        libero1Id: bindLibero ? 'B_7' : '',
        libero2Id: bindLibero ? rightLibero2Id : '',
      },
      serveSide: initialServeSide,
    },
  }
}

function normalizeLiberoBinding(setup) {
  const pairIndexes = Array.isArray(setup?.pairIndexes)
    ? setup.pairIndexes.map((n) => Number(n)).filter((n) => Number.isInteger(n)).sort((a, b) => a - b)
    : []
  return {
    pairIndexes,
    libero1Id: setup?.libero1Id || '',
    libero2Id: setup?.libero2Id || '',
  }
}

function signatureOfBinding(binding, ignorePairIndexes = false) {
  return [
    binding.libero1Id,
    binding.libero2Id,
    ignorePairIndexes ? '*' : binding.pairIndexes.join(','),
  ].join('|')
}

function bindingMapByParticipant(state, scenario) {
  // screenLeftParticipantSide 翻转时，屏幕左列是参赛方右队；
  // 绑定存活必须按“队伍/参赛方”比较，不能按屏幕左右比较。
  const flipped = state.screenLeftParticipantSide === 'right'
  return {
    leftTeam: {
      team: scenario.leftTeam,
      court: flipped ? state.rightCourt : state.leftCourt,
      binding: normalizeLiberoBinding(flipped ? state.rightLiberoSetup : state.leftLiberoSetup),
    },
    rightTeam: {
      team: scenario.rightTeam,
      court: flipped ? state.leftCourt : state.rightCourt,
      binding: normalizeLiberoBinding(flipped ? state.leftLiberoSetup : state.rightLiberoSetup),
    },
  }
}

function isBindingRosterValid(entry) {
  const binding = entry.binding
  const ids = [binding.libero1Id, binding.libero2Id].filter(Boolean)
  if (!ids.length) return false
  if (binding.pairIndexes.length !== 2) return false
  const roster = new Set((entry.team?.members || []).map((member) => member.id))
  const onCourt = new Set((entry.court || []).filter(Boolean))
  return ids.every((id) => roster.has(id) && !onCourt.has(id))
}

/**
 * 可复用的“自由人绑定存活”断言（§10.3 第 12/15 条）。
 * 非显式编辑动作前后，同一参赛方的 libero id 不得静默丢失；
 * pairIndexes 仅在显式轮次修正（allowPairIndexChange）时允许变化。
 * UNDO/显式解绑等历史回滚动作可用 allowBindingChange 跳过。
 */
export function auditLiberoBindingSurvival(previousState, nextState, scenario, context = {}) {
  const anomalies = []
  if (!previousState || !nextState || !scenario) return anomalies
  if (context.allowBindingChange) return anomalies

  const before = bindingMapByParticipant(previousState, scenario)
  const after = bindingMapByParticipant(nextState, scenario)
  const allowPairIndexChange = !!context.allowPairIndexChange

  for (const key of ['leftTeam', 'rightTeam']) {
    const previousEntry = before[key]
    // 绑定本身非法（名册外/在场上/对角不完整）时，sanitize 清空属于合法修正
    if (!isBindingRosterValid(previousEntry)) continue
    const nextEntry = after[key]
    const sameIds = signatureOfBinding(previousEntry.binding, true)
      === signatureOfBinding(nextEntry.binding, true)
    const samePairs = signatureOfBinding(previousEntry.binding)
      === signatureOfBinding(nextEntry.binding)
    if (sameIds && (allowPairIndexChange || samePairs)) continue
    anomalies.push({
      severity: 'CRITICAL',
      type: 'LIBERO_BINDING_LOST',
      message: `${previousEntry.team?.name || key} 自由人绑定被非显式编辑改写: `
        + `动作前 ${previousEntry.binding.libero1Id || '-'}/${previousEntry.binding.libero2Id || '-'} `
        + `pair=[${previousEntry.binding.pairIndexes.join(',')}]，动作后 `
        + `${nextEntry.binding.libero1Id || '-'}/${nextEntry.binding.libero2Id || '-'} `
        + `pair=[${nextEntry.binding.pairIndexes.join(',')}]（action=${context.action || 'unknown'}）`,
    })
  }
  return anomalies
}

/**
 * 核心排球业务不变式断言与异常嗅探器
 * 检查当前状态是否违反规则或出现悬空/漂移
 */
export function auditStateInvariants(state, scenario, context = {}) {
  const anomalies = []

  const { leftTeam, rightTeam, rules } = scenario
  const leftCourt = state.leftCourt || []
  const rightCourt = state.rightCourt || []
  // 决胜局换边后 screenLeftParticipantSide 翻转，屏幕左右两侧对应的参赛队随之交换，
  // 自由人集合必须按当前屏侧解析，否则换边后前排自由人会被漏检
  const flipped = state.screenLeftParticipantSide === 'right'
  const leftSideTeam = flipped ? rightTeam : leftTeam
  const rightSideTeam = flipped ? leftTeam : rightTeam
  const leftLiberoIds = new Set(leftSideTeam.members.filter((m) => m.libero).map((m) => m.id))
  const rightLiberoIds = new Set(rightSideTeam.members.filter((m) => m.libero).map((m) => m.id))

  // ---- Invariant 1: 场上球员人数与唯一性 ----
  function checkCourtIntegrity(court, team, sideName) {
    if (court.length !== 6) {
      anomalies.push({
        severity: 'CRITICAL',
        type: 'INVALID_COURT_SIZE',
        message: `${sideName} 场上槽位数量异常: 期望 6，实际 ${court.length}`,
      })
    }
    const seen = new Set()
    for (let i = 0; i < 6; i++) {
      const pid = court[i]
      if (!pid) {
        anomalies.push({
          severity: 'CRITICAL',
          type: 'EMPTY_COURT_SLOT',
          message: `${sideName} ${i} 号槽位球员为空`,
        })
      } else if (seen.has(pid)) {
        anomalies.push({
          severity: 'CRITICAL',
          type: 'DUPLICATE_ON_COURT_PLAYER',
          message: `${sideName} 场上存在重复球员: ${pid}`,
        })
      }
      seen.add(pid)
    }
  }
  // ---- Invariant 1b: 场上球员必须属于本方名册（跨队串场检测）----
  function checkRosterMembership(court, team, sideName) {
    const memberIds = new Set((team.members || []).map((m) => m.id))
    for (let i = 0; i < 6; i++) {
      const pid = court[i]
      if (pid && !memberIds.has(pid)) {
        anomalies.push({
          severity: 'CRITICAL',
          type: 'FOREIGN_PLAYER_ON_COURT',
          message: `${sideName} 场上 ${i} 号槽位球员 ${pid} 不属于本方名册`,
        })
      }
    }
  }
  checkCourtIntegrity(leftCourt, leftTeam, '左队')
  checkCourtIntegrity(rightCourt, rightTeam, '右队')
  checkRosterMembership(leftCourt, leftSideTeam, '左队')
  checkRosterMembership(rightCourt, rightSideTeam, '右队')

  // ---- Invariant 2: 自由人规则硬不变式 ----
  // 前排槽位: slot 0 (4号位), slot 1 (3号位), slot 2 (2号位)
  // 自由人绝对不能出现在前排！
  function checkLiberoPositions(court, liberoIds, sideName) {
    for (let slot = 0; slot <= 2; slot++) {
      const pid = court[slot]
      if (liberoIds.has(pid)) {
        anomalies.push({
          severity: 'CRITICAL',
          type: 'LIBERO_IN_FRONT_ROW',
          message: `${sideName} 自由人 ${pid} 出现在前排槽位 ${slot} (规则严禁自由人进入前排)`,
        })
      }
    }
  }
  checkLiberoPositions(leftCourt, leftLiberoIds, '左队')
  checkLiberoPositions(rightCourt, rightLiberoIds, '右队')

  // 自由人不能是队长
  if (leftLiberoIds.has(state.leftCaptainMemberId)) {
    anomalies.push({
      severity: 'CRITICAL',
      type: 'LIBERO_AS_CAPTAIN',
      message: `左队将自由人 ${state.leftCaptainMemberId} 设为队长 (排球规则不允许自由人担任队长)`,
    })
  }
  if (rightLiberoIds.has(state.rightCaptainMemberId)) {
    anomalies.push({
      severity: 'CRITICAL',
      type: 'LIBERO_AS_CAPTAIN',
      message: `右队将自由人 ${state.rightCaptainMemberId} 设为队长 (排球规则不允许自由人担任队长)`,
    })
  }

  // ---- Invariant 3: 比分与终局断言 ----
  const leftScore = state.leftScore
  const rightScore = state.rightScore
  if (leftScore < 0 || rightScore < 0) {
    anomalies.push({
      severity: 'CRITICAL',
      type: 'NEGATIVE_SCORE',
      message: `比分出现负数: ${leftScore}:${rightScore}`,
    })
  }

  // 封顶分判定检查
  if (rules.capPoint && rules.capPoint < 99) {
    if (leftScore > rules.capPoint || rightScore > rules.capPoint) {
      anomalies.push({
        severity: 'CRITICAL',
        type: 'SCORE_EXCEEDS_CAP',
        message: `单局比分 ${leftScore}:${rightScore} 超过封顶分 ${rules.capPoint}`,
      })
    }
  }

  // 胜局数不能超标
  if (state.leftGameWins > rules.gamesToWin || state.rightGameWins > rules.gamesToWin) {
    anomalies.push({
      severity: 'CRITICAL',
      type: 'GAME_WINS_OVERFLOW',
      message: `胜局数溢出: 左胜 ${state.leftGameWins}, 右胜 ${state.rightGameWins}, gamesToWin=${rules.gamesToWin}`,
    })
  }

  // ---- Invariant 4: 历史栈深度检查 ----
  const stackDepth = state.historyStackDepth !== undefined ? state.historyStackDepth : (state.historyStack?.length || 0)
  if (stackDepth > 40) {
    anomalies.push({
      severity: 'SUSPICIOUS',
      type: 'HISTORY_STACK_OVERFLOW',
      message: `撤销历史栈深度 ${stackDepth} 超过上限 40`,
    })
  }

  // ---- Invariant 5: 绑定存活（需要动作前后两帧）----
  if (context.previousState) {
    anomalies.push(...auditLiberoBindingSurvival(context.previousState, state, scenario, context))
  }

  return anomalies
}

/**
 * 从 useScoreboard 的响应式引用中提取轻量状态快照（防 OOM）
 */
export function extractScoreboardSnapshot(sb) {
  return {
    leftScore: sb.leftScore.value,
    rightScore: sb.rightScore.value,
    leftGameWins: sb.leftGameWins.value,
    rightGameWins: sb.rightGameWins.value,
    currentGameNo: sb.currentGameNo.value,
    gameScores: sb.gameScores.value ? sb.gameScores.value.map((g) => ({ ...g })) : [],
    serveSide: sb.serveSide.value,
    screenLeftParticipantSide: sb.screenLeftParticipantSide?.value || 'left',
    leftTimeouts: sb.leftTimeouts.value,
    rightTimeouts: sb.rightTimeouts.value,
    leftCourt: sb.leftCourt.value ? [...sb.leftCourt.value] : [],
    rightCourt: sb.rightCourt.value ? [...sb.rightCourt.value] : [],
    leftLiberoSetup: cloneLiberoSetup(sb.leftLiberoSetup?.value),
    rightLiberoSetup: cloneLiberoSetup(sb.rightLiberoSetup?.value),
    leftCaptainMemberId: sb.captainCandidateMemberId?.value || '',
    historyStackDepth: sb.historyStack.value ? sb.historyStack.value.length : 0,
    retiredSide: sb.retiredSide.value,
    matchEnded: sb.matchEnded.value,
    winnerName: sb.winnerName.value,
    lineupReady: sb.lineupReady.value,
    finalGameSideSwitchPending: sb.finalGameSideSwitchPending.value,
    isTransitioningToNextGame: sb.isTransitioningToNextGame.value,
  }
}

/**
 * 模拟执行一场完整的无头排球比赛
 */
export async function simulateVolleyballMatch(scenario, prng, options = {}) {
  const maxTotalActions = options.maxTotalActions || 200

  const { matchId, tournamentId, rules, leftTeam, rightTeam, initialLineup } = scenario

  // 构造初始缓存
  const cachedState = normalizeMatchState({
    tournamentId,
    matchId,
    screenLeftParticipantSide: 'left',
    leftScore: 0,
    rightScore: 0,
    leftGameWins: 0,
    rightGameWins: 0,
    currentGameNo: 1,
    gameScores: [],
    serveSide: initialLineup.serveSide,
    currentGameStartServeSide: initialLineup.serveSide,
    leftTimeouts: 2,
    rightTimeouts: 2,
    leftCourt: cloneCourt(initialLineup.leftCourt),
    rightCourt: cloneCourt(initialLineup.rightCourt),
    baseLeftCourt: cloneCourt(initialLineup.leftCourt),
    baseRightCourt: cloneCourt(initialLineup.rightCourt),
    leftLiberoSetup: cloneLiberoSetup(initialLineup.leftLiberoSetup),
    rightLiberoSetup: cloneLiberoSetup(initialLineup.rightLiberoSetup),
    leftLiberoRuntime: createEmptyLiberoRuntime(),
    rightLiberoRuntime: createEmptyLiberoRuntime(),
    leftCaptainMemberId: 'A_1',
    rightCaptainMemberId: 'B_1',
    lineupReady: true,
    matchEnded: false,
    retiredSide: '',
    winnerName: '',
    historyStack: [],
    matchEvents: [],
    nextEventSeq: 1,
    lastSyncedEventSeq: 0,
  })

  // 存入 storage 供 useScoreboard 加载
  saveMatchState(matchId, cachedState)

  // 准备 useScoreboard
  // 用独立 effectScope 收集本场全部 computed/watch/响应式副作用；
  // 赛后 scope.stop() 整体释放，否则无组件实例挂载的副作用会跨场次永久残留，
  // 数百场连续仿真即耗尽 worker 堆内存（Ineffective mark-compacts OOM）
  let matchScope = effectScope()
  let sb = matchScope.run(() => useVolleyballScoreboardController())

  // 注入 match record 到 request mock
  const { request } = await import('@/utils/request')
  request.mockImplementation((url) => {
    if (url.includes('/record')) {
      return Promise.resolve({
        tournamentId,
        matchId,
        ...rules,
        left: leftTeam,
        right: rightTeam,
        gameScores: [],
        events: [],
      })
    }
    return Promise.resolve({})
  })

  // 调用 onLoad 触发完整的进入与加载流程
  const { getRegisteredOnLoadHandler } = await import('../helpers/fuzzer-env')
  const onLoadHandler = getRegisteredOnLoadHandler()
  const onLoadOptions = {
    tournamentId,
    matchId,
    leftName: leftTeam.name,
    rightName: rightTeam.name,
    bestOf: String(rules.bestOf),
    gamesToWin: String(rules.gamesToWin),
    pointsToWin: String(rules.pointsToWin),
    decidingPointsToWin: String(rules.decidingPointsToWin),
    enableDeuce: rules.enableDeuce ? '1' : '0',
    capPoint: String(rules.capPoint),
    lockToken: 'mock-token',
  }
  if (onLoadHandler) {
    await onLoadHandler(onLoadOptions)
  } else {
    sb.pageQuery = { value: { tournamentId, matchId } }
    await sb.loadMatch()
  }

  // 快进一次让初始自由人就位
  vi.advanceTimersByTime(300)

  // 存取回环：模拟"杀进程后重进比赛页"。动作中状态已由 persistState 落入
  // storage，这里销毁组合式实例并重走真实 onLoad 加载链，验证序列化/恢复
  // 层（normalizeMatchState、历史栈、自由人 runtime）不丢状态、不错位。
  // 注意：新实例构造时会向 fuzzer-env 注册新的 onLoad 处理器，重入必须
  // 取最新注册的处理器（旧处理器绑定在已 stop 的旧实例上）。
  async function reenterMatchFromStorage() {
    matchScope.stop()
    vi.clearAllTimers()
    matchScope = effectScope()
    sb = matchScope.run(() => useVolleyballScoreboardController())
    const freshHandler = getRegisteredOnLoadHandler()
    if (freshHandler) {
      await freshHandler(onLoadOptions)
    } else {
      sb.pageQuery = { value: { tournamentId, matchId } }
      await sb.loadMatch()
    }
    // onLoad 处理器在 loadMatch（fire-and-forget）完成前即返回：必须冲刷微任务
    // 队列并等待场地就位，否则重入后立刻提取快照会得到空场地（竞态，2/100 命中）
    for (let i = 0; i < 50; i++) {
      await Promise.resolve()
      if (sb.leftCourt.value.filter(Boolean).length === 6 && sb.lineupReady.value) break
      vi.advanceTimersByTime(50)
    }
    if (process.env.FUZZ_DEBUG_REENTER === '1') {
      const redirectCalls = globalThis.uni?.redirectTo?.mock?.calls?.length
      console.log(`[REENTER] seed=${prng.seed} courts=${sb.leftCourt.value.filter(Boolean).length}/6 ` +
        `lineupReady=${sb.lineupReady.value} gameNo=${sb.currentGameNo.value} ` +
        `matchEnded=${sb.matchEnded.value} redirects=${redirectCalls}`)
    }
  }

  const actionHistory = []
  const recordedAnomalies = []
  const matchStats = {
    reloads: 0,
    sideSwitchConfirmed: 0,
    sideSwitchKept: 0,
    deepUndos: 0,
    hostileSubs: 0,
    hostileRejected: 0,
    timeouts: 0,
    capHits: 0,
    rotationAdjusts: 0,
    gamesPlayed: 1,
  }
  let totalActionCount = 0

  // 检查初始状态不变式
  const initialSnapshot = extractScoreboardSnapshot(sb)
  const initialAnomalies = auditStateInvariants(initialSnapshot, scenario, { step: 0, phase: 'initial' })
  if (initialAnomalies.length) {
    recordedAnomalies.push({
      step: 0,
      action: 'INIT',
      anomalies: initialAnomalies,
      stateSnapshot: initialSnapshot,
    })
  }

  // 推进小局间轮换的辅助函数
  function handleBetweenGameTransition() {
    if (sb.matchEnded.value) return
    vi.clearAllTimers()

    // 模拟确认下一局轮次就绪
    sb.lineupReady.value = true
    sb.isTransitioningToNextGame.value = false
    sb.leftScore.value = 0
    sb.rightScore.value = 0
    sb.leftTimeouts.value = 2
    sb.rightTimeouts.value = 2
    if (sb.finalGameSideSwitchPending) {
      sb.finalGameSideSwitchPending.value = false
    }
  }

  // 比赛主循环
  // FUZZ_TRACE=1 时逐动作落盘全量状态快照，用于换边/自由人类异常的逐帧溯源
  const traceEnabled = process.env.FUZZ_TRACE === '1'
  const traceFrames = []
  function traceFrame(step, action) {
    if (!traceEnabled) return
    const snap = sb.buildSnapshot()
    traceFrames.push({
      step,
      action,
      score: `${snap.leftScore}:${snap.rightScore}`,
      serveSide: snap.serveSide,
      screenLeftParticipantSide: snap.screenLeftParticipantSide,
      leftCourt: snap.leftCourt,
      rightCourt: snap.rightCourt,
      baseLeftCourt: snap.baseLeftCourt,
      baseRightCourt: snap.baseRightCourt,
      leftLiberoRuntime: snap.leftLiberoRuntime,
      rightLiberoRuntime: snap.rightLiberoRuntime,
      leftLiberoSetup: snap.leftLiberoSetup,
      rightLiberoSetup: snap.rightLiberoSetup,
    })
  }

  while (!sb.matchEnded.value && totalActionCount < maxTotalActions) {
    totalActionCount++
    const beforeSnapshot = extractScoreboardSnapshot(sb)

    // 1. 决胜局 8 分换边弹窗优先处理（80% 确认换边 / 20% 保持本半场，
    //    覆盖 keepCurrentDisplaySide 分支——它有独立的倒计时与已处理标记）
    if (sb.finalGameSideSwitchPending.value) {
      const keepCurrentSide = prng.randBool(0.2)
      actionHistory.push({ step: totalActionCount, action: keepCurrentSide ? 'KEEP_CURRENT_SIDE' : 'CONFIRM_SIDE_SWITCH', score: `${sb.leftScore.value}:${sb.rightScore.value}` })
      if (keepCurrentSide) {
        sb.keepCurrentDisplaySide()
        matchStats.sideSwitchKept++
      } else {
        sb.confirmDisplaySideSwitch()
        matchStats.sideSwitchConfirmed++
      }
      vi.advanceTimersByTime(200)

      const switchSnapshot = extractScoreboardSnapshot(sb)
      const switchAnomalies = auditStateInvariants(switchSnapshot, scenario, {
        step: totalActionCount,
        action: keepCurrentSide ? 'KEEP_CURRENT_SIDE' : 'CONFIRM_SIDE_SWITCH',
        previousState: beforeSnapshot,
      })
      if (switchAnomalies.length) {
        recordedAnomalies.push({ step: totalActionCount, action: 'CONFIRM_SIDE_SWITCH', anomalies: switchAnomalies, stateSnapshot: switchSnapshot })
      }
      traceFrame(totalActionCount, 'CONFIRM_SIDE_SWITCH')
      continue
    }

    // 2. 队长确认弹窗优先处理
    if (sb.isCaptainPromptActive.value) {
      actionHistory.push({ step: totalActionCount, action: 'CONFIRM_CAPTAIN', side: sb.captainPromptSide.value })
      sb.confirmCaptainSelection()
      vi.advanceTimersByTime(200)
      const captainSnapshot = extractScoreboardSnapshot(sb)
      const captainAnomalies = auditStateInvariants(captainSnapshot, scenario, {
        step: totalActionCount,
        action: 'CONFIRM_CAPTAIN',
        previousState: beforeSnapshot,
      })
      if (captainAnomalies.length) {
        recordedAnomalies.push({ step: totalActionCount, action: 'CONFIRM_CAPTAIN', anomalies: captainAnomalies, stateSnapshot: captainSnapshot })
      }
      traceFrame(totalActionCount, 'CONFIRM_CAPTAIN')
      continue
    }

    // 3. 局间转换处理
    if (sb.isTransitioningToNextGame.value) {
      handleBetweenGameTransition()
      const transitionSnapshot = extractScoreboardSnapshot(sb)
      const transitionAnomalies = auditStateInvariants(transitionSnapshot, scenario, {
        step: totalActionCount,
        action: 'NEXT_GAME_TRANSITION',
        previousState: beforeSnapshot,
      })
      if (transitionAnomalies.length) {
        recordedAnomalies.push({ step: totalActionCount, action: 'NEXT_GAME_TRANSITION', anomalies: transitionAnomalies, stateSnapshot: transitionSnapshot })
      }
      traceFrame(totalActionCount, 'NEXT_GAME_TRANSITION')
      continue
    }

    // 3b. 0:0 首发轮次整体修正（每场至少覆盖一次）。显式动作允许
    // pairIndexes 旋转，但必须证明 libero id 仍随队存活。
    if (sb.canAdjustStartingRotation.value && matchStats.rotationAdjusts === 0) {
      const rotationSide = prng.choice(['left', 'right'])
      const direction = prng.choice(['clockwise', 'counterclockwise'])
      actionHistory.push({
        step: totalActionCount,
        action: 'ROTATE_STARTING_LINEUP',
        side: rotationSide,
        direction,
      })
      sb.rotateStartingLineup(rotationSide, direction)
      vi.advanceTimersByTime(200)
      matchStats.rotationAdjusts++

      const rotationSnapshot = extractScoreboardSnapshot(sb)
      const rotationAnomalies = auditStateInvariants(rotationSnapshot, scenario, {
        step: totalActionCount,
        action: 'ROTATE_STARTING_LINEUP',
        previousState: beforeSnapshot,
        allowPairIndexChange: true,
      })
      if (rotationAnomalies.length) {
        recordedAnomalies.push({ step: totalActionCount, action: 'ROTATE_STARTING_LINEUP', anomalies: rotationAnomalies, stateSnapshot: rotationSnapshot })
      }
      traceFrame(totalActionCount, 'ROTATE_STARTING_LINEUP')
      continue
    }

    // 4. Monte Carlo 动作生成
    const roll = prng.next()

    if (roll < 0.68) {
      // 68% 概率: 得分 (SCORE)
      const scoringSide = prng.choice(['left', 'right'])
      const scoreBefore = [sb.leftScore.value, sb.rightScore.value]
      const serveBefore = sb.serveSide.value

      sb.addScore(scoringSide)
      vi.advanceTimersByTime(200) // 越过 150ms 节流限制

      const scoreAfter = [sb.leftScore.value, sb.rightScore.value]
      const actionItem = {
        step: totalActionCount,
        action: 'SCORE',
        side: scoringSide,
        scoreBefore,
        scoreAfter,
        serveBefore,
        serveAfter: sb.serveSide.value,
      }
      actionHistory.push(actionItem)

      // 发球轮转断言：得分方即该回合胜方，发球方得分则继续发球，
      // 否则交换到得分方。此前审计器不校验轮转一致性。
      if (
        !sb.matchEnded.value && sb.lineupReady.value
        && (scoreAfter[0] + scoreAfter[1]) > (scoreBefore[0] + scoreBefore[1])
      ) {
        const expectedServe = serveBefore === scoringSide
          ? scoringSide
          : (serveBefore === 'left' ? 'right' : 'left')
        if (actionItem.serveAfter !== expectedServe) {
          recordedAnomalies.push({
            step: totalActionCount,
            action: 'SCORE',
            anomalies: [{
              severity: 'CRITICAL',
              type: 'SERVE_ROTATION_MISMATCH',
              message: `得分后发球方 ${actionItem.serveAfter} 与轮转期望 ${expectedServe} 不一致（得分方 ${scoringSide}，原发球方 ${serveBefore}）`,
            }],
            stateSnapshot: extractScoreboardSnapshot(sb),
          })
        }
      }
      if (rules.capPoint && rules.capPoint < 99 && (scoreAfter[0] === rules.capPoint || scoreAfter[1] === rules.capPoint)) {
        matchStats.capHits++
      }

      // 常规不变式审计
      const scoreSnapshot = extractScoreboardSnapshot(sb)
      const stepAnomalies = auditStateInvariants(scoreSnapshot, scenario, {
        ...actionItem,
        previousState: beforeSnapshot,
      })
      if (stepAnomalies.length) {
        recordedAnomalies.push({ step: totalActionCount, action: 'SCORE', anomalies: stepAnomalies, stateSnapshot: scoreSnapshot })
      }
    } else if (roll < 0.80) {
      // 12% 概率: 撤销 (UNDO)
      if (sb.historyStack.value && sb.historyStack.value.length > 0) {
        // 8% 概率深撤销（连续 3~5 步）：覆盖历史栈深处的恢复一致性
        const deepUndo = prng.randBool(0.08)
        const undoTimes = deepUndo ? prng.randInt(3, 5) : prng.randBool(0.3) ? 2 : 1
        if (deepUndo) matchStats.deepUndos++
        for (let u = 0; u < undoTimes; u++) {
          if (!sb.historyStack.value.length) break
          sb.undo()
          vi.advanceTimersByTime(350) // 覆盖 undo 的 300ms 节流，保持深撤销覆盖
        }
        actionHistory.push({
          step: totalActionCount,
          action: 'UNDO',
          times: undoTimes,
          scoreNow: `${sb.leftScore.value}:${sb.rightScore.value}`,
        })

        const undoSnapshot = extractScoreboardSnapshot(sb)
        const stepAnomalies = auditStateInvariants(undoSnapshot, scenario, {
          step: totalActionCount,
          action: 'UNDO',
          previousState: beforeSnapshot,
          // 撤销是历史回滚，绑定可合法回到更早的快照
          allowBindingChange: true,
        })
        if (stepAnomalies.length) {
          recordedAnomalies.push({ step: totalActionCount, action: 'UNDO', anomalies: stepAnomalies, stateSnapshot: undoSnapshot })
        }
      }
    } else if (roll < 0.92) {
      // 12% 概率: 常规换人 (SUBSTITUTION)
      const subSide = prng.choice(['left', 'right'])
      const currentCourt = subSide === 'left' ? sb.leftCourt.value : sb.rightCourt.value
      // 换边后屏幕左右对应的参赛队交换，必须按当前屏侧解析花名册，
      // 否则会向状态机送入异队球员 ID（真实裁判 UI 不可能产生该输入）
      const flipped = sb.screenLeftParticipantSide?.value === 'right'
      const team = (subSide === 'left') !== flipped ? leftTeam : rightTeam

      // 找替补球员 (符合 FIVB 规则)
      const benchPlayers = team.members.filter((m) => sb.canSelectBenchPlayer(subSide, m.id))
      if (benchPlayers.length > 0) {
        const inPlayer = prng.choice(benchPlayers)
        // 挑选可以换入该替补的合法槽位 (符合 FIVB 15.6 对位通道锁定，支持复合换人)
        const eligibleSlots = []
        for (let s = 0; s < 6; s++) {
          if (sb.canPlayerSubstituteSlot(subSide, inPlayer.id, s)) {
            eligibleSlots.push(s)
          }
        }

        if (eligibleSlots.length > 0) {
          const targetSlot = prng.choice(eligibleSlots)
          const outPlayerId = currentCourt[targetSlot]

          sb.selectBench(subSide, inPlayer.id)
          sb.handleCourtSlot(subSide, targetSlot)
          vi.advanceTimersByTime(200)

          actionHistory.push({
            step: totalActionCount,
            action: 'SUBSTITUTION',
            side: subSide,
            in: inPlayer.id,
            out: outPlayerId,
            slot: targetSlot,
          })

          const subSnapshot = extractScoreboardSnapshot(sb)
          const stepAnomalies = auditStateInvariants(subSnapshot, scenario, {
            step: totalActionCount,
            action: 'SUBSTITUTION',
            previousState: beforeSnapshot,
          })
          if (stepAnomalies.length) {
            recordedAnomalies.push({ step: totalActionCount, action: 'SUBSTITUTION', anomalies: stepAnomalies, stateSnapshot: subSnapshot })
          }
        }
      }
    } else if (roll < 0.97) {
      // 5% 概率: 暂停 (TIMEOUT)
      const timeoutSide = prng.choice(['left', 'right'])
      const remaining = timeoutSide === 'left' ? sb.leftTimeouts.value : sb.rightTimeouts.value
      if (remaining > 0) {
        sb.requestTimeout(timeoutSide)
        vi.advanceTimersByTime(100)
        matchStats.timeouts++
        actionHistory.push({ step: totalActionCount, action: 'TIMEOUT', side: timeoutSide })
      }
    } else {
      // 3% 概率: 恶意/非法输入（异队花名册 + 任意槽位）。真实裁判 UI 不会产生
      // 这类输入，但状态机必须自行防御（§5.1.2 名册外球员放行即属此类的教训）
      matchStats.hostileSubs++
      const hostileSide = prng.choice(['left', 'right'])
      const flippedHostile = sb.screenLeftParticipantSide?.value === 'right'
      // 故意选与该屏侧不匹配的异队花名册
      const hostileTeam = (hostileSide === 'left') !== flippedHostile ? rightTeam : leftTeam
      const intruder = prng.choice(hostileTeam.members)
      const hostileSlot = prng.randInt(0, 5)
      let hostileThrew = false
      try {
        sb.selectBench(hostileSide, intruder.id)
        sb.handleCourtSlot(hostileSide, hostileSlot)
        vi.advanceTimersByTime(200)
      } catch (err) {
        hostileThrew = true
        recordedAnomalies.push({
          step: totalActionCount,
          action: 'HOSTILE_SUB',
          anomalies: [{
            severity: 'SUSPICIOUS',
            type: 'HOSTILE_INPUT_THREW',
            message: `非法换人输入抛出异常（应静默拒绝）: ${err?.message || err}`,
          }],
        })
      }
      // 清理选择残留，避免污染后续合法动作
      sb.selectedBench.value = { side: '', memberId: '' }
      const hostileSnapshot = extractScoreboardSnapshot(sb)
      const hostileAnomalies = auditStateInvariants(hostileSnapshot, scenario, {
        step: totalActionCount,
        action: 'HOSTILE_SUB',
        previousState: beforeSnapshot,
      })
      const intruderOnCourt = hostileSnapshot.leftCourt.includes(intruder.id)
        || hostileSnapshot.rightCourt.includes(intruder.id)
      // 判定"被接受"只看异队球员是否出现在【被攻击屏侧】的场上；
      // 球员出现在自己队半场属于合法状态，不能计入
      const hostileCourt = hostileSide === 'left' ? hostileSnapshot.leftCourt : hostileSnapshot.rightCourt
      const intruderOnHostileCourt = hostileCourt.includes(intruder.id)
      if (process.env.FUZZ_DEBUG_HOSTILE === '1') {
        const inLeft = sb.leftTeam.value.members.some((m) => m.id === intruder.id)
        const inRight = sb.rightTeam.value.members.some((m) => m.id === intruder.id)
        console.log(`[HOSTILE] step=${totalActionCount} side=${hostileSide} intruder=${intruder.id} slot=${hostileSlot} canSelect=${sb.canSelectBenchPlayer(hostileSide, intruder.id)} inLeftRoster=${inLeft} inRightRoster=${inRight} screenLeft=${sb.screenLeftParticipantSide?.value} flipped=${flippedHostile} onCourt=${intruderOnHostileCourt}`)
      }
      if (intruderOnHostileCourt) {
        hostileAnomalies.push({
          severity: 'CRITICAL',
          type: 'HOSTILE_INPUT_ACCEPTED',
          message: `异队球员 ${intruder.id} 通过直接输入被换上 ${hostileSide} 队 ${hostileSlot} 号槽位，状态机未拒绝`,
        })
      }
      if (hostileAnomalies.length) {
        recordedAnomalies.push({ step: totalActionCount, action: 'HOSTILE_SUB', anomalies: hostileAnomalies, stateSnapshot: hostileSnapshot })
      } else {
        matchStats.hostileRejected++
      }
      actionHistory.push({
        step: totalActionCount,
        action: 'HOSTILE_SUB',
        side: hostileSide,
        intruder: intruder.id,
        slot: hostileSlot,
        rejected: !intruderOnHostileCourt && !hostileThrew,
      })
    }

    traceFrame(totalActionCount, actionHistory[actionHistory.length - 1]?.action || 'NOOP')

    // 存取回环触发：2% 概率模拟杀进程重进，并在恢复后立即审计状态一致性。
    // 仅在稳定执裁态触发：局间过渡/弹窗窗口 lineupReady=false，此时重入会走
    // 首发页分支（无 applyState），空场状态还会被 persistState 固化（2/100 实测）
    if (
      !sb.matchEnded.value && sb.lineupReady.value
      && !sb.isTransitioningToNextGame.value
      && !sb.isCaptainPromptActive.value
      && !sb.finalGameSideSwitchPending.value
      && prng.randBool(0.02)
    ) {
      matchStats.reloads++
      const preReloadSnapshot = extractScoreboardSnapshot(sb)
      await reenterMatchFromStorage()
      const reloadSnapshot = extractScoreboardSnapshot(sb)
      const reloadAnomalies = auditStateInvariants(reloadSnapshot, scenario, {
        step: totalActionCount,
        action: 'REENTER_RELOAD',
        previousState: preReloadSnapshot,
      })
      if (reloadAnomalies.length) {
        recordedAnomalies.push({
          step: totalActionCount,
          action: 'REENTER_RELOAD',
          anomalies: reloadAnomalies,
          stateSnapshot: reloadSnapshot,
        })
      }
    }
  }

  // 比赛结束结算检查
  const finalSnapshot = extractScoreboardSnapshot(sb)
  const finalAnomalies = auditStateInvariants(finalSnapshot, scenario, { step: totalActionCount, phase: 'final' })
  if (finalAnomalies.length) {
    recordedAnomalies.push({ step: totalActionCount, action: 'FINAL_AUDIT', anomalies: finalAnomalies, stateSnapshot: finalSnapshot })
  }

  // FUZZ_TRACE=1 时将逐帧状态落盘，供异常溯源
  if (traceEnabled && traceFrames.length) {
    try {
      const fsMod = await import('node:fs')
      const pathMod = await import('node:path')
      const traceDir = pathMod.resolve(process.cwd(), '../outputs/fuzz-volleyball')
      if (!fsMod.existsSync(traceDir)) fsMod.mkdirSync(traceDir, { recursive: true })
      fsMod.writeFileSync(
        pathMod.join(traceDir, `trace-${prng.seed}.json`),
        JSON.stringify({ seed: prng.seed, frames: traceFrames }, null, 1),
        'utf8'
      )
    } catch (_) { /* 忽略文件系统错误 */ }
  }

  // 彻底清理本场比赛的所有悬挂定时器、缓存、mock 调用记录与响应式副作用，防止跨比赛内存泄漏
  // 关键：uni.setStorageSync 等是 vi.fn mock，会永久保留每次调用的实参（全量状态 +
  // 40 条历史快照，约 3MB/次），不清的话单场 200 次保存即累积约 600MB，多场必然 OOM
  vi.clearAllTimers()
  vi.clearAllMocks()
  globalThis.uni.clearStorageSync()
  matchScope.stop()
  // 每场强制 major GC：本仿真每动作产生约数 MB 浮动垃圾（全量状态序列化、
  // 历史快照深拷贝），V8 惰性回收会让堆在线性涨满前触发 OOM；
  // 需要 NODE_OPTIONS=--expose-gc 注入 gc 能力（run-fuzz-batch.mjs 已注入）
  if (typeof globalThis.gc === 'function') globalThis.gc()

  return {
    matchId,
    seed: prng.seed,
    rules,
    winner: sb.winnerName.value,
    leftWins: sb.leftGameWins.value,
    rightWins: sb.rightGameWins.value,
    gameScores: sb.gameScores.value,
    totalActions: totalActionCount,
    actionHistory,
    anomalies: recordedAnomalies,
    matchStats: {
      ...matchStats,
      gamesPlayed: Number(sb.currentGameNo.value || 1),
      decidingGameReached: Number(sb.currentGameNo.value || 1) >= Number(rules.bestOf || 3),
    },
    hasCritical: recordedAnomalies.some((a) => a.anomalies.some((item) => item.severity === 'CRITICAL')),
    hasSuspicious: recordedAnomalies.some((a) => a.anomalies.some((item) => item.severity === 'SUSPICIOUS')),
  }
}

/**
 * 批量执行多场排球混沌比赛并统计输出
 */
export async function runFuzzerBatch(matchCount = 10, options = {}) {
  const baseSeed = options.baseSeed || Math.floor(Math.random() * 1000000)
  const startTime = Date.now()

  const results = []
  const criticalReports = []
  const suspiciousReports = []

  let totalRallies = 0
  let totalSubstitutions = 0
  let totalUndos = 0

  for (let i = 1; i <= matchCount; i++) {
    const matchSeed = baseSeed + i * 9973
    const prng = createPRNG(matchSeed)
    const scenario = generateMatchScenario(prng, i)

    if (i % 5 === 0 || i === 1) {
      console.log(`  [Batch] Simulating match ${i}/${matchCount}...`)
    }

    const matchResult = await simulateVolleyballMatch(scenario, prng, options)
    results.push(matchResult)

    // 动作统计
    for (const a of matchResult.actionHistory) {
      if (a.action === 'SCORE') totalRallies++
      if (a.action === 'SUBSTITUTION') totalSubstitutions++
      if (a.action === 'UNDO') totalUndos++
    }

    if (matchResult.hasCritical) {
      criticalReports.push(matchResult)
    } else if (matchResult.hasSuspicious) {
      suspiciousReports.push(matchResult)
    }

    if (options.onProgress && i % Math.max(1, Math.floor(matchCount / 10)) === 0) {
      options.onProgress({
        current: i,
        total: matchCount,
        criticalCount: criticalReports.length,
        suspiciousCount: suspiciousReports.length,
      })
    }
  }

  const durationMs = Date.now() - startTime

  // 覆盖度证据：统计稀有分支是否真的被走到（否则"全净"证明力不足）
  const coverage = {
    totalReloads: 0,
    totalSideSwitchConfirmed: 0,
    totalSideSwitchKept: 0,
    totalDeepUndos: 0,
    totalHostileSubs: 0,
    totalHostileRejected: 0,
    totalTimeouts: 0,
    totalRotationAdjusts: 0,
    totalCapHits: 0,
    matchesDecidingGameReached: 0,
    gamesPlayedHistogram: {},
  }
  for (const r of results) {
    const ms = r.matchStats || {}
    coverage.totalReloads += ms.reloads || 0
    coverage.totalSideSwitchConfirmed += ms.sideSwitchConfirmed || 0
    coverage.totalSideSwitchKept += ms.sideSwitchKept || 0
    coverage.totalDeepUndos += ms.deepUndos || 0
    coverage.totalHostileSubs += ms.hostileSubs || 0
    coverage.totalHostileRejected += ms.hostileRejected || 0
    coverage.totalTimeouts += ms.timeouts || 0
    coverage.totalRotationAdjusts += ms.rotationAdjusts || 0
    coverage.totalCapHits += ms.capHits || 0
    if (ms.decidingGameReached) coverage.matchesDecidingGameReached++
    const gp = String(ms.gamesPlayed || 0)
    coverage.gamesPlayedHistogram[gp] = (coverage.gamesPlayedHistogram[gp] || 0) + 1
  }

  const summary = {
    baseSeed,
    matchCount,
    durationMs,
    stats: {
      totalRallies,
      totalSubstitutions,
      totalUndos,
      criticalMatches: criticalReports.length,
      suspiciousMatches: suspiciousReports.length,
      cleanMatches: matchCount - criticalReports.length - suspiciousReports.length,
    },
    criticalSummary: criticalReports.map((r) => ({
      matchId: r.matchId,
      seed: r.seed,
      anomalies: r.anomalies.map((a) => ({ step: a.step, action: a.action, details: a.anomalies })),
    })),
    suspiciousSummary: suspiciousReports.map((r) => ({
      matchId: r.matchId,
      seed: r.seed,
      anomalies: r.anomalies.map((a) => ({ step: a.step, action: a.action, details: a.anomalies })),
    })),
    coverage,
  }

  // 自动将报告落盘供 Agent 审查。outputDir 可重定向（单测用它隔离，
  // 避免冒烟小样覆写批量批次的合并视图——§5.3.3 同类事故预防）
  try {
    const fs = await import('node:fs')
    const path = await import('node:path')
    const outDir = options.outputDir
      ? path.resolve(options.outputDir)
      : path.resolve(process.cwd(), '../outputs/fuzz-volleyball')
    if (!fs.existsSync(outDir)) {
      fs.mkdirSync(outDir, { recursive: true })
    }
    fs.writeFileSync(path.join(outDir, 'fuzz-summary.json'), JSON.stringify(summary, null, 2), 'utf8')
    if (criticalReports.length > 0 || suspiciousReports.length > 0) {
      fs.writeFileSync(
        path.join(outDir, 'fuzz-anomalies.json'),
        JSON.stringify({ critical: criticalReports, suspicious: suspiciousReports }, null, 2),
        'utf8'
      )
    }
  } catch (_) {
    // 忽略文件系统错误
  }

  return {
    ...summary,
    criticalReports,
    suspiciousReports,
  }
}
