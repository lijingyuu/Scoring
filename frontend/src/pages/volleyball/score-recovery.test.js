import { describe, expect, it } from 'vitest'
import {
  parseScoreDisplay,
  isRecoveredGameWon,
  computeBackendRecovery,
  findRecoveredGameScore,
  collectRecoveredGameScores,
  hasSavedProgress,
  hasScoreProgress,
  getMaxRecoveredEventSeq,
  findLatestRuntimeSnapshot,
  hasCompleteLineupConfig,
  shouldAutoResumeScoreboard,
  shouldUseLocalRecoveryCache,
  computeRecoveredGameNo,
  buildRecoveredCacheFromRecord,
  deriveScreenSideFromPreviousRuntime,
  shouldSeedEntryDraftFromRemoteConfig,
} from './score-recovery'

// 排球记分恢复纯函数测试。record 采用后端 match detail 返回结构的子集。
// 默认赛制参数：bestOf=3, pointsToWin=25, decidingPointsToWin=15, enableDeuce=true, capPoint=30

const BASE_RECORD = {
  bestOf: 3,
  pointsToWin: 25,
  decidingPointsToWin: 15,
  enableDeuce: true,
  capPoint: 30,
}

describe('parseScoreDisplay', () => {
  it('parses "21:15" style scoreDisplay', () => {
    expect(parseScoreDisplay('21:15')).toEqual({ leftScore: 21, rightScore: 15 })
    expect(parseScoreDisplay('2:0')).toEqual({ leftScore: 2, rightScore: 0 })
  })

  it('returns null for blank / non-matching input', () => {
    expect(parseScoreDisplay('')).toBeNull()
    expect(parseScoreDisplay(null)).toBeNull()
    expect(parseScoreDisplay(undefined)).toBeNull()
    expect(parseScoreDisplay('21-15')).toBeNull()
    expect(parseScoreDisplay('abc')).toBeNull()
  })
})

describe('isRecoveredGameWon', () => {
  it('returns false when score is falsy', () => {
    expect(isRecoveredGameWon(BASE_RECORD, 1, null)).toBe(false)
    expect(isRecoveredGameWon(BASE_RECORD, 1, undefined)).toBe(false)
  })

  it('treats capPoint hit as won regardless of deuce rule', () => {
    expect(isRecoveredGameWon(BASE_RECORD, 1, { leftScore: 30, rightScore: 28 })).toBe(true)
    expect(isRecoveredGameWon(BASE_RECORD, 1, { leftScore: 28, rightScore: 30 })).toBe(true)
  })

  it('regular game needs pointsToWin and two-point lead when deuce enabled', () => {
    expect(isRecoveredGameWon(BASE_RECORD, 1, { leftScore: 24, rightScore: 10 })).toBe(false)
    expect(isRecoveredGameWon(BASE_RECORD, 1, { leftScore: 25, rightScore: 10 })).toBe(true)
    // 已达 25 分但分差仅 1，金球制（enableDeuce）下不能判胜
    expect(isRecoveredGameWon(BASE_RECORD, 1, { leftScore: 25, rightScore: 24 })).toBe(false)
    // 超 25 且分差 >= 2 → 胜
    expect(isRecoveredGameWon(BASE_RECORD, 1, { leftScore: 26, rightScore: 24 })).toBe(true)
  })

  it('non-deuce (enableDeuce=false) wins by reaching target even by one point', () => {
    const record = { ...BASE_RECORD, enableDeuce: false }
    expect(isRecoveredGameWon(record, 1, { leftScore: 25, rightScore: 24 })).toBe(true)
    expect(isRecoveredGameWon(record, 1, { leftScore: 24, rightScore: 25 })).toBe(true)
    expect(isRecoveredGameWon(record, 1, { leftScore: 24, rightScore: 23 })).toBe(false)
  })

  it('deciding game uses decidingPointsToWin when provided', () => {
    const record = { ...BASE_RECORD }
    // gameNo === bestOf(3)，用 15 分决胜
    expect(isRecoveredGameWon(record, 3, { leftScore: 15, rightScore: 13 })).toBe(true)
    expect(isRecoveredGameWon(record, 3, { leftScore: 14, rightScore: 13 })).toBe(false)
    // 非决胜局仍按 25 分
    expect(isRecoveredGameWon(record, 1, { leftScore: 15, rightScore: 13 })).toBe(false)
  })
})

