import { afterEach, describe, expect, it, vi } from 'vitest'
import { ref } from 'vue'
import { setupFuzzerEnvironment } from '../../../tests/helpers/fuzzer-env'
import { useBadmintonScoreboardController } from '@/features/badminton-scoreboard/controller'

/**
 * 羽毛球记分板无头控制器测试：替代旧 UI 挂载测试，直接驱动页面级业务。
 * 覆盖路由解析、执裁锁获取/拒绝/心跳、进入规则注入、退赛确认语义、
 * 决胜局换边裁决、规则锁定与「先冲刷后释锁」的离页时序。
 */
let active = null

function createHarness(overrides = {}) {
  setupFuzzerEnvironment()
  const order = []
  const request = vi.fn(async (url) => {
    const target = String(url)
    if (target.endsWith('/lock-status')) {
      return { locked: false, sameAccount: false, sameToken: false }
    }
    if (target.endsWith('/record')) return null
    if (target.endsWith('/events')) {
      order.push('events')
      return true
    }
    if (target.endsWith('/finish')) return true
    throw new Error('unexpected request: ' + target)
  })
  const acquire = vi.fn(async () => ({ success: true, sameSession: false }))
  const heartbeat = vi.fn(() => vi.fn())
  const release = vi.fn(() => {
    order.push('release')
    return Promise.resolve()
  })
  const controller = useBadmintonScoreboardController({
    request,
    guardProfileBeforeAction: async () => true,
    requireMatchOperator: async () => true,
    navigateBackOrHome: vi.fn(),
    acquireMatchLockWithRetry: acquire,
    startMatchLockHeartbeat: heartbeat,
    releaseMatchLock: release,
    createAnnouncer: () => ({
      isMuted: ref(false),
      toggleMuted: vi.fn(),
      announceScore: vi.fn(),
      destroyScoreAnnouncer: vi.fn(),
    }),
    now: () => 1000,
    ...overrides,
  })
  active = controller
  return { controller, request, acquire, heartbeat, release, order }
}

afterEach(() => {
  active?.onUnmounted()
  active = null
  vi.clearAllTimers()
  vi.useRealTimers()
})

describe('badminton scoreboard controller', () => {
  it('解析路由参数并完成抢锁、规则注入与新场队名落定', async () => {
    const { controller, acquire, heartbeat } = createHarness()

    const loaded = await controller.onLoad({
      matchId: 'm1',
      tournamentId: 't1',
      divisionId: 'd1',
      leftName: encodeURIComponent('甲队'),
      rightName: encodeURIComponent('乙队'),
      bestOf: '1',
      gamesToWin: '1',
      pointsToWin: '11',
      capPoint: '15',
    })

    expect(loaded).toBe(true)
    expect(controller.state.matchId.value).toBe('m1')
    expect(controller.state.tournamentId.value).toBe('t1')
    expect(controller.state.divisionId.value).toBe('d1')
    expect(controller.state.leftTeam.value).toBe('甲队')
    expect(controller.state.rightTeam.value).toBe('乙队')
    expect(controller.state.matchRules.value).toMatchObject({
      bestOf: 1,
      gamesToWin: 1,
      pointsToWin: 11,
      enableDeuce: true,
      capPoint: 15,
    })
    expect(controller.state.lockStatus.value).toBe('granted')
    expect(controller.state.isReadOnly.value).toBe(false)
    expect(controller.state.canJudge.value).toBe(true)
    expect(acquire).toHaveBeenCalledTimes(1)
    expect(heartbeat).toHaveBeenCalledTimes(1)
  })

  it('抢锁失败时拒绝进入并进入只读（不加载比分）', async () => {
    const { controller } = createHarness({
      acquireMatchLockWithRetry: vi.fn(async () => ({ success: false })),
    })

    const loaded = await controller.onLoad({ matchId: 'm2' })

    expect(loaded).toBe(false)
    expect(controller.state.lockStatus.value).toBe('denied')
    expect(controller.state.entryDenied.value).toBe(true)
    expect(controller.state.isReadOnly.value).toBe(true)
    expect(controller.state.canJudge.value).toBe(false)
    expect(controller.state.lockReason.value).toContain('执裁')
  })

  it('退赛需要语义确认，确认后按业务规则判定胜方', async () => {
    vi.useFakeTimers()
    const { controller } = createHarness()
    controller.state.matchId.value = 'm-retire'

    expect(controller.actions.requestRetire('left')).toBe(true)
    expect(controller.state.pendingConfirmation.value).toBe('retire')
    expect(controller.state.pendingRetireSide.value).toBe('left')
    expect(controller.state.retiredSide.value).toBe('')

    expect(controller.actions.confirmPendingConfirmation()).toBe(true)
    expect(controller.state.pendingConfirmation.value).toBe('')
    expect(controller.state.retiredSide.value).toBe('left')
    expect(controller.state.matchEnded.value).toBe(true)
    expect(controller.state.settlement.value.winnerSide).toBe('right')
    expect(controller.state.settlement.value.winnerTeamName).toBe('右队')
    expect(controller.state.settlement.value.reason).toBe('retire')
  })

  it('取消退赛确认不产生任何状态变更', () => {
    const { controller } = createHarness()
    controller.state.matchId.value = 'm-cancel'

    controller.actions.requestRetire('right')
    expect(controller.actions.cancelPendingConfirmation()).toBe(true)
    expect(controller.state.pendingConfirmation.value).toBe('')
    expect(controller.state.retiredSide.value).toBe('')
    expect(controller.state.matchEnded.value).toBe(false)
  })

  it('比赛进行中返回先确认退出，不再要求撤销到 0:0', () => {
    const { controller } = createHarness()
    controller.state.matchId.value = 'm-leave'
    controller.state.leftScore.value = 1

    expect(controller.onBackPress()).toBe(true)
    expect(controller.state.pendingConfirmation.value).toBe('leave')

    expect(controller.actions.confirmPendingConfirmation()).toBe(true)
    expect(controller.state.pendingConfirmation.value).toBe('')
  })

  it('决胜局达到换边门槛暴露 pendingDecision，裁决后清除', () => {
    const { controller } = createHarness()
    controller.state.matchId.value = 'm-deciding'
    controller.state.matchRules.value = {
      bestOf: 1,
      gamesToWin: 1,
      pointsToWin: 11,
      enableDeuce: true,
      capPoint: 15,
    }
    controller.state.leftScore.value = 6

    expect(controller.state.pendingDecision.value).toBe('final-game-side-switch')
    expect(controller.actions.resolveFinalGameSideSwitch(false)).toBe(true)
    expect(controller.state.pendingDecision.value).toBe('')
  })

  it('比赛开始后规则草稿拒绝保存并给出原因', () => {
    const { controller } = createHarness()
    controller.state.matchId.value = 'm-rules'

    const first = controller.actions.saveRules({
      bestOf: 3,
      gamesToWin: 2,
      pointsToWin: 21,
      enableDeuce: true,
      capPoint: 30,
    })
    expect(first.ok).toBe(true)

    controller.actions.scorePoint('left')
    const denied = controller.actions.saveRules({ pointsToWin: 15, enableDeuce: true, capPoint: 21 })
    expect(denied.ok).toBe(false)
    expect(denied.reason).toContain('不能临场修改规则')
  })

  it('离页时先冲刷未同步事件再释锁', async () => {
    const { controller, order } = createHarness()
    controller.state.matchId.value = 'm-unload'

    controller.actions.scorePoint('left')
    await controller.onUnload()

    expect(order).toEqual(['events', 'release'])
  })
})
