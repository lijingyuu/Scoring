<template>
  <div v-if="rows.length" class="compact-ranking" :class="{ full }">
    <button class="ghost-action small" @click="full = !full">{{ full ? '精简榜' : '完整榜' }}</button>
    <template v-if="!full">
      <details v-for="row in rows" :key="row.playerId" :class="{ qualified: row.qualified }">
        <summary>{{ getStandingRankText(row) }} · {{ row.playerName }}
          <span>{{ row.matchWins ?? 0 }}胜 {{ row.matchLosses ?? 0 }}负</span>
        </summary>
        <div v-for="col in columns" :key="col.key">{{ col.label }}　{{ getStandingCellText(row, col.key) }}</div>
        <strong v-if="row.tieUnresolved">出线待确认</strong>
      </details>
    </template>
  </div>
</template>
<script setup>
import { ref } from 'vue'
import { getStandingCellText, getStandingRankText } from '../../utils/groupStandings'
defineProps({ rows: Array, columns: Array })
const full = ref(false)
</script>
<style>
.compact-ranking { display:none }
@media(max-width:599px) {
 .compact-ranking { display:block; padding-block:8px; }
 .compact-ranking:not(.full) ~ .standings-table-wrap { display:none; }
 .compact-ranking details { border-bottom:1px solid var(--line); padding:0 6px; }
 .compact-ranking .qualified { background:rgba(var(--accent-rgb),.08); }
 .compact-ranking .qualified:has(+details:not(.qualified)) { border-bottom:2px dashed var(--accent); }
 .compact-ranking summary { padding:12px 0; overflow-wrap:anywhere; cursor:pointer; }
 .compact-ranking span { float:right; color:var(--accent); }
 .compact-ranking details div { padding:4px 14px; color:var(--muted); }
 .standings-table-wrap .standings-table :is(th,td):nth-child(2) { position:sticky; left:0; background:var(--panel-solid); }
}
</style>
