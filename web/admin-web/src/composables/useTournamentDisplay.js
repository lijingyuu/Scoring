import { onUnmounted, ref, shallowRef, watch } from 'vue'
import { getToken } from '../services/api'

// Deliberately bypass the management client's QR login redirect and error messages.
async function fetchDisplay(id, divisionId, token, signal) {
  const url = '/api/v1/tournaments/' + encodeURIComponent(id) + '/divisions/' + encodeURIComponent(divisionId) + '/display'
  const response = await fetch(url, {
    signal, cache: 'no-store', redirect: 'manual', headers: { Authorization: 'Bearer ' + token },
  })
  const denied = [400, 401, 403, 404, 409]
  if (denied.includes(response.status) || response.type === 'opaqueredirect') return null
  if (!response.ok) throw Error('offline')
  const body = await response.json()
  if (denied.includes(body.code)) return null
  const data = body.data
  if (body.code !== 0 || !Array.isArray(data?.matches) || !data.progress || !data.serverTime) throw Error('incomplete')
  return data
}

export function useTournamentDisplay(route) {
  const snapshot = shallowRef(null)
  const status = ref('loading')
  let timer, request, token
  const stop = () => {
    clearTimeout(timer)
    request?.abort()
    request = null
  }
  function clear(next) {
    stop()
    snapshot.value = null
    status.value = next
  }

  async function refresh() {
    const { id } = route.params
    const { divisionId } = route.query
    if (token !== getToken()) {
      token = getToken()
      clear('loading')
    }
    if (!token || !id || typeof divisionId !== 'string' || !divisionId.trim()) return clear('denied')
    if (request || document.hidden) return
    clearTimeout(timer)
    const current = new AbortController()
    request = current
    const timeout = setTimeout(() => current.abort(), 9000)
    try {
      const data = await fetchDisplay(id, divisionId, token, current.signal)
      if (request !== current) return
      if (!data || token !== getToken()) return clear('denied')
      snapshot.value = data
      status.value = 'ok'
    } catch {
      if (request === current) status.value = 'offline'
    } finally {
      clearTimeout(timeout)
      if (request === current) {
        request = null
        const interval = snapshot.value?.pointMode === false ? 30000 : 3000
        timer = setTimeout(refresh, interval)
      }
    }
  }

  function resume() {
    stop()
    if (!document.hidden) refresh()
  }
  function offline() {
    stop()
    if (status.value !== 'denied') status.value = 'offline'
  }
  function credentials() {
    if (token !== getToken()) refresh()
  }
  const events = { online: resume, offline, storage: credentials, pagehide: stop, pageshow: e => { if (e.persisted) resume() } }
  for (const [key, fn] of Object.entries(events)) window.addEventListener(key, fn)
  document.addEventListener('visibilitychange', resume)
  watch(() => [route.params.id, route.query.divisionId], () => {
    clear('loading')
    refresh()
  }, { immediate: true, flush: 'sync' })
  onUnmounted(() => {
    stop()
    for (const [key, fn] of Object.entries(events)) window.removeEventListener(key, fn)
    document.removeEventListener('visibilitychange', resume)
  })
  return { snapshot, status }
}
