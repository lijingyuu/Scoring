import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { POLL_INTERVAL_MS, createPcLoginPoller } from './pc-login-poll'

function createPoller(overrides = {}) {
  const fetchStatus = vi.fn()
  const onUpdate = vi.fn()
  const onConfirmed = vi.fn()
  const onExpired = vi.fn()
  const onConsumed = vi.fn()

  const poller = createPcLoginPoller({
    fetchStatus,
    onUpdate,
    onConfirmed,
    onExpired,
    onConsumed,
    ...overrides,
  })

  return { poller, fetchStatus, onUpdate, onConfirmed, onExpired, onConsumed }
}

// 让已 resolve 的 fetchStatus promise 在 pollOnce 里跑完（fake timers 下 flush 微任务）
async function settle() {
  await vi.advanceTimersByTimeAsync(0)
}

describe('pc login poller', () => {
  beforeEach(() => {
    vi.useFakeTimers()
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('polls every 1500ms with the first fetch after one interval', async () => {
    const { poller, fetchStatus } = createPoller()
    fetchStatus.mockResolvedValue({ status: 'CREATED' })

    poller.start('ticket-1')

    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS - 1)
    expect(fetchStatus).not.toHaveBeenCalled()

    await vi.advanceTimersByTimeAsync(1)
    expect(fetchStatus).toHaveBeenCalledTimes(1)
    expect(fetchStatus).toHaveBeenCalledWith('ticket-1')

    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)
    expect(fetchStatus).toHaveBeenCalledTimes(2)

    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)
    expect(fetchStatus).toHaveBeenCalledTimes(3)
  })

  it('reports SCANNED with nickname and avatar', async () => {
    const { poller, fetchStatus, onUpdate } = createPoller()
    fetchStatus.mockResolvedValue({ status: 'SCANNED', nickname: '小明', avatarUrl: 'https://a.b/x.png' })

    poller.start('ticket-1')
    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)

    expect(onUpdate).toHaveBeenCalledTimes(1)
    expect(onUpdate).toHaveBeenCalledWith({ nickname: '小明', avatarUrl: 'https://a.b/x.png' })
    // SCANNED 不停止，继续轮询等确认
    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)
    expect(fetchStatus).toHaveBeenCalledTimes(2)
  })

  it('stops and fires onExpired when the ticket expires', async () => {
    const { poller, fetchStatus, onExpired, onUpdate, onConfirmed, onConsumed } = createPoller()
    fetchStatus.mockResolvedValue({ status: 'EXPIRED' })

    poller.start('ticket-1')
    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)

    expect(onExpired).toHaveBeenCalledTimes(1)
    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS * 3)
    expect(fetchStatus).toHaveBeenCalledTimes(1)
    expect(onUpdate).not.toHaveBeenCalled()
    expect(onConfirmed).not.toHaveBeenCalled()
    expect(onConsumed).not.toHaveBeenCalled()
  })

  it('stops and fires onConsumed when the ticket was already consumed', async () => {
    const { poller, fetchStatus, onConsumed, onConfirmed, onExpired } = createPoller()
    fetchStatus.mockResolvedValue({ status: 'CONSUMED' })

    poller.start('ticket-1')
    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)

    expect(onConsumed).toHaveBeenCalledTimes(1)
    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS * 3)
    expect(fetchStatus).toHaveBeenCalledTimes(1)
    expect(onConfirmed).not.toHaveBeenCalled()
    expect(onExpired).not.toHaveBeenCalled()
  })

  it('stops and fires onConfirmed with data when CONFIRMED carries a token', async () => {
    const { poller, fetchStatus, onConfirmed, onExpired, onConsumed } = createPoller()
    fetchStatus.mockResolvedValue({ status: 'CONFIRMED', token: 'jwt-1', nickname: '小明' })

    poller.start('ticket-1')
    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)

    expect(onConfirmed).toHaveBeenCalledTimes(1)
    expect(onConfirmed).toHaveBeenCalledWith({ status: 'CONFIRMED', token: 'jwt-1', nickname: '小明' })
    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS * 3)
    expect(fetchStatus).toHaveBeenCalledTimes(1)
    expect(onExpired).not.toHaveBeenCalled()
    expect(onConsumed).not.toHaveBeenCalled()
  })

  it('keeps polling when CONFIRMED has no token yet', async () => {
    const { poller, fetchStatus, onConfirmed } = createPoller()
    fetchStatus.mockResolvedValue({ status: 'CONFIRMED' })

    poller.start('ticket-1')
    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)
    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)

    expect(fetchStatus).toHaveBeenCalledTimes(2)
    expect(onConfirmed).not.toHaveBeenCalled()
  })

  it('keeps polling after a network error', async () => {
    const { poller, fetchStatus, onUpdate, onExpired } = createPoller()
    fetchStatus
      .mockRejectedValueOnce(new Error('network down'))
      .mockResolvedValueOnce({ status: 'SCANNED', nickname: '小明', avatarUrl: '' })

    poller.start('ticket-1')
    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)
    expect(fetchStatus).toHaveBeenCalledTimes(1)

    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)
    expect(fetchStatus).toHaveBeenCalledTimes(2)
    expect(onUpdate).toHaveBeenCalledWith({ nickname: '小明', avatarUrl: '' })
    expect(onExpired).not.toHaveBeenCalled()
  })

  it('ignores in-flight responses after stop() (generation guard)', async () => {
    const { poller, fetchStatus, onExpired, onUpdate } = createPoller()
    let resolveFetch
    fetchStatus.mockImplementation(() => new Promise((resolve) => { resolveFetch = resolve }))

    poller.start('ticket-1')
    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)
    expect(fetchStatus).toHaveBeenCalledTimes(1)

    poller.stop()
    resolveFetch({ status: 'EXPIRED' })
    await settle()

    expect(onExpired).not.toHaveBeenCalled()
    expect(onUpdate).not.toHaveBeenCalled()

    // 定时器已清，不再有下一拍
    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS * 3)
    expect(fetchStatus).toHaveBeenCalledTimes(1)
  })

  it('invalidates the previous poll when start() is called again', async () => {
    const { poller, fetchStatus, onExpired } = createPoller()
    let resolveFirst
    fetchStatus.mockImplementationOnce(() => new Promise((resolve) => { resolveFirst = resolve }))
    fetchStatus.mockResolvedValue({ status: 'CREATED' })

    poller.start('ticket-1')
    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)
    expect(fetchStatus).toHaveBeenNthCalledWith(1, 'ticket-1')

    poller.start('ticket-2')
    // 旧轮询的在途响应此时才回来，必须被作废
    resolveFirst({ status: 'EXPIRED' })
    await settle()
    expect(onExpired).not.toHaveBeenCalled()

    // 新轮询用新 ticket，正常推进
    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)
    expect(fetchStatus).toHaveBeenNthCalledWith(2, 'ticket-2')
    await vi.advanceTimersByTimeAsync(POLL_INTERVAL_MS)
    expect(fetchStatus).toHaveBeenNthCalledWith(3, 'ticket-2')
  })
})
