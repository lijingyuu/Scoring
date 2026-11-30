/**
 * 跨设备恢复续局轮转测试公共骨架（2026-11-07 排球生产事故复刻）。
 *
 * 只提供确定性场景数据与断言工具，不做任何 mock 注册——vi.mock 必须留在
 * .test.js 文件内（vitest 提升 + 文件级作用域）。挂载方式沿用
 * scoreboard-fivb-sub.test.js 的无头 useScoreboard 驱动：真实 addScore/undo/
 * applyState 全链路，不经任何纯函数替身。
 */
import { vi } from 'vitest'
import { effectScope } from 'vue'
import {
  createEmptyLiberoRuntime,
  normalizeMatchState,
} from '@/pages/volleyball/match-state'
import { useScoreboard } from '@/pages/volleyball/composables/useScoreboard'

export const MATCH_ID = 'm_recovery_incident_1107'
export const TOURNAMENT_ID = 't_recovery_incident_1107'

export const OPENING_LEFT_COURT = Object.freeze(['A1', 'A2', 'A3', 'A4', 'A5', 'A6'])
export const OPENING_RIGHT_COURT = Object.freeze(['B1', 'B2', 'B3', 'B4', 'B5', 'B6'])
export const LEFT_LIBERO_ID = 'L1'
export const RIGHT_LIBERO_ID = 'L2'

/** 事故配置：自由人同一人占双 role（libero1Id === libero2Id），对角副攻对 [5,0] / [4,1]。 */
export function buildIncidentTeams() {
  return {
    leftTeam: {
      id: 'team_left',
      name: '事故左队',
      members: [
        { id: 'A1', name: '左-1号', jerseyNumber: 1, captain: true },
        { id: 'A2', name: '左-2号', jerseyNumber: 2 },
        { id: 'A3', name: '左-3号', jerseyNumber: 3 },
        { id: 'A4', name: '左-4号', jerseyNumber: 4 },
        { id: 'A5', name: '左-5号', jerseyNumber: 5 },
        { id: 'A6', name: '左-6号', jerseyNumber: 6 },
        { id: LEFT_LIBERO_ID, name: '左-自由人', jerseyNumber: 7, libero: true },
      ],
    },
    rightTeam: {
      id: 'team_right',
      name: '事故右队',
      members: [
        { id: 'B1', name: '右-1号', jerseyNumber: 1, captain: true },
        { id: 'B2', name: '右-2号', jerseyNumber: 2 },
        { id: 'B3', name: '右-3号', jerseyNumber: 3 },
        { id: 'B4', name: '右-4号', jerseyNumber: 4 },
        { id: 'B5', name: '右-5号', jerseyNumber: 5 },
        { id: 'B6', name: '右-6号', jerseyNumber: 6 },
        { id: RIGHT_LIBERO_ID, name: '右-自由人', jerseyNumber: 7, libero: true },
      ],
    },
  }

}

/**
 * 事故开局态：两队满编开局阵、右队先发（这是事故序列推到 7:12 左发球的
 * 前提——首个 L 得分即换发）。自由人绑定按事故数据：左 [5,0] 同人双 role、右 [4,1]。
 */
export function buildInitialIncidentState() {
  return normalizeMatchState({
    tournamentId: TOURNAMENT_ID,
    matchId: MATCH_ID,
    screenLeftParticipantSide: 'left',
    leftScore: 0,
    rightScore: 0,
    leftGameWins: 0,
    rightGameWins: 0,
    currentGameNo: 1,
    gameScores: [],
    serveSide: 'right',
    currentGameStartServeSide: 'right',
    leftTimeouts: 2,
    rightTimeouts: 2,
    leftCourt: [...OPENING_LEFT_COURT],
    rightCourt: [...OPENING_RIGHT_COURT],
    baseLeftCourt: [...OPENING_LEFT_COURT],
    baseRightCourt: [...OPENING_RIGHT_COURT],
    leftLiberoSetup: { pairIndexes: [5, 0], libero1Id: LEFT_LIBERO_ID, libero2Id: LEFT_LIBERO_ID },
    rightLiberoSetup: { pairIndexes: [4, 1], libero1Id: RIGHT_LIBERO_ID, libero2Id: RIGHT_LIBERO_ID },
    leftLiberoRuntime: createEmptyLiberoRuntime(),
    rightLiberoRuntime: createEmptyLiberoRuntime(),
    leftCaptainMemberId: 'A1',
    rightCaptainMemberId: 'B1',
    lineupReady: true,
    matchEnded: false,
    retiredSide: '',
    winnerName: '',
    historyStack: [],
    matchEvents: [],
    nextEventSeq: 1,
    lastSyncedEventSeq: 0,
  })
}

