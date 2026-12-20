import { buildKnockoutBracketLayout, getKnockoutParticipantName, isThirdPlaceMatch } from './bracketLayout.js'
import { formatScoreDisplay, isAutomaticBye } from './matchFormatters.js'

// 原设计稿的坐标系。行中心始终从相同的网格尺寸推导，比分和底栏不改变锚点。
export const card = { cardWidth: 310, cardHeight: 136, columnGap: 124, firstRoundGap: 20, head: 30, row: 40 }
export const baseScale = fullscreen => fullscreen ? 0.72 : 0.58
const sides = ['left', 'right']
const rowY = side => card.head + card.row * (side === 'left' ? 0.5 : 1.5)
const finished = match => [2, 3].includes(Number(match.status))

function winnerSide(match) {
  if (!finished(match)) return ''
  return sides.find(s => match.winnerId && String(match[s + 'PlayerId']) === String(match.winnerId))
    || match.winnerSide || ''
}

function roundName(remaining, index) {
  return ['决赛', '半决赛', '1/4 决赛', '1/8 决赛'][remaining] || '第 ' + (index + 1) + ' 轮'
}

// 给未来的双侧布局保留独立的布局入口。现场、缩放和详情都只消费节点与连线。
export function buildClassicBracket(matches) {
  const layout = buildKnockoutBracketLayout(matches, card)
  const rounds = layout.rounds.map((round, i) => ({
    ...round, label: roundName(layout.rounds.length - 1 - i, i),
  }))
  const nodes = layout.nodes.map(node => {
    const round = rounds.find(r => r.roundNum === node.roundNum)
    const remaining = rounds.length - 1 - round?.columnIndex
    const third = isThirdPlaceMatch(node.match)
    const prefix = ['F', 'S', 'Q'][remaining] || 'R' + node.roundNum + '-'
    const code = third ? 'P' : prefix + (remaining ? Number(node.match.matchIndex ?? 0) + 1 : '')
    return { ...node, code, third, round: third ? '季军赛' : round?.label, sources: {},
      winner: winnerSide(node.match), done: finished(node.match), bye: isAutomaticBye(node.match) }
  })
  const byId = new Map(nodes.map(n => [n.id, n]))
  const bySlot = new Map(nodes.filter(n => !n.third).map(n => [n.roundNum + '/' + n.match.matchIndex, n]))
  const paths = []
  for (const node of nodes) {
    const m = node.match
    if (node.third) continue
    const loserTarget = byId.get(String(m.loserNextMatchId))
    if (loserTarget && sides.includes(m.loserNextMatchSlot)) {
      loserTarget.sources[m.loserNextMatchSlot] = node.code + ' 负者'
      node.loserTarget = loserTarget.code
    }
    const target = m.nextMatchId != null ? byId.get(String(m.nextMatchId))
      : bySlot.get((node.roundNum + 1) + '/' + Math.floor(m.matchIndex / 2))
    if (!target || target.third || target.left <= node.left) continue
    // 胜者已写入时以真实选手为准。未决时遵守签表的 nextMatchSlot，老数据按零基签位推断。
    const winnerId = node.winner && m[node.winner + 'PlayerId']
    const actual = sides.find(side => winnerId && String(target.match[side + 'PlayerId']) === String(winnerId))
    const slot = actual || (sides.includes(m.nextMatchSlot) ? m.nextMatchSlot : sides[m.matchIndex % 2]) || 'left'
    target.sources[slot] = node.code + ' 胜者'
    node.next = target.code + ' ' + target.round
    const x = node.left + card.cardWidth
    const y = node.winner ? node.top + rowY(node.winner) : node.center
    const end = target.top + rowY(slot)
    // 常规对阵在两列正中折转。反向签位的两条竖线错开，避免重叠成一条。
    const reversed = slot === 'right' ? node.center < target.center : node.center > target.center
    const elbow = (x + target.left) / 2 + (reversed ? (slot === 'right' ? -12 : 12) : 0)
    paths.push({
      id: node.id, to: target.id, slot, advanced: !!actual,
      d: ['M', x, y, 'H', elbow, 'V', end, 'H', target.left].join(' '),
    })
  }
  return { ...layout, nodes, paths, rounds }
}

export function describeMatch(node, players, live) {
  const m = node.match
  const state = node.bye ? '轮空晋级' : node.done ? '已完赛'
    : live?.state || (Number(m.status) === 1 ? '进行中' : '未开赛')
  const playing = ['记分中', '进行中'].includes(state)
  const court = live?.courtNo ?? m.courtNo
  const referee = !node.done && live?.locked ? live.refereeName : ''
  const people = sides.map(side => {
    const id = m[side + 'PlayerId']
    const name = m[side + 'Name'] || players.get(String(id)) || (!id && node.sources[side])
      || getKnockoutParticipantName({ match: m, side, playerMap: players })
    const points = node.done ? m[side + 'GameWins'] : live?.[side + 'Score']
    return { side, name, pending: !id, won: side === node.winner, score: node.bye ? null : points }
  })
  const detail = node.done ? formatScoreDisplay(m.scoreDisplay) : [
    live?.currentGameNo && '第' + live.currentGameNo + '局',
    live?.leftGameWins != null && live?.rightGameWins != null && '局分 ' + live.leftGameWins + ':' + live.rightGameWins,
  ].filter(Boolean).join('　')
  return { ...node, people, state, playing, detail, referee, court: court ? court + ' 号场' : '' }
}
