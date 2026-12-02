/**
 * P7 样张：签表、分组、团体对阵、团体名单。
 *
 * 仅在 demo 构建（VITE_USE_MOCK=true）下启用；列表数据、开赛/结算、名单保存
 * 都只改内存，不请求接口。
 */
import { MOCK_ENABLED } from '@/utils/demo'

const PLAYERS = [
  { id: 'p1', name: '张伟', seedRank: 1 },
  { id: 'p2', name: '李四', seedRank: 2 },
  { id: 'p3', name: '王强', seedRank: 3 },
  { id: 'p4', name: '赵敏', seedRank: 4 },
  { id: 'p5', name: '陈晨', seedRank: 5 },
  { id: 'p6', name: '林一', seedRank: 6 },
  { id: 'p7', name: '孙悦', seedRank: 7 },
  { id: 'p8', name: '周琳', seedRank: 8 },
]

function clone(value) {
  return JSON.parse(JSON.stringify(value))
}

function match(id, roundNum, matchIndex, left, right, options = {}) {
  const scoreParts = String(options.scoreDisplay || '').split('-')
  return {
    id,
    roundNum,
    matchIndex,
    stageType: 1,
    matchRole: options.matchRole || 0,
    leftPlayerId: left,
    rightPlayerId: right,
    scoreDisplay: options.scoreDisplay || '',
    winnerId: options.winnerId || '',
    status: options.status == null ? 0 : options.status,
    retiredSide: '',
    leftGameWins: options.leftGameWins == null ? Number(scoreParts[0] || 0) : options.leftGameWins,
    rightGameWins: options.rightGameWins == null ? Number(scoreParts[1] || 0) : options.rightGameWins,
  }
}

const BRACKET_MATCHES = [
  match('bm1', 1, 1, 'p1', 'p8', { status: 2, winnerId: 'p1', scoreDisplay: '2-0' }),
  match('bm2', 1, 2, 'p4', 'p5', { status: 2, winnerId: 'p5', scoreDisplay: '1-2' }),
  match('bm3', 1, 3, 'p3', 'p6', { status: 2, winnerId: 'p3', scoreDisplay: '2-0' }),
  match('bm4', 1, 4, 'p2', 'p7', { status: 2, winnerId: 'p2', scoreDisplay: '2-1' }),
  match('bm5', 2, 1, 'p1', 'p5', { status: 2, winnerId: 'p1', scoreDisplay: '2-1' }),
  match('bm6', 2, 2, 'p3', 'p2', { status: 2, winnerId: 'p3', scoreDisplay: '2-0' }),
  match('bm7', 3, 1, 'p1', 'p3', { status: 2, winnerId: 'p1', scoreDisplay: '2-0' }),
  match('bm8', 2, 3, 'p5', 'p2', { status: 0, matchRole: 1 }),
]

const BRACKET_PENDING = [
  match('bp1', 1, 1, 'p1', 'p8'),
  match('bp2', 1, 2, 'p4', 'p5'),
  match('bp3', 1, 3, 'p3', 'p6'),
  match('bp4', 1, 4, 'p2', 'p7'),
  match('bp5', 2, 1, '', ''),
  match('bp6', 2, 2, '', ''),
  match('bp7', 3, 1, '', ''),
]

const GROUPS_DIVISIONS = [
  { divisionId: 'mock-gd1', name: '男子单打', tournamentType: 1, playerCount: 8 },
  { divisionId: 'mock-gd2', name: '女子单打', tournamentType: 2, playerCount: 6 },
]

function groupPlayers(ids) {
  return ids.map((id) => PLAYERS.find((player) => player.id === id)).filter(Boolean)
}

const GROUP_MATCHES = {
  1: [
    match('gm1', 1, 1, 'p1', 'p4', { status: 2, winnerId: 'p1', scoreDisplay: '2-0' }),
    match('gm2', 1, 2, 'p2', 'p3', { status: 2, winnerId: 'p3', scoreDisplay: '0-2' }),
    match('gm3', 2, 1, 'p1', 'p3', { status: 1, scoreDisplay: '1-0' }),
    match('gm4', 2, 2, 'p4', 'p2', { status: 0 }),
    match('gm5', 3, 1, 'p1', 'p2', { status: 0 }),
    match('gm6', 3, 2, 'p4', 'p3', { status: 0 }),
  ],
  2: [
    match('gn1', 1, 1, 'p5', 'p8', { status: 2, winnerId: 'p5', scoreDisplay: '2-0' }),
    match('gn2', 1, 2, 'p6', 'p7', { status: 2, winnerId: 'p6', scoreDisplay: '2-1' }),
    match('gn3', 2, 1, 'p5', 'p6', { status: 0 }),
    match('gn4', 2, 2, 'p8', 'p7', { status: 0 }),
    match('gn5', 3, 1, 'p5', 'p7', { status: 0 }),
    match('gn6', 3, 2, 'p8', 'p6', { status: 0 }),
  ],
}

