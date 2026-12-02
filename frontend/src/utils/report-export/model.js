/**
 * A4 战报表格导出：把四个战报页面的现有状态归一成“正式比赛记录表”文档模型。
 *
 * 只做字段选择、格式化和去重；不请求接口、不修改控制器状态、不生成任何缺失数据。
 * 空字段直接省略；同一字段只保留在最适合的位置。
 */
import { cnNumber, scoreText } from '@/utils/report-display'
import { buildGameStartSideMap, isSideSwappedForGame } from '@/utils/volleyball-sides'

const EMPTY = '—'

function clean(value) {
  if (value === null || value === undefined) return ''
  return typeof value === 'string' ? value.trim() : String(value).trim()
}

function memberText(members, withNumber = true) {
  const list = Array.isArray(members) ? members.filter(Boolean) : []
  if (!list.length) return EMPTY
  const text = list
    .map((member) => {
      const number = clean(member.jerseyNumber)
      const name = clean(member.name)
      if (!number && !name) return ''
      return (withNumber && number ? number + ' ' : '') + name
    })
    .filter(Boolean)
    .join(' / ')
  return text || EMPTY
}

function memberNames(members) {
  return (Array.isArray(members) ? members : [])
    .map((member) => clean(member?.name))
    .filter(Boolean)
    .join(' / ')
}

function sideName(value, fallback) {
  return clean(value) || fallback
}

function stripDivisionSuffix(value, divisionName) {
  const full = clean(value)
  const division = clean(divisionName)
  if (!full || !division) return full
  const index = full.lastIndexOf(division)
  if (index <= 0) return full
  const trimmed = full.slice(0, index).replace(/[·・\-—\s]+$/, '').trim()
  return trimmed || full
}

function signature(role, image, name = '') {
  return {
    role: clean(role),
    name: clean(name) === clean(role) ? '' : clean(name),
    image: clean(image),
  }
}

function individualRuleText(rule = {}) {
  const bestOf = Number(rule.bestOf || 0)
  const gamesToWin = Number(rule.gamesToWin || (bestOf > 0 ? Math.ceil(bestOf / 2) : 0))
  const parts = []
  if (bestOf > 0) parts.push(`${bestOf}局${gamesToWin || '—'}胜`)
  if (Number(rule.pointsToWin || 0) > 0) parts.push(`${Number(rule.pointsToWin)}分`)
  if (rule.enableDeuce === false) parts.push('无追分')
  else if (Number(rule.capPoint || 0) > 0) parts.push(`${Number(rule.capPoint)}分封顶`)
  return parts.join(' · ')
}

function teamTemplateText(template, itemCount) {
  const value = Number(template || 0)
  if (value === 1) return '苏迪曼杯式 · 5 项团体赛'
  if (value === 2) return '人员流转追分赛'
  if (value === 3) return `自定义 · ${Number(itemCount || 0)} 项团体赛`
  return '团体赛'
}

function relayRuleText(record = {}) {
  const base = Number(record.relayBaseScore || 0)
  const target = Number(record.relayTargetScore || 0)
  const parts = ['接力追分赛']
  if (base > 0) parts.push(`每段目标 ${base} 分`)
  if (target > 0) parts.push(`总目标 ${target} 分`)
  return parts.join(' · ')
}

function resolveWinnerSide(value, leftScore, rightScore) {
  if (value === 'left' || value === 'right') return value
  const left = Number(leftScore)
  const right = Number(rightScore)
  if (Number.isFinite(left) && Number.isFinite(right) && left !== right) {
    return left > right ? 'left' : 'right'
  }
  return ''
}

function meta(dateText, leftName, rightName) {
  return {
    dateText: clean(dateText),
    leftName: clean(leftName),
    rightName: clean(rightName),
  }
}

function signatureList(entries) {
  return entries.filter(Boolean)
}

/* ---------------- 个人赛 ---------------- */

