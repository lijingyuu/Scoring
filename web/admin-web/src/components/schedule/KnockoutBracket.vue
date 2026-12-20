<template>
  <div ref="stage" class="ko-stage" :class="{ immersive: fullscreen }">
    <div class="ko-bar">
      <h2>淘汰赛晋级图</h2>
      <span v-if="divisionName" class="division">{{ divisionName }}</span>
      <span class="progress">已完赛 {{ completed }} / {{ fixtures.length }}</span>
      <span v-if="liveUpdated" class="sync">更新于 {{ liveUpdated }}</span>
      <div class="actions">
        <button v-if="playing.length" type="button" class="follow" @click="follow">
          <i />进行中 {{ playing.length }} <UiIcon name="right" :size="15" />
        </button>
        <button v-if="final" type="button" @click="select(final, true)"><UiIcon name="trophy" :size="16" />定位决赛</button>
        <button v-if="canViewLive" type="button" @click="emit('back-live')">现场看板</button>
        <button v-if="compact" type="button" @click="emit('back-list')">轮次列表</button>
        <button type="button" class="primary" @click="emit('update:fullscreen', !fullscreen)">
          <svg width="16" height="16" fill="none" stroke="currentColor" stroke-width="2" viewBox="0 0 20 20" aria-hidden="true">
            <path :d="fullscreen ? 'M2 7h5V2m6 0v5h5M2 13h5v5m6 0v-5h5' : 'M2 7V2h5m6 0h5v5M2 13v5h5m6 0h5v-5'" />
          </svg>
          {{ fullscreen ? '退出全屏' : '全屏浏览' }}
        </button>
      </div>
    </div>
    <div v-if="liveError" class="warning" role="status">{{ liveError }}</div>
    <div class="workspace">
      <div class="drawing">
        <div class="rounds">
          <span v-for="(round, index) in layout.rounds" :key="round.roundNum"
            :style="{left: x + (round.left + card.cardWidth / 2) * scale + 'px'}">
            <small v-if="percent >= 55">{{ String(index + 1).padStart(2, '0') }}</small>
            {{ percent >= 45 ? round.label : index + 1 }}
          </span>
        </div>
        <div ref="viewport" class="bracket-viewport" :class="{ 'is-dragging': dragging }"
          @pointerdown="start" @click.capture="preventDragClick" @wheel.passive="wheel">
          <svg class="links" aria-hidden="true" width="100%" height="100%">
            <g :transform="'translate(' + x + ' ' + y + ') scale(' + scale + ')'">
              <path v-for="path in layout.paths" :key="path.id" :d="path.d"
                :class="{ advanced: path.advanced }" :data-from="path.id" :data-to="path.to"
                fill="none" vector-effect="non-scaling-stroke" />
            </g>
          </svg>
          <div class="tree" :style="treeStyle">
            <button v-for="game in games" :key="game.id" type="button" class="ko-card"
              :class="{ finished: game.done, playing: game.playing, selected: game.id === selectedId }"
              :data-match="game.id" :aria-pressed="game.id === selectedId"
              :style="{ left: game.left + 'px', top: game.top + 'px' }"
              @click="select(game)" @focus="onFocus($event, game)">
              <span class="top">
                <b>{{ game.code }}</b>
                <span>{{ game.third ? '季军赛 · ' : '' }}{{ game.court && !game.done ? game.court + ' · ' : '' }}{{ game.state }}</span>
              </span>
              <span v-for="person in game.people" :key="person.side" class="person"
                :class="{ won: person.won, waiting: person.pending }">
                <span :title="person.name">{{ person.name }}</span>
                <UiIcon v-if="person.won" name="check" :size="20" />
                <strong>{{ person.score ?? '–' }}</strong>
              </span>
              <span class="meta">
                <span>{{ game.detail || (game.bye ? '' : game.done ? '查看战报' : '') }}</span>
                <span v-if="game.referee">裁判 {{ game.referee }}</span>
              </span>
            </button>
          </div>
        </div>
      </div>
      <aside v-if="selected" class="inspector" aria-label="比赛详情">
        <div class="title">
          <h3>比赛详情</h3>
          <button type="button" aria-label="关闭详情" @click="selectedId = null">×</button>
        </div>
        <div class="caption">{{ selected.code }} · {{ selected.round }}　{{ selected.state }}</div>
        <div v-for="person in selected.people" :key="person.side" class="detail">
          <span :class="{ won: person.won }">{{ person.name }}</span><strong>{{ person.score ?? '–' }}</strong>
        </div>
        <p v-if="selected.detail">{{ selected.detail }}</p>
        <p v-if="selected.court || selected.referee">
          {{ selected.court }}　{{ selected.referee ? '裁判 ' + selected.referee : '' }}
        </p>
        <button v-if="canOpenRecord" type="button" class="primary" @click="emit('click-match', selected.match)">
          {{ selected.done ? '查看战报' : '查看团体赛子项' }} <UiIcon name="right" />
        </button>
        <template v-if="selected.next || selected.third || selected.code === 'F'">
          <h4>晋级去向</h4>
          <p v-if="selected.next">
            {{ selected.people.find(p => p.won)?.name || '胜者' }}{{ selected.done ? '晋级' : '进入' }} {{ selected.next }}
            <template v-if="selected.loserTarget">，负者进入季军赛</template>
          </p>
          <p v-else>胜者获得{{ selected.third ? '季军' : '冠军' }}</p>
        </template>
        <template v-if="playing.length">
          <h4>正在进行　{{ playing.length }}</h4>
          <button v-for="game in playing" :key="game.id" type="button" class="quick"
            :class="{ current: game.id === selectedId }" @click="select(game, true)">
            <span>{{ [game.code, game.court, game.referee].filter(Boolean).join(' · ') }}</span>
            <span>{{ game.people[0].name }} / {{ game.people[1].name }}</span>
            <b>{{ game.people[0].score ?? '–' }} : {{ game.people[1].score ?? '–' }}</b>
          </button>
        </template>
      </aside>
    </div>
    <div class="ko-tools">
      <span class="legend"><i />已晋级<i />待决出</span>
      <span class="tip">{{ atBottom ? '再下滑一次进入全屏 ↓' : fullscreen ? 'Esc 退出全屏' : '拖动画布 · 点击看详情' }}</span>
      <div class="zoom">
        <button type="button" @click="fitOverview">总览</button>
        <button type="button" title="重置到当前模式的默认大小" @click="resetScale">100%</button>
        <button type="button" aria-label="缩小" :disabled="percent <= 10" @click="zoom(-10)">−</button>
        <output>{{ percent }}%</output>
        <button type="button" aria-label="放大" :disabled="percent >= 300" @click="zoom(10)">+</button>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import UiIcon from '../UiIcon.vue'