function standingsRows(ids, options = {}) {
  const rows = ids.map((id, index) => {
    const player = PLAYERS.find((item) => item.id === id)
    return {
      playerId: id,
      playerName: player?.name || '',
      seedRank: player?.seedRank || null,
      rank: index + 1,
      displayRankText: String(index + 1),
      qualified: index < (options.qualifiers || 2),
      tieUnresolved: false,
      manualQualified: false,
      matchWins: Math.max(0, 3 - index),
      matchLosses: Math.min(3, index),
      matchWinRate: (3 - index) / 3,
      matchPoints: 0,
      teamItemWins: 0,
      teamItemLosses: 0,
      teamItemNetWins: 0,
      teamItemWinRate: '0.0000',
      gameWins: Math.max(0, 5 - index),
      gameLosses: index,
      netGames: Math.max(0, 6 - index * 2),
      pointsFor: 100 - index * 10,
      pointsAgainst: 70 + index * 5,
      netPoints: 30 - index * 10,
      gameWinRate: '1.0000',
      pointWinRate: '1.0000',
    }
  })
  return rows
}

const GROUP_STANDINGS = {
  1: standingsRows(['p1', 'p3', 'p2', 'p4'], { qualifiers: 2 }),
  2: standingsRows(['p5', 'p6', 'p7', 'p8'], { qualifiers: 2 }),
}

const ROUND_ROBIN_PLAYERS = ['p1', 'p2', 'p3', 'p4', 'p5', 'p6']
const ROUND_ROBIN_STANDINGS = standingsRows(ROUND_ROBIN_PLAYERS, { qualifiers: 0 })

const TEAM_A_MEMBERS = [
  { id: 'tm-a1', name: '张伟', captain: true },
  { id: 'tm-a2', name: '王强', captain: false },
  { id: 'tm-a3', name: '陈晨', captain: false },
  { id: 'tm-a4', name: '孙悦', captain: false },
  { id: 'tm-a5', name: '周琳', captain: false },
  { id: 'tm-a6', name: '吴倩', captain: false },
]

const TEAM_B_MEMBERS = [
  { id: 'tm-b1', name: '李四', captain: true },
  { id: 'tm-b2', name: '赵敏', captain: false },
  { id: 'tm-b3', name: '林一', captain: false },
  { id: 'tm-b4', name: '何佳', captain: false },
  { id: 'tm-b5', name: '徐乐', captain: false },
  { id: 'tm-b6', name: '马可', captain: false },
]

function members(ids, team) {
  const source = team === 'left' ? TEAM_A_MEMBERS : TEAM_B_MEMBERS
  return ids.map((id) => source.find((member) => member.id === id)).filter(Boolean)
}

function teamMatchItems() {
  return [
    {
      id: 'ti1', displayOrder: 1, itemCode: 'MS', itemName: '男子单打', playerCount: 1,
      leftMembers: members(['tm-a1'], 'left'), rightMembers: members(['tm-b1'], 'right'),
      status: 2, childMatchId: 'mock-child-1', winnerSide: 'left', childScoreDisplay: '2-0',
      childLeftGameWins: 2, childRightGameWins: 0,
    },
    {
      id: 'ti2', displayOrder: 2, itemCode: 'WS', itemName: '女子单打', playerCount: 1,
      leftMembers: members(['tm-a3'], 'left'), rightMembers: members(['tm-b2'], 'right'),
      status: 2, childMatchId: 'mock-child-2', winnerSide: 'left', childScoreDisplay: '2-1',
      childLeftGameWins: 2, childRightGameWins: 1,
    },
    {
      id: 'ti3', displayOrder: 3, itemCode: 'MD', itemName: '男子双打', playerCount: 2,
      leftMembers: members(['tm-a1', 'tm-a2'], 'left'), rightMembers: members(['tm-b1', 'tm-b2'], 'right'),
      status: 2, childMatchId: 'mock-child-3', winnerSide: 'left', childScoreDisplay: '2-0',
      childLeftGameWins: 2, childRightGameWins: 0,
    },
    {
      id: 'ti4', displayOrder: 4, itemCode: 'WD', itemName: '女子双打', playerCount: 2,
      leftMembers: members(['tm-a3', 'tm-a4'], 'left'), rightMembers: members(['tm-b3', 'tm-b4'], 'right'),
      status: 0, childMatchId: '', winnerSide: '', childScoreDisplay: '',
    },
    {
      id: 'ti5', displayOrder: 5, itemCode: 'XD', itemName: '混合双打', playerCount: 2,
      leftMembers: members(['tm-a2', 'tm-a5'], 'left'), rightMembers: members(['tm-b5', 'tm-b6'], 'right'),
      status: 0, childMatchId: '', winnerSide: '', childScoreDisplay: '',
    },
  ]
}

