/**
 * 队伍/选手名单页的纯展示与门槛判断。
 */

export function rosterNoun(participantType) {
  return Number(participantType) === 1 ? '队伍' : '选手'
}

export function rosterEmptyTitle(participantType) {
  return Number(participantType) === 1 ? '还没有队伍' : '还没有选手'
}

/** 个人赛改名门槛：可编辑、未开赛、赛事状态为未开始。 */
export function canRenameParticipant({ canEdit, started, tournamentStatus } = {}) {
  return !!canEdit && !started && Number(tournamentStatus || 0) === 0
}

export function teamMemberMeta(team = {}) {
  const count = Number(team.memberCount || (team.members?.length || 0))
  const parts = []
  if (count > 0) parts.push(`${count} 人`)
  if (team.captainName && team.captainName !== '-') parts.push(`队长 ${team.captainName}`)
  return parts.join(' · ')
}

export function memberTags(member = {}, volleyball = false) {
  const tags = []
  if (member.captain) tags.push('队长')
  if (volleyball && member.libero) tags.push('自由人')
  return tags
}

export function memberNumberText(member = {}, index = 0, volleyball = false) {
  const jersey = Number(member.jerseyNumber)
  if (volleyball && Number.isInteger(jersey) && jersey > 0) return `#${jersey}`
  const order = Number(index) + 1
  return order < 10 ? `0${order}` : String(order)
}
