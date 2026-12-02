/**
 * A4 战报表格导出：把四个战报页面的现有状态归一成“正式比赛记录表”文档模型。
 *
 * 只做字段选择、格式化和去重；不请求接口、不修改控制器状态、不生成任何缺失数据。
 * 空字段直接省略；同一字段只保留在最适合的位置。
 */
import { cnNumber, pad2, scoreText } from '@/utils/report-display'

const EMPTY = '—'

function clean(value) {
  if (value === null || value === undefined) return ''
  return typeof value === 'string' ? value.trim() : String(value).trim()
}

function infoRows(rows) {
  const seen = new Set()
  return rows
    .map(([label, value]) => ({ label: clean(label), value: clean(value) }))
    .filter((row) => row.label && row.value)
    .filter((row) => {
      const key = row.label + '|' + row.value
      if (seen.has(key)) return false
      seen.add(key)
      return true
    })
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

function sideLabel(side) {
  if (side === 'left') return '左方'
  if (side === 'right') return '右方'
  return EMPTY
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

function table(title, columns, rows) {
  if (!Array.isArray(rows) || !rows.length) return null
  return { title, columns, rows }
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

function volleyballFormatText(record = {}) {
  const bestOf = Number(record.bestOf || 0)
  const gamesToWin = Number(record.gamesToWin || (bestOf > 0 ? Math.ceil(bestOf / 2) : 0))
  const pointsToWin = Number(record.pointsToWin || 0)
  const decidingPoints = Number(record.decidingPointsToWin || 0)
  const parts = []
  if (bestOf > 0) parts.push(`${bestOf}局${gamesToWin || '—'}胜`)
  if (pointsToWin > 0) parts.push(`${pointsToWin}分`)
  if (decidingPoints > 0) parts.push(`决胜局${decidingPoints}分`)
  return parts.join(' · ')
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

  const gameTable = table(
    '逐局比分',
    [
      { label: '局次', width: 100, align: 'center' },
      { label: '左方', width: 320, align: 'center' },
      { label: '右方', width: 320, align: 'center' },
      { label: '胜方', width: 380, align: 'center' },
    ],
    games.map((game) => [
      `第${game.gameNo}局`,
      scoreText(game.leftScore),
      scoreText(game.rightScore),
      sideLabel(game.winnerSide),
    ]),
  )

  return {
    sport: '羽毛球',
    title: clean(input.tournamentName) || clean(record.tournamentName) || '羽毛球个人赛',
    subtitle: '羽毛球个人赛比赛记录表',
    info: infoRows([
      ['比赛阶段', input.stageText],
      ['比赛日期', input.matchDateText],
      ['比赛地点', input.tournamentInfo?.location],
      ['比赛赛制', individualRuleText(input.rule || record)],
    ]),
    result: {
      left: {
        name: leftName,
        sub: isDoubles ? memberText(record.left?.members, false) : '',
      },
      right: {
        name: rightName,
        sub: isDoubles ? memberText(record.right?.members, false) : '',
      },
      scoreLeft: scoreText(input.leftGameWins ?? record.leftGameWins),
      scoreRight: scoreText(input.rightGameWins ?? record.rightGameWins),
      scoreLabel: '总比分（局）',
      winnerSide: record.winnerSide || '',
    },
    tables: [gameTable].filter(Boolean),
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

  const itemTable = table(
    '项目比分',
    [
      { label: '序号', width: 70, align: 'center' },
      { label: '项目', width: 170, align: 'left' },
      { label: '左方出场', width: 300, align: 'left' },
      { label: '右方出场', width: 300, align: 'left' },
      { label: '小局比分', width: 220, align: 'center' },
      { label: '胜方', width: 60, align: 'center' },
    ],
    items.map((item) => [
      pad2(item.displayOrder),
      clean(item.itemName) || clean(item.itemCode) || EMPTY,
      memberText(item.leftMembers),
      memberText(item.rightMembers),
      clean(item.childScoreDisplay) || EMPTY,
      sideLabel(item.winnerSide),
    ]),
  )

  return {
    sport: '羽毛球',
    title: clean(input.tournamentName) || '羽毛球团体赛',
    subtitle: '羽毛球团体赛比赛记录表',
    info: infoRows([
      ['比赛阶段', input.stageText],
      ['比赛日期', input.matchDateText],
      ['比赛地点', input.tournamentInfo?.location],
      ['团体赛制', teamTemplateText(input.teamMatchTemplate, items.length)],
    ]),
    result: {
      left: { name: leftName, sub: '' },
      right: { name: rightName, sub: '' },
      scoreLeft: scoreText(input.leftTeamWins),
      scoreRight: scoreText(input.rightTeamWins),
      scoreLabel: '总比分（项）',
      winnerSide: record.winnerSide || '',
    },
    tables: [itemTable].filter(Boolean),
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

  const segmentTable = table(
    '分段比分',
    [
      { label: '赛段', width: 90, align: 'center' },
      { label: '目标分', width: 70, align: 'center' },
      { label: '累计比分', width: 120, align: 'center' },
      { label: '本段净得分', width: 120, align: 'center' },
      { label: '左方出场', width: 290, align: 'left' },
      { label: '右方出场', width: 290, align: 'left' },
      { label: '胜方', width: 140, align: 'center' },
    ],
    segments.map((segment) => {
      const score = segment.score
      const delta = segment.delta
      return [
        `第${cnNumber(segment.order)}赛段`,
        scoreText(segment.target),
        score ? `${scoreText(score.leftScore)} : ${scoreText(score.rightScore)}` : EMPTY,
        delta ? `+${delta.left} / +${delta.right}` : EMPTY,
        memberText(segment.leftMembers),
        memberText(segment.rightMembers),
        sideLabel(segment.winnerSide),
      ]
    }),
  )

  return {
    sport: '羽毛球',
    title: clean(input.tournamentName) || '羽毛球接力追分赛',
    subtitle: '羽毛球接力追分赛比赛记录表',
    info: infoRows([
      ['比赛阶段', input.stageText],
      ['比赛日期', input.matchDateText],
      ['比赛地点', input.tournamentInfo?.location],
      ['比赛规则', relayRuleText(record)],
    ]),
    result: {
      left: { name: leftName, sub: '' },
      right: { name: rightName, sub: '' },
      scoreLeft: scoreText(input.leftTotalScore),
      scoreRight: scoreText(input.rightTotalScore),
      scoreLabel: '最终累计比分',
      winnerSide: record.winnerSide || input.matchRecord?.winnerSide || '',
    },
    tables: [segmentTable].filter(Boolean),
    signatures: signatureList([
      signature('A队队长', input.reportSignatures?.leftCaptain),
      signature('B队队长', input.reportSignatures?.rightCaptain),
      signature('裁判', input.reportSignatures?.referee),
    ]),
    meta: meta(input.matchDateText, leftName, rightName),
  }
}

/* ---------------- 排球 ---------------- */

function rotationText(grid) {
  const cells = Array.isArray(grid)
    ? [...grid].sort((left, right) => Number(left?.slotIndex || 0) - Number(right?.slotIndex || 0))
    : []
  const numbers = []
  for (let index = 0; index < 6; index += 1) {
    const cell = cells[index] || {}
    const primary = clean(cell.primaryJerseyNumber) || EMPTY
    const secondary = clean(cell.secondaryJerseyNumber)
    numbers.push(cell.slashed && secondary ? `${primary}/${secondary}` : primary)
  }
  return `${numbers.slice(0, 3).join(' ')} / ${numbers.slice(3).join(' ')}`
}

function rosterCell(member) {
  if (!member) return EMPTY
  const number = clean(member.jerseyNumber)
  const name = clean(member.name)
  const marks = []
  if (member.captain) marks.push('队长')
  if (member.libero) marks.push('自由人')
  const base = [number, name].filter(Boolean).join(' ')
  if (!base) return EMPTY
  return marks.length ? `${base}（${marks.join(' / ')}）` : base
}

function rosterRows(roster = {}) {
  const rows = []
  const append = (label, chunks) => {
    const list = Array.isArray(chunks) ? chunks : []
    if (!list.length) {
      rows.push([label, ...Array(6).fill(EMPTY)])
      return
    }
    list.forEach((chunk, index) => {
      const cells = Array.isArray(chunk) ? chunk.slice(0, 6) : []
      rows.push([
        index === 0 ? label : '',
        ...Array.from({ length: 6 }, (_, cellIndex) => rosterCell(cells[cellIndex])),
      ])
    })
  }
  append('A队', roster.leftRows)
  append('B队', roster.rightRows)
  return rows
}

function scoreWinnerSide(score) {
  const left = Number(score?.leftScore)
  const right = Number(score?.rightScore)
  if (!Number.isFinite(left) || !Number.isFinite(right) || left === right) return ''
  return left > right ? 'left' : 'right'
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

  const coinTossMap = {}
  coinTossBlocks.forEach((block) => {
    const gameNo = Number(block?.gameNo || 0)
    if (gameNo > 0 && clean(block?.text)) coinTossMap[gameNo] = clean(block.text)
  })

  const matchType = clean(header.matchTypeLabel)
    || [clean(record.divisionName), record.roundNum ? `第${record.roundNum}轮` : ''].filter(Boolean).join(' · ')
    || '排球比赛'

  const setTable = table(
    '局分',
    [
      { label: '局次', width: 100, align: 'center' },
      { label: '左方', width: 320, align: 'center' },
      { label: '右方', width: 320, align: 'center' },
      { label: '胜方', width: 380, align: 'center' },
    ],
    fixedScores.map((score, index) => {
      const gameNo = Number(score?.gameNo || index + 1)
      return [
        `第${gameNo}局`,
        scoreText(score?.leftScore),
        scoreText(score?.rightScore),
        sideLabel(scoreWinnerSide(score)),
      ]
    }),
  )

  const rosterTable = table(
    '上场名单',
    [
      { label: '队伍', width: 124, align: 'center' },
      ...Array.from({ length: 6 }, (_, index) => ({
        label: `球员${index + 1}`,
        width: 166,
        align: 'left',
      })),
    ],
    rosterRows(input.roster),
  )

  const detailTable = table(
    '局内记录',
    [
      { label: '局次', width: 90, align: 'center' },
      { label: '左方轮转', width: 330, align: 'center' },
      { label: '右方轮转', width: 330, align: 'center' },
      { label: '暂停 / 猜边', width: 370, align: 'left' },
    ],
    renderGames.map((game) => {
      const gameNo = Number(game?.gameNo || 0)
      const notes = [
        ...(Array.isArray(game?.timeoutLines) ? game.timeoutLines : []),
        coinTossMap[gameNo],
      ].filter(Boolean)
      return [
        clean(game?.title) || (gameNo ? `第${gameNo}局` : EMPTY),
        rotationText(game?.leftRotationGrid),
        rotationText(game?.rightRotationGrid),
        notes.length ? notes.join('\n') : EMPTY,
      ]
    }),
  )

  return {
    sport: '排球',
    title: stripDivisionSuffix(header.tournamentName, record.divisionName)
      || stripDivisionSuffix(input.tournamentInfo?.name, record.divisionName)
      || '排球比赛',
    subtitle: '排球比赛记录表',
    info: infoRows([
      ['比赛类型', matchType],
      ['比赛时间', header.matchTimeText],
      ['比赛地点', input.tournamentInfo?.location],
      ['比赛局制', volleyballFormatText(record)],
    ]),
    result: {
      left: { name: leftName, sub: '' },
      right: { name: rightName, sub: '' },
      scoreLeft: scoreText(header.leftGameWins),
      scoreRight: scoreText(header.rightGameWins),
      scoreLabel: '总比分（局）',
      winnerSide: record.winnerSide || '',
    },
    tables: [setTable, rosterTable, detailTable].filter(Boolean),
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
