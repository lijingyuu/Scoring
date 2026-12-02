/**
 * 排球换边：从战报事件里推导每一局开场时谁在左场。
 *
 * side_switch 事件的 payload 里带 screenLeftParticipantSide：
 * - left  → A 队在左
 * - right → B 队在左
 *
 * 只取 0:0 的换边事件（局间换边、开局纠正），决胜局中段换边不改变开局左右侧。
 * 没有记录的局默认 A 队在左，保持旧数据可读。
 */

export function parseEventPayload(value) {
  if (!value) return {}
  if (typeof value === 'object') return value
  try {
    const parsed = JSON.parse(value)
    return parsed && typeof parsed === 'object' ? parsed : {}
  } catch (_) {
    return {}
  }
}

export function buildGameStartSideMap(events) {
  const list = Array.isArray(events) ? [...events] : []
  list.sort((left, right) => Number(left?.eventSeq || 0) - Number(right?.eventSeq || 0))
  const map = new Map()
  list.forEach((event) => {
    if (String(event?.eventType || '') !== 'side_switch') return
    const gameNo = Number(event?.gameNo || 0)
    if (gameNo <= 0) return
    if (Number(event?.leftScore || 0) !== 0 || Number(event?.rightScore || 0) !== 0) return
    const payload = event?.payload && typeof event.payload === 'object'
      ? event.payload
      : parseEventPayload(event?.payloadJson)
    const side = payload.screenLeftParticipantSide
      || payload.runtime?.screenLeftParticipantSide
      || ''
    if (side === 'left' || side === 'right') map.set(gameNo, side)
  })
  return map
}

export function isSideSwappedForGame(map, gameNo) {
  return map instanceof Map && map.get(Number(gameNo)) === 'right'
}
