import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { setupFuzzerEnvironment } from '../../../tests/helpers/fuzzer-env'

// 1. 初始化全局垫片（无头 uni / 内存存储）
setupFuzzerEnvironment()

vi.mock('@dcloudio/uni-app', () => ({
  onLoad: vi.fn(),
  onUnload: vi.fn(),
  onBackPress: vi.fn(),
  onReady: vi.fn(),
  onShow: vi.fn(),
  onHide: vi.fn(),
}))

vi.mock('@/utils/request', () => ({
  request: vi.fn(() => Promise.resolve({})),
}))

vi.mock('@/composables/useScoreAnnouncer', () => ({
  useScoreAnnouncer: () => ({
    announceScore: vi.fn(),
    isScoreMuted: { value: true },
    toggleScoreMuted: vi.fn(),
  }),
}))

vi.mock('@/store/auth', () => ({
  authState: { user: { id: 'referee_1', name: '裁判员' } },
  guardProfileBeforeAction: vi.fn(() => true),
}))

vi.mock('@/utils/match-guard', () => ({
  requireMatchOperator: vi.fn(() => true),
}))

vi.mock('@/utils/match-lock', () => ({
  acquireMatchLockWithRetry: vi.fn(() => Promise.resolve({ success: true, editable: true, sameSession: true })),
  releaseMatchLock: vi.fn(() => Promise.resolve()),
  startMatchLockHeartbeat: vi.fn(() => () => {}),
  loadMatchLockToken: vi.fn(() => 'mock-token'),
  createMatchLockToken: vi.fn(() => 'mock-token'),
  saveMatchLockToken: vi.fn(),
  clearMatchLockToken: vi.fn(),
  matchLockHeader: vi.fn(() => ({})),
}))

import { buildRecoveredCacheFromRecord } from './score-recovery'
import {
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
  stripBaseCourtsFromLatestRuntimeFrame,
} from '../../../tests/chaos/volleyball-recovery-harness'

// ===== 2026-11-07 排球生产事故复刻 =====
// 事故：第 1 局 7:12（左发球）时裁判设备离线，另一台设备跨设备恢复
// （GET /record 拉全量事件 → buildRecoveredCacheFromRecord → 恢复缓存 → 继续记分），
// 恢复后第一个记分事件把阵容写坏：base 被重置回开局原阵 / 轮转方向与队伍错配 /
// 自由人 role 槽位沿用旧帧，leftCourt 出现同一 memberId 两次。
// 本组测试驱动真实 addScore/undo/applyState 复刻事故动作序列，验证当前 dev 代码对
// 恢复路径的免疫性；失败用例如实红，不放宽断言。