describe('computeBackendRecovery', () => {
  it('no progress starts at game 1, not ended', () => {
    expect(computeBackendRecovery({ ...BASE_RECORD, status: 1 })).toEqual({
      currentGameNo: 1,
      matchEnded: false,
    })
  })

  it('one finished game (via gameScores) resumes at game 2', () => {
    const record = {
      ...BASE_RECORD,
      status: 1,
      gameScores: [{ gameNo: 1, leftScore: 25, rightScore: 15 }],
    }
    expect(computeBackendRecovery(record)).toEqual({ currentGameNo: 2, matchEnded: false })
  })

  it('all games finished ends the match', () => {
    const record = {
      ...BASE_RECORD,
      status: 1,
      gameScores: [
        { gameNo: 1, leftScore: 25, rightScore: 15 },
        { gameNo: 2, leftScore: 25, rightScore: 18 },
        { gameNo: 3, leftScore: 15, rightScore: 12 },
      ],
    }
    expect(computeBackendRecovery(record)).toEqual({ currentGameNo: 3, matchEnded: true })
  })

  it('status 2/3 always marks match ended', () => {
    expect(computeBackendRecovery({ ...BASE_RECORD, status: 2 })).toEqual({
      currentGameNo: 1,
      matchEnded: true,
    })
    const record = {
      ...BASE_RECORD,
      status: 3,
      gameScores: [{ gameNo: 1, leftScore: 25, rightScore: 15 }],
    }
    // 已结束分支返回「最后一局局号」= max(1, completedCount)，不加 1（与进行中分支不同）
    expect(computeBackendRecovery(record)).toEqual({ currentGameNo: 1, matchEnded: true })
  })

  it('counts finished games from events when gameScores absent', () => {
    const record = {
      ...BASE_RECORD,
      status: 1,
      events: [
        { gameNo: 1, leftScore: 20, rightScore: 18, eventType: 'score' },
        { gameNo: 1, leftScore: 25, rightScore: 18, eventType: 'score' },
      ],
    }
    expect(computeBackendRecovery(record)).toEqual({ currentGameNo: 2, matchEnded: false })
  })

  it('events that never reach target do not count as finished', () => {
    const record = {
      ...BASE_RECORD,
      status: 1,
      events: [{ gameNo: 1, leftScore: 15, rightScore: 10, eventType: 'score' }],
    }
    expect(computeBackendRecovery(record)).toEqual({ currentGameNo: 1, matchEnded: false })
  })
})

describe('findRecoveredGameScore', () => {
  it('returns null for non-positive gameNo', () => {
    expect(findRecoveredGameScore({}, 0)).toBeNull()
    expect(findRecoveredGameScore({}, -1)).toBeNull()
    expect(findRecoveredGameScore({}, null)).toBeNull()
  })

  it('prefers exact gameScores entry', () => {
    const record = {
      gameScores: [
        { gameNo: 1, leftScore: 25, rightScore: 15 },
        { gameNo: 2, leftScore: 18, rightScore: 25 },
      ],
    }
    expect(findRecoveredGameScore(record, 2)).toEqual({ leftScore: 18, rightScore: 25 })
    expect(findRecoveredGameScore(record, 1)).toEqual({ leftScore: 25, rightScore: 15 })
  })

  it('falls back to latest event for the game', () => {
    const record = {
      events: [
        { gameNo: 3, leftScore: 10, rightScore: 5, eventType: 'score' },
        { gameNo: 3, leftScore: 13, rightScore: 6, eventType: 'score' },
      ],
    }
    expect(findRecoveredGameScore(record, 3)).toEqual({ leftScore: 13, rightScore: 6 })
  })

  it('returns null when nothing found', () => {
    expect(findRecoveredGameScore({}, 1)).toBeNull()
  })
})

describe('collectRecoveredGameScores', () => {
  it('collects gameScores with explicit or derived winnerSide, sorted by gameNo', () => {
    const record = {
      gameScores: [
        { gameNo: 2, leftScore: 15, rightScore: 25 },
        { gameNo: 1, leftScore: 25, rightScore: 15, winnerSide: 'left' },
      ],
    }
    expect(collectRecoveredGameScores(record)).toEqual([
      { gameNo: 1, leftScore: 25, rightScore: 15, winnerSide: 'left' },
      { gameNo: 2, leftScore: 15, rightScore: 25, winnerSide: 'right' },
    ])
  })

  it('fills gaps from events only when the game is won', () => {
    const record = {
      ...BASE_RECORD,
      gameScores: [{ gameNo: 1, leftScore: 25, rightScore: 15 }],
      events: [
        { gameNo: 2, leftScore: 25, rightScore: 22, eventType: 'score' },
        // 第 3 局未达到目标分，不应被收集
        { gameNo: 3, leftScore: 10, rightScore: 8, eventType: 'score' },
      ],
    }
    expect(collectRecoveredGameScores(record)).toEqual([
      { gameNo: 1, leftScore: 25, rightScore: 15, winnerSide: 'left' },
      { gameNo: 2, leftScore: 25, rightScore: 22, winnerSide: 'left' },
    ])
  })
})