export function buildIndividualReportModel(input = {}) {
  const record = input.record || {}
  const leftName = sideName(record.left?.name, '左方选手')
  const rightName = sideName(record.right?.name, '右方选手')
  const isDoubles = Number(record.playerCountPerParticipant || 1) === 2
  const games = [...(input.gameScores || record.gameScores || [])]
    .filter((game) => Number(game?.gameNo || 0) > 0)
    .sort((left, right) => Number(left.gameNo) - Number(right.gameNo))

  const leftScore = input.leftGameWins ?? record.leftGameWins
  const rightScore = input.rightGameWins ?? record.rightGameWins
  const winnerSide = resolveWinnerSide(record.winnerSide, leftScore, rightScore)
  const leftSub = isDoubles ? memberNames(record.left?.members) : ''
  const rightSub = isDoubles ? memberNames(record.right?.members) : ''

  return {
    sport: '羽毛球',
    layout: 'badminton-v2',
    variant: 'individual',
    title: stripDivisionSuffix(input.tournamentName || record.tournamentName, record.divisionName)
      || '羽毛球个人赛',
    infoPairs: [
      { label: '比赛时间', value: clean(input.matchDateText) },
      { label: '比赛阶段', value: clean(input.stageText) },
      { label: '比赛赛制', value: individualRuleText(input.rule || record) },
    ].filter((pair) => pair.value),
    match: {
      leftText: leftName + (winnerSide === 'left' ? '（胜）' : ''),
      rightText: rightName + (winnerSide === 'right' ? '（胜）' : ''),
      leftSub,
      rightSub,
      leftScore: scoreText(leftScore),
      rightScore: scoreText(rightScore),
    },
    sets: games.map((game) => ({
      gameNo: Number(game.gameNo),
      leftScore: game.leftScore,
      rightScore: game.rightScore,
    })),
    detailKind: '',
    detailRows: [],
    signatures: signatureList([
      signature('左方选手', input.reportSignatures?.leftPlayer),
      signature('右方选手', input.reportSignatures?.rightPlayer),
      signature('裁判', input.reportSignatures?.referee),
    ]),
    meta: meta(input.matchDateText, leftName, rightName),
  }
}

/* ---------------- 团体赛 ---------------- */

export function buildTeamReportModel(input = {}) {
  const record = input.record || {}
  const leftName = sideName(record.leftTeam?.name, 'A队')
  const rightName = sideName(record.rightTeam?.name, 'B队')
  const items = Array.isArray(input.items) ? input.items : []

  const leftScore = input.leftTeamWins
  const rightScore = input.rightTeamWins
  const winnerSide = resolveWinnerSide(record.winnerSide, leftScore, rightScore)

  return {
    sport: '羽毛球',
    layout: 'badminton-v2',
    variant: 'team',
    title: stripDivisionSuffix(input.tournamentName, record.divisionName) || '羽毛球团体赛',
    infoPairs: [
      { label: '比赛时间', value: clean(input.matchDateText) },
      { label: '比赛阶段', value: clean(input.stageText) },
      { label: '团体赛制', value: teamTemplateText(input.teamMatchTemplate, items.length) },
    ].filter((pair) => pair.value),
    match: {
      leftText: `A队：${leftName}${winnerSide === 'left' ? '（胜）' : ''}`,
      rightText: `B队：${rightName}${winnerSide === 'right' ? '（胜）' : ''}`,
      leftSub: '',
      rightSub: '',
      leftScore: scoreText(leftScore),
      rightScore: scoreText(rightScore),
    },
    sets: [],
    detailKind: 'team',
    detailRows: items.map((item) => [
      clean(item.itemName) || clean(item.itemCode) || `第${item.displayOrder}项`,
      `A：${memberText(item.leftMembers)}`,
      `B：${memberText(item.rightMembers)}`,
      clean(item.childScoreDisplay) || EMPTY,
      item.winnerSide === 'left' ? 'A胜' : item.winnerSide === 'right' ? 'B胜' : '',
    ]),
    signatures: signatureList([
      signature('A队队长', input.reportSignatures?.leftCaptain),
      signature('B队队长', input.reportSignatures?.rightCaptain),
      signature('裁判', input.reportSignatures?.referee),
    ]),
    meta: meta(input.matchDateText, leftName, rightName),
  }
}

/* ---------------- 接力赛 ---------------- */