/**
 * 无头创建记分板实例（真实 composable，真实 addScore/undo）。fivb 测试同款：
 * 直接 applyState 注入缓存态，不触发 onLoad/loadMatch（离线设备语境）。
 */
export function createScoreboardInstance(teams, state) {
  const scope = effectScope()
  const sb = scope.run(() => useScoreboard())
  sb.leftTeam.value = teams.leftTeam
  sb.rightTeam.value = teams.rightTeam
  sb.applyState(state)
  sb.lineupReady.value = true
  sb.settleAllLiberoStates()
  return { sb, scope }
}

/** 从恢复缓存（buildRecoveredCacheFromRecord 产物）重建第二台设备的记分板。 */
export function resumeFromRecoveredCache(cache, teams) {
  return createScoreboardInstance(teams, cache)
}

/**
 * 事故真实动作序列（L=左得分 / R=右得分，(O)=该球换发由引擎自行推导）：
 *   L(O) L L R(O) R R R L(O) L L(两分被undo) R(O) R(被undo)
 *   L(O) R(O) R L(O) R(O) R R R R L(O)
 * 终态 7:12 左发球；左队净换发轮转 5 次、右队 4 次（两队相位错开是事故关键特征）。
 */
export const INCIDENT_SEQUENCE = Object.freeze([
  { side: 'left' },                          // 1  L(O)
  { side: 'left' },                          // 2  L
  { side: 'left' },                          // 3  L
  { side: 'right' },                         // 4  R(O)
  { side: 'right' },                         // 5  R
  { side: 'right' },                         // 6  R
  { side: 'right' },                         // 7  R
  { side: 'left' },                          // 8  L(O)
  { side: 'left', plays: 2, undoAfter: 2 },  // 9-10 L L → 这两分被撤销
  { side: 'right' },                         // 11 R(O)
  { side: 'right', undoAfter: 1 },           // 12 R → 被撤销
  { side: 'left' },                          // 13 L(O)
  { side: 'right' },                         // 14 R(O)（左队自由人盖住 A1 触发队长弹窗，由 harness 代裁判确认）
  { side: 'right' },                         // 15 R
  { side: 'left' },                          // 16 L(O)
  { side: 'right' },                         // 17 R(O)
  { side: 'right' },                         // 18 R
  { side: 'right' },                         // 19 R
  { side: 'right' },                         // 20 R
  { side: 'right' },                         // 21 R
  { side: 'left' },                          // 22 L(O) → 7:12 左发球（自由人盖住 A1，队长弹窗再次确认）
])

/** 从 useScoreboard 响应式引用提取对局相关字段快照（双实例对照的最小可比集）。 */
export function extractGameplayFrame(sb) {
  return {
    leftScore: sb.leftScore.value,
    rightScore: sb.rightScore.value,
    serveSide: sb.serveSide.value,
    currentGameStartServeSide: sb.currentGameStartServeSide.value,
    leftTimeouts: sb.leftTimeouts.value,
    rightTimeouts: sb.rightTimeouts.value,
    leftCourt: [...sb.leftCourt.value],
    rightCourt: [...sb.rightCourt.value],
    baseLeftCourt: [...sb.baseLeftCourt.value],
    baseRightCourt: [...sb.baseRightCourt.value],
    leftLiberoSetup: JSON.parse(JSON.stringify(sb.leftLiberoSetup.value)),
    rightLiberoSetup: JSON.parse(JSON.stringify(sb.rightLiberoSetup.value)),
    leftLiberoRuntime: JSON.parse(JSON.stringify(sb.leftLiberoRuntime.value)),
    rightLiberoRuntime: JSON.parse(JSON.stringify(sb.rightLiberoRuntime.value)),
    leftCaptainMemberId: sb.leftCaptainMemberId.value,
    rightCaptainMemberId: sb.rightCaptainMemberId.value,
  }
}

export const GAMEPLAY_FIELDS = Object.freeze(Object.keys(extractGameplayFrame({
  leftScore: { value: 0 },
  rightScore: { value: 0 },
  serveSide: { value: '' },
  currentGameStartServeSide: { value: '' },
  leftTimeouts: { value: 0 },
  rightTimeouts: { value: 0 },
  leftCourt: { value: [] },
  rightCourt: { value: [] },
  baseLeftCourt: { value: [] },
  baseRightCourt: { value: [] },
  leftLiberoSetup: { value: {} },
  rightLiberoSetup: { value: {} },
  leftLiberoRuntime: { value: {} },
  rightLiberoRuntime: { value: {} },
  leftCaptainMemberId: { value: '' },
  rightCaptainMemberId: { value: '' },
})))

/** 把恢复缓存映射为与 extractGameplayFrame 同构的可比视图。 */
export function gameplayViewOfCache(cache) {
  const view = {}
  for (const field of GAMEPLAY_FIELDS) {
    view[field] = cache ? JSON.parse(JSON.stringify(cache[field])) : cache
  }
  return view
}

