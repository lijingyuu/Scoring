<template>
  <section class="panel">
    <div class="panel-head">
      <h2>回收站</h2>
      <button class="ghost-action small" :disabled="loading" @click="refresh">刷新</button>
    </div>

    <p v-if="restoreNotice" class="success-text">{{ restoreNotice }}</p>

    <p v-if="error" class="error-text">{{ error }}</p>
    <p v-else-if="loading" class="muted">加载中...</p>
    <p v-else-if="!items.length" class="empty-state">回收站暂无快照</p>

    <div v-else class="table-wrap">
      <table>
        <thead>
          <tr>
            <th>快照 ID</th>
            <th>赛事 ID</th>
            <th>名称</th>
            <th>行数</th>
            <th>状态</th>
            <th>删除人</th>
            <th>删除时间</th>
            <th>恢复时间</th>
            <th>操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="item in items" :key="item.id">
            <td>{{ item.id }}</td>
            <td>{{ item.targetId }}</td>
            <td><strong>{{ dash(item.displayName) }}</strong></td>
            <td>{{ item.rowCount ?? 0 }}</td>
            <td>{{ trashStatusText(item.status) }}</td>
            <td>{{ dash(item.createdBy) }}</td>
            <td>{{ dash(item.createdAt) }}</td>
            <td>{{ dash(item.restoredAt) }}</td>
            <td class="ops-actions">
              <button
                v-if="item.status === 'DELETED'"
                class="ghost-action small"
                :disabled="restoring"
                @click="askRestore(item)"
              >
                恢复
              </button>
              <span v-else>—</span>
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <OpsPager v-if="total > 0" :page="page" :size="size" :total="total" @change="onPageChange" />

    <ConfirmDialog
      :visible="!!pendingRestore"
      title="确认恢复"
      :message="restoreMessage"
      confirm-text="确认恢复"
      :loading="restoring"
      :error="restoreError"
      @cancel="closeRestore"
      @confirm="confirmRestore"
    />
  </section>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { opsRestore, opsTrash } from '../../services/opsApi'
import OpsPager from '../../components/ops/OpsPager.vue'
import ConfirmDialog from '../../components/manage/ConfirmDialog.vue'

const PAGE_SIZE = 20

const TRASH_STATUS_TEXT = { DELETED: '可恢复', RESTORED: '已恢复' }

const items = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(PAGE_SIZE)
const loading = ref(false)
const error = ref('')

const pendingRestore = ref(null)
const restoring = ref(false)
const restoreError = ref('')
const restoreNotice = ref('')

const restoreMessage = computed(() => [
  `确认恢复快照 #${pendingRestore.value?.id ?? ''}（赛事「${dash(pendingRestore.value?.displayName)}」）吗？`,
  '恢复后将还原快照内的赛事数据，恢复的赛事保持归档状态。',
])

function dash(value) {
  return value === null || value === undefined || value === '' ? '—' : value
}

/** DELETED=可恢复 / RESTORED=已恢复，未知显示原值 */
function trashStatusText(status) {
  const text = TRASH_STATUS_TEXT[status]
  return text === undefined ? String(status ?? '—') : text
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const data = await opsTrash({ page: page.value, size: size.value })
    items.value = data?.items || []
    total.value = data?.total || 0
  } catch (err) {
    error.value = err?.message || '加载回收站失败'
  } finally {
    loading.value = false
  }
}

function refresh() {
  load()
}

function onPageChange(nextPage) {
  page.value = nextPage
  load()
}

function askRestore(item) {
  restoreNotice.value = ''
  restoreError.value = ''
  pendingRestore.value = item
}

function closeRestore() {
  if (restoring.value) return
  pendingRestore.value = null
  restoreError.value = ''
}

/** 二次确认后调恢复接口；后端 409（快照不可恢复 / 目标赛事已存在）在对话框内展示原样 message */
async function confirmRestore() {
  const target = pendingRestore.value
  if (!target || restoring.value) return
  restoring.value = true
  restoreError.value = ''
  try {
    const data = await opsRestore(target.id)
    pendingRestore.value = null
    restoreNotice.value = `已恢复 ${data?.restoredRows ?? 0} 行`
    await load()
  } catch (err) {
    restoreError.value = err?.message || '恢复失败'
  } finally {
    restoring.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.ops-actions {
  white-space: nowrap;
}
</style>
