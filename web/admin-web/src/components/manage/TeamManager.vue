<template>
  <div class="manage-block">
    <div class="manage-block-head">
      <h3>{{ isTeamMatch ? '队伍与队员' : '选手名单' }}</h3>
      <span class="muted">开赛后仍可修改，有比赛记录的队员不可删除</span>
    </div>
    <p class="muted manage-desc">修改将同步到签表与战报，已封存的战报不受影响。</p>

    <p v-if="listError" class="error-text">{{ listError }}</p>
    <p v-else-if="loading" class="muted manage-loading">正在加载名单…</p>

    <template v-else>
      <div v-if="teams.length" class="roster-find">
        <input v-model="teamQuery" type="search" :placeholder="isTeamMatch ? '搜索队名或队员' : '搜索选手'" aria-label="搜索参赛名单" />
        <span class="muted" aria-live="polite">{{ filteredTeams.length }} / {{ teams.length }} {{ isTeamMatch ? '队' : '人' }}</span>
      </div>
      <div v-if="filteredTeams.length" class="table-wrap">
        <table class="teams-table">
          <thead>
            <tr>
              <th>{{ isTeamMatch ? '队伍' : '选手' }}</th>
              <th v-if="isTeamMatch">队长</th>
              <th v-if="isTeamMatch">人数</th>
              <th class="col-actions">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="team in filteredTeams" :key="team.id">
              <td><strong>{{ team.name || '未命名' }}</strong></td>
              <td v-if="isTeamMatch">{{ team.captainName || '-' }}</td>
              <td v-if="isTeamMatch">{{ team.memberCount ?? (team.members || []).length }}</td>
              <td class="col-actions">
                <button class="text-action" type="button" @click="openEdit(team)">编辑</button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else class="muted manage-empty">{{ teams.length ? '没有找到匹配的参赛方，请更换关键词。' : '暂无名单数据' }}</p>
    </template>

    <!-- 编辑弹窗 -->
    <div v-if="editingTeam" class="modal-overlay" @click.self="closeEdit">
      <section class="message-modal form-modal" role="dialog" aria-modal="true">
        <h2>编辑{{ isTeamMatch ? '队伍' : '选手' }}</h2>

        <label class="team-name-field">
          <span>{{ isTeamMatch ? '队名' : '选手姓名' }}</span>
          <input v-model.trim="form.name" maxlength="64" :placeholder="isTeamMatch ? '队伍名称' : '选手姓名'" />
        </label>

        <template v-if="isTeamMatch">
          <div class="member-section">
            <h4>现有队员（{{ finalMembers.length }} 人）</h4>
            <div
              v-for="member in form.members"
              :key="member.memberId"
              class="member-row"
              :class="{ 'member-row-pending-delete': member._delete }"
            >
              <template v-if="!member._delete">
                <input v-model.trim="member.name" maxlength="64" class="member-name-input" placeholder="队员姓名" />
                <input
                  v-if="volleyball"
                  v-model.number="member.jerseyNumber"
                  class="member-jersey-input"
                  type="number"
                  min="1"
                  placeholder="号码"
                />
                <span v-if="member.captain" class="role-pill">队长</span>
                <span v-if="volleyball && member.libero" class="role-pill libero">自由人</span>
                <button
                  v-if="!member.captain"
                  class="text-action"
                  type="button"
                  @click="setRowCaptain(member)"
                >设为队长</button>
                <button class="text-action danger" type="button" @click="askRemoveMember(member)">删除</button>
              </template>
              <template v-else>
                <span class="member-delete-label">{{ member.name || '未命名' }}（待删除）</span>
                <button class="text-action" type="button" @click="member._delete = false">撤销</button>
              </template>
            </div>
            <p class="muted member-hint">
              更换队长后原队长自动卸任。删除队员在保存后生效，保存前可撤销。
            </p>
          </div>

          <div class="member-section">
            <h4>
              新增队员
              <button class="ghost-action small" type="button" @click="addRow">添加队员</button>
            </h4>
            <div v-for="(row, index) in form.addRows" :key="index" class="member-row add-row">
              <input v-model.trim="row.name" maxlength="64" class="member-name-input" placeholder="队员姓名" />
              <input
                v-if="volleyball"
                v-model.number="row.jerseyNumber"
                class="member-jersey-input"
                type="number"
                min="1"
                placeholder="号码"
              />
              <label v-if="volleyball" class="inline-toggle add-role-toggle">
                <input v-model="row.libero" type="checkbox" />
                自由人
              </label>
              <label class="inline-toggle add-role-toggle">
                <input v-model="row.captain" type="checkbox" @change="exclusiveCaptain(index)" />
                队长
              </label>
              <button class="text-action danger" type="button" @click="form.addRows.splice(index, 1)">移除</button>
            </div>
            <p v-if="!form.addRows.length" class="muted member-hint">暂无待新增队员，点击「添加队员」开始。</p>
          </div>
        </template>

        <p v-if="editError" class="error-text">{{ editError }}</p>

        <div class="message-modal-actions">
          <button class="ghost-action" type="button" :disabled="saving" @click="closeEdit">取消</button>
          <button class="secondary-action" type="button" :disabled="saving" @click="saveEdit">
            {{ saving ? '保存中…' : '保存修改' }}
          </button>
        </div>
      </section>
    </div>

    <!-- 删除队员确认 -->
    <ConfirmDialog
      :visible="!!pendingDeleteMember"
      title="删除队员"
      :message="deleteConfirmLines"
      danger
      confirm-text="确认删除"
      @confirm="confirmRemoveMember"
      @cancel="pendingDeleteMember = null"
    />
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { fetchTournamentTeams, updateTournamentTeam } from '../../services/api'
import ConfirmDialog from './ConfirmDialog.vue'

