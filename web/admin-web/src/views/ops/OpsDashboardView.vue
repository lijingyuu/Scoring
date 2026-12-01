<template>
  <p v-if="error" class="error-text">{{ error }}</p>
  <p v-else-if="loading" class="muted">加载中...</p>

  <template v-else>
    <section class="panel">
      <div class="panel-head">
        <h2>运维总览</h2>
        <button class="ghost-action small" :disabled="loading" @click="refresh">刷新</button>
      </div>

      <div class="ops-stat-grid">
        <div class="ops-stat-card">
          <span class="ops-stat-value">{{ statUsers }}</span>
          <span class="ops-stat-label">用户</span>
        </div>
        <div class="ops-stat-card">
          <span class="ops-stat-value">{{ statTournaments }}</span>
          <span class="ops-stat-label">赛事总数</span>
        </div>
        <div class="ops-stat-card">
          <span class="ops-stat-value">{{ statTournamentsNotStarted }}</span>
          <span class="ops-stat-label">赛事未开始</span>
        </div>
        <div class="ops-stat-card">
          <span class="ops-stat-value">{{ statTournamentsInProgress }}</span>
          <span class="ops-stat-label">赛事进行中</span>
        </div>
        <div class="ops-stat-card">
          <span class="ops-stat-value">{{ statTournamentsFinished }}</span>
          <span class="ops-stat-label">赛事已结束</span>
        </div>
        <div class="ops-stat-card">
          <span class="ops-stat-value">{{ statArchivedTournaments }}</span>
          <span class="ops-stat-label">已归档赛事</span>
        </div>
        <div class="ops-stat-card">
          <span class="ops-stat-value">{{ statMatches }}</span>
          <span class="ops-stat-label">比赛总数</span>
        </div>
        <div class="ops-stat-card">
          <span class="ops-stat-value">{{ statEnabledAiUsers }}</span>
          <span class="ops-stat-label">有 AI 资格用户</span>
        </div>
        <div class="ops-stat-card">
          <span class="ops-stat-value">{{ statAiJobsToday }}</span>
          <span class="ops-stat-label">AI 任务（今日）</span>
        </div>
        <div class="ops-stat-card">
          <span class="ops-stat-value">{{ statAiJobsTotal }}</span>
          <span class="ops-stat-label">AI 任务（累计）</span>
        </div>
      </div>
    </section>

    <section class="panel">
      <div class="panel-head">
        <h2>最近操作</h2>
      </div>

      <p v-if="!recentAudits.length" class="empty-state">暂无审计记录</p>
      <div v-else class="table-wrap">
        <table>
          <thead>
            <tr>
              <th>时间</th>
              <th>管理员</th>
              <th>动作</th>
              <th>对象</th>
              <th>结果</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in recentAudits" :key="row.id">
              <td>{{ dash(row.createdAt) }}</td>
              <td>{{ dash(row.adminUsername) }}</td>
              <td>{{ dash(row.action) }}</td>
              <td class="ops-break">{{ dash(row.targetType) }} / {{ dash(row.targetId) }}</td>
              <td>
                <span :class="row.result === 'OK' ? 'result-ok' : 'result-failed'">
                  {{ dash(row.result) }}
                </span>
              </td>
              <td class="ops-actions">
                <RouterLink class="ghost-action small" to="/ops/audit">查看审计</RouterLink>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
  </template>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { RouterLink } from 'vue-router'
import { opsOverview } from '../../services/opsApi'

const overview = ref(null)
const loading = ref(false)
const error = ref('')

const recentAudits = computed(() => overview.value?.recentAudits || [])

const statUsers = computed(() => overview.value?.users ?? 0)
const statTournaments = computed(() => overview.value?.tournaments ?? 0)
const statTournamentsNotStarted = computed(
  () => Number(overview.value?.tournamentsByStatus?.['0']) || 0,
)
const statTournamentsInProgress = computed(
  () => Number(overview.value?.tournamentsByStatus?.['1']) || 0,
)
const statTournamentsFinished = computed(
  () => Number(overview.value?.tournamentsByStatus?.['2']) || 0,
)
const statArchivedTournaments = computed(() => overview.value?.archivedTournaments ?? 0)
const statMatches = computed(() => overview.value?.matches ?? 0)
const statEnabledAiUsers = computed(() => overview.value?.enabledAiUsers ?? 0)
const statAiJobsToday = computed(() => overview.value?.aiJobsToday ?? 0)
const statAiJobsTotal = computed(() => overview.value?.aiJobsTotal ?? 0)

function dash(value) {
  return value === null || value === undefined || value === '' ? '—' : value
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    overview.value = await opsOverview()
  } catch (err) {
    error.value = err?.message || '加载总览数据失败'
  } finally {
    loading.value = false
  }
}

function refresh() {
  load()
}

onMounted(load)
</script>

<style scoped>
.ops-stat-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(150px, 1fr));
  gap: 12px;
}

.ops-stat-card {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 14px 16px;
  border: 1px solid var(--line);
  border-radius: 8px;
  background: var(--panel);
}

.ops-stat-value {
  font-size: 22px;
  font-weight: 800;
  color: var(--heading);
}

.ops-stat-label {
  font-size: 12px;
  color: var(--muted);
}

.ops-actions {
  white-space: nowrap;
}

.result-ok {
  color: var(--success);
  font-weight: 700;
}

.result-failed {
  color: var(--danger);
  font-weight: 700;
}

.ops-break {
  word-break: break-all;
}
</style>
