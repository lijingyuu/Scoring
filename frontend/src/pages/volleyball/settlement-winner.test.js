import { describe, it, expect, vi } from 'vitest'
import { reactive } from 'vue'
import { mount } from '@vue/test-utils'
import { setupFuzzerEnvironment } from '../../../tests/helpers/fuzzer-env'

// 1. 初始化全局垫片
setupFuzzerEnvironment()

vi.mock('@dcloudio/uni-app', () => ({
  onLoad: vi.fn(() => {}),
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
    isMuted: { value: true },
    toggleMuted: vi.fn(),
    isScoreMuted: { value: true },
    toggleScoreMuted: vi.fn(),
    destroyScoreAnnouncer: vi.fn(),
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

import { useScoreboard } from './composables/useScoreboard'
import { normalizeMatchState, saveMatchState, swapMatchStateSides } from './match-state'
import ScoreboardPhone from './components/ScoreboardPhone.vue'
import ScoreboardPad from './components/ScoreboardPad.vue'

function createScoreboard(matchId) {
  const state = normalizeMatchState({
    screenLeftParticipantSide: 'left',
    currentGameNo: 1,
    lineupReady: true,
  })
  saveMatchState(matchId, state)
  const sb = useScoreboard()
  sb.leftTeam.value = { name: '左队', members: [] }
  sb.rightTeam.value = { name: '右队', members: [] }
  sb.info.value = {
    bestOf: 3,
    gamesToWin: 2,
    pointsToWin: 25,
    decidingPointsToWin: 15,
    enableDeuce: true,
    capPoint: 99,
  }
  sb.applyState(state)
  sb.lineupReady.value = true
  return sb
}

function retireViaSheet(sb, tapIndex) {
  const uniGlobal = globalThis.uni
  const original = uniGlobal.showActionSheet
  uniGlobal.showActionSheet = vi.fn(({ success }) => success({ tapIndex }))
  try {
    sb.openRetireSheet()
  } finally {
    uniGlobal.showActionSheet = original
  }
}

function assertSettlementCard(wrapper, expected) {
  const names = wrapper.findAll('.settlement-team-name')
  expect(names.map((node) => node.text())).toEqual(expected.names)
  expect(names[0].classes()).toContain('winner')
  expect(names[1].classes()).not.toContain('winner')
  expect(wrapper.find('.settlement-score').text()).toBe(expected.score)
  expect(wrapper.find('.settlement-games').text()).toBe(expected.games)
}

describe('Volleyball settlement card: 胜方名 胜 负方名', () => {
  it('左胜：胜方名在前，负方名在后', () => {
    const sb = createScoreboard('m_settlement_left')
    sb.leftGameWins.value = 2
    sb.rightGameWins.value = 0
    sb.gameScores.value = [
      { gameNo: 1, leftScore: 25, rightScore: 20, winnerSide: 'left' },
      { gameNo: 2, leftScore: 25, rightScore: 18, winnerSide: 'left' },
    ]

    expect(sb.settlementWinnerSide.value).toBe('left')
    expect(sb.settlementWinnerTeamName.value).toBe('左队')
    expect(sb.settlementLoserTeamName.value).toBe('右队')
    expect(sb.settlementScoreText.value).toBe('2 : 0')
    expect(sb.settlementScoreSummary.value).toBe('25:20, 25:18')
  })

  it('右胜：右侧队名排到「胜」字前面，高亮仍落在胜方名上', () => {
    const sb = createScoreboard('m_settlement_right')
    sb.leftGameWins.value = 0
    sb.rightGameWins.value = 2
    sb.gameScores.value = [
      { gameNo: 1, leftScore: 20, rightScore: 25, winnerSide: 'right' },
      { gameNo: 2, leftScore: 18, rightScore: 25, winnerSide: 'right' },
    ]
    sb.matchEnded.value = true

    expect(sb.settlementWinnerSide.value).toBe('right')
    expect(sb.settlementWinnerTeamName.value).toBe('右队')
    expect(sb.settlementLoserTeamName.value).toBe('左队')
    expect(sb.settlementScoreText.value).toBe('2 : 0')
    expect(sb.settlementScoreSummary.value).toBe('25:20, 25:18')

    const wrapper = mount(ScoreboardPhone, { props: { ctx: reactive(sb) } })
    assertSettlementCard(wrapper, { names: ['右队', '左队'], score: '2 : 0', games: '25:20, 25:18' })

    const padWrapper = mount(ScoreboardPad, { props: { ctx: reactive(sb) } })
    assertSettlementCard(padWrapper, { names: ['右队', '左队'], score: '2 : 0', games: '25:20, 25:18' })
  })

  it('无退赛且局分并列：保持左前右后、0 : 0、无高亮', () => {
    const sb = createScoreboard('m_settlement_tie')
    sb.leftGameWins.value = 0
    sb.rightGameWins.value = 0
    sb.matchEnded.value = true

    expect(sb.settlementWinnerSide.value).toBe('')
    expect(sb.settlementWinnerTeamName.value).toBe('左队')
    expect(sb.settlementLoserTeamName.value).toBe('右队')
    expect(sb.settlementScoreText.value).toBe('0 : 0')
    expect(sb.settlementScoreSummary.value).toBe('')

    const wrapper = mount(ScoreboardPhone, { props: { ctx: reactive(sb) } })
    const names = wrapper.findAll('.settlement-team-name')
    expect(names.map((node) => node.text())).toEqual(['左队', '右队'])
    expect(names[0].classes()).not.toContain('winner')
    expect(names[1].classes()).not.toContain('winner')
    expect(wrapper.find('.settlement-score').text()).toBe('0 : 0')
    expect(wrapper.find('.settlement-games').text()).toBe('暂无局分')
  })

  it('bestOf=5 打满五局 3:2：多局 summary 逐局跟随胜方序翻转', () => {
    const sb = createScoreboard('m_settlement_best_of_five')
    sb.info.value = { ...sb.info.value, bestOf: 5, gamesToWin: 3 }
    sb.leftGameWins.value = 2
    sb.rightGameWins.value = 3
    sb.gameScores.value = [
      { gameNo: 1, leftScore: 25, rightScore: 20, winnerSide: 'left' },
      { gameNo: 2, leftScore: 20, rightScore: 25, winnerSide: 'right' },
      { gameNo: 3, leftScore: 25, rightScore: 22, winnerSide: 'left' },
      { gameNo: 4, leftScore: 22, rightScore: 25, winnerSide: 'right' },
      { gameNo: 5, leftScore: 10, rightScore: 15, winnerSide: 'right' },
    ]

    expect(sb.settlementWinnerSide.value).toBe('right')
    expect(sb.settlementScoreText.value).toBe('3 : 2')
    expect(sb.settlementScoreSummary.value).toBe('20:25, 25:20, 22:25, 25:22, 15:10')
  })

  it('换边时 gameScores 与局分同步翻转（屏幕显示系）', () => {
    const swapped = swapMatchStateSides(normalizeMatchState({
      screenLeftParticipantSide: 'left',
      leftGameWins: 0,
      rightGameWins: 2,
      gameScores: [{ gameNo: 1, leftScore: 20, rightScore: 25, winnerSide: 'right' }],
    }))

    expect(swapped.leftGameWins).toBe(2)
    expect(swapped.rightGameWins).toBe(0)
    expect(swapped.gameScores[0].leftScore).toBe(25)
    expect(swapped.gameScores[0].rightScore).toBe(20)
  })

  it('0:0 时右方退赛：左方为胜方（退赛方不能占「胜」字前位）', () => {
    const sb = createScoreboard('m_settlement_retire_right')
    retireViaSheet(sb, 1)

    expect(sb.retiredSide.value).toBe('right')
    // 退赛落定逻辑会把非退赛方局分补到 gamesToWin
    expect(sb.leftGameWins.value).toBe(2)
    expect(sb.settlementWinnerSide.value).toBe('left')
    expect(sb.settlementWinnerTeamName.value).toBe('左队')
    expect(sb.settlementLoserTeamName.value).toBe('右队')
    expect(sb.settlementScoreText.value).toBe('2 : 0')
    expect(sb.settlementScoreSummary.value).toBe('')
  })

  it('0:0 时左方退赛：右方为胜方', () => {
    const sb = createScoreboard('m_settlement_retire_left')
    retireViaSheet(sb, 0)

    expect(sb.retiredSide.value).toBe('left')
    expect(sb.rightGameWins.value).toBe(2)
    expect(sb.settlementWinnerSide.value).toBe('right')
    expect(sb.settlementWinnerTeamName.value).toBe('右队')
    expect(sb.settlementLoserTeamName.value).toBe('左队')
    expect(sb.settlementScoreText.value).toBe('2 : 0')
    expect(sb.settlementScoreSummary.value).toBe('')
  })
})