describe('hasSavedProgress vs hasScoreProgress', () => {
  it('both return false for finished match (status 2/3)', () => {
    expect(hasSavedProgress({ ...BASE_RECORD, status: 2 })).toBe(false)
    expect(hasScoreProgress({ ...BASE_RECORD, status: 2 })).toBe(false)
    expect(hasSavedProgress({ ...BASE_RECORD, status: 3, scoreDisplay: '1:0' })).toBe(false)
    expect(hasScoreProgress({ ...BASE_RECORD, status: 3, scoreDisplay: '1:0' })).toBe(false)
  })

  it('gameScores counts as progress for both', () => {
    const record = { status: 1, gameScores: [{ gameNo: 1, leftScore: 25, rightScore: 15 }] }
    expect(hasSavedProgress(record)).toBe(true)
    expect(hasScoreProgress(record)).toBe(true)
  })

  it('lineupSnapshots only count as saved progress, not score progress', () => {
    const record = { status: 1, lineupSnapshots: [{ gameNo: 1, court: [] }] }
    expect(hasSavedProgress(record)).toBe(true)
    expect(hasScoreProgress(record)).toBe(false)
  })

  it('scoreDisplay counts as progress for both', () => {
    const record = { status: 1, scoreDisplay: '1:0' }
    expect(hasSavedProgress(record)).toBe(true)
    expect(hasScoreProgress(record)).toBe(true)
  })

  it('roster_snapshot event is not progress for either', () => {
    const record = {
      status: 1,
      events: [{ gameNo: 1, eventType: 'roster_snapshot' }],
    }
    expect(hasSavedProgress(record)).toBe(false)
    expect(hasScoreProgress(record)).toBe(false)
  })

  it('lineup_snapshot event is saved progress but not score progress', () => {
    const record = {
      status: 1,
      events: [{ gameNo: 1, eventType: 'lineup_snapshot' }],
    }
    expect(hasSavedProgress(record)).toBe(true)
    expect(hasScoreProgress(record)).toBe(false)
  })

  it('non-score events do not count as score progress', () => {
    const record = {
      ...BASE_RECORD,
      status: 1,
      events: [
        { gameNo: 1, eventType: 'captain_change', leftScore: 0, rightScore: 0 },
        { gameNo: 1, eventType: 'timeout', leftScore: 0, rightScore: 0 },
        { gameNo: 1, eventType: 'substitution', leftScore: 0, rightScore: 0 },
        { gameNo: 1, eventType: 'side_switch', leftScore: 0, rightScore: 0 },
      ],
    }
    expect(hasScoreProgress(record)).toBe(false)
  })

  it('score event counts as progress for both', () => {
    const record = {
      status: 1,
      events: [{ gameNo: 1, eventType: 'score', leftScore: 1, rightScore: 0 }],
    }
    expect(hasSavedProgress(record)).toBe(true)
    expect(hasScoreProgress(record)).toBe(true)
  })

  it('zero-score non-score events do not complete a game during recovery', () => {
    const record = {
      ...BASE_RECORD,
      status: 1,
      events: [
        { gameNo: 1, eventType: 'timeout', leftScore: 0, rightScore: 0 },
      ],
    }
    expect(computeBackendRecovery(record)).toEqual({ currentGameNo: 1, matchEnded: false })
  })

  it('only resumes from score progress in the requested game', () => {
    const record = {
      ...BASE_RECORD,
      status: 1,
      events: [
        { gameNo: 1, eventType: 'timeout', leftScore: 10, rightScore: 8 },
        { gameNo: 2, eventType: 'captain_change', leftScore: 0, rightScore: 0 },
      ],
    }
    expect(hasScoreProgress(record, 1)).toBe(true)
    expect(hasScoreProgress(record, 2)).toBe(false)
  })

  it('does not skip game 2 lineup when only game 1 has finished', () => {
    const record = {
      ...BASE_RECORD,
      status: 1,
      gameScores: [{ gameNo: 1, leftScore: 25, rightScore: 18 }],
      events: [{ gameNo: 1, eventType: 'timeout', leftScore: 20, rightScore: 16 }],
    }
    expect(computeRecoveredGameNo(record, { currentGameNo: 2 })).toBe(2)
    expect(hasScoreProgress(record, 2)).toBe(false)
  })

  it('ignores a zero-score side switch after the completed game score', () => {
    const record = {
      ...BASE_RECORD,
      status: 1,
      events: [
        { eventSeq: 20, gameNo: 1, eventType: 'score_snapshot', leftScore: 25, rightScore: 20 },
        { eventSeq: 21, gameNo: 1, eventType: 'side_switch', leftScore: 0, rightScore: 0 },
      ],
    }
    expect(computeBackendRecovery(record)).toEqual({ currentGameNo: 2, matchEnded: false })
    expect(findRecoveredGameScore(record, 1)).toEqual({ leftScore: 25, rightScore: 20 })
    expect(collectRecoveredGameScores(record)).toEqual([
      { gameNo: 1, leftScore: 25, rightScore: 20, winnerSide: 'left' },
    ])
  })
})

