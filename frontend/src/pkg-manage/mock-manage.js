/**
 * P6 队伍/选手样张。
 *
 * 只在 demo 构建（VITE_USE_MOCK=true）下启用。所有页面从同一份内存名单读取，
 * 编辑页保存后返回列表页能看到变化；不请求接口。
 */
import { MOCK_ENABLED } from '@/utils/demo'
import {
  validateMemberEdit,
  validateNewMember,
  validateTeamFinalState,
} from './utils/team-edit'

function member(id, name, jerseyNumber, extra = {}) {
  return { id, name, jerseyNumber, captain: false, libero: false, ...extra }
}

const TEAM_SEED = [
  {
    id: 'mock-team-1',
    name: '计算机学院',
    seedRank: 1,
    members: [
      member('mock-m-1', '张伟', 1, { captain: true }),
      member('mock-m-2', '王强', 3),
      member('mock-m-3', '陈晨', 5, { libero: true }),
      member('mock-m-4', '孙悦', 7),
      member('mock-m-5', '周琳', 9),
      member('mock-m-6', '吴倩', 11),
    ],
  },
  {
    id: 'mock-team-2',
    name: '软件学院',
    seedRank: 2,
    members: [
      member('mock-m-11', '李四', 2, { captain: true }),
      member('mock-m-12', '赵敏', 4),
      member('mock-m-13', '林一', 6, { libero: true }),
      member('mock-m-14', '何佳', 8),
      member('mock-m-15', '徐乐', 10),
      member('mock-m-16', '马可', 12),
    ],
  },
  {
    id: 'mock-team-3',
    name: '外国语学院',
    seedRank: null,
    members: [
      member('mock-m-21', '周宁', 1, { captain: true }),
      member('mock-m-22', '沈括', 3),
      member('mock-m-23', '叶青', 5),
      member('mock-m-24', '方舟', 7, { libero: true }),
      member('mock-m-25', '白露', 9),
      member('mock-m-26', '顾言', 11),
    ],
  },
  {
    id: 'mock-team-4',
    name: '数学学院',
    seedRank: null,
    members: [
      member('mock-m-31', '许川', 2, { captain: true }),
      member('mock-m-32', '唐棠', 4),
      member('mock-m-33', '罗宇', 6, { libero: true }),
      member('mock-m-34', '秦岭', 8),
      member('mock-m-35', '夏禾', 10),
      member('mock-m-36', '程野', 12),
    ],
  },
]

const PLAYER_SEED = [
  { id: 'mock-player-1', name: '张伟', seedRank: 1 },
  { id: 'mock-player-2', name: '李四', seedRank: 2 },
  { id: 'mock-player-3', name: '王强', seedRank: null },
  { id: 'mock-player-4', name: '赵敏', seedRank: null },
  { id: 'mock-player-5', name: '陈晨', seedRank: null },
  { id: 'mock-player-6', name: '林一', seedRank: null },
]

const store = {
  teams: TEAM_SEED.map(cloneTeam),
  players: PLAYER_SEED.map((player) => ({ ...player })),
}

/** 仅测试使用：恢复到初始样张名单。 */
export function resetMockManageStore() {
  store.teams = TEAM_SEED.map(cloneTeam)
  store.players = PLAYER_SEED.map((player) => ({ ...player }))
}

function cloneTeam(team) {
  return {
    ...team,
    members: (team.members || []).map((item) => ({ ...item })),
  }
}

function clonePlayer(player) {
  return {
    ...player,
    memberCount: 0,
    captainName: '-',
    members: [],
  }
}

function findTeam(participantId) {
  return store.teams.find((team) => team.id === participantId) || null
}

function playerRoster() {
  return store.players.map(clonePlayer)
}

function teamRoster() {
  return store.teams.map((team) => {
    const copy = cloneTeam(team)
    return {
      ...copy,
      memberCount: copy.members.length,
      captainName: copy.members.find((item) => item.captain)?.name || '-',
    }
  })
}

function finish(state) {
  state.loading = false
  state.error = ''
  return { ok: true }
}

