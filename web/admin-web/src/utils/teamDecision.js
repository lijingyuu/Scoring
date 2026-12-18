const counted = item => item.winnerSide === 'left' || item.winnerSide === 'right'
const validScore = value => Number.isInteger(value) && value >= 0

function formatRatio(scored, conceded) {
  if (conceded === 0) return '∞'
  // 先将整数得分放大后再除，避免直接 toFixed 将 177/160 等中点向下舍入。
  return (Math.round(scored * 10000 / conceded) / 10000).toFixed(4)
}

// 只在判定弹窗内拉取有效子场。单份战报失败时仍可查看其余项目。
export async function loadDecisionRecords(items, fetchRecord) {
  const ids = new Set(items.filter(counted).map(item => item.childMatchId).filter(Boolean))
  const records = new Map()
  await Promise.all(Array.from(ids, async id => {
    try {
      records.set(id, await fetchRecord(id))
    } catch {
      records.set(id, null)
    }
  }))
  return records
}

function readItem(item, report) {
  const retired = ['left', 'right'].includes(report?.retiredSide) || /弃权|退赛/.test(item.childScoreDisplay || '')
  const wins = [item.childLeftGameWins ?? report?.leftGameWins, item.childRightGameWins ?? report?.rightGameWins]
  const knownWins = wins.every(validScore) && wins[0] + wins[1] > 0
  const missing = {
    retired, games: knownWins && !retired ? wins : null,
    scores: report ? '比分不完整' : '未能读取战报',
  }
  if (report?.retiredSide === 'both' || (report?.winnerSide && report.winnerSide !== item.winnerSide)) {
    return { games: null, scores: '子场结果已变化，请刷新战报' }
  }
  const scores = report?.gameScores
  if (!Array.isArray(scores) || (!retired && !scores.length)) return missing

  // 与团体排名一致，单方弃权补足的胜局不参与实际局分、小分汇总。
  const games = [0, 0]
  const points = [0, 0]
  for (const score of scores) {
    const { leftScore, rightScore } = score || {}
    if (!validScore(leftScore) || !validScore(rightScore) || leftScore === rightScore) return missing
    games[leftScore > rightScore ? 0 : 1]++
    points[0] += leftScore
    points[1] += rightScore
  }
  if (knownWins && games.some((n, i) => retired ? n > wins[i] : n !== wins[i])) return missing
  return {
    retired, games, points,
    scores: scores.map(g => g.leftScore + ':' + g.rightScore).join('、') || '未打完任何一局',
  }
}

/** 所有数对按父场左、右顺序排列。缺少任一有效子场的数据时，该项总计留空。 */
export function summarizeDecision(items, records) {
  const matches = [0, 0]
  const details = items.map(item => {
    const label = item.itemName || item.name || item.itemCode
    if (!counted(item)) {
      return { label, scores: item.winnerSide === 'void' ? '双方退赛' : '尚未结束', excluded: true }
    }
    matches[item.winnerSide === 'left' ? 0 : 1]++
    return { label, ...readItem(item, records.get(item.childMatchId)) }
  })
  const valid = details.filter(row => !row.excluded)
  function sum(key) {
    if (!valid.length || valid.some(row => !row[key])) return null
    return [0, 1].map(i => valid.reduce((total, row) => total + row[key][i], 0))
  }
  const points = sum('points')
  const ratios = points && (points[0] || points[1])
    ? points.map((n, i) => formatRatio(n, points[1 - i]))
    : null
  return {
    matches, games: sum('games'), points, ratios, details,
    excluded: details.length - valid.length,
    incomplete: valid.some(row => !row.points),
    hasRetirement: valid.some(row => row.retired),
  }
}