describe('shouldAutoResumeScoreboard', () => {
  const record = {
    status: 1,
    events: [{ gameNo: 1, eventType: 'timeout', leftScore: 5, rightScore: 3 }],
  }

  it('resumes an in-progress game when navigation is normal', () => {
    expect(shouldAutoResumeScoreboard(record, null, 1, false, false)).toBe(true)
  })

  it('does not jump back when scoreboard redirected because local state was missing', () => {
    expect(shouldAutoResumeScoreboard(record, null, 1, false, true)).toBe(false)
  })
})

describe('shouldUseLocalRecoveryCache', () => {
  it('rejects local cache when the server has newer events', () => {
    expect(shouldUseLocalRecoveryCache(
      { status: 1, events: [{ eventSeq: 12 }] },
      { currentGameNo: 1, lastSyncedEventSeq: 10 },
      true,
    )).toBe(false)
  })

  it('keeps local pending events when server is not ahead', () => {
    expect(shouldUseLocalRecoveryCache(
      { status: 1, events: [{ eventSeq: 10 }] },
      { currentGameNo: 1, lastSyncedEventSeq: 10, matchEvents: [{ seq: 11, syncStatus: 'pending' }] },
      true,
    )).toBe(true)
  })

  it('rejects local cache when server has advanced to a later game', () => {
    expect(shouldUseLocalRecoveryCache(
      { status: 1, events: [{ eventSeq: 5, gameNo: 2 }] },
      { currentGameNo: 1, lastSyncedEventSeq: 5 },
      true,
    )).toBe(false)
  })

  it('rejects cache from a replaced lock session even when event sequences match', () => {
    expect(shouldUseLocalRecoveryCache(
      { status: 1, events: [{ eventSeq: 10 }] },
      { currentGameNo: 1, lastSyncedEventSeq: 10 },
      false,
    )).toBe(false)
  })
})

describe('getMaxRecoveredEventSeq', () => {
  it('uses the largest server event sequence for a new device', () => {
    expect(getMaxRecoveredEventSeq({
      events: [
        { eventSeq: 4 },
        { eventSeq: 12 },
        { eventSeq: 7 },
      ],
    })).toBe(12)
    expect(getMaxRecoveredEventSeq({ events: [] })).toBe(0)
  })
})

describe('computeRecoveredGameNo', () => {
  it('prefers backend recovery when match ended', () => {
    const record = { ...BASE_RECORD, status: 2 }
    expect(computeRecoveredGameNo(record, { currentGameNo: 3 })).toBe(1)
  })

  it('takes the max of backend recovery and cached gameNo when not ended', () => {
    const record = { ...BASE_RECORD, status: 1 }
    expect(computeRecoveredGameNo(record, { currentGameNo: 2 })).toBe(2)
    const recordWithProgress = {
      ...BASE_RECORD,
      status: 1,
      gameScores: [{ gameNo: 1, leftScore: 25, rightScore: 15 }],
    }
    expect(computeRecoveredGameNo(recordWithProgress, { currentGameNo: 1 })).toBe(2)
  })

  it('handles missing cached state', () => {
    const record = {
      ...BASE_RECORD,
      status: 1,
      gameScores: [{ gameNo: 1, leftScore: 25, rightScore: 15 }],
    }
    expect(computeRecoveredGameNo(record, null)).toBe(2)
    expect(computeRecoveredGameNo({ ...BASE_RECORD, status: 1 }, undefined)).toBe(1)
  })
})

