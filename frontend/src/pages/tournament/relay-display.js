/**
 * 接力记分页的纯展示计算。
 *
 * 只把控制器 state 映射成模板要用的文本/状态，不含任何布局、颜色或交互开关。
 * 段号、目标分、换边后的左右映射都在这里统一，页面与测试共用同一份口径。
 */

/** 双方每段各 2 人，全部填满才允许记分。 */
export function isRelayLineupComplete(items) {
  if (!Array.isArray(items) || !items.length) return false
  return items.every((item) => (
    Array.isArray(item?.leftMembers) && item.leftMembers.length === 2
    && Array.isArray(item?.rightMembers) && item.rightMembers.length === 2
  ))
}

/** 第 n 段的目标分：基础分 × n，最后一段封顶到总分。 */
export function segmentTargetOf(baseScore, segmentNo, targetScore) {
  const base = Number(baseScore || 0)
  const no = Math.max(1, Number(segmentNo || 1))
  const target = base * no
  const total = Number(targetScore || 0)
  return total > 0 ? Math.min(target, total) : target
}

function segmentScoreMap(segmentScores) {
  const map = new Map()
  if (!Array.isArray(segmentScores)) return map
  segmentScores.forEach((item) => {
    const no = Number(item?.segmentNo || 0)
    if (no > 0) map.set(no, item)
  })
  return map
}

/**
 * 段轨：已完成段显示段末累计比分，当前段显示 LIVE，未开始段显示 —。
 * 段末比分已落库的当前段也按已完成显示（段末决策期间 currentSegmentNo 尚未前移）。
 */
export function buildSegmentRail({
  items = [],
  segmentScores = [],
  currentSegmentNo = 1,
  baseScore = 10,
  targetScore = 0,
} = {}) {
  const scores = segmentScoreMap(segmentScores)
  const list = Array.isArray(items) ? items : []
  const current = Math.max(1, Number(currentSegmentNo || 1))
  return list.map((item, index) => {
    const no = Number(item?.displayOrder || index + 1)
    const score = scores.get(no) || null
    const done = !!score || no < current
    return {
      no,
      code: 'S' + no,
      target: segmentTargetOf(baseScore, no, targetScore),
      leftScore: score ? Number(score.leftScore || 0) : null,
      rightScore: score ? Number(score.rightScore || 0) : null,
      scoreText: score
        ? `${Number(score.leftScore || 0)}:${Number(score.rightScore || 0)}`
        : (no === current ? 'LIVE' : '—'),
      state: done ? 'done' : (no === current ? 'live' : 'upcoming'),
    }
  })
}

/** 某一段双方出场队员文本；缺失时返回“未填”。 */
export function pairText(item, side) {
  const members = side === 'left' ? item?.leftMembers : item?.rightMembers
  const names = (Array.isArray(members) ? members : [])
    .map((member) => member?.name)
    .filter(Boolean)
  return names.length ? names.join(' / ') : '未填'
}

function teamOf(detail, side, score) {
  const team = side === 'left' ? detail?.leftTeam : detail?.rightTeam
  return {
    side,
    name: team?.name || (side === 'left' ? '主队' : '客队'),
    score: Number(score || 0),
  }
}

/** 换边后的视觉左右：返回对象里的 left/right 代表屏幕位置，side 仍是原始记分侧。 */
export function buildVisualTeams({
  detail = {},
  sidesSwapped = false,
  leftScore = 0,
  rightScore = 0,
} = {}) {
  const left = teamOf(detail, 'left', leftScore)
  const right = teamOf(detail, 'right', rightScore)
  return sidesSwapped ? { left: right, right: left } : { left, right }
}

/**
 * 当前段摘要：目标分、下一段目标、双方出场队员、本段净得分（累计差）。
 * 视觉左右已按 sidesSwapped 映射，模板不需要再做一次换边判断。
 */
export function currentSegmentSummary({
  items = [],
  segmentScores = [],
  currentSegmentNo = 1,
  baseScore = 10,
  targetScore = 0,
  leftScore = 0,
  rightScore = 0,
  sidesSwapped = false,
} = {}) {
  const list = Array.isArray(items) ? items : []
  const no = Math.max(1, Number(currentSegmentNo || 1))
  const item = list[no - 1] || {}
  const previous = segmentScoreMap(segmentScores).get(no - 1) || null
  const deltaLeft = Math.max(0, Number(leftScore || 0) - Number(previous?.leftScore || 0))
  const deltaRight = Math.max(0, Number(rightScore || 0) - Number(previous?.rightScore || 0))
  const leftPair = pairText(item, 'left')
  const rightPair = pairText(item, 'right')
  return {
    no,
    item,
    target: segmentTargetOf(baseScore, no, targetScore),
    nextTarget: segmentTargetOf(baseScore, no + 1, targetScore),
    leftPair,
    rightPair,
    deltaLeft,
    deltaRight,
    visualLeftPair: sidesSwapped ? rightPair : leftPair,
    visualRightPair: sidesSwapped ? leftPair : rightPair,
    visualLeftDelta: sidesSwapped ? deltaRight : deltaLeft,
    visualRightDelta: sidesSwapped ? deltaLeft : deltaRight,
  }
}
