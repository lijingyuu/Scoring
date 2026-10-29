import { describe, expect, it } from 'vitest'
import { buildUpdateTeamPayload, isVolleyballSport, validateMemberEdit, validateNewMember, validateTeamFinalState } from './team-edit'

describe('isVolleyballSport', () => {
  it('treats sportType 1 as volleyball', () => {
    expect(isVolleyballSport(1)).toBe(true)
    expect(isVolleyballSport('1')).toBe(true)
  })

  it('treats other values as badminton', () => {
    expect(isVolleyballSport(0)).toBe(false)
    expect(isVolleyballSport(null)).toBe(false)
    expect(isVolleyballSport(undefined)).toBe(false)
  })
})

describe('validateNewMember', () => {
  it('requires a name', () => {
    expect(validateNewMember({ name: '  ' }, true)).toBe('请填写队员姓名')
    expect(validateNewMember(null, true)).toBe('请填写队员姓名')
  })

  it('volleyball requires a positive integer jersey number', () => {
    expect(validateNewMember({ name: '张三' }, true)).toBe('请填写有效的球衣号码（正整数）')
    expect(validateNewMember({ name: '张三', jerseyNumber: '' }, true)).toBe('请填写有效的球衣号码（正整数）')
    expect(validateNewMember({ name: '张三', jerseyNumber: 0 }, true)).toBe('请填写有效的球衣号码（正整数）')
    expect(validateNewMember({ name: '张三', jerseyNumber: 7.5 }, true)).toBe('请填写有效的球衣号码（正整数）')
    expect(validateNewMember({ name: '张三', jerseyNumber: '8' }, true)).toBe('')
    expect(validateNewMember({ name: '张三', jerseyNumber: 8, libero: true }, true)).toBe('')
  })

  it('badminton only requires a name', () => {
    expect(validateNewMember({ name: '李四' }, false)).toBe('')
    expect(validateNewMember({ name: '李四', jerseyNumber: null }, false)).toBe('')
  })
})

describe('validateMemberEdit', () => {
  it('requires a name', () => {
    expect(validateMemberEdit({ name: '  ' }, true)).toBe('请填写队员姓名')
    expect(validateMemberEdit(null, true)).toBe('请填写队员姓名')
  })

  it('volleyball requires a positive integer jersey number', () => {
    expect(validateMemberEdit({ name: '张三' }, true)).toBe('请填写有效的球衣号码（正整数）')
    expect(validateMemberEdit({ name: '张三', jerseyNumber: 0 }, true)).toBe('请填写有效的球衣号码（正整数）')
    expect(validateMemberEdit({ name: '张三', jerseyNumber: '8' }, true)).toBe('')
    expect(validateMemberEdit({ name: '张三', jerseyNumber: 8 }, true)).toBe('')
  })

  it('badminton only requires a name', () => {
    expect(validateMemberEdit({ name: '李四' }, false)).toBe('')
  })
})

describe('validateTeamFinalState', () => {
  const base = [
    { id: 'm1', name: '一号', jerseyNumber: 1, captain: true },
    { id: 'm2', name: '二号', jerseyNumber: 2 },
  ]

  it('passes with exactly one captain', () => {
    expect(validateTeamFinalState(base, true)).toBe('')
    expect(validateTeamFinalState(base, false)).toBe('')
  })

  it('rejects an empty final roster (delete-to-last-person guard)', () => {
    expect(validateTeamFinalState([], true)).toBe('队伍至少保留1名队员')
    expect(validateTeamFinalState([], false)).toBe('队伍至少保留1名队员')
    expect(validateTeamFinalState(null, false)).toBe('队伍至少保留1名队员')
  })

  it('deleting the only remaining member is intercepted by the empty-roster rule', () => {
    const single = [{ id: 'm1', name: '一号', jerseyNumber: 1, captain: true }]
    expect(validateTeamFinalState(single, true)).toBe('')
    // 删掉最后一人（removeMember 过滤后的最终名单为空）→ 优先于队长校验报出
    expect(validateTeamFinalState(single.filter((m) => m.id !== 'm1'), true)).toBe('队伍至少保留1名队员')
  })

  it('deleting the captain while others remain still reports the captain rule first', () => {
    const remaining = base.filter((m) => !m.captain)
    expect(remaining.length).toBeGreaterThan(0)
    expect(validateTeamFinalState(remaining, true)).toContain('全队必须有且仅有1名队长')
    expect(validateTeamFinalState(remaining, false)).toContain('全队必须有且仅有1名队长')
  })

  it('rejects zero captains (e.g. captain removed without replacement)', () => {
    const remaining = base.filter((m) => !m.captain)
    expect(validateTeamFinalState(remaining, true)).toContain('全队必须有且仅有1名队长')
  })

  it('rejects two captains', () => {
    expect(validateTeamFinalState([
      { id: 'm1', name: '一号', jerseyNumber: 1, captain: true },
      { id: 'm2', name: '二号', jerseyNumber: 2, captain: true },
    ], true)).toBe('全队只能有1名队长')
  })

  it('volleyball: rejects duplicate jersey numbers in final state', () => {
    expect(validateTeamFinalState([
      { id: 'm1', name: '一号', jerseyNumber: 2, captain: true },
      { id: 'm2', name: '二号', jerseyNumber: 2 },
    ], true)).toBe('球衣号码 2 在队内重复')
  })

  it('volleyball: rejects invalid jersey numbers', () => {
    expect(validateTeamFinalState([
      { id: 'm1', name: '一号', jerseyNumber: 1, captain: true },
      { id: 'm2', name: '二号', jerseyNumber: 0 },
    ], true)).toBe('队员球衣号码必须为正整数')
  })

  it('badminton ignores jersey numbers', () => {
    expect(validateTeamFinalState([
      { id: 'm1', name: '队长甲', captain: true },
      { id: 'm2', name: '队员乙' },
    ], false)).toBe('')
  })

  it('final state reflects removals: released jersey becomes reusable', () => {
    expect(validateTeamFinalState([
      { id: 'm1', name: '一号', jerseyNumber: 1, captain: true },
      { id: 'm3', name: '新队员', jerseyNumber: 2 },
    ], true)).toBe('')
  })
})

