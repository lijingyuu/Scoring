export const KNOCKOUT_BRACKET_LAYOUT = {
  cardWidth: 260,
  cardHeight: 104,
  columnGap: 72,
  boardPaddingX: 24,
  firstMatchTop: 56,
  firstRoundGap: 40,
  thirdPlaceGap: 48,
}

export const KNOCKOUT_BRACKET_VIEWPORT = {
  minScale: 0.2,
  maxScale: 1.6,
  baseScale: 1.0,
  scaleStep: 0.15,
  padding: 32,
}

export function clampBracketScale(scale) {
  return clampBracketScaleWithin(scale, KNOCKOUT_BRACKET_VIEWPORT.minScale, KNOCKOUT_BRACKET_VIEWPORT.maxScale)
}

export function clampBracketScaleWithin(scale, minScale, maxScale) {
  const value = Number(scale)
  if (!Number.isFinite(value)) return 1
  return Math.max(minScale, Math.min(maxScale, value))
}

export function calculateFitScale(layoutSize, viewportSize) {
  const layoutWidth = Number(layoutSize?.width || 0)
  const layoutHeight = Number(layoutSize?.height || 0)
  const viewportWidth = Number(viewportSize?.width || 0)
  const viewportHeight = Number(viewportSize?.height || 0)
  if (layoutWidth <= 0 || layoutHeight <= 0 || viewportWidth <= 0 || viewportHeight <= 0) return 1

  const availableWidth = Math.max(1, viewportWidth - KNOCKOUT_BRACKET_VIEWPORT.padding * 2)
  const availableHeight = Math.max(1, viewportHeight - KNOCKOUT_BRACKET_VIEWPORT.padding * 2)
  return clampBracketScaleWithin(
    Math.min(availableWidth / layoutWidth, availableHeight / layoutHeight, 1.1),
    KNOCKOUT_BRACKET_VIEWPORT.minScale,
    KNOCKOUT_BRACKET_VIEWPORT.maxScale
  )
}

export function centerBracketPosition(layoutSize, viewportSize, scale) {
  const scaledWidth = Number(layoutSize?.width || 0) * scale
  const scaledHeight = Number(layoutSize?.height || 0) * scale
  const viewportWidth = Number(viewportSize?.width || 0)
  const viewportHeight = Number(viewportSize?.height || 0)
  if (viewportWidth <= 0 || viewportHeight <= 0) {
    return { x: 0, y: 20 }
  }
  return {
    x: Math.round((viewportWidth - scaledWidth) / 2),
    y: Math.max(20, Math.round((viewportHeight - scaledHeight) / 2)),
  }
}

export function keepViewportCenterPosition(layoutSize, viewportSize, previous, nextScale) {
  const oldScale = normalizeScale(previous?.scale)
  const scale = normalizeScale(nextScale)
  const viewportCenterX = Number(viewportSize?.width || 0) / 2
  const viewportCenterY = Number(viewportSize?.height || 0) / 2
  const contentCenterX = (viewportCenterX - Number(previous?.x || 0)) / oldScale
  const contentCenterY = (viewportCenterY - Number(previous?.y || 0)) / oldScale
  const x = viewportCenterX - contentCenterX * scale
  const y = viewportCenterY - contentCenterY * scale
  return { x, y }
}

function normalizeScale(value) {
  const scale = Number(value)
  return Number.isFinite(scale) && scale > 0 ? scale : 1
}

function getMatchId(match) {
  return String(match?.id ?? match?.matchId ?? match?.match_id ?? '')
}

function getRoundNum(match) {
  return Number(match?.roundNum ?? match?.round_num ?? 0)
}

function getMatchIndex(match) {
  return Number(match?.matchIndex ?? match?.match_index ?? 0)
}

function getNextMatchId(match) {
  return String(match?.nextMatchId ?? match?.next_match_id ?? '')
}

export function isThirdPlaceMatch(match) {
  return Number(match?.matchRole ?? match?.match_role ?? 0) === 1
}

function sortMatches(matches) {
  return [...matches].sort((left, right) => getMatchIndex(left) - getMatchIndex(right))
}

function sourceNodesFor(target, previousNodes) {
  const directSources = previousNodes.filter((node) => getNextMatchId(node.match) === target.id)
  if (directSources.length) return directSources

  const targetIndex = getMatchIndex(target.match)
  return previousNodes.filter((node) => Math.floor(getMatchIndex(node.match) / 2) === targetIndex)
}

function fallbackCenter(matchOrder, roundOrder, cardHeight, firstRoundGap) {
  const firstCenter = KNOCKOUT_BRACKET_LAYOUT.firstMatchTop + cardHeight / 2
  const firstRoundStep = cardHeight + firstRoundGap
  const sourceSpan = 2 ** roundOrder
  return firstCenter + (matchOrder * sourceSpan + (sourceSpan - 1) / 2) * firstRoundStep
}

function addConnectorSegments(target, sourceNodes, segments, cardWidth, columnGap) {
  if (!sourceNodes.length) return

  const targetCenter = target.center
  if (sourceNodes.length === 1) {
    const source = sourceNodes[0]
    segments.push({
      id: `${source.id}-${target.id}-direct`,
      axis: 'horizontal',
      left: source.left + cardWidth,
      top: source.center,
      width: target.left - source.left - cardWidth,
      height: 2,
    })
    return
  }

  const sortedSources = [...sourceNodes].sort((left, right) => left.center - right.center)
  const branchX = target.left - columnGap / 2
  const firstSource = sortedSources[0]
  const lastSource = sortedSources[sortedSources.length - 1]

  for (const source of sortedSources) {
    segments.push({
      id: `${source.id}-${target.id}-source`,
      axis: 'horizontal',
      left: source.left + cardWidth,
      top: source.center,
      width: branchX - source.left - cardWidth,
      height: 2,
    })
  }

  segments.push({
    id: `${target.id}-branch`,
    axis: 'vertical',
    left: branchX,
    top: firstSource.center,
    width: 2,
    height: lastSource.center - firstSource.center + 2,
  })
  segments.push({
    id: `${target.id}-target`,
    axis: 'horizontal',
    left: branchX,
    top: targetCenter,
    width: target.left - branchX,
    height: 2,
  })
}

