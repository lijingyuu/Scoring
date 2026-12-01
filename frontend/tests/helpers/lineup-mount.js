import { expect } from 'vitest'
import { flushPromises } from '@vue/test-utils'
import './volleyball-page-mocks'
import {
  getRegisteredOnLoadHandler,
  setRegisteredOnLoadHandler,
} from './fuzzer-env'

/**
 * 以真实页面进入参数启动 lineup 无头控制器，并触发 onLoad。
 *
 * lineup.vue 现在是空壳；业务全部由 features/volleyball-lineup/controller 承载。
 * 名称保留 mountLineup 以兼容既有调用点，返回控制器（不再是 Vue wrapper）。
 *
 * 使用约束：
 * - 共享 mock 栈在 volleyball-page-mocks.js 中注册；本模块只负责启动，
 *   不重置 uni storage，调用方可以先构造缓存再启动。
 * - 页面初始化是异步的，返回前已 flush 微任务；断言应优先按控制器状态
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

  const { useVolleyballLineupController } = await import('@/features/volleyball-lineup/controller')
  setRegisteredOnLoadHandler(null)
  const controller = useVolleyballLineupController()
  const handler = getRegisteredOnLoadHandler()
  expect(typeof handler).toBe('function')
  await handler({ tournamentId, matchId, lockToken })
  await flushPromises()
  return controller
}