function valuesEqual(a, b) {
  if (Array.isArray(a) || Array.isArray(b)) return JSON.stringify(a) === JSON.stringify(b)
  if (a && b && typeof a === 'object' && typeof b === 'object') {
    return JSON.stringify(a) === JSON.stringify(b)
  }
  return a === b
}

/** 双帧逐字段对照，返回不匹配字段清单（空数组 = 完全一致）。 */
export function compareGameplayFrames(a, b) {
  const mismatches = []
  for (const field of GAMEPLAY_FIELDS) {
    if (!valuesEqual(a[field], b[field])) {
      mismatches.push({ field, actual: a[field], expected: b[field] })
    }
  }
  return mismatches
}

/**
 * 驱动真实 addScore/undo 打完事故序列；逐基本动作落帧，供逐帧不变量审计与检查点断言。
 * 200/350ms 推进越过 addScore 150ms 与 undo 300ms 节流（fake timers）。
 *
 * 自由人投影盖住场上队长时，引擎会入队「选择场上队长」弹窗并阻塞记分——
 * 与 fuzzer 的 CONFIRM_CAPTAIN 动作一致，此处代裁判确认首个候选（球衣号最小）。
 */
export function playScoreboardSequence(sb) {
  const frames = []
  const capture = (label) => frames.push({ label, frame: extractGameplayFrame(sb) })
  const confirmCaptainPrompts = () => {
    let confirmNo = 0
    while (sb.isCaptainPromptActive.value) {
      sb.confirmCaptainSelection()
      vi.advanceTimersByTime(200)
      confirmNo += 1
    }
    return confirmNo
  }
  capture('开局 0:0 右发球')
  let actionNo = 0
  for (const step of INCIDENT_SEQUENCE) {
    const plays = step.plays || 1
    for (let p = 0; p < plays; p += 1) {
      sb.addScore(step.side)
      vi.advanceTimersByTime(200)
      confirmCaptainPrompts()
      actionNo += 1
      capture(`#${actionNo} addScore(${step.side})`)
    }
    for (let u = 0; u < (step.undoAfter || 0); u += 1) {
      sb.undo()
      vi.advanceTimersByTime(350)
      confirmCaptainPrompts()
      capture(`#${actionNo} undo#${u + 1}`)
    }
  }
  return frames
}

/**
 * 场景 6 公共不变量：live/base 六槽唯一、非空、属本方名册；
 * base 不得含自由人（法理阵容不含自由人）；live 自由人全场至多一人且不出现在前排。
 */
export function collectCourtViolations(frame, teams, contextLabel = '') {
  const violations = []
  const prefix = contextLabel ? `[${contextLabel}] ` : ''
  const rosterIds = (team) => new Set((team.members || []).map((m) => m.id))
  const nonLiberoIds = (team) => new Set((team.members || []).filter((m) => !m.libero).map((m) => m.id))

  function auditCourt(court, allowedIds, label) {
    if (!Array.isArray(court) || court.length !== 6) {
      violations.push(`${prefix}${label} 槽位数量异常: 期望 6，实际 ${court && court.length}`)
      return
    }
    const seen = new Set()
    court.forEach((id, slot) => {
      if (!id) {
        violations.push(`${prefix}${label} slot${slot} 为空`)
        return
      }
      if (seen.has(id)) {
        violations.push(`${prefix}${label} 存在重复球员 ${id}（slot${slot}）`)
      }
      seen.add(id)
      if (!allowedIds.has(id)) {
        violations.push(`${prefix}${label} slot${slot} 球员 ${id} 不属于本方法理名册`)
      }
    })
  }

  const leftRoster = rosterIds(teams.leftTeam)
  const leftField = nonLiberoIds(teams.leftTeam)
  const rightRoster = rosterIds(teams.rightTeam)
  const rightField = nonLiberoIds(teams.rightTeam)

  auditCourt(frame.leftCourt, leftRoster, '左队 live court')
  auditCourt(frame.rightCourt, rightRoster, '右队 live court')
  auditCourt(frame.baseLeftCourt, leftField, '左队 base court')
  auditCourt(frame.baseRightCourt, rightField, '右队 base court')

  // 自由人投影：至多一人、绝不出现在前排（slot 0-2）
  const leftLiberoCount = frame.leftCourt.filter((id) => id === LEFT_LIBERO_ID).length
  const rightLiberoCount = frame.rightCourt.filter((id) => id === RIGHT_LIBERO_ID).length
  if (leftLiberoCount > 1) {
    violations.push(`${prefix}左队自由人 ${LEFT_LIBERO_ID} 同时出现 ${leftLiberoCount} 次`)
  }
  if (rightLiberoCount > 1) {
    violations.push(`${prefix}右队自由人 ${RIGHT_LIBERO_ID} 同时出现 ${rightLiberoCount} 次`)
  }
  for (const slot of [0, 1, 2]) {
    if (frame.leftCourt[slot] === LEFT_LIBERO_ID) {
      violations.push(`${prefix}左队自由人出现在前排 slot${slot}`)
    }
    if (frame.rightCourt[slot] === RIGHT_LIBERO_ID) {
      violations.push(`${prefix}右队自由人出现在前排 slot${slot}`)
    }
  }
  // 跨队串场
  for (const [side, court, otherIds, label] of [
    ['左', frame.leftCourt, rightRoster, '左队'],
    ['右', frame.rightCourt, leftRoster, '右队'],
  ]) {
    for (const id of court) {
      if (id && otherIds.has(id)) {
        violations.push(`${prefix}${label} 场上出现异队球员 ${id}`)
      }
    }
  }
  return violations
}