describe('buildRecoveredCacheFromRecord', () => {
  it('resolves score from requested game, wins from recovered scores, winnerName from record.winnerSide', () => {
    const record = {
      ...BASE_RECORD,
      status: 1,
      winnerSide: 'left',
      left: { name: '甲方' },
      right: { name: '乙方' },
      retiredSide: 'right',
      gameScores: [
        { gameNo: 1, leftScore: 25, rightScore: 15 },
        { gameNo: 2, leftScore: 25, rightScore: 20 },
      ],
    }
    expect(buildRecoveredCacheFromRecord(record, 3)).toEqual({
      currentGameNo: 3,
      leftScore: 0,
      rightScore: 0,
      leftGameWins: 2,
      rightGameWins: 0,
      gameScores: [
        { gameNo: 1, leftScore: 25, rightScore: 15, winnerSide: 'left', screenLeftParticipantSide: 'left' },
        { gameNo: 2, leftScore: 25, rightScore: 20, winnerSide: 'left', screenLeftParticipantSide: 'left' },
      ],
      retiredSide: 'right',
      matchEnded: false,
      winnerName: '甲方',
      nextEventSeq: 1,
      lastSyncedEventSeq: 0,
      matchEvents: [],
    })
  })

  it('seeds the next event sequence after server events', () => {
    const cache = buildRecoveredCacheFromRecord({
      ...BASE_RECORD,
      status: 1,
      events: [
        { eventSeq: 3, gameNo: 1, eventType: 'lineup_snapshot', leftScore: 0, rightScore: 0 },
        { eventSeq: 9, gameNo: 1, eventType: 'score_snapshot', leftScore: 4, rightScore: 2 },
      ],
    }, 1)
    expect(cache.nextEventSeq).toBe(10)
    expect(cache.lastSyncedEventSeq).toBe(9)
    expect(cache.matchEvents).toHaveLength(2)
    expect(cache.matchEvents[1]).toMatchObject({
      seq: 9,
      type: 'score_snapshot',
      syncStatus: 'synced',
    })
  })

  it('takes the last lineup_snapshot of the same game as starting courts (0:0 rotation adjust appends frames)', () => {
    // 0:0 首发轮次修正会向同一局追加第二帧 lineup_snapshot（修正帧），
    // events 按时间/seq 升序，恢复时必须取最后一帧而非首帧。
    // runtime 不携带 starting/base court 时，草稿从 lineup_snapshot 最后一帧回退派生。
    const firstFrame = {
      left: { court: ['a1', 'a2', 'a3', 'a4', 'a5', 'a6'] },
      right: { court: ['b1', 'b2', 'b3', 'b4', 'b5', 'b6'] },
    }
    const adjustFrame = {
      left: { court: ['a4', 'a1', 'a2', 'a5', 'a6', 'a3'] },
      right: { court: ['b1', 'b2', 'b3', 'b4', 'b5', 'b6'] },
    }
    const cache = buildRecoveredCacheFromRecord({
      ...BASE_RECORD,
      status: 1,
      scoreDisplay: '0:0',
      events: [
        { eventSeq: 3, gameNo: 1, eventType: 'lineup_snapshot', leftScore: 0, rightScore: 0, payloadJson: JSON.stringify(firstFrame) },
        { eventSeq: 5, gameNo: 1, eventType: 'lineup_snapshot', leftScore: 0, rightScore: 0, payloadJson: JSON.stringify(adjustFrame) },
        { eventSeq: 6, gameNo: 1, eventType: 'score_snapshot', leftScore: 0, rightScore: 0, payloadJson: JSON.stringify({ runtime: { screenLeftParticipantSide: 'left', serveSide: 'left' } }) },
      ],
    }, 1)

    expect(cache.runtimeRecovered).toBe(true)
    // draft 不得停留在首帧，必须取 0:0 轮次修正后的最后一帧
    expect(cache.draftLeftCourt).toEqual(adjustFrame.left.court)
    expect(cache.draftRightCourt).toEqual(adjustFrame.right.court)
    expect(cache.startingLeftCourt).toEqual(adjustFrame.left.court)
    expect(cache.startingRightCourt).toEqual(adjustFrame.right.court)
  })

  it('recovers the latest runtime snapshot from a score event', () => {
    const runtime = { serveSide: 'right', leftCourt: ['a', 'b', 'c', 'd', 'e', 'f'] }
    expect(findLatestRuntimeSnapshot({ events: [
      { gameNo: 1, eventType: 'score_snapshot', payloadJson: JSON.stringify({ runtime }) },
    ] }, 1)).toEqual(runtime)
    const cache = buildRecoveredCacheFromRecord({
      ...BASE_RECORD,
      status: 1,
      events: [{ eventSeq: 4, gameNo: 1, eventType: 'score_snapshot', leftScore: 5, rightScore: 3, payloadJson: JSON.stringify({ runtime }) }],
    }, 1)
    expect(cache.runtimeRecovered).toBe(true)
    expect(cache.serveSide).toBe('right')
    expect(cache.leftCourt).toEqual(runtime.leftCourt)
    // runtime 无 base 时，draft/base 均回退到 leftCourt
    expect(cache.draftLeftCourt).toEqual(runtime.leftCourt)
    expect(cache.baseLeftCourt).toEqual(runtime.leftCourt)
  })

  it('seeds draft courts from base courts, never from live courts', () => {
    const runtime = {
      serveSide: 'right',
      currentGameStartServeSide: 'left',
      leftCourt: ['live-1', 'live-2', 'live-3', 'live-4', 'live-5', 'live-6'],
      rightCourt: ['liveA', 'liveB', 'liveC', 'liveD', 'liveE', 'liveF'],
      baseLeftCourt: ['base-1', 'base-2', 'base-3', 'base-4', 'base-5', 'base-6'],
      baseRightCourt: ['baseA', 'baseB', 'baseC', 'baseD', 'baseE', 'baseF'],
      leftLiberoRuntime: { role1SlotIndex: 3, role2SlotIndex: 0, role1PlayerId: 'base-4', role2PlayerId: 'base-1' },
    }
    const cache = buildRecoveredCacheFromRecord({
      ...BASE_RECORD,
      status: 1,
      events: [{ eventSeq: 6, gameNo: 2, eventType: 'score_snapshot', leftScore: 12, rightScore: 9, payloadJson: JSON.stringify({ runtime }) }],
    }, 2)
    // live 字段原样保留（记分板恢复现场用）
    expect(cache.leftCourt).toEqual(runtime.leftCourt)
    expect(cache.rightCourt).toEqual(runtime.rightCourt)
    expect(cache.serveSide).toBe('right')
    expect(cache.leftLiberoRuntime).toEqual(runtime.leftLiberoRuntime)
    // base 保持局初基准
    expect(cache.baseLeftCourt).toEqual(runtime.baseLeftCourt)
    expect(cache.baseRightCourt).toEqual(runtime.baseRightCourt)
    // draft 必须从 base 派生，不得使用 live court
    expect(cache.draftLeftCourt).toEqual(runtime.baseLeftCourt)
    expect(cache.draftRightCourt).toEqual(runtime.baseRightCourt)
    // 草稿发球方取局初发球方，而非当前发球方
    expect(cache.draftServeSide).toBe('left')
  })

  it('falls back draftServeSide to runtime.serveSide when currentGameStartServeSide absent', () => {
    const runtime = { serveSide: 'right', leftCourt: ['a', 'b', 'c', 'd', 'e', 'f'] }
    const cache = buildRecoveredCacheFromRecord({
      ...BASE_RECORD,
      status: 1,
      events: [{ eventSeq: 4, gameNo: 1, eventType: 'score_snapshot', leftScore: 5, rightScore: 3, payloadJson: JSON.stringify({ runtime }) }],
    }, 1)
    expect(cache.draftServeSide).toBe('right')
  })

  it('recovers runtime from a later non-score event', () => {
    const scoreRuntime = { serveSide: 'left', leftTimeouts: 2 }
    const timeoutRuntime = { serveSide: 'left', leftTimeouts: 1 }
    expect(findLatestRuntimeSnapshot({ events: [
      { eventSeq: 8, gameNo: 1, eventType: 'timeout', payloadJson: JSON.stringify({ runtime: timeoutRuntime }) },
      { eventSeq: 7, gameNo: 1, eventType: 'score_snapshot', payloadJson: JSON.stringify({ runtime: scoreRuntime }) },
    ] }, 1)).toEqual(timeoutRuntime)
  })

  it('falls back to scoreDisplay when requested game has no score', () => {
    const record = {
      ...BASE_RECORD,
      status: 1,
      scoreDisplay: '1:0',
      gameScores: [{ gameNo: 1, leftScore: 25, rightScore: 15 }],
    }
    const cache = buildRecoveredCacheFromRecord(record, 2)
    expect(cache.leftScore).toBe(1)
    expect(cache.rightScore).toBe(0)
    expect(cache.currentGameNo).toBe(2)
  })

  it('fallback winnerName derived from game wins when winnerSide absent', () => {
    const record = {
      ...BASE_RECORD,
      status: 1,
      left: { name: '甲' },
      right: { name: '乙' },
      gameScores: [
        { gameNo: 1, leftScore: 25, rightScore: 15 },
        { gameNo: 2, leftScore: 25, rightScore: 18 },
      ],
    }
    expect(buildRecoveredCacheFromRecord(record, 1).winnerName).toBe('甲')
  })

  it('prefers record.leftGameWins/rightGameWins when no recovered scores', () => {
    const record = {
      ...BASE_RECORD,
      status: 1,
      leftGameWins: 2,
      rightGameWins: 0,
      left: { name: '甲' },
      right: { name: '乙' },
    }
    const cache = buildRecoveredCacheFromRecord(record, 1)
    expect(cache.leftGameWins).toBe(2)
    expect(cache.rightGameWins).toBe(0)
    expect(cache.gameScores).toEqual([])
    expect(cache.matchEnded).toBe(false)
    // winnerName 只由可重建的 gameWins/winnerSide 推导：无 gameScores/events 时推不出来
    expect(cache.winnerName).toBe('')
  })

  it('empty winnerName when nobody has won', () => {
    const record = {
      ...BASE_RECORD,
      status: 1,
      left: { name: '甲' },
      right: { name: '乙' },
    }
    expect(buildRecoveredCacheFromRecord(record, 1).winnerName).toBe('')
  })

  it('reverses participant side scores back to screen side when screenLeftParticipantSide is right', () => {
    const runtime = { screenLeftParticipantSide: 'right', serveSide: 'left' }
    const record = {
      ...BASE_RECORD,
      status: 1,
      gameScores: [
        { gameNo: 1, leftScore: 25, rightScore: 15, winnerSide: 'left' },
        { gameNo: 2, leftScore: 20, rightScore: 25, winnerSide: 'right' },
        { gameNo: 3, leftScore: 21, rightScore: 25, winnerSide: 'right' },
      ],
      events: [{ eventSeq: 4, gameNo: 4, eventType: 'score_snapshot', leftScore: 5, rightScore: 10, payloadJson: JSON.stringify({ runtime }) }],
    }
    const cache = buildRecoveredCacheFromRecord(record, 4)
    // original wins are left: 1, right: 2
    // Should swap gameWins
    expect(cache.leftGameWins).toBe(2)
    expect(cache.rightGameWins).toBe(1)
    // Should swap gameScores
    expect(cache.gameScores[0]).toMatchObject({ gameNo: 1, leftScore: 15, rightScore: 25, winnerSide: 'right', screenLeftParticipantSide: 'right' })
    expect(cache.gameScores[1]).toMatchObject({ gameNo: 2, leftScore: 25, rightScore: 20, winnerSide: 'left', screenLeftParticipantSide: 'right' })
    expect(cache.gameScores[2]).toMatchObject({ gameNo: 3, leftScore: 25, rightScore: 21, winnerSide: 'left', screenLeftParticipantSide: 'right' })
    // Should swap requested game's current score
    expect(cache.leftScore).toBe(10)
    expect(cache.rightScore).toBe(5)
  })
})

