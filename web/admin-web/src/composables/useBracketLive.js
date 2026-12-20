import { ref, shallowRef, watch } from 'vue'
import { fetchDivisionLive, getToken } from '../services/api.js'

// 与现场看板使用同一套状态。裁判接场后可能还没有开始记分。
function matchState(finished, live) {
  if (finished) return '已完赛'
  if (live?.matchEnded) return '待结算'
  if (live?.hasScored) return live.locked ? '记分中' : '待核实'
  return live?.locked ? '已接场' : '待开始'
}

function bracketSnapshot(data, matches) {
  const scores = new Map(data.matches.map(m => [String(m.matchId), m]))
  const fixtures = new Map(data.fixtures.map(f => [String(f.matchId), f]))
  const rows = new Map()
  let resultsChanged = false
  for (const match of matches) {
    const id = String(match.id ?? match.matchId)
    const fixture = fixtures.get(id)
    if (!fixture) continue // 现场摘要不包含自动轮空
    const { finished, courtNo } = fixture
    if (finished !== [2, 3].includes(Number(match.status))) resultsChanged = true
    const score = finished ? null : scores.get(id)
    rows.set(id, {
      ...score, matchId: id, courtNo,
      refereeName: score?.locked ? score.refereeName : null,
      state: matchState(finished, score),
    })
  }
  return { rows, resultsChanged }
}

/** 只在获准查看现场的单打晋级图里启用。比分与晋级关系分开刷新。 */
export function useBracketLive({ tournamentId, divisionId, enabled, matches, onResultsChanged }) {
  const liveById = shallowRef(new Map())
  const updated = ref('')
  const error = ref('')

  watch([tournamentId, divisionId, enabled], ([id, div, active], _, onCleanup) => {
    const token = getToken()
    if (!active || !id || !div || !token) return
    let timer, request
    let denied = false
    function stop() {
      clearTimeout(timer)
      request?.abort()
      request = null
    }
    function clear() {
      stop()
      liveById.value = new Map()
      updated.value = error.value = ''
    }
    function deny() {
      denied = true
      clear()
      error.value = '当前组别的现场数据不可用，请刷新赛程'
    }
    function checkToken() {
      if (token !== getToken()) deny()
    }
    async function refresh() {
      checkToken()
      if (denied || request || document.hidden) return
      const current = new AbortController()
      request = current
      const deadline = setTimeout(() => current.abort(), 9000)
      try {
        const data = await fetchDivisionLive(id, div, current.signal)
        if (request !== current) return
        if (token !== getToken()) return deny()
        if (!Array.isArray(data?.fixtures) || !Array.isArray(data?.matches)) throw Error('incomplete')
        const { rows, resultsChanged } = bracketSnapshot(data, matches.value)
        liveById.value = rows
        updated.value = String(data.serverTime || '').match(/\d{2}:\d{2}:\d{2}/)?.[0] || new Date().toLocaleTimeString('zh-CN', { hour12: false })
        error.value = ''
        // 仅正式结算或重开时重新读取签表，逐分变化不能触发重新布局。
        if (resultsChanged) await onResultsChanged()
      } catch (e) {
        if (request !== current) return
        // 本接口也可能用 400 表示无管理权限，收到拒绝后不保留旧的执裁名单。
        if ([400, 401, 403, 404, 409].includes(e.status) || token !== getToken()) return deny()
        error.value = updated.value ? '现场同步中断，保留上次比分' : '现场同步失败，正在重试'
      } finally {
        clearTimeout(deadline)
        if (request === current) {
          request = null
          timer = setTimeout(refresh, error.value ? 10000 : 3000)
        }
      }
    }
    function visibilityChanged() {
      stop()
      if (!document.hidden) refresh()
    }
    document.addEventListener('visibilitychange', visibilityChanged)
    window.addEventListener('storage', checkToken)
    onCleanup(() => {
      clear()
      document.removeEventListener('visibilitychange', visibilityChanged)
      window.removeEventListener('storage', checkToken)
    })
    refresh()
  }, { immediate: true, flush: 'sync' })

  return { liveById, updated, error }
}