export function buildRelayReportModel(input = {}) {
  const record = input.record || {}
  const leftName = sideName(record.leftTeam?.name, 'A队')
  const rightName = sideName(record.rightTeam?.name, 'B队')
  const segments = Array.isArray(input.segments) ? input.segments : []

  const leftScore = input.leftTotalScore
  const rightScore = input.rightTotalScore
  const winnerSide = resolveWinnerSide(
    record.winnerSide || input.matchRecord?.winnerSide,
    leftScore,
    rightScore,
  )

  return {
    sport: '羽毛球',
    layout: 'badminton-v2',
    variant: 'relay',
    title: stripDivisionSuffix(input.tournamentName, record.divisionName) || '羽毛球接力追分赛',
    infoPairs: [
      { label: '比赛时间', value: clean(input.matchDateText) },
      { label: '比赛阶段', value: clean(input.stageText) },
      { label: '比赛规则', value: relayRuleText(record) },
    ].filter((pair) => pair.value),
    match: {
      leftText: `A队：${leftName}${winnerSide === 'left' ? '（胜）' : ''}`,
      rightText: `B队：${rightName}${winnerSide === 'right' ? '（胜）' : ''}`,
      leftSub: '',
      rightSub: '',
      leftScore: scoreText(leftScore),
      rightScore: scoreText(rightScore),
    },
    sets: [],
    detailKind: 'relay',
    detailRows: segments.map((segment) => {
      const score = segment.score
      const delta = segment.delta
      const target = Number(segment.target)
      return [
        `第${cnNumber(segment.order)}赛段`,
        `目标 ${target > 0 ? target : EMPTY}`,
        score ? `${scoreText(score.leftScore)}:${scoreText(score.rightScore)}` : EMPTY,
        delta ? `+${delta.left}/+${delta.right}` : EMPTY,
        `A：${memberText(segment.leftMembers)}`,
        `B：${memberText(segment.rightMembers)}`,
        segment.winnerSide === 'left' ? 'A胜' : segment.winnerSide === 'right' ? 'B胜' : '',
      ]
    }),
    signatures: signatureList([
      signature('A队队长', input.reportSignatures?.leftCaptain),
      signature('B队队长', input.reportSignatures?.rightCaptain),
      signature('裁判', input.reportSignatures?.referee),
    ]),
    meta: meta(input.matchDateText, leftName, rightName),
  }
}

/* ---------------- 排球 ---------------- */

function rotationCells(grid) {
  const cells = Array.isArray(grid)
    ? [...grid].sort((left, right) => Number(left?.slotIndex || 0) - Number(right?.slotIndex || 0))
    : []
  return Array.from({ length: 6 }, (_, index) => {
    const cell = cells[index] || {}
    const primary = clean(cell.primaryJerseyNumber)
    const secondary = clean(cell.secondaryJerseyNumber)
    const slashed = !!cell.slashed && !!secondary
    return { primary, secondary: slashed ? secondary : '', slashed }
  })
}

function rosterMembers(rows) {
  const list = []
  const seen = new Set()
  const append = (chunks) => {
    if (!Array.isArray(chunks)) return
    chunks.forEach((chunk) => {
      if (!Array.isArray(chunk)) return
      chunk.forEach((member) => {
        if (!member) return
        const number = clean(member.jerseyNumber)
        const name = clean(member.name)
        if (!number && !name) return
        const key = clean(member.id) || `${number}|${name}`
        if (seen.has(key)) return
        seen.add(key)
        list.push({ number, name })
      })
    })
  }
  append(rows)
  return list
}

function normalizeTimeoutLine(line, leftName, rightName) {
  let text = clean(line).replace(/\s+[AB]队发球\s*$/, '').trim()
  if (leftName && text.startsWith(leftName)) text = 'A队' + text.slice(leftName.length)
  else if (rightName && text.startsWith(rightName)) text = 'B队' + text.slice(rightName.length)
  return text.trim()
}

function serveTeamFromSide(side) {
  const value = clean(side).toLowerCase()
  if (value === 'left') return 'A'
  if (value === 'right') return 'B'
  return ''
}

function serveTeamFromText(text, leftName, rightName) {
  const matched = /([^，,：:]+?)发球/.exec(clean(text))
  if (!matched) return ''
  const team = matched[1].replace(/^猜边结果\s*/, '').trim()
  if (!team) return ''
  if (team === leftName || team === 'A队' || team === 'A') return 'A'
  if (team === rightName || team === 'B队' || team === 'B') return 'B'
  return ''
}

/**
 * 每局发球方：优先 lineupSnapshots.serveSide（left→A，right→B），
 * 没有快照时退到猜边文案里的“X发球”，只保留 A/B，不输出整句猜边。
 */