const props = defineProps({
  tournamentId: { type: String, required: true },
  /** participantType === 1（排球赛事恒为团体） */
  isTeamMatch: { type: Boolean, default: false },
  /** sportType === 1：显示球衣号码/自由人，号码必填全队唯一 */
  volleyball: { type: Boolean, default: false },
})

const emit = defineEmits(['saved'])

const teams = ref([])
const teamQuery = ref('')
const filteredTeams = computed(() => {
  const term = teamQuery.value.trim().toLowerCase()
  if (!term) return teams.value
  return teams.value.filter(team => [team.name, team.captainName, ...(team.members || []).map(m => m.name)]
    .some(name => String(name || '').toLowerCase().includes(term)))
})
const loading = ref(false)
const listError = ref('')

const editingTeam = ref(null)
const form = reactive({ name: '', members: [], addRows: [] })
const editError = ref('')
const saving = ref(false)

const pendingDeleteMember = ref(null)

/** 应用删除标记后的最终队员名单（镜像后端「合并后最终态」口径） */
const finalMembers = computed(() => form.members.filter((member) => !member._delete))

const finalCaptainCount = computed(
  () =>
    finalMembers.value.filter((member) => member.captain).length +
    form.addRows.filter((row) => row.name && row.captain).length,
)

const deleteConfirmLines = computed(() => [
  `确定删除队员「${pendingDeleteMember.value?.name || '未命名'}」？`,
  '删除后不可恢复；若该队员已出现在比赛记录（阵容/团体子场）中，删除会被后端拒绝。',
])

async function loadTeams() {
  loading.value = true
  listError.value = ''
  try {
    const data = await fetchTournamentTeams(props.tournamentId)
    teams.value = Array.isArray(data?.teams) ? data.teams : []
  } catch (err) {
    listError.value = err?.message || '加载名单失败'
  } finally {
    loading.value = false
  }
}

function openEdit(team) {
  editError.value = ''
  editingTeam.value = team
  form.name = String(team?.name || '')
  form.members = (team?.members || []).map((member) => ({
    memberId: String(member.id ?? ''),
    name: String(member.name || ''),
    jerseyNumber: member.jerseyNumber ?? null,
    captain: !!member.captain,
    libero: !!member.libero,
    _delete: false,
  }))
  form.addRows = []
  pendingDeleteMember.value = null
}

function closeEdit() {
  if (saving.value) return
  editingTeam.value = null
  editError.value = ''
}

function addRow() {
  form.addRows.push({ name: '', jerseyNumber: null, libero: false, captain: false })
}

/** 队长全局唯一：新勾选的队长自动取消现有队员与其它新增行上的队长标记 */
function exclusiveCaptain(index) {
  if (!form.addRows[index]?.captain) return
  form.members.forEach((member) => {
    member.captain = false
  })
  form.addRows.forEach((row, i) => {
    if (i !== index) row.captain = false
  })
}

/** 设为队长：唯一化到该行，原队长自动撤销（保存后提交 captain 差异） */
function setRowCaptain(member) {
  form.members.forEach((row) => {
    row.captain = row.memberId === member.memberId
  })
  form.addRows.forEach((row) => {
    row.captain = false
  })
}

function askRemoveMember(member) {
  if (!member || member._delete) return
  pendingDeleteMember.value = member
}

function confirmRemoveMember() {
  if (pendingDeleteMember.value) {
    pendingDeleteMember.value._delete = true
  }
  pendingDeleteMember.value = null
}

function isPositiveInteger(value) {
  return Number.isInteger(value) && value > 0
}

