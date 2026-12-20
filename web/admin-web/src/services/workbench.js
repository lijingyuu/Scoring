import { apiRequest } from './api'

export async function fetchWorkbench(signal) {
  const controller = new AbortController()
  const abort = () => controller.abort()
  const timer = setTimeout(abort, 10000)
  signal.addEventListener('abort', abort, { once: true })
  try {
    const data = await apiRequest('/tournaments/mine/workbench', { signal: controller.signal })
    if (!Array.isArray(data?.items) || data.items.some(item =>
      !item?.id || !['CREATOR', 'ADMIN'].includes(item.role) || !Array.isArray(item.divisions) ||
      item.divisions.some(d => !d?.divisionId))) {
      throw new Error('工作台数据不完整')
    }
    return data
  } finally {
    clearTimeout(timer)
    signal.removeEventListener('abort', abort)
  }
}

export function setFavorite(id, favorite) {
  return apiRequest(`/tournaments/${encodeURIComponent(id)}/favorite`, {
    method: favorite ? 'POST' : 'DELETE',
  })
}
