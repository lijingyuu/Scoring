<template>
  <section class="panel draft-list">
    <div class="panel-head">
      <h2>我的草稿</h2>
      <button class="ghost-action small" type="button" @click="$emit('refresh')">刷新</button>
    </div>
    <p class="muted list-hint">草稿有效期 7 天，到期原始文件物理删除；EDITING 可续核复核，EXPIRED 需重新上传。</p>
    <p v-if="!drafts.length" class="muted">还没有导入草稿：上传秩序册并完成解析后，草稿会出现在这里。</p>
    <table v-else class="draft-table">
      <thead>
        <tr>
          <th>草稿</th>
          <th>状态</th>
          <th>更新时间</th>
          <th>到期时间</th>
          <th>操作</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="item in drafts" :key="item.id">
          <td class="mono">#{{ item.id }}</td>
          <td>
            <span class="status-badge" :class="statusClass(item.status)">{{ statusLabel(item.status) }}</span>
            <span v-if="item.status === 'SUBMITTED' && item.submittedTournamentId != null" class="muted">
              · 赛事 #{{ item.submittedTournamentId }}
            </span>
          </td>
          <td class="muted">{{ item.updatedAt || '—' }}</td>
          <td class="muted">{{ item.expiresAt || '—' }}</td>
          <td>
            <RouterLink
              v-if="item.status === 'EDITING'"
              class="text-action"
              :to="`/ai-import/drafts/${item.id}`"
            >续核复核</RouterLink>
            <RouterLink
              v-else-if="item.status === 'SUBMITTED' && item.submittedTournamentId != null"
              class="text-action"
              :to="`/tournaments/${item.submittedTournamentId}/schedule`"
            >打开赛事</RouterLink>
            <span v-else class="muted">已过期，请重新上传</span>
          </td>
        </tr>
      </tbody>
    </table>
  </section>
</template>

<script setup>
// 「我的草稿」列表（GET /drafts）：EDITING 续核入口 / SUBMITTED 跳赛事 / EXPIRED 过期灰态。
import { RouterLink } from 'vue-router'

defineProps({
  drafts: { type: Array, default: () => [] },
})

defineEmits(['refresh'])

function statusLabel(status) {
  return { EDITING: '复核中', SUBMITTED: '已建赛', EXPIRED: '已过期' }[status] || status
}
function statusClass(status) {
  return {
    EDITING: 'status-editing',
    SUBMITTED: 'status-submitted',
    EXPIRED: 'status-expired',
  }[status] || ''
}
</script>

<style scoped>
.list-hint {
  margin: 6px 0 10px;
  font-size: 12px;
}
.draft-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
}
.draft-table th,
.draft-table td {
  border: 1px solid var(--line);
  padding: 5px 8px;
  text-align: left;
}
.draft-table th {
  background: var(--panel-strong);
  font-size: 12.5px;
}
.mono {
  font-family: Consolas, 'Courier New', monospace;
}
.status-badge {
  display: inline-block;
  font-size: 11.5px;
  line-height: 16px;
  padding: 0 6px;
  border: 1px solid currentColor;
  font-family: Consolas, 'Courier New', monospace;
}
.status-editing { color: var(--accent); }
.status-submitted { color: var(--success); }
.status-expired { color: var(--muted); }
</style>
