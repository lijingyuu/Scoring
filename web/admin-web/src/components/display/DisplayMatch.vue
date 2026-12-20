<template>
  <article class="match" :class="{ hero, long: wide, triple }">
    <div class="legend">
      <strong>{{ hero ? roundLabel(row) : courtLabel(row) || roundLabel(row) }}</strong>
      <span v-if="!hero && row.courtNo">{{ roundLabel(row) }}</span>
      <span v-if="!hero" class="games-label">局分</span>
      <span class="game">{{ [hero && courtLabel(row), final ? '正式赛果' : row.currentGameNo && '第 ' + row.currentGameNo + ' 局'].filter(Boolean).join('　/　') }}</span>
    </div>
    <div v-for="side in ['left', 'right']" :key="side" class="side" :class="side">
      <div class="name">
        <svg v-if="!final && row.serveSide === side" viewBox="0 0 24 24" aria-label="发球方">
          <path d="M4 17a3 3 0 0 0 4 4l2-2-5-5z" fill="currentColor"/>
          <path d="m7 12 5-10 10 9-10 6zM9 14l6-9m-4 11 8-8" fill="none" stroke="currentColor" stroke-width="1.8"/>
        </svg>
        <b>{{ row[side + 'Name'] || '待定' }}</b>
      </div>
      <span v-if="!hero" class="wins">{{ row[side + 'GameWins'] ?? '–' }}</span>
      <strong class="score" :data-side="side"><span :key="points(side)">{{ points(side) }}</span></strong>
    </div>
    <template v-if="hero">
      <i class="divider" />
      <div class="summary">
        <template v-if="final">
          <span v-if="row.winnerSide">{{ row[row.winnerSide + 'Name'] }} 胜{{ row.state === 'RETIRED' ? '（对手退赛）' : '' }}</span>
          <span v-if="row.games?.length">{{ row.games.map(g => g.left + '∶' + g.right).join('　') }}</span>
        </template>
        <template v-else-if="row.leftGameWins != null && row.rightGameWins != null">
          <b>{{ row.leftGameWins }}</b> 局分 <b>{{ row.rightGameWins }}</b>
        </template>
      </div>
    </template>
  </article>
</template>

<script setup>
import { computed } from 'vue'
import { courtLabel, roundLabel } from '../../utils/displayLayout'
const props = defineProps({ row: { type: Object, required: true }, hero: Boolean, final: Boolean })
const points = side => props.row[side + (props.final ? 'GameWins' : 'Score')] ?? '–'
const wide = computed(() => [props.row.leftName, props.row.rightName].some(n => n?.replace(/[^ -~]/g, 'xx').length > 12))
const triple = computed(() => String(points('left')).length > 2 || String(points('right')).length > 2)
</script>

<style scoped>
.match { background:#073b32; position:relative; display:grid; min-width:0; min-height:0; overflow:hidden;
  grid-template-rows:20% 40% 40%; container-type:size; padding:0 1.15vw; }
.legend,.side { display:grid; grid-template-columns:1fr 15% 24%; align-items:center; text-align:center; min-height:0; }
.legend { color:var(--soft); font-size:min(4.65cqw,8cqh); border-bottom:1px solid var(--rule); grid-template-columns:auto 1fr 15% 24%; }
.legend::before { content:''; position:absolute; left:0; top:0; height:19%; width:.32vw; background:#67bf9f; }
.legend strong { color:white; font-size:min(5.2cqw,9cqh); text-align:left; }
.games-label { grid-column:3; }
.side + .side { border-top:1px solid #245247; }
.name { display:grid; grid-template-columns:12% minmax(0,1fr); align-items:center; min-width:0; text-align:left; }
.name svg { width:85%; color:var(--mint); }
.name b { grid-column:2; line-height:1.22; font-size:min(7.3cqw,13cqh); overflow-wrap:anywhere;
  display:-webkit-box; -webkit-line-clamp:2; -webkit-box-orient:vertical; overflow:hidden; }
.long .name b { font-size:min(6.1cqw,11cqh); }
.wins,.score,.summary b { font:700 min(9cqw,15cqh)/1 var(--digit); color:var(--soft); }
.score { color:var(--lime); font-size:min(20.5cqw,33cqh); letter-spacing:-.035em; }
.triple .score { font-size:min(14cqw,25cqh); }
@media (prefers-reduced-motion:no-preference) {
  .score span { animation:change .16s ease-out; }
  @keyframes change { from {color:#fff;} }
}
.hero { grid-template:26% 57% 17% / 1fr 1fr; padding:0 8vw; isolation:isolate; }
.hero::before,.hero::after { content:''; position:absolute; width:28%; height:140%; left:-30%; top:9%;
  border:2px solid #15493e; background:linear-gradient(#15493e,#15493e) 0 4% / 100% 2px no-repeat,
  linear-gradient(#15493e,#15493e) 68% 0 / 2px 100% no-repeat; transform:skew(-40deg); z-index:-1; }
.hero::after { inset:auto -30% 9% auto; transform:rotate(180deg) skew(-40deg); }
.hero .legend { grid-column:1/-1; display:flex; flex-direction:column; justify-content:center; gap:1.8cqh; padding-top:3cqh; border:0; }
.hero .legend::before { display:none; }
.hero .legend strong { display:flex; align-items:center; gap:2vw; font-size:6.6cqh; letter-spacing:.1em; }
.hero .legend strong::before,.hero .legend strong::after,.summary::before,.summary::after { content:''; height:1px; width:5vw; background:#518578; }
.hero .game { font-size:3.8cqh; }
.hero .side { display:grid; grid-template:72% 28% / 100%; border:0; }
.hero .score { line-height:.88; grid-row:1; font-size:min(24cqw,45cqh); }
.hero.triple .score { font-size:min(19cqw,36cqh); }
.hero .name { display:flex; justify-content:center; position:relative; width:fit-content; margin:auto; max-width:78%; }
.hero .name b { text-align:center; font-size:min(5.1cqw,9.7cqh); white-space:nowrap; text-overflow:ellipsis; display:block; }
.hero.long .name b { white-space:normal; display:-webkit-box; }
.hero.long .name b { font-size:min(3.25cqw,5.6cqh); }
.hero .name svg { position:absolute; width:5.4cqh; right:calc(100% + .9vw); }
.divider { position:absolute; top:42%; left:50%; transform:translateX(-50%); width:3.7cqh; height:3.7cqh; border-radius:50%; background:#81ad9d; box-shadow:0 10cqh #81ad9d; }
.summary { grid-column:1/-1; display:flex; align-items:center; justify-content:center; gap:3vw; color:var(--soft); font-size:3.8cqh; padding-bottom:4cqh; }
.summary b { font-size:7cqh; color:white; }
.summary span { max-width:39%; white-space:nowrap; overflow:hidden; text-overflow:ellipsis; }
.summary::before,.summary::after { width:14vw; background:var(--rule); flex-shrink:1; }
</style>
