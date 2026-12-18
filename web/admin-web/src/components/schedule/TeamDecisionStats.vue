<template>
  <div class="decision-stats">
    <table aria-label="本场双方数据对比" :aria-busy="loading">
      <thead>
        <tr>
          <th scope="col">{{ leftName }}</th>
          <th scope="col">本场对比</th>
          <th scope="col">{{ rightName }}</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="row in rows" :key="row.label">
          <td :class="{ ahead: row.lead > 0 }">{{ row.values?.[0] ?? '—' }}</td>
          <th scope="row">{{ row.label }}</th>
          <td :class="{ ahead: row.lead < 0 }">{{ row.values?.[1] ?? '—' }}</td>
        </tr>
      </tbody>
    </table>
    <p v-if="loading" role="status">正在读取逐局比分…</p>
    <p v-else-if="stats.incomplete" role="status">
      部分比分缺失或不一致，无法核实的合计显示为“—”。
      <button type="button" class="retry" @click="retry++">重新读取</button>
    </p>
    <p v-if="stats.hasRetirement && !loading">单方弃权的子项只统计实际打完的局和得分。</p>
    <details>
      <summary>
        逐项比分
        <span>{{ items.length - stats.excluded }} 项计入<span v-if="stats.excluded">，{{ stats.excluded }} 项双方退赛已排除</span></span>
      </summary>
      <div v-for="(item, index) in stats.details" :key="items[index].itemCode" class="item-row" :class="{ excluded: item.excluded }">
        <span>{{ item.label }}{{ item.retired ? '（单方弃权）' : '' }}</span>
        <span>{{ item.games?.join(':') ?? '—' }}</span>
        <span>{{ loading && !item.excluded ? '读取中…' : item.scores }}</span>
      </div>
    </details>
  </div>
</template>

<script setup>
import { computed, ref, shallowRef, watch } from 'vue'
import { fetchMatchRecord } from '../../services/api'
import { loadDecisionRecords, summarizeDecision } from '../../utils/teamDecision'

const props = defineProps({
  items: { type: Array, required: true },
  leftName: { type: String, required: true },
  rightName: { type: String, required: true },
})

const records = shallowRef(null)
const retry = ref(0)
const loading = computed(() => records.value === null)
watch([() => props.items, retry], async ([items], _, onCleanup) => {
  let stale = false
  onCleanup(() => { stale = true })
  records.value = null
  const result = await loadDecisionRecords(items, fetchMatchRecord)
  if (!stale) records.value = result
}, { immediate: true })

const stats = computed(() => summarizeDecision(props.items, records.value ?? new Map()))
const rows = computed(() => {
  const { matches, games, points, ratios } = stats.value
  function row(label, values, compare = values) {
    return { label, values, lead: compare ? compare[0] - compare[1] : 0 }
  }
  return [
    row('胜场', matches),
    row('胜局', loading.value ? null : games),
    row('胜分', points),
    row('得失分比', ratios, points),
  ]
})
</script>

<style scoped>
.decision-stats {
  font-size: 14px;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}
table {
  table-layout: fixed;
  border-collapse: separate;
  border-spacing: 0;
  border: 1px solid var(--line);
  border-radius: 8px;
  overflow: hidden;
}
th, td {
  text-align: center;
  vertical-align: middle;
  padding: 7px 4px;
}
thead {
  background: rgba(var(--tint-rgb), 0.06);
}
thead th:not(:nth-child(2)) {
  font-size: 15px;
  color: var(--heading);
  padding: 10px 6px;
}
thead th:nth-child(2) {
  width: 26%;
}
tbody tr:last-child > * {
  border-bottom: none;
}
td {
  font-size: 16px;
  font-weight: 600;
}
.ahead {
  color: var(--accent);
  font-weight: 800;
  background: rgba(var(--accent-rgb), 0.07);
}
summary, p {
  margin-top: 10px;
  font-size: 13px;
}
summary, .retry {
  cursor: pointer;
  color: var(--accent);
}
.retry {
  padding: 0;
  background: none;
  border: none;
  text-decoration: underline;
}
summary span, .excluded {
  color: var(--muted);
}
summary > span {
  margin-left: 8px;
}
.item-row {
  display: grid;
  grid-template-columns: 1fr 40px 2fr;
  gap: 8px;
  padding: 7px 0;
  border-bottom: 1px solid var(--line);
  font-size: 13px;
}
.item-row span:last-child {
  text-align: right;
}
</style>
