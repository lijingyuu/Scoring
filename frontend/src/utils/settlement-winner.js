// 结算卡片胜方判定（排球 / 羽毛球共用）：退赛时以非退赛方为胜方，
// 否则比较局分；并列或未判定时返回空串，由调用方保持「左前右后」兜底。
export function resolveSettlementWinnerSide({ retiredSide, leftGameWins, rightGameWins } = {}) {
  if (retiredSide === 'left') return 'right'
  if (retiredSide === 'right') return 'left'
  const left = Number(leftGameWins) || 0
  const right = Number(rightGameWins) || 0
  if (left > right) return 'left'
  if (right > left) return 'right'
  return ''
}
