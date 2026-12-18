<template>
  <div class="table-wrap">
    <table v-if="items.length">
      <thead>
        <tr>
          <th>赛事名称</th>
          <th>项目</th>
          <th>赛制</th>
          <th>状态</th>
          <th>收藏</th>
          <th :aria-sort="descending ? 'descending' : 'ascending'">
            <button type="button" @click="$emit('sort')">创建时间 {{ descending ? '↓' : '↑' }}</button>
          </th>
          <th class="actions-title">操作</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="item in items" :key="item.id" @click="openCard($event, item)">
          <td class="name-cell">
            <div class="event-title">
              <div class="sport-icon" :class="{ volley: item.sportType === 1 }">
                <UiIcon :name="item.sportType === 1 ? 'ball' : 'shuttle'" :size="22" />
              </div>
              <div>
                <RouterLink class="table-tournament-link" :to="`/tournaments/${item.id}/schedule`">
                  <strong>{{ item.name }}</strong>
                </RouterLink>
                <span class="location"><UiIcon name="pin" :size="13" />{{ item.location || '未填写地点' }}</span>
              </div>
            </div>
          </td>
          <td class="sport">{{ sportText(item) }}</td>
          <td class="format">{{ typeText(item) }}</td>
          <td class="event-state"><span class="event-status" :class="'status-' + item.status">{{ statusText(item.status) }}</span></td>
          <td class="favorites"><UiIcon name="star" :size="14" /> {{ item.favoriteCount || 0 }}</td>
          <td class="created-at"><time :title="formatTime(item.createTime)">{{ formatTime(item.createTime).slice(0, 10) }}</time></td>
          <td class="actions">
            <div>
              <RouterLink class="text-action" :to="`/tournaments/${item.id}/schedule`">查看赛程</RouterLink>
              <slot name="actions" :item="item"></slot>
            </div>
          </td>
        </tr>
      </tbody>
    </table>
    <div v-else class="no-events" role="status">
      <UiIcon name="trophy" :size="34" />
      <p>{{ emptyText }}</p>
      <slot name="empty" />
    </div>
  </div>
</template>

<script setup>
import UiIcon from './UiIcon.vue'
import { RouterLink, useRouter } from 'vue-router'

const router = useRouter()
function openCard(event, item) {
  if (!event.target.closest('a,button') && window.matchMedia('(max-width:599px)').matches) {
    router.push('/tournaments/' + item.id + '/schedule')
  }
}
defineEmits(['sort'])
defineProps({
  descending: Boolean,
  items: { type: Array, default: () => [] },
  emptyText: { type: String, default: '暂无数据' },
})

function sportText(item) {
  if (item.sportType === 1) return '排球'
  if (item.participantType === 1 && item.teamMatchTemplate === 2) return '羽毛球接力'
  if (item.participantType === 1 && item.teamMatchTemplate === 3) return '羽毛球自定义多项'
  if (item.participantType === 1) return '羽毛球团体'
  return '羽毛球个人'
}

function typeText(item) {
  // 多组别赛事的 tournamentType 下沉列只是第 1 组别的占位值，赛制列按组别数展示
  if (Number(item.divisionCount || 1) > 1) return `${item.divisionCount} 个组别`
  if (item.tournamentType === 1) return '小组+淘汰'
  if (item.tournamentType === 2) return '循环赛'
  return '淘汰赛'
}

function statusText(value) {
  if (value === 2) return '已结束'
  if (value === 1) return '进行中'
  return '未开始'
}

function formatTime(value) {
  if (!value) return '-'
  return String(value).replace('T', ' ').slice(0, 16)
}
</script>

<style scoped>
th, td { vertical-align: middle; text-align: left; padding: 14px 10px; font-size: 14px; }
th { padding-block: 11px; background: rgba(var(--tint-rgb),.035); font-weight: 600; font-size: 13px; }
th button { padding: 0; background: none; border: 0; color: inherit; }
th button:hover { color: var(--accent); }
th:first-child, td:first-child { padding-left: 22px; }
th:last-child, td:last-child { padding-right: 22px; }
tbody tr:hover { background: rgba(var(--accent-rgb),.035); }
.name-cell { width: 29%; overflow-wrap: anywhere; }
.event-title { display: flex; gap: 12px; align-items: center; }
.sport-icon { display: grid; place-items: center; width: 40px; height: 40px; flex: none; border-radius: 11px; background: rgba(var(--accent-rgb),.09); color: var(--accent); }
.volley { background: rgba(var(--focus-rgb),.09); color: rgb(var(--focus-rgb)); }
.table-tournament-link { font-size: 15px; }
.location { display: flex; align-items: center; gap: 4px; font-size: 12px; }
.location svg { flex: none; }
.favorites, .created-at { color: var(--muted); }
.favorites svg { vertical-align: -2px; }
.event-status { display: inline-flex; align-items: center; gap: 6px; white-space: nowrap; border-radius: 6px; background: var(--panel-strong); padding: 4px 9px; margin: 0; font-size: 13px; font-weight: 600; }
.event-status::before { content: ''; width: 6px; height: 6px; background: currentColor; border-radius: 50%; }
.status-1 { background: rgba(var(--success-rgb),.1); color: var(--success); }
.status-0 { background: rgba(var(--focus-rgb),.09); color: rgb(var(--focus-rgb)); }
.actions-title { text-align: right; }
.actions > div { display: flex; justify-content: flex-end; flex-wrap: wrap; gap: 4px 14px; }
.actions :deep(.text-action) { font-weight: 600; padding: 6px 0; font-size: 14px; color: var(--accent); white-space: nowrap; }
.actions :deep(.text-action:hover) { text-decoration: underline; text-underline-offset: 4px; }
.no-events { color: var(--muted); display: grid; gap: 12px; justify-items: center; padding: 52px 20px; }
.no-events :deep(a) { display: inline-flex; align-items: center; }
@media (max-width: 1020px) {
  table, tbody { display: block; }
  thead { display: none; }
  tbody tr { display: flex; flex-wrap: wrap; align-items: center; padding: 16px; column-gap: 12px; row-gap: 10px; border-bottom: 1px solid var(--line); }
  tr td, tr td:first-child, tr td:last-child { display: block; padding: 0; border: 0; font-size: 13px; color: var(--muted); }
  .name-cell { order: -2; width: calc(100% - 90px); }
  .event-state { order: -1; margin-left: auto; }
  .actions { width: 100%; }
  .actions > div { justify-content: flex-start; border-top: 1px dashed var(--line); padding-top: 6px; gap: 18px; }
}
@media(max-width:599px) {
 .actions :deep(.text-action) { display:inline-flex; align-items:center; min-height:44px; }
 tbody tr { cursor:pointer; }
}
</style>