describe('排球跨设备恢复续局轮转回归（2026-11-07 事故复刻）', () => {
  const createdScopes = []

  function createInstance(teams, state) {
    const instance = createScoreboardInstance(teams, state)
    createdScopes.push(instance.scope)
    return instance
  }

  function resume(teams, cache) {
    const instance = resumeFromRecoveredCache(cache, teams)
    createdScopes.push(instance.scope)
    return instance
  }

  /** 打完事故序列到 7:12 中断点，返回实例与中断帧/record。 */
  function replayIncident(teams) {
    const { sb } = createInstance(teams, buildInitialIncidentState())
    playScoreboardSequence(sb)
    const interruptedFrame = extractGameplayFrame(sb)
    const record = buildServerRecordFromScoreboard(sb, teams, { status: 0 })
    return { sb, interruptedFrame, record }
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

  beforeEach(() => {
    vi.useFakeTimers()
  })

  afterEach(() => {
    for (const scope of createdScopes.splice(0)) {
      scope.stop()
    }
    vi.clearAllTimers()
    globalThis.uni.clearStorageSync()
  })

  // ------------------------------------------------------------------
  // 场景 1：完整复刻事故序列 + record 重建缓存一致性
  // ------------------------------------------------------------------
  describe('场景 1: 事故序列完整复刻与全量恢复一致性', () => {
    it('打出事故真实序列（含两处撤销）到 7:12 左发球，全程每帧六槽唯一', () => {
      const teams = buildIncidentTeams()
      const { sb } = createInstance(teams, buildInitialIncidentState())
      const frames = playScoreboardSequence(sb)

      // 场景 6 公共不变量：任何一帧 live/base 六槽唯一、名册合法、自由人投影合法
      const violations = frames.flatMap(({ label, frame }) => collectCourtViolations(frame, teams, label))
      expect(violations).toEqual([])

      const final = frames[frames.length - 1].frame
      expect(final.leftScore).toBe(7)
      expect(final.rightScore).toBe(12)
      expect(final.serveSide).toBe('left')
    })

    it('中断帧轮转相位：左 base 转 5 步、右 base 转 4 步（两队相位错开），撤销可精确回退', () => {
      const teams = buildIncidentTeams()
      const { sb } = createInstance(teams, buildInitialIncidentState())
      const frames = playScoreboardSequence(sb)
      const byLabel = (label) => frames.find((item) => item.label === label).frame
      const final = frames[frames.length - 1].frame

      // 左队 5 次换发轮转（不得回开局原阵）、右队 4 次
      expect(final.baseLeftCourt).toEqual(['A2', 'A3', 'A6', 'A1', 'A4', 'A5'])
      expect(final.baseRightCourt).toEqual(['B3', 'B6', 'B5', 'B2', 'B1', 'B4'])
      // live 阵容：自由人同人双 role 只投影一个，后排 slot3
      expect(final.leftCourt).toEqual(['A2', 'A3', 'A6', 'L1', 'A4', 'A5'])
      expect(final.rightCourt).toEqual(['B3', 'B6', 'B5', 'L2', 'B1', 'B4'])
      // role 槽位锚定：roleNPlayerId 指向 base 对应槽位的法理球员
      expect(final.leftLiberoRuntime).toEqual({
        role1SlotIndex: 3, role2SlotIndex: 2, role1PlayerId: 'A1', role2PlayerId: 'A6',
      })
      expect(final.rightLiberoRuntime).toEqual({
        role1SlotIndex: 3, role2SlotIndex: 2, role1PlayerId: 'B2', role2PlayerId: 'B5',
      })

      // 检查点：第 8 球后 4:4 左发球，左 base 两步、右 base 一步
      const after8 = byLabel('#8 addScore(left)')
      expect(after8.leftScore).toBe(4)
      expect(after8.rightScore).toBe(4)
      expect(after8.serveSide).toBe('left')
      expect(after8.baseLeftCourt).toEqual(['A5', 'A4', 'A1', 'A6', 'A3', 'A2'])
      expect(after8.baseRightCourt).toEqual(['B4', 'B1', 'B2', 'B5', 'B6', 'B3'])

      // 第 9-10 球两分被撤销后必须精确回到第 8 球帧
      const afterUndo2 = byLabel('#10 undo#2')
      expect(compareGameplayFrames(afterUndo2, after8)).toEqual([])
      // 第 12 球被撤销后：右队 5 分、右发球（第 11 球换发的轮转保留）
      const afterUndo3 = byLabel('#12 undo#1')
      expect(afterUndo3.leftScore).toBe(4)
      expect(afterUndo3.rightScore).toBe(5)
      expect(afterUndo3.serveSide).toBe('right')
    })

    it('record(status=0, gameScores=[]) 重建缓存与中断前实时态完全一致，不回开局阵', () => {
      const teams = buildIncidentTeams()
      const { sb, interruptedFrame, record } = replayIncident(teams)

      expect(record.status).toBe(0)
      expect(record.gameScores).toEqual([])

      const cache = buildRecoveredCacheFromRecord(record, 1)
      expect(cache.runtimeRecovered).toBe(true)
      expect(cache.currentGameNo).toBe(1)
      expect(cache.leftScore).toBe(7)
      expect(cache.rightScore).toBe(12)

      // 全字段逐项对照：live/base court、liberoRuntime、serveSide、超时、队长
      expect(compareGameplayFrames(gameplayViewOfCache(cache), interruptedFrame)).toEqual([])

      // 轮转相位显式断言：恢复出的 base 必须保持左 5 步 / 右 4 步
      expect(cache.baseLeftCourt).toEqual(interruptedFrame.baseLeftCourt)
      expect(cache.baseRightCourt).toEqual(interruptedFrame.baseRightCourt)
      expect(cache.serveSide).toBe('left')
      // 恢复缓存不得引入重复 memberId
      expect(collectCourtViolations(gameplayViewOfCache(cache), teams, '重建缓存')).toEqual([])
    })
  })

  // ------------------------------------------------------------------
  // 场景 2：恢复后继续记分，换发在右队（事故同款动作）
  // ------------------------------------------------------------------
  describe('场景 2: 恢复后换发在右队（事故同款动作）', () => {
    it('恢复帧续打：右队得分换发只转右队 base 一步、方向与实时连打一致，左队纹丝不动', () => {
      const teams = buildIncidentTeams()
      const { sb, interruptedFrame, record } = replayIncident(teams)
      const cache = buildRecoveredCacheFromRecord(record, 1)

      // 恢复态 applyState 进新记分板实例
      const resumed = resume(teams, cache)
      const resumedFrame = extractGameplayFrame(resumed.sb)
      expect(compareGameplayFrames(resumedFrame, interruptedFrame)).toEqual([])

      const after = stepAndCapture(resumed.sb, 'right')

      // 换发成立
      expect(after.serveSide).toBe('right')
      // 只有右队 base 转一步且方向正确（顺时针置换一步，与实时连打同款）
      expect(after.baseRightCourt).toEqual(rotateCourtArray(resumedFrame.baseRightCourt))
      expect(after.baseRightCourt).toEqual(['B2', 'B3', 'B6', 'B1', 'B4', 'B5'])
      // 左队 base / live / runtime 完全不动
      expect(after.baseLeftCourt).toEqual(resumedFrame.baseLeftCourt)
      expect(after.leftCourt).toEqual(resumedFrame.leftCourt)
      expect(after.leftLiberoRuntime).toEqual(resumedFrame.leftLiberoRuntime)
      expect(after.leftLiberoSetup).toEqual(resumedFrame.leftLiberoSetup)
      // role 槽位只有右队步进一格且保持对位对（3→0、2→5 仍互为对角）
      expect(after.rightLiberoRuntime).toEqual({
        role1SlotIndex: 0, role2SlotIndex: 5, role1PlayerId: 'B2', role2PlayerId: 'B5',
      })
      // roleNPlayerId 锚定正确：指向新 base 相应槽位的法理球员
      expect(after.rightLiberoRuntime.role1PlayerId).toBe(after.baseRightCourt[after.rightLiberoRuntime.role1SlotIndex])
      expect(after.rightLiberoRuntime.role2PlayerId).toBe(after.baseRightCourt[after.rightLiberoRuntime.role2SlotIndex])
      // 本阶段两个 role 分别在前排/发球位，自由人整体离场，live = base
      expect(after.rightCourt).toEqual(after.baseRightCourt)
      // 全场无重复 id
      expect(collectCourtViolations(after, teams, '恢复后右队换发')).toEqual([])

      // 双实例对照：与实时连打（不中断直接续打）的全字段一致
      const twinAfter = stepAndCapture(sb, 'right')
      expect(compareGameplayFrames(after, twinAfter)).toEqual([])
    })
  })

  // ------------------------------------------------------------------
  // 场景 3：恢复后继续记分，换发在左队（变体）
  // ------------------------------------------------------------------
  describe('场景 3: 恢复后换发在左队（变体）', () => {
    it('右队先换发到右、随后左队得分换发：左转右不转，左队相位恰好回开局阵', () => {
      const teams = buildIncidentTeams()
      const { sb, interruptedFrame, record } = replayIncident(teams)
      const cache = buildRecoveredCacheFromRecord(record, 1)

      const resumed = resume(teams, cache)
      const resumedFrame = extractGameplayFrame(resumed.sb)
      expect(compareGameplayFrames(resumedFrame, interruptedFrame)).toEqual([])

      // 先右队得分换发（serve: left → right），随后左队得分换发（serve: right → left）
      const afterRight = stepAndCapture(resumed.sb, 'right')
      expect(afterRight.serveSide).toBe('right')
      const afterLeft = stepAndCapture(resumed.sb, 'left')

      // 换发在左队成立
      expect(afterLeft.serveSide).toBe('left')
      // 只有左队 base 转一步（5+1 步 → 回开局原阵），右队保持场景 2 之后的相位
      expect(afterLeft.baseLeftCourt).toEqual(rotateCourtArray(afterRight.baseLeftCourt))
      expect(afterLeft.baseLeftCourt).toEqual(['A1', 'A2', 'A3', 'A4', 'A5', 'A6'])
      expect(afterLeft.baseRightCourt).toEqual(afterRight.baseRightCourt)
      expect(afterLeft.baseRightCourt).toEqual(['B2', 'B3', 'B6', 'B1', 'B4', 'B5'])
      // 右队 base/runtime 纹丝不动；live 仅因全局发球方翻到左队，
      // 右队 slot5（1号位）自由人恢复投影（L2 换回 B5），这是发球方驱动的合法重投影
      expect(afterLeft.baseRightCourt).toEqual(afterRight.baseRightCourt)
      expect(afterLeft.rightLiberoRuntime).toEqual(afterRight.rightLiberoRuntime)
      expect(afterLeft.rightCourt).toEqual(['B2', 'B3', 'B6', 'B1', 'B4', 'L2'])
      // 左队 role 槽位步进一格（3→0、2→5）且 roleNPlayerId 锚定 base
      expect(afterLeft.leftLiberoRuntime).toEqual({
        role1SlotIndex: 0, role2SlotIndex: 5, role1PlayerId: 'A1', role2PlayerId: 'A6',
      })
      expect(afterLeft.leftLiberoRuntime.role1PlayerId).toBe(afterLeft.baseLeftCourt[afterLeft.leftLiberoRuntime.role1SlotIndex])
      expect(afterLeft.leftLiberoRuntime.role2PlayerId).toBe(afterLeft.baseLeftCourt[afterLeft.leftLiberoRuntime.role2SlotIndex])
      // 左队两个 role 分别在前排/发球位，自由人离场，live = base = 开局阵
      expect(afterLeft.leftCourt).toEqual(['A1', 'A2', 'A3', 'A4', 'A5', 'A6'])
      // 全场无重复 id
      expect(collectCourtViolations(afterLeft, teams, '恢复后左队换发')).toEqual([])

      // 双实例对照：实时连打 right → left，全字段一致
      stepAndCapture(sb, 'right')
      const twinAfterLeft = stepAndCapture(sb, 'left')
      expect(compareGameplayFrames(afterLeft, twinAfterLeft)).toEqual([])
    })
  })

  // ------------------------------------------------------------------
  // 场景 4：恢复后立即 undo（变体）
  // ------------------------------------------------------------------
  describe('场景 4: 恢复后立即撤销', () => {
    it('恢复帧 addScore 后 undo，状态（含阵容与自由人槽位）完全回到恢复帧', () => {
      const teams = buildIncidentTeams()
      const { interruptedFrame, record } = replayIncident(teams)
      const cache = buildRecoveredCacheFromRecord(record, 1)

      const resumed = resume(teams, cache)
      const resumedFrame = extractGameplayFrame(resumed.sb)
      expect(compareGameplayFrames(resumedFrame, interruptedFrame)).toEqual([])

      stepAndCapture(resumed.sb, 'right')
      resumed.sb.undo()
      vi.advanceTimersByTime(350)
      while (resumed.sb.isCaptainPromptActive.value) {
        resumed.sb.confirmCaptainSelection()
        vi.advanceTimersByTime(200)
      }

      const back = extractGameplayFrame(resumed.sb)
      // 含比分、发球方、live/base 阵容、自由人槽位 runtime、队长、超时的全字段复原
      expect(compareGameplayFrames(back, resumedFrame)).toEqual([])
      expect(back.leftScore).toBe(7)
      expect(back.rightScore).toBe(12)
      expect(back.serveSide).toBe('left')
      expect(back.leftLiberoRuntime).toEqual(resumedFrame.leftLiberoRuntime)
      expect(back.rightLiberoRuntime).toEqual(resumedFrame.rightLiberoRuntime)
      expect(back.baseLeftCourt).toEqual(resumedFrame.baseLeftCourt)
      expect(back.baseRightCourt).toEqual(resumedFrame.baseRightCourt)
      expect(collectCourtViolations(back, teams, '恢复后撤销')).toEqual([])
    })
  })

  // ------------------------------------------------------------------
  // 场景 5：legacy 帧兜底（最后一帧 runtime 缺失 base 字段）
  // ------------------------------------------------------------------
  describe('场景 5: legacy 帧兜底（runtime 无 base 字段）', () => {
    it('重建缓存不得把含自由人投影的 live court 当 base（当前行为若有风险则如实红）', () => {
      const teams = buildIncidentTeams()
      const { interruptedFrame, record } = replayIncident(teams)
      const legacyRecord = stripBaseCourtsFromLatestRuntimeFrame(record)

      const cache = buildRecoveredCacheFromRecord(legacyRecord, 1)
      expect(cache.runtimeRecovered).toBe(true)
      // 法理底座绝不能包含自由人投影，也不能丢失轮转相位
      expect(cache.baseLeftCourt).not.toContain('L1')
      expect(cache.baseLeftCourt).toEqual(interruptedFrame.baseLeftCourt)
      expect(cache.baseRightCourt).not.toContain('L2')
      expect(cache.baseRightCourt).toEqual(interruptedFrame.baseRightCourt)
    })

    it('legacy 恢复态续打两分（右换发 + 左换发）后无重复/漂移（如实暴露当前行为）', () => {
      const teams = buildIncidentTeams()
      const { record } = replayIncident(teams)
      const legacyRecord = stripBaseCourtsFromLatestRuntimeFrame(record)
      const cache = buildRecoveredCacheFromRecord(legacyRecord, 1)

      const resumed = resume(teams, cache)
      stepAndCapture(resumed.sb, 'right')
      const afterLeft = stepAndCapture(resumed.sb, 'left')

      // 轮转只能搬运 base 的既有成员，base 里的自由人投影是漂移源
      expect(collectCourtViolations(afterLeft, teams, 'legacy 恢复态续打')).toEqual([])
      expect(afterLeft.baseLeftCourt).not.toContain('L1')
      expect(afterLeft.baseRightCourt).not.toContain('L2')
    })
  })
})