import { useBracketViewport } from '../../composables/useBracketViewport'
import { buildClassicBracket, card, describeMatch } from '../../utils/bracketPresentation'

const props = defineProps({
  matches: { type: Array, required: true },
  players: { type: Array, default: () => [] },
  divisionName: String,
  fullscreen: Boolean,
  compact: Boolean,
  repairable: Boolean,
  canViewLive: Boolean,
  liveById: { type: Map, default: () => new Map() },
  liveUpdated: String,
  liveError: String,
})
const emit = defineEmits(['click-match', 'update:fullscreen', 'back-live', 'back-list'])
const selectedId = ref(null)
const layout = computed(() => buildClassicBracket(props.matches))
const names = computed(() => new Map(props.players.map(p => [String(p.id ?? p.playerId), p.name || p.playerName])))
const games = computed(() => layout.value.nodes.map(node =>
  describeMatch(node, names.value, props.liveById.get(node.id))))
const selected = computed(() => games.value.find(g => g.id === selectedId.value))
const canOpenRecord = computed(() => selected.value && !selected.value.bye &&
  (selected.value.done || (props.repairable && selected.value.people.every(p => !p.pending))))
const playing = computed(() => games.value.filter(g => g.playing))
const final = computed(() => games.value.find(g => g.code === 'F'))
const fixtures = computed(() => games.value.filter(g => !g.bye))
const completed = computed(() => fixtures.value.filter(g => g.done).length)

const { stage, viewport, x, y, scale, percent, dragging, atBottom, zoom, resetScale,
  fitOverview, start, preventDragClick, wheel, locate, resize } = useBracketViewport(props, layout, emit)
const treeStyle = computed(() => ({
  transform: 'translate(' + x.value + 'px,' + y.value + 'px) scale(' + scale.value + ')',
  '--w': card.cardWidth + 'px', '--h': card.cardHeight + 'px',
  '--head': card.head + 'px', '--row': card.row + 'px',
}))