function teamMatchData(options = {}) {
  const relay = options.relay === true
  const items = relay ? relayItems() : teamMatchItems()
  return {
    matchId: relay ? 'mock-rm1' : 'mock-tm1',
    tournamentId: relay ? 'mock-rt1' : 'mock-tt1',
    teamMatchTemplate: relay ? 2 : 1,
    relayMemberCount: relay ? 6 : 0,
    matchStatus: 0,
    stageType: 1,
    tournamentType: 1,
    scoreDisplay: '',
    winnerSide: '',
    leftTeam: { id: 'team-a', name: '计算机学院', members: clone(TEAM_A_MEMBERS) },
    rightTeam: { id: 'team-b', name: '软件学院', members: clone(TEAM_B_MEMBERS) },
    items,
  }
}

function relayItems() {
  return Array.from({ length: 6 }, (_, index) => ({
    id: 'ri' + (index + 1),
    displayOrder: index + 1,
    itemCode: 'R' + (index + 1),
    itemName: '第 ' + (index + 1) + ' 段',
    playerCount: 2,
    leftMembers: members([
      TEAM_A_MEMBERS[index].id,
      TEAM_A_MEMBERS[(index + 1) % 6].id,
    ], 'left'),
    rightMembers: members([
      TEAM_B_MEMBERS[index].id,
      TEAM_B_MEMBERS[(index + 1) % 6].id,
    ], 'right'),
    status: 0,
    childMatchId: '',
    winnerSide: '',
    childScoreDisplay: '',
  }))
}

const store = {
  teamMatch: teamMatchData(),
  relayMatch: teamMatchData({ relay: true }),
  savedTeam: false,
}

function cloneLineup(data) {
  return clone(data)
}

export function seedMockBracket(state, options = {}) {
  if (!MOCK_ENABLED || !state) return false
  const pending = options.divisionId === 'mock-pd2'
  state.tournamentId = 'mock-p1'
  state.divisionId = pending ? 'mock-pd2' : 'mock-pd1'
  state.divisions = [
    { divisionId: 'mock-pd1', name: '男子单打', tournamentType: 0, playerCount: 8 },
    { divisionId: 'mock-pd2', name: '女子单打', tournamentType: 0, playerCount: 8 },
  ]
  state.info = {
    id: 'mock-p1',
    name: '2026 秋季院系羽毛球赛',
    location: '体育馆 1 号场',
    status: 1,
    archived: false,
    sportType: 0,
    participantType: 0,
    teamMatchTemplate: 0,
    tournamentType: 0,
    knockoutRounds: 3,
    bestOf: 3,
    gamesToWin: 2,
    pointsToWin: 21,
    decidingPointsToWin: 21,
    enableDeuce: true,
    capPoint: 30,
    thirdPlaceEnabled: true,
    roundRuleEnabled: false,
    roundRules: [],
    refereeGranted: true,
    canOperateMatches: true,
    canManageKnockout: true,
    refereeRole: 'ADMIN',
  }
  state.players = clone(PLAYERS)
  state.matches = clone(pending ? BRACKET_PENDING : BRACKET_MATCHES)
  state.loading = false
  state.error = ''
  return true
}