describe('buildUpdateTeamPayload', () => {
  it('carries name only when renaming', () => {
    expect(buildUpdateTeamPayload({ teamName: '雷暴', rename: false, member: null, volleyball: true }))
      .toEqual({})
    expect(buildUpdateTeamPayload({ teamName: ' 雷暴 ', rename: true, member: null, volleyball: true }))
      .toEqual({ name: '雷暴' })
  })

  it('carries volleyball member with jersey and libero flag', () => {
    expect(buildUpdateTeamPayload({
      teamName: '雷暴',
      rename: true,
      member: { name: ' 王五 ', jerseyNumber: '9', libero: true },
      volleyball: true,
    })).toEqual({
      name: '雷暴',
      addMembers: [{ name: '王五', jerseyNumber: 9, libero: true }],
    })
  })

  it('strips jersey fields for badminton members', () => {
    expect(buildUpdateTeamPayload({
      teamName: '鹰队',
      rename: false,
      member: { name: '赵六', jerseyNumber: 3, libero: true },
      volleyball: false,
    })).toEqual({
      addMembers: [{ name: '赵六' }],
    })
  })

  it('omits empty member silently', () => {
    expect(buildUpdateTeamPayload({ teamName: '鹰队', rename: false, member: { name: '  ' }, volleyball: false }))
      .toEqual({})
  })

  it('carries updateMembers for volleyball with jersey number', () => {
    expect(buildUpdateTeamPayload({
      teamName: '',
      rename: false,
      member: null,
      memberUpdate: { memberId: 'm1', name: ' 新名字 ', jerseyNumber: '7' },
      volleyball: true,
    })).toEqual({ updateMembers: [{ memberId: 'm1', name: '新名字', jerseyNumber: 7 }] })
  })

  it('carries updateMembers without jersey for badminton', () => {
    expect(buildUpdateTeamPayload({
      teamName: '',
      rename: false,
      member: null,
      memberUpdate: { memberId: 'm2', name: '新名字', jerseyNumber: 7 },
      volleyball: false,
    })).toEqual({ updateMembers: [{ memberId: 'm2', name: '新名字' }] })
  })

  it('omits member update without memberId or name', () => {
    expect(buildUpdateTeamPayload({
      teamName: '',
      rename: false,
      member: null,
      memberUpdate: { memberId: '', name: '无ID' },
      volleyball: true,
    })).toEqual({})
    expect(buildUpdateTeamPayload({
      teamName: '',
      rename: false,
      member: null,
      memberUpdate: { memberId: 'm1', name: '  ' },
      volleyball: true,
    })).toEqual({})
  })

  it('carries captainUpdates as updateMembers entries', () => {
    expect(buildUpdateTeamPayload({
      teamName: '',
      rename: false,
      member: null,
      captainUpdates: [
        { memberId: 'm2', captain: true },
        { memberId: 'm1', captain: false },
      ],
      volleyball: true,
    })).toEqual({
      updateMembers: [
        { memberId: 'm2', captain: true },
        { memberId: 'm1', captain: false },
      ],
    })
  })

  it('carries removeMemberIds', () => {
    expect(buildUpdateTeamPayload({
      teamName: '',
      rename: false,
      member: null,
      removeMemberIds: [' m3 '],
      volleyball: false,
    })).toEqual({ removeMemberIds: ['m3'] })
    expect(buildUpdateTeamPayload({
      teamName: '',
      rename: false,
      member: null,
      removeMemberIds: ['', null],
      volleyball: false,
    })).toEqual({})
  })

  it('combines memberUpdate and captainUpdates into one updateMembers list', () => {
    expect(buildUpdateTeamPayload({
      teamName: '',
      rename: false,
      member: null,
      memberUpdate: { memberId: 'm4', name: '新名', jerseyNumber: '7' },
      captainUpdates: [{ memberId: 'm2', captain: true }],
      removeMemberIds: ['m1'],
      volleyball: true,
    })).toEqual({
      updateMembers: [
        { memberId: 'm4', name: '新名', jerseyNumber: 7 },
        { memberId: 'm2', captain: true },
      ],
      removeMemberIds: ['m1'],
    })
  })
})
