/**
 * P1 演示模式。
 *
 * 后端未接入时，默认使用样张数据，保证导入小程序后可以直接验收。
 * 接入真实后端后把 DEMO_MODE 改为 false，或在页面加 ?mock=0。
 */
export const DEMO_MODE = true

export function resolveDemoMode(options = {}) {
  const mock = String(options?.mock ?? '')
  if (mock === '0') return false
  if (mock === '1') return true
  return DEMO_MODE
}

export function resolveDetailDemoMode(options = {}) {
  const mock = String(options?.mock ?? '')
  if (mock === '0') return false
  if (mock === '1') return true
  const id = String(options?.id || '')
  if (!id) return DEMO_MODE
  if (id.startsWith('mock-')) return true
  return false
}