function groupInfo(roundRobin) {
  return {
    id: 'mock-g1',
    name: roundRobin ? '2026 院系羽毛球循环赛' : '2026 秋季院系羽毛球赛',
    location: '体育馆 1 号场',
    status: 1,
    archived: false,
    sportType: 0,
    participantType: 0,
    teamMatchTemplate: 0,
    tournamentType: roundRobin ? 2 : 1,
    groupSize: roundRobin ? 6 : 4,
    knockoutSlots: roundRobin ? 0 : 4,
    knockoutRounds: roundRobin ? 0 : 2,
    qualifiersPerGroup: roundRobin ? 0 : 2,
    currentStage: roundRobin ? 0 : 1,
    knockoutGenerated: false,
    bestOf: 3,
    gamesToWin: 2,
    pointsToWin: 21,
    decidingPointsToWin: 21,
    enableDeuce: true,
    capPoint: 30,
    thirdPlaceEnabled: false,
    roundRuleEnabled: false,
    roundRules: [],
    roundRobinRounds: roundRobin ? 2 : 1,
    refereeGranted: true,
    canOperateMatches: true,
    canManageKnockout: true,
    refereeRole: 'ADMIN',
  }
}

function groupSet(roundRobin) {
  if (roundRobin) {
    return [
      {
        groupNo: 1,
        players: groupPlayers(ROUND_ROBIN_PLAYERS),
        matches: clone(GROUP_MATCHES[1]),
      },
    ]
  }
  return [
    { groupNo: 1, players: groupPlayers(['p1', 'p2', 'p3', 'p4']), matches: clone(GROUP_MATCHES[1]) },
    { groupNo: 2, players: groupPlayers(['p5', 'p6', 'p7', 'p8']), matches: clone(GROUP_MATCHES[2]) },
  ]
}

function groupStandings(roundRobin) {
  return {
    id: 'mock-g1',
    knockoutSlots: roundRobin ? 0 : 4,
    qualifiersPerGroup: roundRobin ? 0 : 2,
    allGroupMatchesFinished: true,
    hasUnresolvedTie: false,
    groups: roundRobin
      ? [{ groupNo: 1, standings: clone(ROUND_ROBIN_STANDINGS) }]
      : [
        { groupNo: 1, standings: clone(GROUP_STANDINGS[1]) },
        { groupNo: 2, standings: clone(GROUP_STANDINGS[2]) },
      ],
  }
}

export function seedMockGroups(state, options = {}) {
  if (!MOCK_ENABLED || !state) return false
  const roundRobin = options.divisionId === 'mock-gd2'
  state.tournamentId = 'mock-g1'
  state.divisionId = roundRobin ? 'mock-gd2' : 'mock-gd1'
  state.divisions = clone(GROUPS_DIVISIONS)
  state.info = groupInfo(roundRobin)
  state.groups = groupSet(roundRobin)
  state.standings = groupStandings(roundRobin)
  state.rankingConfig = {
    template: 'BADMINTON_COMMON_1',
    priorities: [],
    locked: false,
    canUpdate: true,
  }
  state.knockoutPlayers = clone(PLAYERS)
  state.knockoutMatches = []
  state.knockoutPreview = {
    knockoutSlots: roundRobin ? 0 : 4,
    qualifiersPerGroup: roundRobin ? 0 : 2,
    allGroupMatchesFinished: true,
    hasUnresolvedTie: false,
    matches: [],
  }
  state.knockoutPreviewWorkingMatches = []
  state.knockoutPreviewMode = 'STANDARD_CROSS'
  state.qualificationSelections = {}
  state.pendingDecision = null
  state.pendingRankingChange = null
  state.loading = false
  state.error = ''
  return true
}

export function mockChangeGroupDivision(state, divisionId) {
  return seedMockGroups(state, { divisionId })
}

export function mockApplyRankingTemplate(state, template) {
  if (!template || template === 'CUSTOM') return { ok: false }
  state.rankingConfig = {
    ...state.rankingConfig,
    template,
  }
  state.pendingRankingChange = null
  return { ok: true }
}

export function mockPreviewKnockout(state) {
  state.knockoutPreview = {
    knockoutSlots: 4,
    qualifiersPerGroup: 2,
    allGroupMatchesFinished: true,
    hasUnresolvedTie: false,
    matches: [
      { slotIndex: 0, leftPlayer: { playerId: 'p1', playerName: '张伟' }, rightPlayer: { playerId: 'p4', playerName: '赵敏' } },
      { slotIndex: 1, leftPlayer: { playerId: 'p5', playerName: '陈晨' }, rightPlayer: { playerId: 'p8', playerName: '周琳' } },
    ],
  }
  state.knockoutPreviewWorkingMatches = clone(state.knockoutPreview.matches)
  state.knockoutPreviewMode = 'STANDARD_CROSS'
  return { ok: true }
}

export function mockGenerateKnockout(state) {
  state.info.knockoutGenerated = true
  state.knockoutMatches = clone(state.knockoutPreviewWorkingMatches)
  state.pendingDecision = null
  return { ok: true }
}

