<template>
  <section class="panel">
    <div class="panel-head">
      <h2>AI 草稿</h2>
      <button class="ghost-action small" :disabled="loading" @click="refresh">刷新</button>
    </div>

    <div class="toolbar">
      <input v-model.trim="userIdFilter" placeholder="按用户 ID 精确筛选，回车确认" @keyup.enter="search" />
      <select v-model="statusFilter" @change="search">
        <option value="">状态：全部</option>
        <option value="EDITING">EDITING</option>
        <option value="SUBMITTED">SUBMITTED</option>
        <option value="EXPIRED">EXPIRED</option>
      </select>
    </div>

    <p v-if="error" class="error-text">{{ error }}</p>
    <p v-else-if="loading" class="muted">加载中...</p>
    <p v-else-if="!items.length" class="empty-state">暂无 AI 草稿</p>

    <div v-else class="table-wrap">
      <table>
        <thead>
          <tr>
            <th>ID</th>
            <th>任务 ID</th>
            <th>用户昵称</th>
            <th>显示名</th>
            <th>状态</th>
            <th>提交赛事</th>
            <th>过期时间</th>
            <th>创建时间</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in items" :key="row.id">
            <td>{{ dash(row.id) }}</td>
            <td>{{ dash(row.jobId) }}</td>
            <td>{{ dash(row.userNickname) }}</td>
            <td>{{ dash(row.displayName) }}</td>
            <td>{{ dash(row.status) }}</td>
            <td>
              <RouterLink
                v-if="row.submittedTournamentId"
                class="table-tournament-link"
                :to="`/ops/tournaments/${row.submittedTournamentId}`"
              >
                {{ row.submittedTournamentId }}
              </RouterLink>
              <span v-else>—</span>
            </td>
            <td>{{ dash(row.expiresAt) }}</td>
            <td>{{ dash(row.createdAt) }}</td>
          </tr>
        </tbody>
      </table>
    </div>

    <OpsPager v-if="total > 0" :page="page" :size="size" :total="total" @change="onPageChange" />
  </section>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { RouterLink } from 'vue-router'
import { opsAiDrafts } from '../../services/opsApi'
import OpsPager from '../../components/ops/OpsPager.vue'

const PAGE_SIZE = 20

const statusFilter = ref('')
const userIdFilter = ref('')
const items = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(PAGE_SIZE)
const loading = ref(false)
const error = ref('')

function dash(value) {
  return value === null || value === undefined || value === '' ? '—' : value
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const data = await opsAiDrafts({
      status: statusFilter.value,
      userId: userIdFilter.value,
      page: page.value,
      size: size.value,
    })
    items.value = data?.items || []
    total.value = data?.total || 0
  } catch (err) {
    error.value = err?.message || '加载 AI 草稿失败'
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

onMounted(load)
</script>
