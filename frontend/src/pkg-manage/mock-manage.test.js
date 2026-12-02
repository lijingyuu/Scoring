import { beforeEach, describe, expect, it } from 'vitest'
import {
  mockAddMember,
  mockRemoveMember,
  mockSaveMemberEdit,
  mockSaveTeamName,
  mockSetCaptain,
  resetMockManageStore,
} from './mock-manage'

function editState() {
  return {
    participantId: 'mock-team-1',
    teamNameInput: '计算机学院',
    members: [
      { id: 'mock-m-1', name: '张伟', jerseyNumber: 1, captain: true, libero: false },
      { id: 'mock-m-2', name: '王强', jerseyNumber: 3, captain: false, libero: false },
      { id: 'mock-m-3', name: '陈晨', jerseyNumber: 5, captain: false, libero: true },
      { id: 'mock-m-4', name: '孙悦', jerseyNumber: 7, captain: false, libero: false },
      { id: 'mock-m-5', name: '周琳', jerseyNumber: 9, captain: false, libero: false },
      { id: 'mock-m-6', name: '吴倩', jerseyNumber: 11, captain: false, libero: false },
    ],
    memberDraft: { memberId: '', name: '', jerseyNumber: '' },
  }
}

beforeEach(() => {
  resetMockManageStore()
})

describe('mock manage actions', () => {
  it('队名不能为空，正常保存', () => {
    const state = editState()
    expect(mockSaveTeamName(state, ' ').ok).toBe(false)
    expect(mockSaveTeamName(state, '计算机学院 A').ok).toBe(true)
    expect(state.teamNameInput).toBe('计算机学院 A')
  })

  it('新增队员校验号码并拒绝重复号码', () => {
    const state = editState()
    expect(mockAddMember(state, { name: '测试', jerseyNumber: '' }).ok).toBe(false)
    expect(mockAddMember(state, { name: '测试', jerseyNumber: 3 }).ok).toBe(false)
    expect(mockAddMember(state, { name: '测试', jerseyNumber: 13 }).ok).toBe(true)
    expect(state.members.length).toBe(7)
    expect(state.members[6].jerseyNumber).toBe(13)
  })

  it('编辑队员号码同样走最终名单校验', () => {
    const state = editState()
    expect(mockSaveMemberEdit(state, { memberId: 'mock-m-2', name: '王强', jerseyNumber: 1 }).ok).toBe(false)
    expect(mockSaveMemberEdit(state, { memberId: 'mock-m-2', name: '王强改', jerseyNumber: 4 }).ok).toBe(true)
    expect(state.members[1].name).toBe('王强改')
    expect(state.members[1].jerseyNumber).toBe(4)
  })

  it('换队长后全队只有一名队长', () => {
    const state = editState()
    expect(mockSetCaptain(state, state.members[1]).ok).toBe(true)
    expect(state.members.filter((item) => item.captain)).toHaveLength(1)
    expect(state.members[1].captain).toBe(true)
    expect(state.members[0].captain).toBe(false)
  })

  it('不能删除唯一队长，可删除普通队员', () => {
    const state = editState()
    expect(mockRemoveMember(state, 'mock-m-1').ok).toBe(false)
    expect(mockRemoveMember(state, 'mock-m-2').ok).toBe(true)
    expect(state.members).toHaveLength(5)
  })
})