export function seedMockTeams(state, options = {}) {
  if (!MOCK_ENABLED || !state) return false
  const individual = options.individual === true
  state.tournamentId = individual ? 'mock-1' : 'mock-2'
  state.tournamentName = individual ? '2026 秋季院系羽毛球赛' : '2026 院系排球联赛 · 女子组'
  state.sportType = individual ? 0 : 1
  state.participantType = individual ? 0 : 1
  state.teamMatchTemplate = 0
  state.canEdit = true
  state.tournamentStatus = 0
  state.started = false
  state.teams = individual ? playerRoster() : teamRoster()
  finish(state)
  return true
}

export function seedMockTeamMembers(state, participantId) {
  if (!MOCK_ENABLED || !state) return false
  const team = findTeam(participantId) || store.teams[0]
  state.tournamentId = 'mock-2'
  state.participantId = team.id
  state.teamName = team.name
  state.team = {
    ...cloneTeam(team),
    memberCount: team.members.length,
    captainName: team.members.find((item) => item.captain)?.name || '-',
  }
  finish(state)
  return true
}

export function seedMockTeamEdit(state, participantId) {
  if (!MOCK_ENABLED || !state) return false
  const team = findTeam(participantId) || store.teams[0]
  state.tournamentId = 'mock-2'
  state.participantId = team.id
  state.volleyball = true
  state.teamNameInput = team.name
  state.members = cloneTeam(team).members
  state.memberDraft.memberId = ''
  state.newMember.name = ''
  state.newMember.jerseyNumber = ''
  state.newMember.libero = false
  state.saving = false
  state.pendingDecision = null
  finish(state)
  return true
}

export function mockRenameParticipant(state, player, name) {
  const value = String(name || '').trim()
  if (!value) return { ok: false, error: '选手姓名不能为空' }
  const target = store.players.find((item) => item.id === player?.id)
  if (!target) return { ok: false, error: '未找到对应选手' }
  target.name = value
  if (player) player.name = value
  return { ok: true }
}

export function mockSaveTeamName(state, name) {
  const value = String(name || '').trim()
  if (!value) return { ok: false, error: '队名不能为空' }
  const team = findTeam(state.participantId)
  if (!team) return { ok: false, error: '未找到对应队伍' }
  team.name = value
  state.teamNameInput = value
  return { ok: true }
}

export function mockAddMember(state, draft) {
  const error = validateNewMember(draft, true)
  if (error) return { ok: false, error }
  const added = {
    id: `mock-m-${Date.now()}`,
    name: String(draft.name || '').trim(),
    jerseyNumber: Number(draft.jerseyNumber),
    captain: !!draft.captain,
    libero: !!draft.libero,
  }
  const finalStateError = validateTeamFinalState([...state.members, added], true)
  if (finalStateError) return { ok: false, error: finalStateError }
  state.members.push(added)
  const team = findTeam(state.participantId)
  if (team) team.members = state.members.map((item) => ({ ...item }))
  return { ok: true }
}

export function mockSaveMemberEdit(state, draft) {
  const error = validateMemberEdit(draft, true)
  if (error) return { ok: false, error }
  const target = state.members.find((item) => item.id === draft?.memberId)
  if (!target) return { ok: false, error: '未找到对应队员' }
  const simulated = state.members.map((item) => (
    item.id === draft.memberId
      ? { ...item, name: String(draft.name || '').trim(), jerseyNumber: Number(draft.jerseyNumber) }
      : item
  ))
  const finalStateError = validateTeamFinalState(simulated, true)
  if (finalStateError) return { ok: false, error: finalStateError }
  state.members = simulated
  const team = findTeam(state.participantId)
  if (team) team.members = state.members.map((item) => ({ ...item }))
  return { ok: true }
}

export function mockSetCaptain(state, target) {
  if (!target?.id) return { ok: false, error: '' }
  const simulated = state.members.map((item) => ({
    ...item,
    captain: item.id === target.id,
  }))
  const error = validateTeamFinalState(simulated, true)
  if (error) return { ok: false, error }
  state.members = simulated
  const team = findTeam(state.participantId)
  if (team) team.members = simulated.map((item) => ({ ...item }))
  return { ok: true }
}

export function mockRemoveMember(state, memberId) {
  if (!memberId) return { ok: false, error: '' }
  const remaining = state.members.filter((item) => item.id !== memberId)
  const error = validateTeamFinalState(remaining, true)
  if (error) return { ok: false, error }
  state.members = remaining
  const team = findTeam(state.participantId)
  if (team) team.members = remaining.map((item) => ({ ...item }))
  return { ok: true }
}