// ===== 跨局进入首发填写页：绑定/屏侧继承回归（取自 2026-09-16 晚真实对局 639755b1）=====
// 场景：第二局结束进入第三局时，携带新局运行时（自由人绑定等）的 between_games
// 过渡事件尚未同步到服务端，首发页被迫用服务端记录重建状态。
// 真实数据：第二局入场运行时（seq 48）screenLeftParticipantSide='right'；
// 第三局真实入场状态（seq 95）screenLeftParticipantSide='left'。

const runtimeEvent = (eventSeq, gameNo, runtime, eventType = 'side_switch') => ({
  eventSeq,
  eventType,
  gameNo,
  leftScore: 0,
  rightScore: 0,
  serveSide: runtime.serveSide || 'left',
  payloadJson: JSON.stringify({ reason: 'between_games', runtime }),
})

const MATCH_639_GAME2_ENTRY_RUNTIME = {
  screenLeftParticipantSide: 'right',
  serveSide: 'right',
  currentGameStartServeSide: 'left',
  leftTimeouts: 2,
  rightTimeouts: 2,
  leftCourt: ['R1', 'R2', 'R3', 'R4', 'R5', 'R6'],
  rightCourt: ['L1', 'L2', 'L3', 'L4', 'L5', 'L6'],
  baseLeftCourt: ['R1', 'R2', 'R3', 'R4', 'R5', 'R6'],
  baseRightCourt: ['L1', 'L2', 'L3', 'L4', 'L5', 'L6'],
  leftLiberoSetup: { pairIndexes: [3, 2], libero1Id: 'yao', libero2Id: '' },
  rightLiberoSetup: { pairIndexes: [4, 1], libero1Id: 'jiang', libero2Id: 'wang' },
}

