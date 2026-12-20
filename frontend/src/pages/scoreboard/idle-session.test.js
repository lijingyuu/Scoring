import { describe, expect, it, vi } from 'vitest'
import { ref } from 'vue'
import { canRestorePending } from './idle-session'
import { createMatchEventPipeline } from './match-events'

const score = { seq: 1, type: 'score_snapshot', leftScore: 1, rightScore: 0, gameNo: 1,
  serveSide: 'left', payload: { reason: 'score' }, syncStatus: 'synced' }
const pending = { ...score, seq: 2, syncStatus: 'pending', leftScore: 2 }
const cached = { idleVersion: 'old', lastSyncedEventSeq: 1, matchEvents: [score, pending] }
const session = { previousVersion: 'old' }

describe('执裁交接时的本地记分', () => {
  it('只有原会话且已同步内容相同才能提示恢复', () => {
    const record = { events: [score] }
    expect(canRestorePending(cached, record, session)).toBe(true)
    expect(canRestorePending(cached, record, { previousVersion: 'another' })).toBe(false)
    expect(canRestorePending(cached, { ...record, status: 2 }, session)).toBe(false)
    expect(canRestorePending(cached, { events: [] }, session)).toBe(false)
    expect(canRestorePending(cached, { events: [score, pending] }, session)).toBe(false)
    expect(canRestorePending(cached, { events: [{ ...score, rightScore: 1 }] }, session)).toBe(false)
  })

  it.each([403, 409])('旧会话被拒绝 %i 时保留原序号，不重排或自动重试', async statusCode => {
    const request = vi.fn().mockRejectedValue({ statusCode })
    const rejected = vi.fn()
    const events = ref([score, pending])
    const pipeline = createMatchEventPipeline({
      getMatchId: () => 'm', getIdleVersion: () => 'old', onSessionRejected: rejected, request,
      events, nextEventSeq: ref(3), lastSyncedEventSeq: ref(1),
    })
    expect(await pipeline.flushPendingEventsImmediately()).toBe(false)
    expect(request).toHaveBeenCalledTimes(1)
    expect(rejected).toHaveBeenCalledOnce()
    expect(events.value[1]).toEqual(pending)
    pipeline.stop()
  })
})
