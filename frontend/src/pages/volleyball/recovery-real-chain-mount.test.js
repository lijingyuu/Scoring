import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { mountLineup } from '../../../tests/helpers/lineup-mount'
import { getMaxRecoveredEventSeq } from './score-recovery'
import { loadMatchState, saveMatchState, normalizeMatchState } from './match-state'
import {
  MATCH_ID,
  TOURNAMENT_ID,
  OPENING_LEFT_COURT,
  OPENING_RIGHT_COURT,
  LEFT_LIBERO_ID,
  RIGHT_LIBERO_ID,
  buildIncidentTeams,
  buildInitialIncidentState,
  buildServerRecordFromScoreboard,
  collectCourtViolations,
  compareGameplayFrames,
  createScoreboardInstance,
  extractGameplayFrame,
  gameplayViewOfCache,
  playScoreboardSequence,
  resumeFromRecoveredCache,
  rotateCourtArray,
} from '../../../tests/chaos/volleyball-recovery-harness'

// ===== 2026-11-07 事故·真实挂载链路回归 =====
// recovery-resume-rotation.test.js 走 buildRecoveredCacheFromRecord → 直接 applyState
// 的简化路径，恰好绕过 lineup.vue。本文件补上缺失的一环：真实挂载 lineup.vue，
// 让恢复缓存真实流经 buildStateFromLineupConfig 的 keepRecoveredLiveBase 守卫后再落盘，
// 验证跨设备恢复不再把局中相位 base/serveSide 覆盖成服务端开局阵（phase-0）。
// 只写测试不改生产代码；若红，区分「测试写错」vs「修复有洞」并如实报告。

/**
 * 服务端 GET /lineup-config 的开局（phase-0）配置：阵容 = 开局六人、
 * 自由人绑定 = 事故配置（同人双 role）、开局右发。事故根因即恢复链路曾把
 * 恢复态 base/serveSide 无条件覆盖成这份配置。
 */
function buildOpeningLineupConfigResponse() {
  return {
    config: {
      serveSide: 'right',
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
    },
  }
}

