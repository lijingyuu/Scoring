/**
 * 样张演示开关。
 *
 * 由 Vite 环境变量 VITE_USE_MOCK 控制：
 * - `VITE_USE_MOCK=true`（本地 .env.demo / build:mp-weixin:demo）→ 使用样张数据
 * - 未配置或 false（正式交付）→ 走真实接口
 *
 * `?mock=0` 可在演示构建里强制真实；`?mock=1` 只在演示构建里生效。
 */
export const MOCK_ENABLED = String(import.meta.env.VITE_USE_MOCK || '').toLowerCase() === 'true'

export function resolveDemoMode(options = {}) {
  const mock = String(options?.mock ?? '')
  if (mock === '0') return false
  if (mock === '1') return MOCK_ENABLED
  return MOCK_ENABLED
}

export function resolveDetailDemoMode(options = {}) {
  const mock = String(options?.mock ?? '')
  if (mock === '0') return false
  if (!MOCK_ENABLED) return false
  if (mock === '1') return true
  const id = String(options?.id || '')
  if (!id) return true
  return id.startsWith('mock-')
}
