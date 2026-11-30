import { expect } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import './volleyball-page-mocks'
import {
  getRegisteredOnLoadHandler,
  setRegisteredOnLoadHandler,
} from './fuzzer-env'

/**
 * 按真实页面进入参数挂载 lineup.vue，并触发 onLoad。
 *
 * 使用约束：
 * - 共享 mock 栈在 volleyball-page-mocks.js 中注册；本模块只负责挂载，
 *   不重置 uni storage，调用方可以先构造缓存再挂载。
 * - 页面初始化是异步的，返回前已 flush 微任务；断言仍应优先按 vm 快照
 *   或 request 载荷，避免绑定内部变量名。
 */
export async function mountLineup(matchIdOrOptions = {}) {
  const options = typeof matchIdOrOptions === 'string'
    ? { matchId: matchIdOrOptions }
    : (matchIdOrOptions || {})
  const {
    matchId,
    tournamentId = 't1',
    lockToken = 'mock-token',
  } = options

  const { default: Lineup } = await import('@/pages/volleyball/lineup.vue')
  setRegisteredOnLoadHandler(null)
  const wrapper = mount(Lineup, { global: { stubs: {} } })
  const handler = getRegisteredOnLoadHandler()
  expect(typeof handler).toBe('function')
  await handler({ tournamentId, matchId, lockToken })
  await flushPromises()
  return wrapper
}
