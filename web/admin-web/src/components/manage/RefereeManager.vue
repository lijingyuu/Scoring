<template>
  <div class="manage-block">
    <div class="manage-block-head">
      <h3>裁判管理</h3>
      <span class="muted">{{ isCreator ? '创建者可见全部授权名单' : '赛务管理员可见现场执裁名单' }}</span>
    </div>

    <p v-if="listError" class="error-text">{{ listError }}</p>
    <p v-else-if="loading" class="muted manage-loading">正在加载裁判名单…</p>

    <template v-else>
      <div v-if="referees.length" class="table-wrap referee-table-wrap">
        <table class="referee-table">
          <thead>
            <tr>
              <th>成员</th>
              <th>角色</th>
              <th>授权时间</th>
              <th class="col-actions">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="referee in referees" :key="referee.userId">
              <td>
                <div class="referee-user-cell">
                  <img v-if="referee.avatarUrl" class="referee-avatar" :src="referee.avatarUrl" alt="" />
                  <span v-else class="referee-avatar referee-avatar-fallback">{{ avatarInitial(referee) }}</span>
                  <span class="referee-nickname">{{ referee.nickname || '未知用户' }}</span>
                </div>
              </td>
              <td>
                <span class="sport-badge" :class="{ 'role-scorer': referee.grantRole !== 'ADMIN' }">
                  {{ roleLabel(referee.grantRole) }}
                </span>
              </td>
              <td class="muted">{{ formatTime(referee.grantedAt) }}</td>
              <td class="col-actions">
                <button class="text-action danger" type="button" @click="askRemove(referee)">移除</button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else class="muted manage-empty">暂无授权记录。现场裁判可用「现场执裁密码」在赛程页完成口令认证后获得授权。</p>
    </template>

    <div v-if="isCreator" class="referee-password-area">
      <div class="manage-block-head">
        <h3>修改裁判口令</h3>
        <span class="muted">创建者专属</span>
      </div>
      <div class="referee-password-grid">
        <label>
          <span>现场执裁密码</span>
          <input
            v-model.trim="scorerPassword"
            type="password"
            autocomplete="new-password"
            placeholder="不修改请留空"
          />
        </label>
        <label>
          <span>赛务编排密码</span>
          <input
            v-model.trim="adminPassword"
            type="password"
            autocomplete="new-password"
            placeholder="不修改请留空"
          />
        </label>
        <div class="referee-password-actions">
          <button class="secondary-action small" type="button" :disabled="savingPassword" @click="askChangePassword">
            {{ savingPassword ? '提交中…' : '修改口令' }}
          </button>
        </div>
      </div>
      <p v-if="passwordValidationError" class="error-text password-inline-error">{{ passwordValidationError }}</p>
      <p v-else class="muted password-hint">至少填写一项；均为不少于 8 位的纯数字，两级口令不可相同。</p>
    </div>

    <ConfirmDialog
      :visible="!!pendingRemove"
      title="移除裁判"
      :message="removeConfirmLines"
      danger
      confirm-text="确认移除"
      :loading="removing"
      :error="actionError"
      @cancel="closeRemove"
      @confirm="confirmRemove"
    />

    <ConfirmDialog
      :visible="passwordConfirmVisible"
      title="确认修改裁判口令"
      :message="passwordConfirmLines"
      danger
      confirm-text="确认修改"
      :loading="savingPassword"
      :error="passwordError"
      @cancel="closePasswordConfirm"
      @confirm="confirmChangePassword"
    />
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import ConfirmDialog from './ConfirmDialog.vue'
import {
  fetchTournamentReferees,
  removeTournamentReferee,
  updateTournamentRefereePassword,
} from '../../services/api'

const props = defineProps({
  tournamentId: { type: String, required: true },
  isCreator: { type: Boolean, default: false },
})

const emit = defineEmits(['changed'])

const referees = ref([])
const loading = ref(false)
const listError = ref('')

// 移除裁判
const pendingRemove = ref(null)
const removing = ref(false)
const actionError = ref('')

// 修改口令
const scorerPassword = ref('')
const adminPassword = ref('')
const passwordConfirmVisible = ref(false)
const passwordError = ref('')
const passwordValidationError = ref('')
const savingPassword = ref(false)
const passwordScorerChanged = ref(false)
const passwordAdminChanged = ref(false)

