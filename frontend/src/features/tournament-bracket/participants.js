function readSideId(match, side) {
  if (side === 'left') return match?.leftPlayerId ?? match?.left_player_id ?? ''
  return match?.rightPlayerId ?? match?.right_player_id ?? ''
}

/**
 * 淘汰赛对阵某一侧的选手名称（领域规则，不含任何展示样式）：
 * - 有选手 ID：从 playerMap 查找，未找到兜底“待定”；
 * - 无选手 ID：
 *   - 首轮且对手已存在，或已坍缩的单侧轮空晋级场次 → “轮空位”；
 *   - 后续轮次等待上一轮胜者，或双方均未决出 → “待定”。
 */
export function getKnockoutParticipantName({ match, side, playerMap } = {}) {
  const targetId = readSideId(match, side)
  const opponentId = readSideId(match, side === 'left' ? 'right' : 'left')

  if (targetId) {
    if (typeof playerMap?.get === 'function') {
      return playerMap.get(targetId) || '待定'
    }
    return '待定'
  }

  const roundNum = Number(match?.roundNum ?? match?.round_num ?? 1)
  const isSettledBye = Number(match?.status ?? 0) === 2 && !!opponentId
  if ((roundNum === 1 || isSettledBye) && !!opponentId) {
    return '轮空位'
  }

  return '待定'
}
