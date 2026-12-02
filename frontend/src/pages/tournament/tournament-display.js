/**
 * P7 赛程/团体页的纯展示判断。
 */

export function roundLabel(roundNum, totalRounds) {
  const round = Number(roundNum)
  const total = Number(totalRounds)
  if (!Number.isFinite(round) || round <= 0) return '赛程'
  if (!Number.isFinite(total) || total <= 0) return `第 ${round} 轮`
  if (round === total) return '决赛'
  if (round === total - 1) return '半决赛'
  return `第 ${round} 轮`
}

export function bracketActionLabel({ settled, complete, archived, status } = {}) {
  if (archived && !settled) return '只读'
  if (settled) return '战报'
  if (!complete) return '待定'
  return Number(status) === 1 ? '继续' : '开赛'
}

export function bracketActionDisabled({ settled, complete, archived } = {}) {
  if (settled) return false
  if (archived) return true
  return !complete
}

export function teamItemActionLabel(item = {}, ready = false, parentFinished = false) {
  if (item.winnerSide) return '战报'
  if (item.childMatchId) return '继续'
  if (parentFinished) return '已结束'
  if (!ready) return '填名单'
  if (Number(item.status) === 1) return '继续'
  return '开赛'
}

export function groupLabel(groupNo) {
  const no = Number(groupNo)
  if (!Number.isFinite(no) || no <= 0) return '组别'
  if (no <= 26) return `${String.fromCharCode(64 + no)} 组`
  return `${no} 组`
}

export function lineupProgress(state = {}, side = 'left') {
  const items = Array.isArray(state.sortedItems) ? state.sortedItems : []
  const key = side === 'left' ? 'leftMemberIds' : 'rightMemberIds'
  if (state.isRelayTemplate) {
    const order = state.relayOrders?.[side]
    const count = Number(state.relayMemberCount || 0)
    const used = Array.isArray(order) ? order.filter(Boolean).length : 0
    return { used, total: count, complete: count > 0 && used === count }
  }
  const total = items.reduce((sum, item) => sum + Number(item.playerCount || 0), 0)
  const used = items.reduce((sum, item) => (
    sum + (Array.isArray(item[key]) ? item[key].filter(Boolean).length : 0)
  ), 0)
  return { used, total, complete: total > 0 && used === total }
}
