<template>
  <section class="panel">
    <div class="panel-head">
      <h2>赛事</h2>
      <button class="ghost-action small" :disabled="loading" @click="refresh">刷新</button>
    </div>

    <div class="toolbar ops-toolbar">
      <input v-model.trim="keyword" placeholder="搜索名称 / 地点 / ID / 创建者昵称，回车确认" @keyup.enter="search" />
      <select v-model="statusFilter" @change="search">
        <option value="">状态：全部</option>
        <option value="0">未开始</option>
        <option value="1">进行中</option>
        <option value="2">已结束</option>
      </select>
      <select v-model="archivedFilter" @change="search">
        <option value="">归档：全部</option>
        <option value="false">未归档</option>
        <option value="true">已归档</option>
      </select>
      <input
        v-model.trim="creatorId"
        class="ops-creator-input"
        placeholder="创建者 ID，回车确认"
        @keyup.enter="search"
      />
    </div>

    <p v-if="error" class="error-text">{{ error }}</p>
    <p v-else-if="loading" class="muted">加载中...</p>
    <p v-else-if="!items.length" class="empty-state">暂无赛事数据</p>

    <div v-else class="table-wrap">
      <table>
        <thead>
          <tr>
            <th>名称</th>
            <th>地点</th>
            <th>状态</th>
            <th>归档</th>
            <th>赛制</th>
            <th>创建者</th>
            <th>组别/选手/比赛</th>
            <th>创建时间</th>
            <th>操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in items" :key="row.id">
            <td>
              <RouterLink class="table-tournament-link" :to="`/ops/tournaments/${row.id}`">
                <strong>{{ dash(row.name) }}</strong>
              </RouterLink>
            </td>
            <td>{{ dash(row.location) }}</td>
            <td>{{ tournamentStatusText(row.status) }}</td>
            <td>{{ row.archived ? '已归档' : '未归档' }}</td>
            <td>{{ formatText(row) }}</td>
            <td>{{ dash(row.creatorNickname) }}</td>
            <td>{{ row.divisionCount ?? 0 }} / {{ row.playerCount ?? 0 }} / {{ row.matchCount ?? 0 }}</td>
            <td>{{ dash(row.createTime) }}</td>
            <td class="ops-actions">
              <button
                class="ghost-action small"
                :disabled="rowBusyId === row.id"
                @click="toggleArchive(row)"
              >
                {{ row.archived ? '取消归档' : '归档' }}
              </button>
            </td>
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
import { opsSetTournamentArchive, opsTournaments } from '../../services/opsApi'
import OpsPager from '../../components/ops/OpsPager.vue'

const PAGE_SIZE = 20

const TOURNAMENT_STATUS_TEXT = { 0: '未开始', 1: '进行中', 2: '已结束' }

const keyword = ref('')
const statusFilter = ref('')
const archivedFilter = ref('')
const creatorId = ref('')

const items = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(PAGE_SIZE)
const loading = ref(false)
const error = ref('')
const rowBusyId = ref(null)

function dash(value) {
  return value === null || value === undefined || value === '' ? '—' : value
}

/** 状态数字映射中文，未知显示原值 */
function tournamentStatusText(status) {
  const text = TOURNAMENT_STATUS_TEXT[status]
  return text === undefined ? String(status ?? '—') : text
}

/** 赛制：项目 / 类型 / 参赛单位，缺失的字段跳过 */
function formatText(row) {
  const parts = [row.sportType, row.tournamentType, row.participantType].filter(
    (part) => part !== null && part !== undefined && part !== '',
  )
  return parts.length ? parts.join(' / ') : '—'
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const data = await opsTournaments({
      keyword: keyword.value,
      status: statusFilter.value,
      archived: archivedFilter.value,
      creatorId: creatorId.value,
      page: page.value,
      size: size.value,
    })
    items.value = data?.items || []
    total.value = data?.total || 0
  } catch (err) {
    error.value = err?.message || '加载赛事列表失败'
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

/** 归档/取消归档：直接 PUT（契约：不受 status=2 限制），成功后就地更新该行 */
async function toggleArchive(row) {
  rowBusyId.value = row.id
  error.value = ''
  try {
    const data = await opsSetTournamentArchive(row.id, !row.archived)
    row.archived = !!data?.archived
  } catch (err) {
    error.value = err?.message || '更新归档状态失败'
  } finally {
    rowBusyId.value = null
  }
}

onMounted(load)
</script>

<style scoped>
.ops-toolbar select {
  flex: 0 0 132px;
  width: auto;
}

.ops-toolbar .ops-creator-input {
  flex: 0 0 220px;
}

.ops-actions {
  white-space: nowrap;
}
</style>