describe('deriveScreenSideFromPreviousRuntime', () => {
  it('game 1 has no previous game, returns null', () => {
    expect(deriveScreenSideFromPreviousRuntime(BASE_RECORD, 1)).toBeNull()
    expect(deriveScreenSideFromPreviousRuntime(BASE_RECORD, undefined)).toBeNull()
  })

  it('returns null when no earlier game carries a runtime snapshot', () => {
    expect(deriveScreenSideFromPreviousRuntime({ ...BASE_RECORD, events: [] }, 3)).toBeNull()
  })

  it('toggles the previous game screen side (real match: game2 right -> game3 left)', () => {
    const record = {
      ...BASE_RECORD,
      events: [runtimeEvent(48, 2, MATCH_639_GAME2_ENTRY_RUNTIME)],
    }
    expect(deriveScreenSideFromPreviousRuntime(record, 3)).toBe('left')
  })

  it('falls back to older games when the immediately previous game has no runtime', () => {
    const record = {
      ...BASE_RECORD,
      events: [
        runtimeEvent(10, 1, { screenLeftParticipantSide: 'left' }),
        { eventSeq: 20, gameNo: 2, eventType: 'score_snapshot', leftScore: 1, rightScore: 0 },
      ],
    }
    expect(deriveScreenSideFromPreviousRuntime(record, 3)).toBe('right')
  })

  it('skips runtime snapshots without a screen side field', () => {
    const record = {
      ...BASE_RECORD,
      events: [
        runtimeEvent(10, 2, { serveSide: 'left' }),
        runtimeEvent(11, 2, { screenLeftParticipantSide: 'right' }),
      ],
    }
    // 事件按 eventSeq 降序扫描，先遇到无屏侧的快照应跳过而非误判 'left'
    expect(deriveScreenSideFromPreviousRuntime(record, 3)).toBe('left')
  })
})

