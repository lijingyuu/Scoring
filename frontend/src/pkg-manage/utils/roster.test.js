import { describe, expect, it } from 'vitest'
import {
  canRenameParticipant,
  memberNumberText,
  memberTags,
  rosterEmptyTitle,
  rosterNoun,
  teamMemberMeta,
} from './roster'

describe('roster display', () => {
  it('区分队伍与选手', () => {
    expect(rosterNoun(1)).toBe('队伍')
    expect(rosterNoun(0)).toBe('选手')
    expect(rosterEmptyTitle(1)).toBe('还没有队伍')
    expect(rosterEmptyTitle(0)).toBe('还没有选手')
  })

  it('个人赛改名仅限未开赛且可编辑', () => {
    expect(canRenameParticipant({ canEdit: true, started: false, tournamentStatus: 0 })).toBe(true)
    expect(canRenameParticipant({ canEdit: true, started: true, tournamentStatus: 0 })).toBe(false)
    expect(canRenameParticipant({ canEdit: true, started: false, tournamentStatus: 1 })).toBe(false)
    expect(canRenameParticipant({ canEdit: false, started: false, tournamentStatus: 0 })).toBe(false)
  })

  it('队伍摘要只展示已有字段', () => {
    expect(teamMemberMeta({ memberCount: 6, captainName: '张伟' })).toBe('6 人 · 队长 张伟')
    expect(teamMemberMeta({ members: [{}, {}], captainName: '-' })).toBe('2 人')
    expect(teamMemberMeta({})).toBe('')
  })

  it('成员标签与号码', () => {
    expect(memberTags({ captain: true, libero: true }, true)).toEqual(['队长', '自由人'])
    expect(memberTags({ captain: false, libero: true }, false)).toEqual([])
    expect(memberNumberText({ jerseyNumber: 7 }, 0, true)).toBe('#7')
    expect(memberNumberText({}, 0, true)).toBe('01')
    expect(memberNumberText({}, 9, false)).toBe('10')
  })
})
