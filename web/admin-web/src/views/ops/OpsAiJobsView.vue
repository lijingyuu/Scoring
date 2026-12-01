<template>
  <section class="panel">
    <div class="panel-head">
      <h2>AI 任务</h2>
      <button class="ghost-action small" :disabled="loading" @click="refresh">刷新</button>
    </div>

    <p v-if="configError" class="error-text">配置加载失败：{{ configError }}</p>
    <p v-else-if="config" class="muted ops-config-line">
      每人每日解析上限 {{ config.dailyParsePerUser ?? '—' }} 次 ·
      单文件上限 {{ config.maxFileMb ?? '—' }} MB ·
      页数上限 {{ config.maxPages ?? '—' }} 页 ·
      存储目录 {{ dash(config.storageDirectory) }} ·
      过期清理 {{ config.purgeEnabled ? '已开启' : '已关闭' }} ·
      主模型 {{ config.primaryProviderConfigured ? '已配置' : '未配置' }}
    </p>

    <div class="toolbar">
      <input v-model.trim="userIdFilter" placeholder="按用户 ID 精确筛选，回车确认" @keyup.enter="search" />
      <select v-model="statusFilter" @change="search">
        <option value="">状态：全部</option>
        <option value="PENDING">PENDING</option>
        <option value="PARSING">PARSING</option>
        <option value="COMPLETED">COMPLETED</option>
        <option value="FAILED">FAILED</option>
      </select>
    </div>

    <p v-if="error" class="error-text">{{ error }}</p>
    <p v-else-if="loading" class="muted">加载中...</p>
    <p v-else-if="!items.length" class="empty-state">暂无 AI 任务</p>

    <div v-else class="table-wrap">
      <table>
        <thead>
          <tr>
            <th>ID</th>
            <th>用户昵称</th>
            <th>状态</th>
            <th>docType</th>
            <th>文件名</th>
            <th>页数</th>
            <th>错误码</th>
            <th>模型</th>
            <th>创建时间</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in items" :key="row.id">
            <td>{{ dash(row.id) }}</td>
            <td>{{ dash(row.userNickname) }}</td>
            <td>{{ dash(row.status) }}</td>
            <td>{{ dash(row.docType) }}</td>
            <td class="ops-file-name">{{ dash(row.fileName) }}</td>
            <td>{{ row.pageCount ?? '—' }}</td>
            <td>{{ dash(row.errorCode) }}</td>
            <td>
              <div>{{ dash(row.modelGl) }}</div>
              <div v-if="row.modelDs" class="muted">DS: {{ row.modelDs }}</div>
            </td>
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
import { opsAiConfig, opsAiJobs } from '../../services/opsApi'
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

const config = ref(null)
const configError = ref('')

function dash(value) {
  return value === null || value === undefined || value === '' ? '—' : value
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const data = await opsAiJobs({
      status: statusFilter.value,
      userId: userIdFilter.value,
      page: page.value,
      size: size.value,
    })
    items.value = data?.items || []
    total.value = data?.total || 0
  } catch (err) {
    error.value = err?.message || '加载 AI 任务失败'
  } finally {
    loading.value = false
  }
}

async function loadConfig() {
  configError.value = ''
  try {
    config.value = await opsAiConfig()
  } catch (err) {
    configError.value = err?.message || '加载配置失败'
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

onMounted(() => {
  load()
  loadConfig()
})
</script>

<style scoped>
.ops-config-line {
  margin-bottom: 12px;
  line-height: 1.8;
}

.ops-file-name {
  max-width: 240px;
  overflow-wrap: anywhere;
}
</style>