describe('shouldSeedEntryDraftFromRemoteConfig', () => {
  it('never seeds for game 1', () => {
    expect(shouldSeedEntryDraftFromRemoteConfig({ leftLiberoSetup: {} }, 1)).toBe(false)
    expect(shouldSeedEntryDraftFromRemoteConfig(null, 1)).toBe(false)
  })

  it('seeds for a rebuilt cache with no libero evidence (the reported failure)', () => {
    const rebuiltCache = buildRecoveredCacheFromRecord({
      ...BASE_RECORD,
      status: 1,
      events: [runtimeEvent(48, 2, MATCH_639_GAME2_ENTRY_RUNTIME)],
    }, 3)
    expect(rebuiltCache.screenLeftParticipantSide).toBe('left')
    expect(rebuiltCache.runtimeRecovered).toBeFalsy()
    expect(shouldSeedEntryDraftFromRemoteConfig(rebuiltCache, 3)).toBe(true)
  })

  it('does not override a cache that already carries libero bindings', () => {
    const carried = {
      runtimeRecovered: false,
      leftLiberoSetup: { pairIndexes: [3, 2], libero1Id: 'jiang', libero2Id: 'wang' },
      rightLiberoSetup: { pairIndexes: [4, 1], libero1Id: 'yao', libero2Id: '' },
    }
    expect(shouldSeedEntryDraftFromRemoteConfig(carried, 3)).toBe(false)
  })

  it('does not override a live runtime-recovered cache', () => {
    expect(shouldSeedEntryDraftFromRemoteConfig({ runtimeRecovered: true, leftLiberoSetup: {} }, 3)).toBe(false)
  })

  it('seeds when pair evidence exists only as empty arrays (cleared bindings stay cleared only if config is empty)', () => {
    // pairIndexes 为空数组、无任何绑定 ID → 视为无线索，允许按上一局配置补齐
    expect(shouldSeedEntryDraftFromRemoteConfig({ leftLiberoSetup: { pairIndexes: [] }, rightLiberoSetup: {} }, 2)).toBe(true)
  })
})

describe('buildRecoveredCacheFromRecord: game-entry rebuild without current-game runtime', () => {
  it('recovers screen side from previous game runtime but leaves liberos to the config seeding', () => {
    const cache = buildRecoveredCacheFromRecord({
      ...BASE_RECORD,
      status: 1,
      scoreDisplay: '0:0',
      gameScores: [
        { gameNo: 1, leftScore: 25, rightScore: 15 },
        { gameNo: 2, leftScore: 25, rightScore: 20 },
      ],
      events: [
        runtimeEvent(48, 2, MATCH_639_GAME2_ENTRY_RUNTIME),
        // 直到 seq 94 都没有第三局事件：过渡事件（seq 95）此时仍在本地 pending
        { eventSeq: 94, gameNo: 2, eventType: 'score_snapshot', leftScore: 25, rightScore: 23 },
      ],
    }, 3)

    expect(cache.screenLeftParticipantSide).toBe('left')
    expect(cache.runtimeRecovered).toBeFalsy()
    // 重建缓存不含自由人字段（undefined 即"无线索"），由远端配置种入
    expect(cache.leftLiberoSetup).toBeUndefined()
    expect(shouldSeedEntryDraftFromRemoteConfig(cache, 3)).toBe(true)
  })

  it('still prefers the current-game runtime when it already reached the server', () => {
    const cache = buildRecoveredCacheFromRecord({
      ...BASE_RECORD,
      status: 1,
      events: [
        runtimeEvent(48, 2, MATCH_639_GAME2_ENTRY_RUNTIME),
        runtimeEvent(95, 3, {
          screenLeftParticipantSide: 'left',
          serveSide: 'right',
          currentGameStartServeSide: 'right',
          leftLiberoSetup: { pairIndexes: [3, 2], libero1Id: 'jiang', libero2Id: 'wang' },
          rightLiberoSetup: { pairIndexes: [4, 1], libero1Id: 'yao', libero2Id: 'yao' },
        }),
      ],
    }, 3)

    expect(cache.screenLeftParticipantSide).toBe('left')
    expect(cache.runtimeRecovered).toBe(true)
    expect(cache.leftLiberoSetup).toEqual({ pairIndexes: [3, 2], libero1Id: 'jiang', libero2Id: 'wang' })
    expect(shouldSeedEntryDraftFromRemoteConfig(cache, 3)).toBe(false)
  })
})

 describe('hasCompleteLineupConfig', () => {
  it('only treats both six-player courts as complete', () => {
    const court = ['a', 'b', 'c', 'd', 'e', 'f']
    expect(hasCompleteLineupConfig({ config: { left: { court }, right: { court } } })).toBe(true)
    expect(hasCompleteLineupConfig({ config: { left: { court }, right: { court: ['a', '', 'c', 'd', 'e', 'f'] } } })).toBe(false)
    expect(hasCompleteLineupConfig({ config: { left: { court }, right: {} } })).toBe(false)
  })
})