function buildServeSideMap(snapshots, blocks, leftName, rightName) {
  const map = new Map()
  ;(Array.isArray(blocks) ? blocks : []).forEach((block) => {
    const gameNo = Number(block?.gameNo || 0)
    const team = serveTeamFromText(block?.text, leftName, rightName)
    if (gameNo > 0 && team) map.set(gameNo, team)
  })
  ;(Array.isArray(snapshots) ? snapshots : []).forEach((snapshot) => {
    const gameNo = Number(snapshot?.gameNo || 0)
    const team = serveTeamFromSide(snapshot?.serveSide)
    if (gameNo > 0 && team) map.set(gameNo, team)
  })
  return map
}

export function buildVolleyballReportModel(input = {}) {
  const header = input.header || {}
  const record = input.record || {}
  const leftName = sideName(header.leftTeamName, 'A队')
  const rightName = sideName(header.rightTeamName, 'B队')
  const fixedScores = Array.isArray(input.fixedScores) ? input.fixedScores : []
  const renderGames = Array.isArray(input.renderGames) ? input.renderGames : []
  const coinTossBlocks = Array.isArray(input.coinTossBlocks) ? input.coinTossBlocks : []
  const signatures = input.signatures || {}
  const serveByGame = buildServeSideMap(
    input.lineupSnapshots,
    coinTossBlocks,
    leftName,
    rightName,
  )

  const matchType = clean(header.matchTypeLabel)
    || [clean(record.divisionName), record.roundNum ? `第${record.roundNum}轮` : ''].filter(Boolean).join(' · ')
    || '排球比赛'

  const sets = fixedScores
    .map((score, index) => ({
      gameNo: Number(score?.gameNo || index + 1),
      leftScore: score?.leftScore,
      rightScore: score?.rightScore,
    }))
    .filter((set) => set.gameNo > 0)
    .sort((left, right) => left.gameNo - right.gameNo)

  const startSideByGame = buildGameStartSideMap(record.events)

  const games = renderGames
    .map((game, index) => {
      const gameNo = Number(game?.gameNo || index + 1)
      const swapped = isSideSwappedForGame(startSideByGame, gameNo)
      const notes = []
      const serveTeam = serveByGame.get(gameNo)
      if (serveTeam) notes.push(`${serveTeam}发球`)
      ;(Array.isArray(game?.timeoutLines) ? game.timeoutLines : []).forEach((line) => {
        const text = normalizeTimeoutLine(line, leftName, rightName)
        if (text && !notes.includes(text)) notes.push(text)
      })
      return {
        gameNo,
        leftLabel: swapped ? 'B队' : 'A队',
        rightLabel: swapped ? 'A队' : 'B队',
        leftRotation: rotationCells(swapped ? game?.rightRotationGrid : game?.leftRotationGrid),
        rightRotation: rotationCells(swapped ? game?.leftRotationGrid : game?.rightRotationGrid),
        notes,
      }
    })
    .filter((game) => game.gameNo > 0)
    .sort((left, right) => left.gameNo - right.gameNo)

  return {
    sport: '排球',
    layout: 'volleyball-v2',
    title: stripDivisionSuffix(header.tournamentName, record.divisionName)
      || stripDivisionSuffix(input.tournamentInfo?.name, record.divisionName)
      || '排球比赛',
    infoPairs: [
      { label: '比赛时间', value: clean(header.matchTimeText) },
      { label: '比赛类型', value: matchType },
    ].filter((pair) => pair.value),
    match: {
      leftName,
      rightName,
      leftScore: scoreText(header.leftGameWins),
      rightScore: scoreText(header.rightGameWins),
      winnerSide: record.winnerSide || '',
    },
    sets,
    rosters: {
      left: { members: rosterMembers(input.roster?.leftRows) },
      right: { members: rosterMembers(input.roster?.rightRows) },
    },
    games,
    signatures: signatureList([
      signature(signatures.aCaptainLabel || 'A队队长', input.signatureImages?.leftCaptain),
      signature(signatures.bCaptainLabel || 'B队队长', input.signatureImages?.rightCaptain),
      signature(
        signatures.chiefRefereeLabel || '主裁',
        input.signatureImages?.chiefReferee,
        signatures.chiefRefereeName,
      ),
      signature(
        signatures.assistantRefereeLabel || '副裁',
        input.signatureImages?.assistantReferee,
        signatures.assistantRefereeName,
      ),
    ]),
    meta: meta(header.matchTimeText, leftName, rightName),
  }
}
