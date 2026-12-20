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
          <th :aria-sort="prioritySort ? 'none' : descending ? 'descending' : 'ascending'">
            <button type="button" @click="$emit('sort')">创建时间 {{ prioritySort ? '↕' : descending ? '↓' : '↑' }}</button>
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
                <button v-if="item.recommendedTarget === 'CHOOSE'" type="button" class="table-tournament-link chooser" @click="emit('choose', item)">
                  <strong>{{ item.name }}</strong>
                </button>
                <RouterLink v-else class="table-tournament-link" :to="entryRoute(item)">
                  <strong>{{ item.name }}</strong>
                </RouterLink>
                <span v-if="item.role" class="role">{{ item.role === 'CREATOR' ? '创建者' : '协管' }}</span>
                <span class="location"><UiIcon name="pin" :size="13" />{{ item.location || '未填写地点' }}</span>
              </div>
            </div>
          </td>
          <td class="sport">{{ sportText(item) }}</td>
          <td class="format">{{ typeText(item) }}</td>
          <td class="event-state">
            <span class="event-status" :class="item.state">{{ statusText(summary(item)) }}</span>
            <small v-if="item.divisions?.length === 1">{{ progressText(item.divisions[0]) }}</small>
            <button v-else-if="item.divisions?.length > 1" class="text-action" type="button" @click="emit('choose', item)">组别进度</button>
          </td>
          <td class="favorites">
            <button v-if="allowFavorite" class="star" type="button" :aria-pressed="!!item.favorite"
              :aria-label="(item.favorite ? '取消收藏' : '收藏') + item.name" :disabled="favoriteBusy" @click="emit('favorite', item)">
              <UiIcon name="star" :size="17" />{{ item.favoriteCount ?? '–' }}
            </button>
            <span v-else><UiIcon name="star" :size="14" /> {{ item.favoriteCount ?? '–' }}</span>
          </td>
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
import { entryRoute, progressText, statusText } from '../utils/workbench'

const router = useRouter()
const summary = item => item.divisions?.length === 1 ? item.divisions[0] : item
function openCard(event, item) {
  if (!event.target.closest('a,button') && window.matchMedia('(max-width:599px)').matches) {
    const route = entryRoute(item)
    if (route) router.push(route)
    else emit('choose', item)
  }
}
const emit = defineEmits(['sort', 'choose', 'favorite'])
defineProps({
  descending: Boolean,
  prioritySort: Boolean,
  allowFavorite: Boolean,
  favoriteBusy: Boolean,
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
.SCORING, .STARTED, .PROMOTE { background: rgba(var(--success-rgb),.1); color: var(--success); }
.CLAIMED { background: rgba(var(--focus-rgb),.09); color: rgb(var(--focus-rgb)); }
.VERIFY, .SETTLE { background: var(--warn-bg); color: var(--warn-ink); }
.event-state small, .event-state button { display: block; margin-top: 4px; font-size: 12px; color: var(--muted); white-space: nowrap; }
.event-state button { color: var(--accent); }
.role { display: inline-block; font-size: 12px; color: var(--muted); margin-left: 6px; }
.star, .chooser { background: transparent; border: 0; color: inherit; text-align: left; padding: 0; }
.star { display: inline-flex; align-items: center; justify-content: center; gap: 5px; min-width: 44px; min-height: 44px; }
.star[aria-pressed=true] { color: var(--accent); }
.star[aria-pressed=true] svg { fill: currentColor; }
.chooser { overflow-wrap: anywhere; }
.chooser:hover { color: var(--accent); }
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