/**
 * 用记分板实际产生的事件构造服务端 GET /record 结构（status=0、gameScores=[]）。
 * 事件整体 +2 序号并在头部注入 roster/lineup 引导帧——生产中首个设备确认入场时
 * 引导帧已先行落库（seq 1/2），比分事件从 seq 3 起。
 */
export function buildServerRecordFromScoreboard(sb, teams, { status = 0 } = {}) {
  const localEvents = (sb.matchEvents.value || []).map((item) => ({
    eventSeq: item.seq,
    eventType: item.type,
    gameNo: item.gameNo,
    leftScore: item.leftScore,
    rightScore: item.rightScore,
    serveSide: item.serveSide,
    payloadJson: JSON.stringify(item.payload || {}),
  }))
  const shiftedEvents = localEvents.map((item) => ({ ...item, eventSeq: item.eventSeq + 2 }))
  const memberView = (member) => ({
    id: member.id,
    name: member.name,
    jerseyNumber: member.jerseyNumber,
    captain: !!member.captain,
    libero: !!member.libero,
  })
  const bootstrapEvents = [
    {
      eventSeq: 1,
      eventType: 'roster_snapshot',
      gameNo: 1,
      leftScore: 0,
      rightScore: 0,
      serveSide: 'right',
      payloadJson: JSON.stringify({
        leftMembers: teams.leftTeam.members.map(memberView),
        rightMembers: teams.rightTeam.members.map(memberView),
      }),
    },
    {
      eventSeq: 2,
      eventType: 'lineup_snapshot',
      gameNo: 1,
      leftScore: 0,
      rightScore: 0,
      serveSide: 'right',
      payloadJson: JSON.stringify({
        left: {
          court: [...OPENING_LEFT_COURT],
          middlePairIndexes: [5, 0],
          libero1Id: LEFT_LIBERO_ID,
          libero2Id: LEFT_LIBERO_ID,
        },
        right: {
          court: [...OPENING_RIGHT_COURT],
          middlePairIndexes: [4, 1],
          libero1Id: RIGHT_LIBERO_ID,
          libero2Id: RIGHT_LIBERO_ID,
        },
        serveSide: 'right',
      }),
    },
  ]
  return {
    tournamentId: TOURNAMENT_ID,
    matchId: MATCH_ID,
    bestOf: 3,
    gamesToWin: 2,
    pointsToWin: 25,
    decidingPointsToWin: 15,
    enableDeuce: true,
    capPoint: 99,
    status,
    scoreDisplay: '',
    gameScores: [],
    left: teams.leftTeam,
    right: teams.rightTeam,
    events: [...bootstrapEvents, ...shiftedEvents],
  }
}

/**
 * 场景 5：把 record 中最后一帧（eventSeq 最大的带 runtime 帧）runtime 的
 * baseLeftCourt/baseRightCourt 字段删掉，模拟旧客户端事件帧不携带 base。
 */
export function stripBaseCourtsFromLatestRuntimeFrame(record) {
  const events = record.events.map((item) => ({ ...item }))
  const newestFirst = [...events].sort((a, b) => Number(b.eventSeq || 0) - Number(a.eventSeq || 0))
  for (const event of newestFirst) {
    let payload
    try {
      payload = JSON.parse(event.payloadJson)
    } catch (_) {
      continue
    }
    if (payload && payload.runtime && typeof payload.runtime === 'object') {
      delete payload.runtime.baseLeftCourt
      delete payload.runtime.baseRightCourt
      event.payloadJson = JSON.stringify(payload)
      break
    }
  }
  return { ...record, events }
}

/** rotateCourt 的顺时针置换：new[i] = old[perm[i]]。 */
export function rotateCourtArray(court) {
  const perm = [3, 0, 1, 4, 5, 2]
  return perm.map((index) => (Array.isArray(court) ? court[index] : undefined))
}