const removeConfirmLines = computed(() => [
  `确定移除「${pendingRemove.value?.nickname || '未知用户'}」的裁判授权吗？`,
  '移除后该用户将立即失去本场赛事的执裁授权；若其正在执裁，执裁锁会被清除，正在进行的记分会话即刻失效。',
])

const passwordConfirmLines = computed(() => {
  const lines = []
  if (passwordScorerChanged.value) {
    lines.push('本次将修改「现场执裁密码」：该级全部现场执裁授权会被立即吊销并清除执裁锁，已授权的现场裁判需要用新口令重新认证。')
  }
  if (passwordAdminChanged.value) {
    lines.push('本次将修改「赛务编排密码」：该级全部赛务管理员授权会被立即吊销，相关管理员需要用新口令重新认证。')
  }
  return lines
})

function roleLabel(role) {
  return role === 'ADMIN' ? '赛务管理员' : '现场执裁'
}

function avatarInitial(referee) {
  const name = String(referee?.nickname || '').trim()
  return name ? name.slice(0, 1).toUpperCase() : '?'
}

function formatTime(value) {
  if (!value) return '-'
  return String(value).replace('T', ' ').slice(0, 16)
}

async function loadReferees() {
  loading.value = true
  listError.value = ''
  try {
    const list = await fetchTournamentReferees(props.tournamentId)
    referees.value = Array.isArray(list) ? list : []
  } catch (err) {
    listError.value = err?.message || '加载裁判名单失败'
  } finally {
    loading.value = false
  }
}

function askRemove(referee) {
  actionError.value = ''
  pendingRemove.value = referee
}

function closeRemove() {
  pendingRemove.value = null
  actionError.value = ''
}

async function confirmRemove() {
  if (!pendingRemove.value || removing.value) return
  removing.value = true
  actionError.value = ''
  try {
    await removeTournamentReferee(props.tournamentId, pendingRemove.value.userId)
    pendingRemove.value = null
    await loadReferees()
    emit('changed')
  } catch (err) {
    actionError.value = err?.message || '移除失败'
  } finally {
    removing.value = false
  }
}

/** 前端防错校验：至少一项、纯数字且不少于 8 位、两级不同。返回错误文案或空串 */
function validatePasswords() {
  const scorer = scorerPassword.value
  const admin = adminPassword.value
  if (!scorer && !admin) return '请至少填写现场执裁密码或赛务编排密码之一'
  const pattern = /^\d{8,}$/
  if (scorer && !pattern.test(scorer)) return '现场执裁密码须为不少于 8 位的纯数字'
  if (admin && !pattern.test(admin)) return '赛务编排密码须为不少于 8 位的纯数字'
  if (scorer && admin && scorer === admin) return '两级口令不可相同'
  return ''
}

function askChangePassword() {
  passwordError.value = ''
  const invalid = validatePasswords()
  if (invalid) {
    // 前端校验不过不开确认弹窗，错误就地提示
    passwordValidationError.value = invalid
    return
  }
  passwordValidationError.value = ''
  passwordScorerChanged.value = !!scorerPassword.value
  passwordAdminChanged.value = !!adminPassword.value
  passwordConfirmVisible.value = true
}

function closePasswordConfirm() {
  passwordConfirmVisible.value = false
  passwordError.value = ''
}

async function confirmChangePassword() {
  if (savingPassword.value) return
  const invalid = validatePasswords()
  if (invalid) {
    passwordConfirmVisible.value = false
    passwordValidationError.value = invalid
    return
  }
  savingPassword.value = true
  passwordError.value = ''
  try {
    const body = {}
    if (scorerPassword.value) body.password = scorerPassword.value
    if (adminPassword.value) body.adminPassword = adminPassword.value
    await updateTournamentRefereePassword(props.tournamentId, body)
    passwordConfirmVisible.value = false
    scorerPassword.value = ''
    adminPassword.value = ''
    await loadReferees()
    emit('changed')
  } catch (err) {
    passwordError.value = err?.message || '修改口令失败'
  } finally {
    savingPassword.value = false
  }
}

onMounted(loadReferees)

defineExpose({ reload: loadReferees })
</script>
