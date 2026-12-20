<template>
  <section class="stage">
    <h1>{{ title }}</h1>
    <div v-if="columns" class="columns">
      <section v-for="column in columns" :key="column[0].groupNo" class="group">
        <div class="strip">
          <strong>{{ groupLabel(column[0].groupNo) }}</strong>
          <span>{{ ranks ? '小组排名' : column[0].roundLabel }}</span>
        </div>
        <div v-for="(row,i) in column" :key="i" class="line" :class="{ ranking: ranks }">
          <template v-if="ranks">
            <b>{{ row.rank || '–' }}</b><strong>{{ row.name }}</strong>
            <small v-if="row.qualified">晋级</small>
          </template>
          <template v-else>
            <strong>{{ row.leftName }}</strong>
            <b>VS<small>{{ courtLabel(row) }}</small></b>
            <strong>{{ row.rightName }}</strong>
          </template>
        </div>
      </section>
    </div>
    <div v-else-if="rows.length" class="sheet" :class="{ compact: rows.length > 4, solo: rows.length <= 2 }">
      <article v-for="(row,i) in rows" :key="row.displayKey ?? i">
        <template v-if="ranks">
          <div>{{ league ? '循环赛' : groupLabel(row.groupNo) }}　{{ row.rank || '' }}</div>
          <strong>{{ row.name }}</strong><small v-if="row.qualified">晋级</small>
        </template>
        <template v-else>
          <div>{{ [roundLabel(row), courtLabel(row)].filter(Boolean).join('　 ·　 ') }}</div>
          <section>
            <strong>{{ row.leftName }}</strong>
            <b :class="{ result: official(row) }">{{ score(row) }}</b>
            <strong>{{ row.rightName }}</strong>
          </section>
          <small v-if="official(row)">{{ row.winnerSide ? row[row.winnerSide + 'Name'] + ' 胜' : '已完赛' }}{{ row.state === 'RETIRED' ? ' · 退赛' : '' }}</small>
          <small v-else-if="row.state === 'PENDING'">待确认</small>
        </template>
      </article>
    </div>
  </section>
</template>

<script setup>
import { computed } from 'vue'
import { roundLabel, courtLabel, groupLabel, official } from '../../utils/displayLayout'
const props = defineProps({ rows: Array, title: String, ranks: Boolean, league: Boolean })
const columns = computed(() => {
  if (props.league || !props.rows.length) return null
  const groups = new Map()
  for (const row of props.rows) {
    if (!row.groupNo || (!props.ranks && row.state !== 'UPCOMING')) return null
    if (!groups.has(row.groupNo)) groups.set(row.groupNo, [])
    groups.get(row.groupNo).push(row)
  }
  const pair = [...groups.values()]
  return pair.length === 2 && pair.every(items => items.length === (props.ranks ? 4 : 2)) ? pair : null
})
function score(row) {
  const key = official(row) ? 'GameWins' : row.state === 'PENDING' ? 'Score' : null
  if (!key) return 'VS'
  return row['left' + key] == null || row['right' + key] == null ? '–' : row['left' + key] + '∶' + row['right' + key]
}
</script>

<style scoped>
.stage { display:flex; flex-direction:column; align-items:center; justify-content:center; gap:4vh; padding:2vh 3.5vw 5vh; min-height:0; }
h1 { margin:0; font-size:6vh; color:inherit; display:flex; align-items:center; gap:3vw; }
h1::before,h1::after { content:''; height:1px; width:7vw; background:#518578; }
.sheet { width:100%; display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:1.6vh 1.6vw; }
.sheet.solo { grid-template-columns:1fr; width:75%; }
article { display:flex; flex-direction:column; align-items:center; justify-content:center; background:#073b32; gap:1vh; height:23vh; font-size:min(2.65vw,4.7vh); }
.compact article { height:17vh; gap:.3vh; font-size:min(2vw,3.5vh); }
article div,small { color:var(--soft); font-size:2.5vh; max-width:95%; overflow:hidden; white-space:nowrap; text-overflow:ellipsis; }
small { color:var(--mint); font-size:2.1vh; }
article section { display:grid; align-items:center; width:100%; grid-template-columns:1fr 25% 1fr; text-align:center; }
strong { min-width:0; max-width:100%; padding:0 .6vw; line-height:1.17; overflow-wrap:anywhere;
  display:-webkit-box; -webkit-line-clamp:2; -webkit-box-orient:vertical; overflow:hidden; }
b { color:var(--mint); font-family:var(--digit); }
.result { color:var(--lime); }
.columns { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); width:100%; gap:2vw; }
.group { background:#073b32; }
.strip { background:#0d4a3d; display:flex; align-items:center; justify-content:space-between; height:9vh; font-size:3.5vh; padding:0 2vw; }
.strip span { color:var(--soft); font-size:2.7vh; }
.line { display:grid; grid-template-columns:1fr 18% 1fr; align-items:center; text-align:center; height:18vh;
  font-size:min(2.9vw,5vh); margin:0 1.6vw; }
.line + .line { border-top:1px solid var(--rule); }
.line b { font-size:4.3vh; position:relative; }
.line small { color:var(--soft); font-size:2.5vh; }
.line:not(.ranking) small { position:absolute; left:0; top:110%; width:100%; max-width:none; }
.ranking { height:11vh; grid-template-columns:14% 1fr 15%; font-size:3.6vh; text-align:left; }
.ranking b { color:var(--soft); font-size:3.6vh; text-align:center; }
.ranking small { color:var(--mint); font-weight:bold; }
.compact { grid-template-columns:repeat(2,minmax(0,1fr)); }
.compact:has(article:nth-child(7)) article { height:13vh; }
</style>
