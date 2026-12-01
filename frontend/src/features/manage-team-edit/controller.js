import { computed, reactive } from 'vue'
import { navigateBackOrHome } from '@/utils/back-navigation'
import { request } from '@/utils/request'
import { sortVolleyballMembers } from '@/utils/volleyball-team'
import {
  buildUpdateTeamPayload,
  isVolleyballSport,
  validateMemberEdit,
  validateNewMember,
  validateTeamFinalState,
} from '@/pkg-manage/utils/team-edit'

/** 编辑队伍：队名、追加/编辑/删除队员、更换队长，均为最终名单镜像校验后提交。 */
export function useManageTeamEditController() {
  const state = reactive({
    tournamentId: '',
    participantId: '',
    volleyball: false,
    teamNameInput: '',
    newMember: { name: '', jerseyNumber: '' },
    members: [],
    memberDraft: { memberId: '', name: '', jerseyNumber: '' },
    saving: false,
    loading: true,
    error: '',
    pendingDecision: null,
  })

  const sortedMembers = computed(() => sortVolleyballMembers(state.members))

  function goBack() {
    navigateBackOrHome()
  }

  function fail(message) {
    return { ok: false, error: message }
  }

  async function loadTeam() {
    if (!state.tournamentId || !state.participantId) {
      state.loading = false
      state.error = '缺少队伍参数'
      return { ok: false, error: state.error }
    }

    state.loading = true
    state.error = ''
    try {
      const data = await request(
        '/api/v1/tournaments/' + state.tournamentId + '/teams',
        { method: 'GET' },
      )
      // 后端口径：canEdit = 未归档且（创建者或 ADMIN 授权）
      if (!data?.canEdit) {
        throw new Error('仅创建者或赛务管理员可以编辑队伍')
      }
      state.volleyball = isVolleyballSport(data?.sportType)
      const team = (Array.isArray(data?.teams) ? data.teams : []).find(
        (item) => item.id === state.participantId,
      )
      if (!team) {
        throw new Error('未找到对应队伍')
      }
      state.teamNameInput = team.name || ''
      state.members = Array.isArray(team.members) ? team.members : []
      return { ok: true }
    } catch (error) {
      state.error = error?.message || '加载队伍失败'
      return { ok: false, error: state.error }
    } finally {
      state.loading = false
    }
  }

  async function submitUpdate(payload) {
    if (state.saving) return { ok: false, error: '' }
    state.saving = true
    try {
      await request(
        '/api/v1/tournaments/' +
          state.tournamentId +
          '/teams/' +
          state.participantId,
        {
          method: 'PUT',
          data: payload,
        },
      )
      await loadTeam()
      return { ok: true }
    } catch (error) {
      return { ok: false, error: error?.message || '保存失败' }
    } finally {
      state.saving = false
    }
  }

  async function saveTeamName() {
    const name = String(state.teamNameInput || '').trim()
    if (!name) return fail('队名不能为空')
    return submitUpdate(
      buildUpdateTeamPayload({
        teamName: name,
        rename: true,
        member: null,
        volleyball: false,
      }),
    )
  }

  async function addMember() {
    const error = validateNewMember(state.newMember, state.volleyball)
    if (error) return fail(error)
    // 与删除/换队长同口径：提交前对「现有名单 + 本次新增」做最终态镜像校验
    const addedMember = {
      name: String(state.newMember.name || '').trim(),
      jerseyNumber: state.newMember.jerseyNumber,
      libero: !!state.newMember.libero,
      captain: !!state.newMember.captain,
    }
    const finalStateError = validateTeamFinalState(
      [...state.members, addedMember],
      state.volleyball,
    )
    if (finalStateError) return fail(finalStateError)
    const result = await submitUpdate(
      buildUpdateTeamPayload({
        teamName: '',
        rename: false,
        member: state.newMember,
        volleyball: state.volleyball,
      }),
    )
    if (result.ok) {
      state.newMember.name = ''
      state.newMember.jerseyNumber = ''
    }
    return result
  }

  function startMemberEdit(member) {
    if (!member?.id) return
    state.memberDraft.memberId = member.id
    state.memberDraft.name = member.name || ''
    state.memberDraft.jerseyNumber =
      member.jerseyNumber == null ? '' : String(member.jerseyNumber)
  }

  function cancelMemberEdit() {
    state.memberDraft.memberId = ''
  }

  async function saveMemberEdit() {
    const memberId = state.memberDraft.memberId
    if (!memberId) return { ok: false, error: '' }
    const original = state.members.find((item) => item.id === memberId)
    const draft = {
      memberId,
      name: state.memberDraft.name,
      jerseyNumber: state.memberDraft.jerseyNumber,
    }
    const error = validateMemberEdit(draft, state.volleyball)
    if (error) return fail(error)
    const nameChanged = draft.name !== String(original?.name || '')
    const numberChanged =
      state.volleyball && Number(draft.jerseyNumber) !== original?.jerseyNumber
    if (!nameChanged && !numberChanged) {
      state.memberDraft.memberId = ''
      return { ok: true }
    }
    const result = await submitUpdate(
      buildUpdateTeamPayload({
        teamName: '',
        rename: false,
        member: null,
        memberUpdate: draft,
        volleyball: state.volleyball,
      }),
    )
    if (result.ok) state.memberDraft.memberId = ''
    return result
  }

  /** 设为队长：新队长 true + 被替换的旧队长 false，一次请求内原子换队长 */
  async function setCaptain(member) {
    if (!member?.id) return { ok: false, error: '' }
    const currentCaptain = state.members.find((item) => item.captain)
    if (currentCaptain?.id === member.id) return { ok: true }
    const captainUpdates = [{ memberId: member.id, captain: true }]
    if (currentCaptain?.id) {
      captainUpdates.push({ memberId: currentCaptain.id, captain: false })
    }
    const simulated = state.members.map((item) => ({
      ...item,
      captain: item.id === member.id,
    }))
    const error = validateTeamFinalState(simulated, state.volleyball)
    if (error) return fail(error)
    return submitUpdate(
      buildUpdateTeamPayload({
        teamName: '',
        rename: false,
        member: null,
        captainUpdates,
        volleyball: state.volleyball,
      }),
    )
  }

  /** 删除队员：二次确认 → 镜像校验删除后的最终名单 → removeMemberIds 提交 */
  function requestRemoveMember(member) {
    if (!member?.id) return false
    state.pendingDecision = {
      type: 'remove-member',
      memberId: member.id,
      memberName: member.name || '',
      message:
        '确定删除队员「' +
        (member.name || '') +
        '」？删除后不可恢复；若该队员已出现在比赛记录（阵容/团体子场）中，删除会被拒绝。',
    }
    return true
  }

  async function removeMember(memberId) {
    if (!memberId) return { ok: false, error: '' }
    const remaining = state.members.filter((item) => item.id !== memberId)
    const error = validateTeamFinalState(remaining, state.volleyball)
    if (error) return fail(error)
    return submitUpdate(
      buildUpdateTeamPayload({
        teamName: '',
        rename: false,
        member: null,
        removeMemberIds: [memberId],
        volleyball: state.volleyball,
      }),
    )
  }

  async function confirmPendingDecision() {
    const decision = state.pendingDecision
    if (!decision) return { ok: false, error: '' }
    state.pendingDecision = null
    if (decision.type === 'remove-member') {
      return removeMember(decision.memberId)
    }
    return { ok: false, error: '' }
  }

  function cancelPendingDecision() {
    state.pendingDecision = null
  }

  function onLoad(options = {}) {
    state.tournamentId = options?.tournamentId || ''
    state.participantId = options?.participantId || ''
    state.volleyball = isVolleyballSport(options?.sportType)
    loadTeam()
  }

  return {
    state,
    sortedMembers,
    actions: {
      goBack,
      loadTeam,
      saveTeamName,
      addMember,
      startMemberEdit,
      cancelMemberEdit,
      saveMemberEdit,
      setCaptain,
      requestRemoveMember,
      confirmPendingDecision,
      cancelPendingDecision,
    },
    onLoad,
  }
}