export function buildKnockoutBracketLayout(matches, options = {}) {
  const cardHeight = Number(options?.cardHeight) || KNOCKOUT_BRACKET_LAYOUT.cardHeight
  const cardWidth = Number(options?.cardWidth) || KNOCKOUT_BRACKET_LAYOUT.cardWidth

  const columnGap = options.columnGap ?? KNOCKOUT_BRACKET_LAYOUT.columnGap
  const firstRoundGap = options.firstRoundGap ?? KNOCKOUT_BRACKET_LAYOUT.firstRoundGap
  const normalMatches = (Array.isArray(matches) ? matches : []).filter((match) => (
    getRoundNum(match) > 0 && !isThirdPlaceMatch(match)
  ))
  const thirdPlaceMatch = (Array.isArray(matches) ? matches : []).find(isThirdPlaceMatch)
  const roundsByNumber = new Map()

  for (const match of normalMatches) {
    const roundNum = getRoundNum(match)
    if (!roundsByNumber.has(roundNum)) roundsByNumber.set(roundNum, [])
    roundsByNumber.get(roundNum).push(match)
  }

  const rounds = [...roundsByNumber.entries()]
    .sort(([left], [right]) => left - right)
    .map(([roundNum, roundMatches], columnIndex) => ({
      roundNum,
      columnIndex,
      left: KNOCKOUT_BRACKET_LAYOUT.boardPaddingX + columnIndex * (cardWidth + columnGap),
      matches: sortMatches(roundMatches),
    }))

  const nodes = []
  const nodesByRound = new Map()

  for (const round of rounds) {
    const previousRound = rounds[round.columnIndex - 1]
    const previousNodes = previousRound ? nodesByRound.get(previousRound.roundNum) || [] : []
    const roundNodes = round.matches.map((match, matchOrder) => {
      const sourceNodes = sourceNodesFor({ id: getMatchId(match), match }, previousNodes)
      const center = sourceNodes.length
        ? sourceNodes.reduce((total, source) => total + source.center, 0) / sourceNodes.length
        : fallbackCenter(matchOrder, round.columnIndex, cardHeight, firstRoundGap)
      return {
        id: getMatchId(match),
        match,
        roundNum: round.roundNum,
        left: round.left,
        top: center - cardHeight / 2,
        center,
      }
    })

    nodes.push(...roundNodes)
    nodesByRound.set(round.roundNum, roundNodes)
  }

  const finalNode = [...nodes].reverse().find((node) => !getNextMatchId(node.match)) || nodes[nodes.length - 1]
  if (thirdPlaceMatch && finalNode) {
    const top = finalNode.top + cardHeight + KNOCKOUT_BRACKET_LAYOUT.thirdPlaceGap
    nodes.push({
      id: getMatchId(thirdPlaceMatch),
      match: thirdPlaceMatch,
      roundNum: finalNode.roundNum,
      left: finalNode.left,
      top,
      center: top + cardHeight / 2,
    })
  }

  const segments = []
  for (const round of rounds.slice(1)) {
    const previousRound = rounds[round.columnIndex - 1]
    const previousNodes = nodesByRound.get(previousRound.roundNum) || []
    const currentNodes = nodesByRound.get(round.roundNum) || []
    for (const target of currentNodes) {
      addConnectorSegments(target, sourceNodesFor(target, previousNodes), segments, cardWidth, columnGap)
    }
  }

  const maxRight = Math.max(0, ...nodes.map((node) => node.left + cardWidth))
  const maxBottom = Math.max(
    KNOCKOUT_BRACKET_LAYOUT.firstMatchTop + cardHeight,
    ...nodes.map((node) => node.top + cardHeight),
  )

  return {
    width: maxRight + KNOCKOUT_BRACKET_LAYOUT.boardPaddingX,
    height: maxBottom + 32,
    cardHeight,
    cardWidth,
    rounds,
    nodes,
    segments,
  }
}

/**
 * 获取淘汰赛卡片中选手的显示名称：
 * - 若该侧有选手 ID，从 playerMap 中查找，未找到兜底为 '待定'；
 * - 若该侧无选手 ID（为空）：
 *   - 属于首轮比赛（roundNum === 1）且对手存在，或是已结算单侧轮空晋级场次，返回 '轮空位'；
 *   - 属于后续轮次（需等待上一轮打完才能决定胜者）或双方均未决出，返回 '待定'。
 */
export function getKnockoutParticipantName({ match, side, playerMap } = {}) {
  const leftId = match?.leftPlayerId ?? match?.left_player_id ?? ''
  const rightId = match?.rightPlayerId ?? match?.right_player_id ?? ''
  const targetId = side === 'left' ? leftId : rightId
  const opponentId = side === 'left' ? rightId : leftId

  if (targetId) {
    if (typeof playerMap?.get === 'function') {
      return playerMap.get(targetId) || '待定'
    }
    return '待定'
  }

  const roundNum = Number(match?.roundNum ?? match?.round_num ?? 1)
  const isSettledBye = Number(match?.status ?? 0) === 2 && (!!leftId !== !!rightId)
  if ((roundNum === 1 || isSettledBye) && !!opponentId) {
    return '轮空位'
  }

  return '待定'
}