export function seedMockTeamMatch(state, options = {}) {
  if (!MOCK_ENABLED || !state) return false
  const relay = options.relay === true
  state.tournamentId = relay ? 'mock-rt1' : 'mock-tt1'
  state.matchId = relay ? 'mock-rm1' : 'mock-tm1'
  state.divisionId = 'mock-td1'
  state.detail = clone(relay ? store.relayMatch : store.teamMatch)
  state.loading = false
  state.loadedOnce = true
  state.error = ''
  state.pendingDecision = ''
  state.readOnly = false
  state.readOnlyReason = ''
  return true
}

export function mockStartTeamItem(state, item) {
  if (!item?.itemCode) return { ok: false }
  if (item.winnerSide) return { ok: true, mode: 'record' }
  item.childMatchId = item.childMatchId || 'mock-child-' + item.itemCode
  item.status = 1
  const target = state.matchId === 'mock-rm1' ? store.relayMatch : store.teamMatch
  const saved = (target.items || []).find((entry) => entry.itemCode === item.itemCode)
  if (saved) {
    saved.childMatchId = item.childMatchId
    saved.status = item.status
  }
  return { ok: true, mode: 'scoreboard' }
}

export function mockSettleTeamMatch(state) {
  if (!state?.detail) return { ok: false }
  state.detail.matchStatus = 2
  state.detail.winnerSide = 'left'
  state.detail.scoreDisplay = '3-0'
  state.detail.items = (state.detail.items || []).map((item) => (
    item.winnerSide ? item : { ...item, winnerSide: 'left', status: 2 }
  ))
  const target = state.matchId === 'mock-rm1' ? store.relayMatch : store.teamMatch
  target.matchStatus = 2
  target.winnerSide = 'left'
  target.scoreDisplay = '3-0'
  target.items = clone(state.detail.items)
  return { ok: true }
}

export function seedMockTeamLineup(state, options = {}) {
  if (!MOCK_ENABLED || !state) return false
  const relay = options.relay === true
  const data = clone(relay ? store.relayMatch : store.teamMatch)
  state.matchId = data.matchId
  state.tournamentId = data.tournamentId
  state.divisionId = 'mock-td1'
  state.lineup = {
    ...data,
    items: data.items.map((item) => ({
      ...item,
      leftMemberIds: (item.leftMembers || []).map((member) => member.id),
      rightMemberIds: (item.rightMembers || []).map((member) => member.id),
    })),
  }
  if (relay) {
    state.relayOrders = {
      left: state.lineup.items.map((item) => item.leftMemberIds[0] || ''),
      right: state.lineup.items.map((item) => item.rightMemberIds[0] || ''),
    }
  }
  state.loading = false
  state.error = ''
  state.readOnly = false
  state.readOnlyReason = ''
  state.pendingDecision = ''
  state.step = 'main'
  return true
}

export function mockSaveTeamLineup(state) {
  if (!state?.lineup) return { ok: false }
  const target = state.isRelayTemplate ? store.relayMatch : store.teamMatch
  const byId = new Map([
    ...TEAM_A_MEMBERS.map((member) => [member.id, member]),
    ...TEAM_B_MEMBERS.map((member) => [member.id, member]),
  ])
  let source = state.sortedItems || []
  if (state.isRelayTemplate) {
    const count = Number(state.relayMemberCount || 0)
    const left = state.relayOrders?.left || []
    const right = state.relayOrders?.right || []
    source = Array.from({ length: count }, (_, index) => ({
      displayOrder: index + 1,
      itemCode: 'R' + (index + 1),
      itemName: '第 ' + (index + 1) + ' 段',
      playerCount: 2,
      leftMemberIds: [left[index], left[(index + 1) % count]].filter(Boolean),
      rightMemberIds: [right[index], right[(index + 1) % count]].filter(Boolean),
      status: 0,
      winnerSide: '',
    }))
  }
  target.items = source.map((item) => ({
    ...item,
    leftMembers: (item.leftMemberIds || []).map((id) => byId.get(id)).filter(Boolean),
    rightMembers: (item.rightMemberIds || []).map((id) => byId.get(id)).filter(Boolean),
  }))
  state.lineup.items = clone(target.items)
  store.savedTeam = true
  return { ok: true }
}

export function resetMockP7Store() {
  store.teamMatch = teamMatchData()
  store.relayMatch = teamMatchData({ relay: true })
  store.savedTeam = false
}
