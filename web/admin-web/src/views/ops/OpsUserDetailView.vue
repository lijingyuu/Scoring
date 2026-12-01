<template>
  <div class="ops-detail-stack">
    <p v-if="error" class="error-text">{{ error }}</p>
    <p v-else-if="loading" class="muted">加载中...</p>

    <template v-else-if="detail">
      <section class="panel">
        <div class="panel-head">
          <h2>用户资料</h2>
          <RouterLink class="text-action" to="/ops/users">返回用户列表</RouterLink>
        </div>
        <dl class="meta-dl">
          <div class="meta-item">
            <dt>昵称</dt>
            <dd>{{ dash(detail.nickname) }}</dd>
          </div>
          <div class="meta-item">
            <dt>用户名</dt>
            <dd>{{ dash(detail.username) }}</dd>
          </div>
          <div class="meta-item">
            <dt>openid</dt>
            <dd>{{ dash(detail.openid) }}</dd>
          </div>
          <div class="meta-item">
            <dt>头像</dt>
            <dd>
              <img v-if="detail.avatarUrl" class="ops-avatar" :src="detail.avatarUrl" alt="头像" />
              <span v-else>—</span>
            </dd>
          </div>
          <div class="meta-item">
            <dt>注册时间</dt>
            <dd>{{ dash(detail.createTime) }}</dd>
          </div>
          <div class="meta-item">
            <dt>资料完善</dt>
            <dd>{{ detail.profileCompleted ? '已完善' : '未完善' }}</dd>
          </div>
        </dl>
      </section>

      <section class="panel">
        <div class="panel-head">
          <h2>数据概览</h2>
        </div>
        <dl class="meta-dl">
          <div class="meta-item">
            <dt>创建赛事</dt>
            <dd>{{ detail.tournamentCount ?? 0 }}</dd>
          </div>
          <div class="meta-item">
            <dt>收藏</dt>
            <dd>{{ detail.favoriteCount ?? 0 }}</dd>
          </div>
          <div class="meta-item">
            <dt>裁判授权</dt>
            <dd>{{ detail.refereeGrantCount ?? 0 }}</dd>
          </div>
          <div class="meta-item">
            <dt>AI 任务</dt>
            <dd>{{ detail.aiJobCount ?? 0 }}</dd>
          </div>
          <div class="meta-item">
            <dt>AI 草稿</dt>
            <dd>{{ detail.aiDraftCount ?? 0 }}</dd>
          </div>
        </dl>
      </section>

      <section class="panel">
        <div class="panel-head">
          <h2>AI 一键建赛资格</h2>
        </div>
        <form class="form-stack" @submit.prevent="saveAiImport">
          <label class="inline-toggle">
            <input v-model="form.enabled" type="checkbox" />
            <span>开通资格</span>
          </label>
          <label>
            <span>到期日期（留空表示长期有效）</span>
            <input v-model="form.expiresAtDate" type="date" />
          </label>
          <label>
            <span>备注</span>
            <input v-model="form.note" maxlength="255" placeholder="最多 255 字，可留空" />
          </label>
          <p v-if="saveError" class="error-text">{{ saveError }}</p>
          <div class="ops-save-row">
            <button class="primary-action" :disabled="saving">{{ saving ? '保存中...' : '保存' }}</button>
            <span v-if="savedNotice" class="success-text">{{ savedNotice }}</span>
          </div>
        </form>
        <dl class="meta-dl ops-grant-meta">
          <div class="meta-item">
            <dt>当前状态</dt>
            <dd>{{ grantStatusText }}</dd>
          </div>
          <div class="meta-item">
            <dt>开通时间</dt>
            <dd>{{ dash(currentGrantedAt) }}</dd>
          </div>
          <div class="meta-item">
            <dt>到期时间</dt>
            <dd>{{ dash(currentExpiresAt) }}</dd>
          </div>
          <div class="meta-item">
            <dt>备注</dt>
            <dd>{{ dash(currentNote) }}</dd>
          </div>
        </dl>
      </section>

      <section class="panel">
        <div class="panel-head">
          <h2>最近创建的赛事</h2>
        </div>
        <p v-if="!detail.recentTournaments || !detail.recentTournaments.length" class="empty-state">
          该用户还没有创建过赛事
        </p>
        <div v-else class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>名称</th>
                <th>状态</th>
                <th>归档</th>
                <th>创建时间</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="item in detail.recentTournaments" :key="item.id">
                <td>
                  <RouterLink class="table-tournament-link" :to="`/ops/tournaments/${item.id}`">
                    {{ dash(item.name) }}
                  </RouterLink>
                </td>
                <td>{{ tournamentStatusOf(item.status) }}</td>
                <td>{{ item.archived ? '已归档' : '未归档' }}</td>
                <td>{{ dash(item.createTime) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </template>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import { opsSetUserAiImport, opsUser } from '../../services/opsApi'

const route = useRoute()

const detail = ref(null)
const loading = ref(false)
const error = ref('')

const saving = ref(false)
const saveError = ref('')
const savedNotice = ref('')

const form = reactive({
  enabled: false,
  expiresAtDate: '',
  note: '',
})

const TOURNAMENT_STATUS_TEXT = { 0: '未开始', 1: '进行中', 2: '已结束' }

const currentExpiresAt = computed(() => detail.value?.aiImportExpiresAt ?? null)
const currentGrantedAt = computed(() => detail.value?.aiImportGrantedAt ?? null)
const currentNote = computed(() => detail.value?.aiImportNote ?? null)

const grantStatusText = computed(() => {
  const d = detail.value
  if (!d) return '—'
  if (!d.aiImportEnabled) return '无资格'
  if (d.aiImportExpiresAt && isPast(d.aiImportExpiresAt)) return '已到期'
  return '有资格'
})

function dash(value) {
  return value === null || value === undefined || value === '' ? '—' : value
}

function isPast(timeText) {
  if (!timeText) return false
  const parsed = new Date(String(timeText).replace(' ', 'T')).getTime()
  return !Number.isNaN(parsed) && parsed < Date.now()
}

function tournamentStatusOf(status) {
  return TOURNAMENT_STATUS_TEXT[status] ?? `状态 ${dash(status)}`
}

function fillFormFromDetail() {
  const d = detail.value || {}
  form.enabled = !!d.aiImportEnabled
  form.expiresAtDate = d.aiImportExpiresAt ? String(d.aiImportExpiresAt).slice(0, 10) : ''
  form.note = d.aiImportNote || ''
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    detail.value = await opsUser(route.params.id)
    fillFormFromDetail()
    savedNotice.value = ''
    saveError.value = ''
  } catch (err) {
    error.value = err?.message || '加载用户详情失败'
  } finally {
    loading.value = false
  }
}

async function saveAiImport() {
  saving.value = true
  saveError.value = ''
  savedNotice.value = ''
  try {
    const data = await opsSetUserAiImport(route.params.id, {
      enabled: form.enabled,
      expiresAt: form.expiresAtDate ? `${form.expiresAtDate} 23:59:59` : null,
      note: form.note.trim() ? form.note.trim() : null,
    })
    detail.value = {
      ...detail.value,
      aiImportEnabled: !!data?.aiImportEnabled,
      aiImportExpiresAt: data?.aiImportExpiresAt ?? null,
      aiImportGrantedAt: data?.aiImportGrantedAt ?? null,
      aiImportNote: data?.aiImportNote ?? null,
    }
    fillFormFromDetail()
    savedNotice.value = '已保存 AI 一键建赛资格'
  } catch (err) {
    saveError.value = err?.message || '保存 AI 资格失败'
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.ops-detail-stack {
  display: grid;
  gap: 16px;
}

.ops-avatar {
  width: 32px;
  height: 32px;
  border-radius: 50%;
  object-fit: cover;
  vertical-align: middle;
}

.ops-save-row {
  display: flex;
  align-items: center;
  gap: 12px;
}

.ops-grant-meta {
  margin-top: 16px;
}
</style>