describe('排球跨设备恢复·真实挂载 lineup.vue 全链路回归（2026-11-07 事故）', () => {
  const createdScopes = []
  let lineupWrapper = null

  function replayIncident(teams) {
    const instance = createScoreboardInstance(teams, buildInitialIncidentState())
    createdScopes.push(instance.scope)
    playScoreboardSequence(instance.sb)
    const interruptedFrame = extractGameplayFrame(instance.sb)
    const record = buildServerRecordFromScoreboard(instance.sb, teams, { status: 0 })
    return { sb: instance.sb, interruptedFrame, record }
  }

  /** 单步记分 + 代裁判确认队长弹窗（自由人盖住队长时引擎会阻塞记分）。 */
  function stepAndCapture(sb, side) {
    sb.addScore(side)
    vi.advanceTimersByTime(200)
    while (sb.isCaptainPromptActive.value) {
      sb.confirmCaptainSelection()
      vi.advanceTimersByTime(200)
    }
    return extractGameplayFrame(sb)
  }

  /** mock /record 与 /lineup-config 后按真实进入参数挂载 lineup.vue。 */
  async function mountLineupForRecovery({ record, lineupConfig }) {
    const { request } = await import('@/utils/request')
    request.mockImplementation((url) => {
      const target = String(url)
      if (target.includes('/record')) return Promise.resolve(record)
      if (target.includes('/lineup-config')) return Promise.resolve(lineupConfig)
      return Promise.resolve({})
    })
    globalThis.uni.redirectTo.mockClear()
    lineupWrapper = await mountLineup({ matchId: MATCH_ID, tournamentId: TOURNAMENT_ID })
    return lineupWrapper
  }

  /** 事故中断帧的已知相位常量（左 5 步 / 右 4 步，两队相位错开）。 */
  const PHASE_LEFT_BASE = ['A2', 'A3', 'A6', 'A1', 'A4', 'A5']
  const PHASE_RIGHT_BASE = ['B3', 'B6', 'B5', 'B2', 'B1', 'B4']

  beforeEach(() => {
    vi.useFakeTimers()
    globalThis.uni.clearStorageSync()
  })

  afterEach(() => {
    if (lineupWrapper) {
      lineupWrapper.unmount()
      lineupWrapper = null
    }
    for (const scope of createdScopes.splice(0)) {
      scope.stop()
    }
    vi.clearAllTimers()
    globalThis.uni.clearStorageSync()
  })

  // ------------------------------------------------------------------
  // 场景 A：事故复刻·跨设备恢复（本地无缓存 → 挂 lineup → 落盘 → 进记分板）
  // ------------------------------------------------------------------
  it('跨设备恢复：lineup.vue 真实链路落盘的恢复态保留局中相位，续打一分与实时连打双实例一致', async () => {
    const teams = buildIncidentTeams()
    const { sb, interruptedFrame, record } = replayIncident(teams)

    // 新设备：本地无任何缓存（loadMatchState 返回 null）
    globalThis.uni.clearStorageSync()
    await mountLineupForRecovery({ record, lineupConfig: buildOpeningLineupConfigResponse() })

    // 有比分进度 → 自动续跳记分板（goToScoreboard → redirectTo）
    expect(globalThis.uni.redirectTo).toHaveBeenCalledTimes(1)
    expect(String(globalThis.uni.redirectTo.mock.calls[0][0].url)).toContain('/pages/volleyball/scoreboard')

    // 落盘恢复态断言：必须经过 lineup.vue 的 buildStateFromLineupConfig
    const persisted = loadMatchState(MATCH_ID)
    expect(persisted).toBeTruthy()
    expect(persisted.lineupReady).toBe(true)
    expect(persisted.currentGameNo).toBe(1)
    expect(persisted.runtimeRecovered).toBe(true)
    // 修复核心：base 保持局中相位（左 5 步 / 右 4 步），未被 phase-0 开局阵覆盖
    expect(persisted.baseLeftCourt).toEqual(PHASE_LEFT_BASE)
    expect(persisted.baseRightCourt).toEqual(PHASE_RIGHT_BASE)
    // 发球方同属 live 字段：保留 cache 当前值（7:12 左发球）
    expect(persisted.serveSide).toBe('left')
    expect(persisted.currentGameStartServeSide).toBe('right')
    // live court / 自由人 role 锚定未被重锚破坏
    expect(persisted.leftCourt).toEqual(['A2', 'A3', 'A6', 'L1', 'A4', 'A5'])
    expect(persisted.rightCourt).toEqual(['B3', 'B6', 'B5', 'L2', 'B1', 'B4'])
    expect(persisted.leftLiberoRuntime).toEqual({
      role1SlotIndex: 3, role2SlotIndex: 2, role1PlayerId: 'A1', role2PlayerId: 'A6',
    })
    expect(persisted.rightLiberoRuntime).toEqual({
      role1SlotIndex: 3, role2SlotIndex: 2, role1PlayerId: 'B2', role2PlayerId: 'B5',
    })
    // 落盘帧全字段与中断帧一致、无场地违例
    expect(compareGameplayFrames(gameplayViewOfCache(persisted), interruptedFrame)).toEqual([])
    expect(collectCourtViolations(gameplayViewOfCache(persisted), teams, '落盘恢复态')).toEqual([])

    // 从落盘 state 进记分板（settle 重锚 = 事故引爆点），与中断帧全字段一致
    const resumed = resumeFromRecoveredCache(persisted, teams)
    createdScopes.push(resumed.scope)
    const resumedFrame = extractGameplayFrame(resumed.sb)
    expect(compareGameplayFrames(resumedFrame, interruptedFrame)).toEqual([])

    // 续打一分：右队换发（事故同款动作），只右队转一步、role 锚定正确
    const after = stepAndCapture(resumed.sb, 'right')
    expect(after.serveSide).toBe('right')
    expect(after.baseRightCourt).toEqual(rotateCourtArray(resumedFrame.baseRightCourt))
    expect(after.baseRightCourt).toEqual(['B2', 'B3', 'B6', 'B1', 'B4', 'B5'])
    expect(after.baseLeftCourt).toEqual(resumedFrame.baseLeftCourt)
    expect(after.leftCourt).toEqual(resumedFrame.leftCourt)
    expect(after.leftLiberoRuntime).toEqual(resumedFrame.leftLiberoRuntime)
    expect(after.rightLiberoRuntime).toEqual({
      role1SlotIndex: 0, role2SlotIndex: 5, role1PlayerId: 'B2', role2PlayerId: 'B5',
    })
    expect(after.rightLiberoRuntime.role1PlayerId).toBe(after.baseRightCourt[after.rightLiberoRuntime.role1SlotIndex])
    expect(after.rightLiberoRuntime.role2PlayerId).toBe(after.baseRightCourt[after.rightLiberoRuntime.role2SlotIndex])
    // 本相位两个 role 分别在前排/发球位，自由人离场，live = base
    expect(after.rightCourt).toEqual(after.baseRightCourt)
    expect(collectCourtViolations(after, teams, '恢复后右队换发')).toEqual([])

    // 与「不中断直接续打」双实例对照：全字段一致
    const twinAfter = stepAndCapture(sb, 'right')
    expect(compareGameplayFrames(after, twinAfter)).toEqual([])
  })

  // ------------------------------------------------------------------
  // 场景 B：同会话标志丢失变体（快照无 runtimeRecovered 但 lineupReady=true）
  // ------------------------------------------------------------------
  it('同会话标志丢失：快照缺 runtimeRecovered 时守卫第二条件仍保留局中相位 base/serveSide', async () => {
    const teams = buildIncidentTeams()
    const { sb, interruptedFrame, record } = replayIncident(teams)

    // 构造本地缓存 = 中断帧记分板快照，但删掉 runtimeRecovered（模拟
    // buildSnapshot 不序列化该标志），lineupReady=true，事件已全量同步（同会话）
    const snapshot = sb.buildSnapshot()
    delete snapshot.runtimeRecovered
    snapshot.lineupReady = true
    const maxSeq = getMaxRecoveredEventSeq(record)
    snapshot.lastSyncedEventSeq = maxSeq
    snapshot.nextEventSeq = maxSeq + 1
    globalThis.uni.clearStorageSync()
    saveMatchState(MATCH_ID, snapshot)

    await mountLineupForRecovery({ record, lineupConfig: buildOpeningLineupConfigResponse() })

    // 同会话活局恢复同样自动续跳记分板
    expect(globalThis.uni.redirectTo).toHaveBeenCalledTimes(1)

    const persisted = loadMatchState(MATCH_ID)
    expect(persisted).toBeTruthy()
    expect(persisted.lineupReady).toBe(true)
    // 标志确实丢了，恢复只能靠守卫第二条件（lineupReady && base 有成员）
    expect(persisted.runtimeRecovered).toBeFalsy()
    expect(persisted.baseLeftCourt).toEqual(PHASE_LEFT_BASE)
    expect(persisted.baseRightCourt).toEqual(PHASE_RIGHT_BASE)
    expect(persisted.serveSide).toBe('left')
    expect(persisted.currentGameStartServeSide).toBe('right')
    expect(persisted.leftCourt).toEqual(['A2', 'A3', 'A6', 'L1', 'A4', 'A5'])
    // 草稿语境按远端配置补齐（lineupReady=true → 无本地草稿）
    expect(persisted.draftLeftCourt).toEqual([...OPENING_LEFT_COURT])
    expect(persisted.draftRightCourt).toEqual([...OPENING_RIGHT_COURT])
    expect(persisted.draftServeSide).toBe('right')
    expect(collectCourtViolations(gameplayViewOfCache(persisted), teams, 'B 落盘恢复态')).toEqual([])
    expect(compareGameplayFrames(gameplayViewOfCache(persisted), interruptedFrame)).toEqual([])

    // 进记分板 + 续打一分（右队换发）：与中断帧/实时连打一致
    const resumed = resumeFromRecoveredCache(persisted, teams)
    createdScopes.push(resumed.scope)
    expect(compareGameplayFrames(extractGameplayFrame(resumed.sb), interruptedFrame)).toEqual([])

    const after = stepAndCapture(resumed.sb, 'right')
    expect(after.serveSide).toBe('right')
    expect(after.baseRightCourt).toEqual(['B2', 'B3', 'B6', 'B1', 'B4', 'B5'])
    expect(after.baseLeftCourt).toEqual(PHASE_LEFT_BASE)
    expect(collectCourtViolations(after, teams, 'B 恢复后右队换发')).toEqual([])
    const twinAfter = stepAndCapture(sb, 'right')
    expect(compareGameplayFrames(after, twinAfter)).toEqual([])
  })

  // ------------------------------------------------------------------
  // 场景 C：下一局填写语境回归（lineupReady=false，守卫不得误伤正常填写流程）
  // ------------------------------------------------------------------
  it('下一局填写语境：lineupReady=false 的跨局缓存仍取远端配置，draft 为远端开局阵', async () => {
    const teams = buildIncidentTeams()
    const { sb, record: baseRecord } = replayIncident(teams)

    // 从 7:12 续打到左队 25:12 完局（真实 finishGame → 进入第 2 局过渡语境）
    for (let i = 0; i < 18; i += 1) {
      stepAndCapture(sb, 'left')
    }
    expect(sb.gameScores.value).toHaveLength(1)
    expect(sb.gameScores.value[0]).toMatchObject({ gameNo: 1, leftScore: 25, winnerSide: 'left' })
    expect(sb.lineupReady.value).toBe(false)
    expect(sb.currentGameNo.value).toBe(2)

    const record = {
      ...baseRecord,
      gameScores: sb.gameScores.value.map((item) => ({ ...item })),
    }
    const maxSeq = getMaxRecoveredEventSeq(record)
    const staleSnapshot = sb.buildSnapshot()
    expect(staleSnapshot.serveSide).toBe('left')

    // 跨局过渡缓存：lineupReady=false、携带局中相位 base/serveSide 残留、
    // 无草稿与自由人线索（hasLocalLineupDraft=false → 走远端配置补齐）
    globalThis.uni.clearStorageSync()
    saveMatchState(MATCH_ID, normalizeMatchState({
      tournamentId: TOURNAMENT_ID,
      matchId: MATCH_ID,
      currentGameNo: staleSnapshot.currentGameNo,
      screenLeftParticipantSide: staleSnapshot.screenLeftParticipantSide,
      lineupReady: false,
      serveSide: staleSnapshot.serveSide,
      currentGameStartServeSide: staleSnapshot.currentGameStartServeSide,
      baseLeftCourt: staleSnapshot.baseLeftCourt,
      baseRightCourt: staleSnapshot.baseRightCourt,
      matchEvents: staleSnapshot.matchEvents,
      lastSyncedEventSeq: maxSeq,
      nextEventSeq: maxSeq + 1,
    }))

    // 第 2 局服务端配置：开局阵、右发（刻意与残留 serveSide='left' 相异以证明取远端）
    await mountLineupForRecovery({ record, lineupConfig: buildOpeningLineupConfigResponse() })

    // 不自动续跳：下一局填写语境留在填写页
    expect(globalThis.uni.redirectTo).not.toHaveBeenCalled()

    const persisted = loadMatchState(MATCH_ID)
    expect(persisted).toBeTruthy()
    expect(persisted.lineupReady).toBe(false)
    expect(persisted.currentGameNo).toBe(2)
    // base/draft/serveSide 取远端配置，局中相位残留被丢弃（守卫未误伤）
    expect(persisted.baseLeftCourt).toEqual([...OPENING_LEFT_COURT])
    expect(persisted.baseRightCourt).toEqual([...OPENING_RIGHT_COURT])
    expect(persisted.draftLeftCourt).toEqual([...OPENING_LEFT_COURT])
    expect(persisted.draftRightCourt).toEqual([...OPENING_RIGHT_COURT])
    expect(persisted.serveSide).toBe('right')
    expect(persisted.currentGameStartServeSide).toBe('right')
    expect(persisted.draftServeSide).toBe('right')
    // 无自由人线索的跨局缓存由远端配置播种绑定
    expect(persisted.leftLiberoSetup.pairIndexes).toEqual([5, 0])
    expect(persisted.rightLiberoSetup.pairIndexes).toEqual([4, 1])
    expect(collectCourtViolations(gameplayViewOfCache(persisted), teams, 'C 下一局填写态')).toEqual([])
  })
})
