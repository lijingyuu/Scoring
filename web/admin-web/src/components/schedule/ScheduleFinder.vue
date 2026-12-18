<template>
  <section v-if="rows.length" class="finder" aria-label="查找本阶段比赛">
    <div class="finder-tools">
      <div class="stage-progress">
        <strong>{{ finished }} / {{ rows.length }} 场已结束</strong>
        <progress :max="rows.length" :value="finished" aria-label="本阶段结束场次" />
      </div>
      <span v-if="repairable" class="repair-hint">点击双方已确定的场次可查看团体赛子项</span>
      <input
        v-model="query"
        type="search"
        :placeholder="isTeamMatch ? '搜索队伍名称' : '搜索选手姓名'"
        aria-label="搜索本阶段的参赛方"
      />
      <select v-model="status" aria-label="按比赛状态筛选">
        <option value="">全部状态</option>
        <option value="0">未开赛 · {{ rows.length - live - finished }}</option>
        <option value="1">进行中 · {{ live }}</option>
        <option value="2">已结束 · {{ finished }}</option>
      </select>
    </div>
    <div v-if="filtering" class="panel">
      <div class="panel-head">
        <h2 aria-live="polite">找到 {{ results.length }} 场比赛</h2>
        <button class="text-action" type="button" @click="query = ''; status = ''">清除筛选</button>
      </div>
      <div v-if="results.length" class="round-matches-grid">
        <MatchCard
          v-for="row in results"
          :key="row.match.id ?? row.match.matchId"
          :match="row.match"
          :left-name="row.left"
          :right-name="row.right"
          :group-label="row.group"
          :is-team-match="isTeamMatch"
          :is-volleyball="isVolleyball"
          :repairable="repairable"
          @click-match="$emit('click-match', row.match)"
        />
      </div>
      <p v-else class="muted">当前阶段没有符合条件的比赛，请更换关键词或状态。</p>
    </div>
  </section>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { groupName } from '../../utils/groupStandings'
import { getKnockoutParticipantName } from '../../utils/bracketLayout'
import MatchCard from './MatchCard.vue'

const props = defineProps({
  knockout: Boolean,
  grouped: Boolean,
  matches: Array,
  groups: Array,
  players: Array,
  isTeamMatch: Boolean,
  isVolleyball: Boolean,
  repairable: Boolean,
})
const emit = defineEmits(['filter', 'click-match'])
const query = ref('')
const status = ref('')

const rows = computed(() => {
  const playerMap = new Map(props.players.map(p => [String(p.id), p.name]))
  function name(match, side) {
    const id = match[side + 'PlayerId']
    return playerMap.get(String(id)) || match[side + 'Name'] ||
      (props.knockout ? getKnockoutParticipantName({ match, side, playerMap }) : '待定')
  }
  function row(match, group = '') {
    return {
      match, group, left: name(match, 'left'), right: name(match, 'right'),
      status: Math.min(2, Number(match.status ?? 0)),
    }
  }
  if (props.knockout) return props.matches.map(match => row(match))
  return (props.groups || []).flatMap(g => (g.matches || []).map(match =>
    row(match, props.grouped ? groupName(g.groupNo ?? g.group_no) : '')))
})

const finished = computed(() => rows.value.filter(row => row.status === 2).length)
const live = computed(() => rows.value.filter(row => row.status === 1).length)
const filtering = computed(() => !!(rows.value.length && (query.value.trim() || status.value)))
watch(filtering, value => emit('filter', value))
const results = computed(() => {
  const term = query.value.trim().toLowerCase()
  return rows.value.filter(row =>
    (!status.value || row.status === Number(status.value)) &&
    [row.left, row.right].some(name => name.toLowerCase().includes(term)))
})
</script>

<style scoped>
.finder-tools, .stage-progress {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.finder { margin-bottom: 18px; }
.finder-tools { font-size: 14px; }
.finder-tools + .panel { margin-top: 16px; }
.stage-progress { margin-right: auto; color: var(--heading); }
progress {
  width: 92px;
  height: 6px;
  appearance: none;
  overflow: hidden;
  border: 0;
  border-radius: 4px;
  background: var(--line);
}
progress::-webkit-progress-bar { background: transparent; }
progress::-webkit-progress-value { background: var(--accent); }
progress::-moz-progress-bar { background: var(--accent); }
.repair-hint { font-size: 13px; color: var(--muted); }
.finder-tools input { width: 204px; }
.finder-tools select { width: 138px; }
@media (max-width: 900px) {
  .stage-progress, .repair-hint { width: 100%; }
  .finder-tools input { flex: 1; min-width: 115px; }
}
</style>