/** 前端防错校验，镜像后端 TournamentTeamEditService 最终态规则；返回错误文案或空串 */
function validate() {
  if (!form.name) return `${props.isTeamMatch ? '队名' : '选手姓名'}不能为空`

  if (!props.isTeamMatch) {
    // 个人赛后端仅接受改名
    return ''
  }

  const addedRows = form.addRows.filter((row) => row.name)
  const removeIds = form.members.filter((member) => member._delete).map((member) => member.memberId)
  const membersChanged = form.members.some((member) => {
    if (member._delete) return true
    const original = (editingTeam.value?.members || []).find((m) => String(m.id ?? '') === member.memberId)
    if (!original) return false
    if (member.name && member.name !== original.name) return true
    if (props.volleyball && member.jerseyNumber !== original.jerseyNumber) return true
    if (!!member.captain !== !!original.captain) return true
    return false
  })
  if (!addedRows.length && !membersChanged && !removeIds.length) return ''

  for (const member of finalMembers.value) {
    if (!member.name) return '队员姓名不能为空'
  }

  const jerseySeen = new Set()
  if (props.volleyball) {
    for (const member of finalMembers.value) {
      if (!isPositiveInteger(member.jerseyNumber)) return '现有队员球衣号码必须为正整数且不可清空'
      if (jerseySeen.has(member.jerseyNumber)) return `球衣号码 ${member.jerseyNumber} 在队内重复`
      jerseySeen.add(member.jerseyNumber)
    }
    for (const row of addedRows) {
      if (!isPositiveInteger(row.jerseyNumber)) {
        return `新队员「${row.name}」需要有效球衣号码（正整数）`
      }
      if (jerseySeen.has(row.jerseyNumber)) return `球衣号码 ${row.jerseyNumber} 已被使用`
      jerseySeen.add(row.jerseyNumber)
    }
  }

  // 最终态队长校验（含待删除行移除、现有行队长变更、新增行队长）
  if (finalCaptainCount.value !== 1) {
    return finalCaptainCount.value === 0
      ? '全队必须有且仅有1名队长，请先点「设为队长」指定新队长'
      : '全队只能有1名队长，请取消多余的队长标记'
  }
  return ''
}

/** 组装 PUT body；返回 null 表示没有需要保存的修改 */
function buildPayload() {
  const payload = {}
  let dirty = false

  if (form.name && form.name !== editingTeam.value?.name) {
    payload.name = form.name
    dirty = true
  }

  if (!props.isTeamMatch) return dirty ? payload : null

  const removeIds = form.members.filter((member) => member._delete).map((member) => member.memberId)
  if (removeIds.length) {
    payload.removeMemberIds = removeIds
    dirty = true
  }

  const updateMembers = []
  for (const member of finalMembers.value) {
    const original = (editingTeam.value?.members || []).find((m) => String(m.id ?? '') === member.memberId)
    if (!original) continue
    const entry = { memberId: member.memberId }
    let changed = false
    if (member.name && member.name !== original.name) {
      entry.name = member.name
      changed = true
    }
    if (props.volleyball && isPositiveInteger(member.jerseyNumber) && member.jerseyNumber !== original.jerseyNumber) {
      entry.jerseyNumber = member.jerseyNumber
      changed = true
    }
    if (!!member.captain !== !!original.captain) {
      entry.captain = !!member.captain
      changed = true
    }
    if (changed) updateMembers.push(entry)
  }
  if (updateMembers.length) {
    payload.updateMembers = updateMembers
    dirty = true
  }

  const addMembers = form.addRows
    .filter((row) => row.name)
    .map((row) => {
      const entry = { name: row.name }
      if (props.volleyball) {
        entry.jerseyNumber = row.jerseyNumber
        entry.libero = !!row.libero
      }
      entry.captain = !!row.captain
      return entry
    })
  if (addMembers.length) {
    payload.addMembers = addMembers
    dirty = true
  }

  return dirty ? payload : null
}

async function saveEdit() {
  if (saving.value) return
  const invalid = validate()
  if (invalid) {
    editError.value = invalid
    return
  }
  const payload = buildPayload()
  if (!payload) {
    editError.value = '没有需要保存的修改'
    return
  }
  saving.value = true
  editError.value = ''
  try {
    await updateTournamentTeam(props.tournamentId, editingTeam.value.id, payload)
    const savedName = form.name
    editingTeam.value = null
    await loadTeams()
    emit('saved', savedName)
  } catch (err) {
    editError.value = err?.message || '保存失败'
  } finally {
    saving.value = false
  }
}

onMounted(loadTeams)

defineExpose({ reload: loadTeams })
</script>