async function select(game, focus = false) {
  selectedId.value = game.id
  await nextTick()
  resize()
  if (focus || !visible(game)) locate(game)
}
function visible(game) {
  const left = x.value + game.left * scale.value, top = y.value + game.top * scale.value
  return left >= 0 && top >= 0 && left + card.cardWidth * scale.value <= viewport.value.clientWidth &&
    top + card.cardHeight * scale.value <= viewport.value.clientHeight
}
function onFocus(e, game) {
  if (e.target.matches(':focus-visible') && !visible(game)) locate(game)
}
function follow() {
  const i = playing.value.findIndex(g => g.id === selectedId.value)
  select(playing.value[(i + 1) % playing.value.length], true)
}
function escape(e) {
  if (e.key !== 'Escape' || document.querySelector('[role="dialog"]')) return
  if (props.fullscreen) emit('update:fullscreen', false)
  else selectedId.value = null
}
watch(games, () => { if (!selected.value) selectedId.value = null })
onMounted(() => window.addEventListener('keydown', escape))
onUnmounted(() => window.removeEventListener('keydown', escape))
defineExpose({ fitOverview, resetScale })
</script>

<style scoped>
.ko-stage {
  --board: #edf3f3; --paper: white; --ink-ko: #152a36; --sub: #4a5d6d; --rule: #c4d0d5;
  --won: #007154; --pending: #7667b5; --hot: #b13c0d; --soft: #e1f4eb; --warm: #fff0e3;
  height: 100%; min-height: 0; display: flex; flex-direction: column; background: var(--board);
  color: var(--ink-ko); font-variant-numeric: tabular-nums; font-size: 14px; line-height: 1.35;
}
html:not([data-theme="court"]) .ko-stage {
  --board: var(--bg); --paper: var(--panel-solid); --ink-ko: var(--heading); --sub: var(--text);
  --rule: rgba(var(--tint-rgb),.26); --won: #60e5b4; --pending: #baafff; --hot: #ffb074;
  --soft: #183f37; --warm: #472918;
}
.ko-stage button {
  display: inline-flex; align-items: center; justify-content: center; gap: 6px; cursor: pointer;
  background: var(--paper); color: inherit; font: inherit; font-weight: 650; padding: 6px 11px;
  border-radius: 7px; border: 1px solid var(--rule); white-space: nowrap;
}
.ko-stage button:hover { border-color: var(--won); color: var(--won); }
.ko-stage button:focus-visible { outline: 3px solid var(--pending); outline-offset: 2px; }
.ko-stage button:disabled { opacity: .45; cursor: default; }
.ko-stage .primary { background: var(--won); border-color: transparent; color: var(--paper); }
.ko-stage .primary:hover { color: var(--paper); filter: brightness(1.08); }
.ko-bar, .actions, .ko-tools, .zoom, .legend, .title, .detail { display: flex; align-items: center; gap: 12px; }
.ko-bar, .ko-tools { flex: none; background: var(--paper); padding: 10px 16px; }
.ko-bar { flex-wrap: wrap; border-bottom: 1px solid var(--rule); }
.ko-bar h2, .inspector h3, .inspector h4 { margin: 0; color: inherit; font-size: 18px; }
.division, .caption { font-weight: 700; color: var(--won); }
.division { max-width: 18em; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; padding: 4px 9px; border-radius: 5px; background: var(--soft); }
.progress, .sync, .ko-tools, .inspector p { color: var(--sub); font-weight: 550; font-size: 13px; }
.actions, .zoom { margin-left: auto; gap: 8px; }
.actions .follow { color: var(--hot); border-color: currentColor; }
.follow i { border-radius: 50%; width: 8px; height: 8px; background: currentColor; }
.warning { text-align: center; color: var(--hot); background: var(--warm); font-weight: 600; padding: 4px; }
.workspace, .drawing, .ko-stage .bracket-viewport { position: relative; flex: 1; min-height: 0; min-width: 0; display: flex; }
.drawing { flex-direction: column; }
.rounds { position: relative; height: 40px; overflow: hidden; border-bottom: 1px solid var(--rule); flex: none; }
.rounds span { position: absolute; top: 50%; transform: translate(-50%, -50%); font-size: 16px; font-weight: 750; white-space: nowrap; }
.rounds small { margin-right: 6px; color: var(--won); font-size: 13px; }
.ko-stage .bracket-viewport { height: auto; overflow: clip; touch-action: pan-y pinch-zoom; user-select: none; cursor: grab; }
.immersive .bracket-viewport { touch-action: none; }
.ko-stage .is-dragging, .is-dragging .ko-card { cursor: grabbing; }
.tree, .links { position: absolute; top: 0; left: 0; transform-origin: 0 0; }
.links { pointer-events: none; }
.links path { stroke: var(--pending); stroke-width: 2; stroke-dasharray: 5 5; stroke-linecap: round; }
.links .advanced { stroke: var(--won); stroke-width: 3.2; stroke-dasharray: none; }
.tree .ko-card {
  position: absolute; width: var(--w); height: var(--h); padding: 0; border: none;
  display: grid; grid-template-columns: minmax(0,1fr); grid-template-rows: var(--head) var(--row) var(--row) 1fr;
  gap: 0; overflow: hidden; border-radius: 12px; text-align: left; line-height: 1.1;
  box-shadow: 0 2px 7px #0d31331c; font-size: 21px; font-weight: 650;
}
.tree .ko-card::after { content: ''; position: absolute; inset: 0; border-radius: inherit; box-shadow: inset 0 0 0 2px var(--rule); }
.tree .ko-card.playing::after { box-shadow: inset 0 0 0 3px var(--hot); }
.tree .ko-card:hover, .tree .ko-card.selected { outline: 3px solid var(--won); outline-offset: 3px; color: inherit; }
.top, .person, .meta { display: flex; align-items: center; height: 100%; padding: 0 15px; gap: 8px; }
.top, .meta { justify-content: space-between; font-size: 17px; font-weight: 650; color: var(--sub); }
.top { background: color-mix(in srgb, var(--board), var(--paper) 45%); }
.top b { letter-spacing: 1px; }
.finished .top span, .won { color: var(--won); font-weight: 800; }
.playing .top { background: var(--warm); color: var(--hot); }
.person > span, .meta > span, .quick span { text-overflow: ellipsis; overflow: hidden; white-space: nowrap; }
.meta > span:only-child { white-space: pre; }
.person svg { flex-shrink: 0; }
.person + .person, .meta { box-shadow: inset 0 1px var(--rule); }
.person.waiting { color: var(--sub); font-size: 19px; }
.person strong { margin-left: auto; font-size: 25px; }
.playing strong { color: var(--hot); }
.inspector { width: clamp(270px, 23vw, 350px); overflow-y: auto; background: var(--paper); border-left: 1px solid var(--rule); padding: 16px 18px; overscroll-behavior: contain; }
.title, .detail { justify-content: space-between; }
.title button { border: 0; font-size: 24px; padding: 0 6px; }
.caption { margin: 16px 0 10px; }
.detail { font-size: 17px; font-weight: 650; padding: 6px 0; overflow-wrap: anywhere; }
.detail strong { font-size: 23px; }
.inspector p { line-height: 1.6; font-size: 14px; white-space: pre-wrap; overflow-wrap: anywhere; margin: 8px 0 12px; }
.inspector h4 { border-top: 1px solid var(--rule); padding-top: 16px; margin: 16px 0 10px; font-size: 16px; }
.inspector .quick { display: grid; grid-template-columns: minmax(0,1fr) auto; width: 100%; text-align: left; padding: 10px; margin: 8px 0; }
.quick span:first-child { color: var(--sub); font-size: 13px; grid-column: 1 / -1; }
.quick b { font-size: 17px; }
.inspector .current { background: var(--soft); color: var(--won); }
.ko-tools { border-top: 1px solid var(--rule); padding-block: 8px; }
.legend { gap: 8px; }
.legend i { width: 26px; border-top: 3px solid var(--won); }
.legend i + i { margin-left: 8px; border-top: 2px dashed var(--pending); }
.tip { margin-left: 14px; }
.zoom { gap: 0; color: var(--ink-ko); border: 1px solid var(--rule); border-radius: 7px; }
.zoom button { border: none; font-size: 14px; height: 32px; }
.zoom button:nth-child(-n+2) { border-right: 1px solid var(--rule); border-radius: 0; background: none; }
.zoom button[aria-label] { font-size: 21px; }
.zoom output { text-align: center; min-width: 44px; font-size: 14px; font-weight: 700; }
@media (max-width: 1050px) {
  .sync, .progress, .tip { display: none; }
  .ko-bar, .actions { gap: 6px; }
  .actions { flex-wrap: wrap; }
}
@media (max-width: 760px) {
  .ko-bar, .ko-tools { padding: 6px; }
  .ko-bar h2 { font-size: 16px; }
  .ko-bar button, .zoom button { font-size: 12px; padding-inline: 7px; }
  .actions { margin: 0; gap: 4px; }
  .actions svg, .legend { display: none; }
  .workspace { flex-direction: column; }
  .inspector { width: 100%; height: 44%; border-top: 1px solid var(--rule); padding: 10px 14px; }
  .rounds { height: 32px; }
}
</style>
