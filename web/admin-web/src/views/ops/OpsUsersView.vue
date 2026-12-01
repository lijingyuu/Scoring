<template>
  <section class="panel">
    <div class="panel-head">
      <h2>用户</h2>
      <button class="ghost-action small" :disabled="loading" @click="refresh">刷新</button>
    </div>

    <div class="toolbar">
      <input
        v-model.trim="keyword"
        placeholder="搜索昵称 / 用户名 / openid / ID，回车确认"
        @keyup.enter="search"
      />
      <select v-model="aiImportFilter" @change="search">
        <option value="all">AI 资格：全部</option>
        <option value="enabled">有资格</option>
        <option value="disabled">无资格</option>
      </select>
    </div>

    <p v-if="error" class="error-text">{{ error }}</p>
    <p v-else-if="loading" class="muted">加载中...</p>
    <p v-else-if="!items.length" class="empty-state">暂无用户数据</p>

    <div v-else class="table-wrap">
      <table>
        <thead>
          <tr>
            <th>
              <input type="checkbox" :checked="allSelected" @change="toggleSelectAll($event)" />
            </th>
            <th>昵称</th>
            <th>用户名</th>
            <th>openid</th>
            <th>创建赛事</th>
            <th>AI 资格</th>
            <th>到期时间</th>
            <th>注册时间</th>
            <th>操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in items" :key="row.id">
            <td>
              <input
                type="checkbox"
                :checked="selected.includes(row.id)"
                @change="toggleSelect(row.id, $event)"
              />
            </td>
            <td>{{ dash(row.nickname) }}</td>
            <td>{{ dash(row.username) }}</td>
            <td>{{ dash(row.openidMasked) }}</td>
            <td>{{ row.tournamentCount ?? 0 }}</td>
            <td>{{ aiStatusOf(row) }}</td>
            <td>{{ dash(row.aiImportExpiresAt) }}</td>
            <td>{{ dash(row.createTime) }}</td>
            <td class="ops-actions">
              <RouterLink class="text-action" :to="`/ops/users/${row.id}`">详情</RouterLink>
              <button
                class="ghost-action small"
                :disabled="rowBusyId === row.id"
                @click="toggleAiImport(row)"
              >
                {{ row.aiImportEnabled ? '取消' : '开通' }}
              </button>
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <OpsPager v-if="total > 0" :page="page" :size="size" :total="total" @change="onPageChange" />

    <div class="ops-batch-bar">
      <span class="muted">已选 {{ selected.length }} 个用户</span>
      <button class="secondary-action small" :disabled="!selected.length || batchBusy" @click="batchSetAiImport(true)">
        批量开通
      </button>
      <button class="secondary-action small" :disabled="!selected.length || batchBusy" @click="batchSetAiImport(false)">
        批量取消
      </button>
      <span v-if="batchError" class="error-text">{{ batchError }}</span>
      <span v-if="batchNotice" class="success-text">{{ batchNotice }}</span>
    </div>
  </section>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { RouterLink } from 'vue-router'
import { opsBatchAiImport, opsSetUserAiImport, opsUsers } from '../../services/opsApi'
import OpsPager from '../../components/ops/OpsPager.vue'

const PAGE_SIZE = 20

const keyword = ref('')
const aiImportFilter = ref('all')
const items = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(PAGE_SIZE)
const loading = ref(false)
const error = ref('')

const selected = ref([])
const batchBusy = ref(false)
const batchError = ref('')
const batchNotice = ref('')

const rowBusyId = ref(null)

const allSelected = computed(() => {
  return items.value.length > 0 && items.value.every((row) => selected.value.includes(row.id))
})

function dash(value) {
  return value === null || value === undefined || value === '' ? '—' : value
}

function isPast(timeText) {
  if (!timeText) return false
  const parsed = new Date(String(timeText).replace(' ', 'T')).getTime()
  return !Number.isNaN(parsed) && parsed < Date.now()
}

function aiStatusOf(row) {
  if (!row.aiImportEnabled) return '无资格'
  if (row.aiImportExpiresAt && isPast(row.aiImportExpiresAt)) return '已到期'
  return '有资格'
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const data = await opsUsers({
      keyword: keyword.value,
      aiImport: aiImportFilter.value,
      page: page.value,
      size: size.value,
    })
    items.value = data?.items || []
    total.value = data?.total || 0
    selected.value = []
  } catch (err) {
    error.value = err?.message || '加载用户列表失败'
  } finally {
    loading.value = false
  }
}

function search() {
  page.value = 1
  load()
}

function refresh() {
  load()
}

function onPageChange(nextPage) {
  page.value = nextPage
  load()
}

function toggleSelect(id, event) {
  if (event.target.checked) {
    selected.value = [...selected.value, id]
  } else {
    selected.value = selected.value.filter((existing) => existing !== id)
  }
  batchError.value = ''
  batchNotice.value = ''
}

function toggleSelectAll(event) {
  selected.value = event.target.checked ? items.value.map((row) => row.id) : []
  batchError.value = ''
  batchNotice.value = ''
}

async function toggleAiImport(row) {
  rowBusyId.value = row.id
  batchError.value = ''
  batchNotice.value = ''
  try {
    const data = await opsSetUserAiImport(row.id, { enabled: !row.aiImportEnabled })
    row.aiImportEnabled = !!data?.aiImportEnabled
    row.aiImportExpiresAt = data?.aiImportExpiresAt ?? null
  } catch (err) {
    error.value = err?.message || '更新 AI 资格失败'
  } finally {
    rowBusyId.value = null
  }
}

async function batchSetAiImport(enabled) {
  if (!selected.value.length) return
  batchBusy.value = true
  batchError.value = ''
  batchNotice.value = ''
  try {
    const data = await opsBatchAiImport({ userIds: selected.value, enabled })
    batchNotice.value = `已${enabled ? '开通' : '取消'} ${data?.updated ?? 0} 个用户的 AI 资格`
    await load()
  } catch (err) {
    batchError.value = err?.message || '批量更新失败'
  } finally {
    batchBusy.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.ops-batch-bar {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 12px;
}

.ops-actions {
  white-space: nowrap;
}

.ops-actions .text-action {
  margin-right: 8px;
}
</style>
