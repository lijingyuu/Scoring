<template>
  <section class="panel">
    <div class="panel-head">
      <h2>审计日志</h2>
      <button class="ghost-action small" :disabled="loading" @click="refresh">刷新</button>
    </div>

    <div class="toolbar ops-toolbar">
      <input
        v-model.trim="actionFilter"
        class="ops-audit-input"
        placeholder="动作（精确匹配），回车确认"
        @keyup.enter="search"
      />
      <input
        v-model.trim="targetTypeFilter"
        class="ops-audit-input"
        placeholder="对象类型（精确匹配），回车确认"
        @keyup.enter="search"
      />
      <input
        v-model.trim="targetIdFilter"
        class="ops-audit-input"
        placeholder="对象 ID（精确匹配），回车确认"
        @keyup.enter="search"
      />
    </div>

    <p v-if="error" class="error-text">{{ error }}</p>
    <p v-else-if="loading" class="muted">加载中...</p>
    <p v-else-if="!items.length" class="empty-state">暂无审计记录</p>

    <div v-else class="table-wrap">
      <table>
        <thead>
          <tr>
            <th>ID</th>
            <th>时间</th>
            <th>管理员</th>
            <th>动作</th>
            <th>对象</th>
            <th>结果</th>
            <th>IP</th>
            <th>摘要</th>
            <th>快照路径</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in items" :key="row.id">
            <td>{{ row.id }}</td>
            <td>{{ dash(row.createdAt) }}</td>
            <td>{{ dash(row.adminUsername) }}</td>
            <td class="ops-break">{{ dash(row.action) }}</td>
            <td class="ops-break">{{ dash(row.targetType) }} / {{ dash(row.targetId) }}</td>
            <td>
              <span :class="row.result === 'OK' ? 'result-ok' : 'result-failed'">
                {{ dash(row.result) }}
              </span>
            </td>
            <td>{{ dash(row.clientIp) }}</td>
            <td class="ops-summary-cell">
              <details v-if="summaryFull(row)" class="ops-summary">
                <summary>{{ summaryPreview(row) }}</summary>
                <pre class="ops-summary-json">{{ summaryFull(row) }}</pre>
              </details>
              <template v-else>{{ dash(row.summary) }}</template>
            </td>
            <td class="ops-break">{{ dash(row.snapshotPath) }}</td>
          </tr>
        </tbody>
      </table>
    </div>

    <OpsPager v-if="total > 0" :page="page" :size="size" :total="total" @change="onPageChange" />
  </section>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { opsAuditLogs } from '../../services/opsApi'
import OpsPager from '../../components/ops/OpsPager.vue'

const PAGE_SIZE = 20

const actionFilter = ref('')
const targetTypeFilter = ref('')
const targetIdFilter = ref('')

const items = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(PAGE_SIZE)
const loading = ref(false)
const error = ref('')

function dash(value) {
  return value === null || value === undefined || value === '' ? '—' : value
}

/** 摘要为 JSON 对象时返回格式化后的完整 JSON（非空表示走可展开 details），字符串或空返回 '' */
function summaryFull(row) {
  const summary = row?.summary
  if (summary === null || summary === undefined || summary === '' || typeof summary === 'string') {
    return ''
  }
  return JSON.stringify(summary, null, 2)
}

/** 对象摘要的单行预览：JSON.stringify 后截断 120 字 */
function summaryPreview(row) {
  const full = JSON.stringify(row?.summary ?? null)
  return full.length > 120 ? `${full.slice(0, 120)}…` : full
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const data = await opsAuditLogs({
      action: actionFilter.value,
      targetType: targetTypeFilter.value,
      targetId: targetIdFilter.value,
      page: page.value,
      size: size.value,
    })
    items.value = data?.items || []
    total.value = data?.total || 0
  } catch (err) {
    error.value = err?.message || '加载审计日志失败'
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

<style scoped>
.ops-toolbar .ops-audit-input {
  flex: 0 0 220px;
}

.ops-break {
  word-break: break-all;
}

.result-ok {
  color: var(--success);
  font-weight: 700;
}

.result-failed {
  color: var(--danger);
  font-weight: 700;
}

.ops-summary-cell {
  max-width: 320px;
}

.ops-summary summary {
  cursor: pointer;
  color: var(--muted);
  font-size: 13px;
  word-break: break-all;
}

.ops-summary-json {
  margin: 8px 0 0;
  padding: 10px;
  font-size: 12px;
  line-height: 1.5;
  white-space: pre-wrap;
  word-break: break-all;
  border: 1px solid var(--line);
  border-radius: 6px;
  background: rgba(var(--tint-rgb), 0.04);
  color: var(--text);
}
</style>
