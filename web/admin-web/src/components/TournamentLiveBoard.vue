<template>
  <div class="live-board">
    <div v-if="accessDenied" class="sync-error access-denied" role="alert">
      {{ deniedMessage }}
    </div>
    <div v-else-if="error" class="sync-error" role="alert">
      {{ error }}<span v-if="snapshot"> · 保留 {{ updated }} 的数据</span>
      <button type="button" class="text-action" :disabled="loading" @click="refresh">重试</button>
    </div>
    <p v-if="!snapshot && !error && !accessDenied" class="panel loading" role="status">正在同步赛况…</p>
    <template v-if="snapshot">
      <div class="board-strip">
        <div class="overall">
          <strong>{{ phase }}</strong>
          <span>已完赛 <b>{{ completed }}</b> / {{ stageRows.length }}</span>
          <div class="meter"><i :style="{ width: percent(completed, stageRows.length) }" /></div>
        </div>
        <div v-if="pointMode" class="counters">
          <span>记分中 <b>{{ scoring.length }}</b></span>
          <span>已接场 <b>{{ ready.length }}</b></span>
          <span>需关注 <b>{{ issues.length }}</b></span>
        </div>
        <div v-else class="counters"><span>未完赛 <b>{{ stageRows.length - completed }}</b></span></div>
        <div class="board-tools">
          <button class="text-action" type="button" @click="openCourtList">安排场地</button>
          <RouterLink v-if="tournamentType === 0 || (tournamentType === 1 && snapshot.knockoutGenerated)"
            class="text-action" :to="{ ...scheduleRoute, query: { ...scheduleRoute.query, view: 'bracket' } }">对阵晋级图</RouterLink>
          <RouterLink v-if="!error" class="text-action" target="_blank" rel="noopener"
            :to="{ name: 'display', params: { id: tournamentId }, query: { divisionId } }">赛事大屏 ↗</RouterLink>
          <PhoneEntry :tournament-id="tournamentId" :division-id="divisionId"
            :tournament-name="tournamentName" :division-name="divisionName" />
        </div>
        <button type="button" class="sync" :disabled="loading" @click="refresh" aria-label="刷新现场数据">
          <UiIcon name="refresh" :size="16" />{{ error ? '上次同步' : '更新于' }} {{ updated }}
        </button>
      </div>
      <div v-if="standingsError" class="sync-error" role="alert">排名同步失败，请刷新重试</div>
      <div v-else-if="standings?.allGroupMatchesFinished && standings.hasUnresolvedTie" class="board-heading tie-alert">
        <strong>存在同分待裁定</strong>
        <RouterLink :to="{ ...scheduleRoute, query: { ...scheduleRoute.query, view: 'qualification' } }">前往出线裁定 →</RouterLink>
      </div>
      <div v-else-if="tournamentType === 1 && !snapshot.knockoutGenerated && allDone" class="promotion">
        <div>
          <strong>小组赛已全部完成</strong>
          <span v-if="expectedKnockout"> · 预计淘汰赛 {{ expectedKnockout }} 场</span>
          <p v-if="qualifiers.length">晋级名单 · {{ qualifiers.join('、') }}</p>
        </div>
        <KnockoutAction v-if="canManageKnockout && standings?.allGroupMatchesFinished && standings.hasUnresolvedTie === false && !error"
          :tournament-id="tournamentId" :division-id="divisionId" @generated="emit('generated')" @stale="refresh(true)" />
      </div>
      <div v-else-if="allDone" class="promotion">
        <strong>本组已完成 · 共 {{ rows.length }} 场</strong>
        <RouterLink :to="tournamentType === 2 ? rankRoute : resultRoute">{{ tournamentType === 2 ? '查看最终排名' : '查看最终赛果' }} →</RouterLink>
      </div>
      <div class="board-columns">
        <div class="main-column">
          <template v-if="!pointMode">
            <RefereeSessions v-if="showSessions" :tournament-id="tournamentId" :division-id="divisionId"
              :rows="rows" :offline="!!error" @permission-denied="handleChildPermissionDenied" />
            <div class="board-heading">
              <h2>{{ results.length ? '已完赛对阵' : '本阶段对阵' }}</h2>
              <small>{{ results.length ? '按轮次倒序' : '双方已确定' }}</small>
            </div>
            <div v-if="featured.length" class="score-grid">
              <button v-for="row in featured" :key="row.id" type="button" class="live-card" @click="open(row)">
                <span class="card-head"><span>{{ row.label }}{{ courtLabel(row) }}</span>{{ row.state }}</span>
                <span class="score-line">
                  <strong class="name">{{ row.left }}</strong>
                  <strong class="result-total">{{ row.total || 'VS' }}</strong>
                  <strong class="name">{{ row.right }}</strong>
                </span>
                <span class="card-foot"><span>{{ row.winner ? '胜方　' + row.winner : row.score || sportLabel }}</span><UiIcon name="right" :size="16" /></span>
              </button>
            </div>
            <div v-else class="no-games"><strong>暂无双方已确定的对阵</strong></div>
          </template>
          <template v-else>
            <div class="board-heading">
              <h2>正在记分 <span>{{ scoring.length }}</span></h2>
              <small v-if="scoring.length"><ServeMark />发球方</small>
            </div>
            <div v-if="scoring.length" class="score-grid">
              <button v-for="row in scoring" :key="row.id" type="button" class="live-card" @click="open(row)">
                <span class="card-head">
                  <span>{{ row.label }}{{ courtLabel(row) }}</span>
                  <span v-if="row.live.currentGameNo">第 {{ row.live.currentGameNo }} 局</span>
                </span>
                <span class="score-line">
                  <strong class="name"><ServeMark v-if="row.live.serveSide === 'left'" />{{ row.left }}</strong>
                  <span class="points"><b>{{ row.live.leftScore ?? '–' }}</b><i>:</i><b>{{ row.live.rightScore ?? '–' }}</b></span>
                  <strong class="name">{{ row.right }}<ServeMark v-if="row.live.serveSide === 'right'" /></strong>
                </span>
                <span class="card-foot">
                  <span><UiIcon name="user" :size="15" />{{ row.live.refereeName || '执裁中' }}
                    <time v-if="row.live.session">{{ sessionLabel(row.live.session) }}</time>
                    <time v-else-if="clockTime(row.live.lastEventAt)" title="最近记分事件">{{ clockTime(row.live.lastEventAt) }}</time>
                  </span>
                  <span v-if="hasGames(row)">局分 {{ row.live.leftGameWins }} : {{ row.live.rightGameWins }}</span>
                  <UiIcon name="right" :size="16" />
                </span>
              </button>
            </div>
            <div v-else class="no-games">
              <strong>{{ allDone ? phase + '已全部完赛' : '暂无正在记分的比赛' }}</strong>
              <span v-if="allDone && tournamentType === 1 && phase === '小组赛'">等待生成淘汰赛对阵</span>
              <span v-else-if="issues.length">有 {{ issues.length }} 场比赛需要核实，请查看「需关注」。</span>
              <span v-else-if="!allDone">裁判记下第一分后，这里会显示比分。</span>
              <BadmintonCourt />
            </div>
          </template>

          <section class="board-panel" v-if="nextRows.length">
            <div class="board-heading"><h2>{{ pointMode ? '后续对阵' : '未完赛对阵' }}</h2><RouterLink :to="scheduleRoute">完整赛程 <UiIcon name="right" :size="15" /></RouterLink></div>
            <button v-for="row in nextRows" :key="row.id" type="button" class="next-row" @click="open(row)">
              <span>{{ row.label }}{{ courtLabel(row) }}</span>
              <span class="pair"><b>{{ row.left }}</b><i>VS</i><b>{{ row.right }}</b></span>
              <span v-if="row.live?.locked" class="claimed">{{ row.live.refereeName }} 已接场<template v-if="row.live.session"> · {{ sessionLabel(row.live.session) }}</template></span>
              <span v-else>{{ row.state }}</span>
            </button>
          </section>
          <RouterLink v-else class="schedule-link" :to="scheduleRoute">查看赛程与排名 <UiIcon name="right" :size="16" /></RouterLink>
        </div>
        <aside>
          <section v-if="!pointMode" class="board-panel mode-note">
            <h2>{{ sportLabel }} · 赛况总览</h2>
            <p>每 30 秒更新对阵、完赛进度和已提交的赛果。逐分比分仅在羽毛球个人单打组显示。</p>
            <RouterLink :to="scheduleRoute">查看全部赛果 <UiIcon name="right" :size="15" /></RouterLink>
          </section>
          <section v-else class="board-panel attention">
            <div class="board-heading"><h2>需关注 <span>{{ issues.length }}</span></h2></div>
            <p v-if="!issues.length" class="clear"><UiIcon name="check" />暂无待核实场次</p>
            <button v-for="row in issues" :key="row.id" type="button" class="issue" @click="open(row)">
              <span><UiIcon name="alert" :size="17" />{{ row.label }}{{ courtLabel(row) }}</span>
              <strong>{{ row.left }}　{{ row.live.leftScore ?? '–' }} : {{ row.live.rightScore ?? '–' }}　{{ row.right }}</strong>
              <span>{{ row.live.matchEnded ? '比赛待结算' : '已有记分，暂无有效执裁会话' }}<UiIcon name="right" :size="16" /></span>
            </button>
          </section>
          <section class="board-panel breakdown">
            <RouterLink v-if="tournamentType === 1 && snapshot.knockoutGenerated" :to="rankRoute">查看小组排名 →</RouterLink>
            <h2>{{ phase === '小组赛' ? '各组进度' : '赛程进度' }}</h2>
            <div v-for="group in progress" :key="group.name" class="progress-row">
              <span>{{ group.name }}</span><span>{{ group.done }} / {{ group.total }} · 剩 {{ group.total - group.done }} 场</span>
              <div class="meter"><i :style="{ width: percent(group.done, group.total) }" /></div>
            </div>
          </section>
        </aside>
      </div>
    </template>

    <dialog v-if="showCourtList" ref="courtList" @close="showCourtList = false" aria-labelledby="court-title" @click.self="courtList.close()">
      <div class="detail">
        <button type="button" class="close" aria-label="关闭场地列表" autofocus @click="courtList.close()">×</button>
        <h2 id="court-title">安排场地</h2>
        <p v-if="!courtRows.length">当前没有可安排的场次</p>
        <button v-for="row in courtRows" :key="row.id" type="button" class="court-row" @click="open(row)">
          <span>{{ row.label }}{{ courtLabel(row) }}</span>
          <b>{{ row.left || '待定' }} 对 {{ row.right || '待定' }}</b>
        </button>
      </div>
    </dialog>
    <dialog ref="dialog" aria-labelledby="live-detail-title" @close="selectedId = ''" @click.self="dialog.close()">
      <div class="detail">
        <button type="button" class="close" aria-label="关闭场次详情" autofocus @click="dialog.close()">×</button>
        <h2 id="live-detail-title">{{ selected?.label || '场次详情' }} <span v-if="selected">{{ selected.state }}</span></h2>
        <p v-if="!selected">场次信息已更新，请返回看板</p>
        <template v-else>
          <p v-if="error" role="alert">同步中断 · {{ updated }} 的数据</p>
          <div class="detail-score">
            <strong>{{ selected.left }}</strong>
            <b>{{ selected.live?.leftScore != null && selected.live.rightScore != null ? selected.live.leftScore + ' : ' + selected.live.rightScore : selected.total || 'VS' }}</b>
            <strong>{{ selected.right }}</strong>
          </div>
          <p>{{ divisionName }} · {{ tournamentName }}</p>
          <p v-if="selected.courtNo">当前场地 · {{ selected.courtNo }}号场</p>
          <form v-if="editable(selected)" class="court-edit" @submit.prevent="saveCourt(false)">
            <label>场地号 <input v-model="draft" inputmode="numeric" placeholder="1～999" :disabled="saving" /></label>
            <button type="submit" :disabled="saving || !!error">{{ saving ? '保存中' : '保存' }}</button>
            <button type="button" :disabled="saving || !!error" @click="saveCourt(true)">清空</button>
          </form>
          <p v-else>比赛已记分或结束，场地只读</p>
          <p v-if="courtNotice" role="status">{{ courtNotice }}</p>
          <dl v-if="!pointMode">
            <div v-if="selected.winner"><dt>胜方</dt><dd>{{ selected.winner }}</dd></div>
            <div v-if="selected.score"><dt>赛果</dt><dd>{{ selected.score }}</dd></div>
          </dl>
          <dl v-else-if="selected.live">
            <div v-if="selected.live.currentGameNo">
              <dt>局次与局分</dt><dd>第 {{ selected.live.currentGameNo }} 局
                <template v-if="hasGames(selected)"> · {{ selected.live.leftGameWins }} : {{ selected.live.rightGameWins }}</template>
              </dd>
            </div>
            <div><dt>当前执裁</dt><dd>{{ selected.live.locked ? selected.live.refereeName || '姓名暂缺' : '暂无有效执裁会话' }}</dd></div>
            <div v-if="['left', 'right'].includes(selected.live.serveSide)">
              <dt>发球方</dt><dd>{{ selected.live.serveSide === 'left' ? selected.left : selected.right }}</dd>
            </div>
            <div v-if="selected.live.lastEventAt"><dt>最近记录</dt><dd>{{ String(selected.live.lastEventAt).replace('T',' ').slice(0,19) }}</dd></div>
          </dl>
          <p v-if="selected.state === '待核实'">已有记分，请核对比分和最近记录。用手机进入本组赛程，选择本场重新接场。</p>
          <p v-if="selected.state === '待结算'">比赛已终局，等待裁判在手机上确认结算。</p>
          <IdleRelease v-if="pointMode && selected.live?.locked" :key="selected.id"
            :tournament-id="tournamentId" :row="selected" :offline="!!error" @refresh="refresh" />
        </template>
        <RouterLink :to="scheduleRoute">查看赛程与排名 <UiIcon name="right" :size="16" /></RouterLink>
      </div>
    </dialog>
  </div>
</template>

<script setup>
import { computed, h, nextTick, onMounted, onUnmounted, ref } from 'vue'
import { RouterLink } from 'vue-router'
import KnockoutAction from './manage/KnockoutAction.vue'
import PhoneEntry from './PhoneEntry.vue'
import BadmintonCourt from './BadmintonCourt.vue'
import IdleRelease from './IdleRelease.vue'
import RefereeSessions from './RefereeSessions.vue'
import UiIcon from './UiIcon.vue'
import { groupName } from '../utils/groupStandings'
import { fetchTournamentGroupStandings, updateMatchCourt, fetchDivisionLive, fetchTournamentBracket, fetchTournamentGroups, fetchTournamentDetail } from '../services/api'
import { isAutomaticBye, formatScoreDisplay } from '../utils/matchFormatters'

const emit = defineEmits(['generated', 'access-denied'])
const props = defineProps({
  canManageKnockout: Boolean,
  expectedKnockout: Number,
  tournamentId: { type: String, required: true },
  divisionId: { type: String, required: true },
  tournamentType: Number,
  pointMode: Boolean,
  showSessions: Boolean,
  sportLabel: String,
  tournamentName: String,
  divisionName: String,
  scheduleRoute: { type: Object, required: true },
})
const ServeMark = () => h('svg', { width: 17, height: 17, viewBox: '0 0 24 24', role: 'img', 'aria-label': '发球', fill: 'currentColor' },
  [h('path', { d: 'M3 16l5 5a3.55 3.55 0 0 1-5-5Zm1-2 2-2 6 6-2 2ZM7 10 10 2l4 1-5 9Zm4 3 5-10 4 2-8 10Zm3 3 7-9 2 5-7 6Z' })])
const sessionLabel = session => session.pending ? '等待心跳释放' : '空闲 ' + session.idleSeconds + ' 秒'
const snapshot = ref(null)
const updated = ref('')
const loading = ref(false)
const error = ref('')
const accessDenied = ref(false)
const deniedMessage = ref('')
const selectedId = ref('')
const dialog = ref(null)
const phase = computed(() => snapshot.value?.knockoutGenerated || props.tournamentType === 0
  ? '淘汰赛' : props.tournamentType === 2 ? '循环赛' : '小组赛')
const percent = (value, total) => (total ? value * 100 / total : 0) + '%'
const hasGames = row => row.live?.leftGameWins != null && row.live?.rightGameWins != null
const clockTime = value => String(value || '').match(/\d{2}:\d{2}:\d{2}/)?.[0]

// 对阵与记分来自同一次服务端读取。分数已按原始选手顺序保存，换边无需再交换。
const rows = computed(() => {
  const live = new Map((snapshot.value?.matches || []).map(m => [String(m.matchId), m]))
  const fixtures = snapshot.value?.fixtures || []
  // 纯循环赛既有数据契约里 fixtures.stageType 可能为 1，须先按 tournamentType 排除，避免误判为淘汰赛。
  const isKnockoutFixture = f => props.tournamentType !== 2 && f.stageType === 1
  const finalRound = fixtures.reduce((round, f) => isKnockoutFixture(f) && f.matchRole !== 1
    ? Math.max(round, f.roundNum) : round, 0)
  return fixtures.map(fixture => {
    const id = String(fixture.matchId)
    const m = live.get(id)
    const knockout = isKnockoutFixture(fixture)
    const group = knockout ? '淘汰赛' : props.tournamentType === 2 ? '循环赛' : groupName(fixture.groupNo)
    const roundsLeft = finalRound - fixture.roundNum
    const label = knockout && fixture.matchRole === 1 ? '季军赛'
      : knockout && roundsLeft === 0 ? '决赛'
      : knockout && roundsLeft === 1 ? '半决赛'
      : group + ' · 第 ' + fixture.roundNum + ' 轮'
    const state = fixture.finished ? '已完赛' : !props.pointMode ? '未完赛' : m?.matchEnded ? '待结算'
      : m?.hasScored ? (m.locked ? '记分中' : '待核实') : m?.locked ? '已接场' : '待开始'
    return { id, group, label, courtNo: fixture.courtNo, courtLocked: fixture.courtLocked, left: fixture.leftName, right: fixture.rightName, round: fixture.roundNum, live: m, state,
      total: fixture.total, score: fixture.score, winner: fixture.winner }
  })
})
const stageRows = computed(() => phase.value === '淘汰赛'
  ? rows.value.filter(row => row.group === '淘汰赛') : rows.value)
const completed = computed(() => stageRows.value.filter(row => row.state === '已完赛').length)
const allDone = computed(() => stageRows.value.length > 0 && completed.value === stageRows.value.length)
const scoring = computed(() => rows.value.filter(row => row.state === '记分中'))
const ready = computed(() => rows.value.filter(row => row.state === '已接场'))
const issues = computed(() => rows.value.filter(row => ['待结算', '待核实'].includes(row.state)))
const results = computed(() => stageRows.value.filter(row => row.state === '已完赛').sort((a, b) => b.round - a.round))
const upcoming = computed(() => [...ready.value, ...stageRows.value.filter(row => ['待开始', '未完赛'].includes(row.state) && row.left && row.right)
  .sort((a, b) => a.round - b.round)])
const featured = computed(() => (results.value.length ? results.value : upcoming.value).slice(0, 4))
const nextRows = computed(() => {
  const start = props.pointMode || results.value.length ? 0 : featured.value.length
  return upcoming.value.slice(start, start + Math.max(5, ready.value.length))
})
const progress = computed(() => {
  const stats = new Map()
  for (const row of rows.value) {
    if (!stats.has(row.group)) stats.set(row.group, { name: row.group, total: 0, done: 0 })
    const group = stats.get(row.group)
    group.total++
    if (row.state === '已完赛') group.done++
  }
  return Array.from(stats.values())
})
const selected = computed(() => rows.value.find(row => row.id === selectedId.value))
const standings = ref(null)
const rankRoute = computed(() => ({
  ...props.scheduleRoute, query: { ...props.scheduleRoute.query, view: 'rankings' },
}))
const resultRoute = computed(() => ({
  ...props.scheduleRoute, query: { ...props.scheduleRoute.query },
}))
const qualifiers = computed(() => {
  const data = standings.value
  if (!data?.allGroupMatchesFinished || data.hasUnresolvedTie !== false) return []
  return (data.groups || []).flatMap(g => (g.standings || [])
    .filter(s => s.qualified === true && s.playerName).map(s => s.playerName))
})
const standingsError = ref(false)
let standingsAt = 0
let standingsVersion = 0
async function syncStandings(force) {
  if (props.tournamentType !== 1 || snapshot.value?.knockoutGenerated || !allDone.value) {
    standingsVersion++
    standings.value = null
    standingsAt = 0
    standingsError.value = false
    return
  }
  if (!force && Date.now() - standingsAt < 30000) return
  standingsAt = Date.now()
  const version = ++standingsVersion
  try {
    const data = await fetchTournamentGroupStandings(props.tournamentId, props.divisionId)
    if (disposed || version !== standingsVersion) return
    standings.value = data
    standingsError.value = false
  } catch {
    if (!disposed && version === standingsVersion) standingsError.value = true
  }
}
const courtList = ref(null)
const showCourtList = ref(false)
async function openCourtList() {
  if (accessDenied.value) return
  showCourtList.value = true
  await nextTick()
  courtList.value?.showModal()
}
const draft = ref('')
const saving = ref(false)
const courtNotice = ref('')
const courtLabel = row => row.courtNo ? ' · ' + row.courtNo + '号场' : ''
const editable = row => !row.courtLocked && !row.live?.hasScored && !row.live?.matchEnded && row.state !== '已完赛'
const courtRows = computed(() => rows.value.filter(editable))
let snapshotVersion = 0
let editorVersion = 0
async function saveCourt(clear) {
  if (accessDenied.value || saving.value || error.value || !selected.value || !editable(selected.value)) return
  if (!clear && !/^[1-9][0-9]{0,2}$/.test(draft.value)) {
    courtNotice.value = '请输入 1～999 的整数'
    return
  }
  const id = selectedId.value
  const version = editorVersion
  const value = clear ? null : Number(draft.value)
  saving.value = true
  courtNotice.value = ''
  try {
    await updateMatchCourt(props.tournamentId, id, value)
    if (disposed || accessDenied.value) return
    snapshotVersion++
    const fixture = snapshot.value?.fixtures.find(f => String(f.matchId) === id)
    if (fixture) fixture.courtNo = value
    if (version === editorVersion) {
      draft.value = String(value ?? '')
      courtNotice.value = clear ? '场地已清空' : '场地已保存'
    }
  } catch (e) {
    if (await handlePermissionError(e.status)) return
    if (version === editorVersion) courtNotice.value = e.message || '保存失败，请重试'
  } finally {
    saving.value = false
    refresh()
  }
}
function open(row) {
  if (accessDenied.value) return
  editorVersion++
  draft.value = String(row.courtNo ?? '')
  courtNotice.value = ''
  selectedId.value = row.id
  dialog.value.showModal()
}

// 团体、双打和排球按原赛程口径展示。只保留对阵及已结算字段，不从父场推测子项记分或执裁人。
function scheduleFixtures(source, stageType) {
  if (!Array.isArray(source?.matches) || !Array.isArray(source?.players)) throw new Error('对阵数据不完整')
  const names = new Map(source.players.map(player => [String(player.id), player.name]))
  return source.matches.filter(m => !isAutomaticBye(m)).map(m => {
    const finished = [2, 3].includes(Number(m.status))
    const total = finished && m.leftGameWins != null && m.rightGameWins != null
      ? m.leftGameWins + ' : ' + m.rightGameWins : ''
    return {
      matchId: m.id, courtNo: m.courtNo, courtLocked: m.courtLocked, stageType, groupNo: source.groupNo, roundNum: m.roundNum, matchRole: m.matchRole,
      leftName: names.get(String(m.leftPlayerId)), rightName: names.get(String(m.rightPlayerId)),
      finished, total, score: finished ? formatScoreDisplay(m.scoreDisplay) : '',
      winner: finished && m.winnerId ? names.get(String(m.winnerId)) : '',
    }
  })
}

async function fetchScheduleSnapshot(signal) {
  const { tournamentId, divisionId, tournamentType } = props
  const fixtures = []
  let knockoutGenerated = tournamentType === 0
  if (!knockoutGenerated) {
    const data = await fetchTournamentGroups(tournamentId, divisionId, signal)
    if (!Array.isArray(data?.groups)) throw new Error('分组数据不完整')
    for (const group of data.groups) fixtures.push(...scheduleFixtures(group, 0))
    knockoutGenerated = tournamentType === 1 && data.knockoutGenerated === true
  }
  if (knockoutGenerated) {
    const bracket = await fetchTournamentBracket(tournamentId, divisionId, signal)
    fixtures.push(...scheduleFixtures(bracket, 1))
  }
  return { fixtures, matches: [], knockoutGenerated }
}

let timer
let request
let disposed = false
let accessCheckVersion = 0
let lastAccessCheck = 0
const ACCESS_DENIED_MESSAGE = '当前账号已无现场管理权限，请联系赛事创建者。'

/** 权限失效：立即清空全部管理数据、关闭管理弹窗并使所有在途请求失效。 */
function clearManagementState() {
  snapshotVersion++
  standingsVersion++
  editorVersion++
  accessCheckVersion++
  request?.abort()
  request = null
  clearTimeout(timer)
  snapshot.value = null
  standings.value = null
  standingsError.value = false
  standingsAt = 0
  selectedId.value = ''
  draft.value = ''
  courtNotice.value = ''
  saving.value = false
  loading.value = false
  showCourtList.value = false
  courtList.value?.close()
  dialog.value?.close()
  error.value = ''
}

function denyAccess(message = ACCESS_DENIED_MESSAGE) {
  if (accessDenied.value) return
  deniedMessage.value = message
  clearManagementState()
  accessDenied.value = true
  emit('access-denied')
}

/** 用赛事详情（creator/refereeRole/archived）确认是否仍具备现场管理权限；网络异常返回 false 保留数据。 */
async function verifyManagementAccess() {
  const version = ++accessCheckVersion
  try {
    const detail = await fetchTournamentDetail(props.tournamentId)
    if (disposed || version !== accessCheckVersion) return false
    return !detail || !!detail.archived || !(detail.creator === true || detail.refereeRole === 'ADMIN')
  } catch (e) {
    if (disposed || version !== accessCheckVersion) return false
    return e?.status === 404
  }
}

/** 服务端明确拒绝时统一处理；400 需用详情核实，避免把普通参数错误误判成撤权。 */
async function handlePermissionError(status) {
  if (accessDenied.value) return true
  if (status === 401) {
    denyAccess('登录状态已失效，请重新登录。')
    return true
  }
  if ([403, 404, 409].includes(status)) {
    denyAccess()
    return true
  }
  if (status === 400) {
    const noAccess = await verifyManagementAccess()
    if (noAccess) {
      denyAccess()
      return true
    }
  }
  return false
}

/** 子组件（执裁会话）报告权限异常时，由看板统一核实后清理。 */
async function handleChildPermissionDenied() {
  if (accessDenied.value) return
  const noAccess = await verifyManagementAccess()
  if (noAccess) denyAccess()
}

/** 非逐分模式（双打/排球/团体）的赛程查询对普通用户合法，需周期性核实管理权限。 */
async function checkManagementAccessPeriodically() {
  if (accessDenied.value) return
  if (props.pointMode) {
    lastAccessCheck = Date.now()
    return
  }
  if (Date.now() - lastAccessCheck < 10000) return
  lastAccessCheck = Date.now()
  const noAccess = await verifyManagementAccess()
  if (noAccess) denyAccess()
}

async function refresh(force = false) {
  if (accessDenied.value || loading.value || document.hidden || disposed) return
  const version = snapshotVersion
  clearTimeout(timer)
  loading.value = true
  request = new AbortController()
  const deadline = setTimeout(() => request.abort(), 9000)
  try {
    const data = props.pointMode
      ? await fetchDivisionLive(props.tournamentId, props.divisionId, request.signal)
      : await fetchScheduleSnapshot(request.signal)
    if (disposed) return
    if (version !== snapshotVersion) return
    if (!Array.isArray(data?.matches) || !Array.isArray(data?.fixtures)) throw new Error('现场数据不完整')
    snapshot.value = data
    syncStandings(!!force)
    updated.value = clockTime(data.serverTime) || new Date().toLocaleTimeString('zh-CN', { hour12: false })
    error.value = ''
    checkManagementAccessPeriodically()
  } catch (e) {
    if (disposed || version !== snapshotVersion) return
    if (accessDenied.value) return
    if (await handlePermissionError(e.status)) return
    error.value = e.name === 'AbortError' ? '现场同步超时' : e instanceof TypeError ? '现场同步中断' : e.message || '现场同步中断'
  } finally {
    clearTimeout(deadline)
    loading.value = false
    if (!disposed && !accessDenied.value && !document.hidden) {
      timer = setTimeout(refresh, props.pointMode ? (error.value ? 10000 : 3000) : 30000)
    }
  }
}
function visibilityChanged() {
  if (document.hidden) clearTimeout(timer)
  else refresh()
}
onMounted(() => {
  document.addEventListener('visibilitychange', visibilityChanged)
  refresh()
})
onUnmounted(() => {
  disposed = true
  accessCheckVersion++
  document.removeEventListener('visibilitychange', visibilityChanged)
  clearTimeout(timer)
  request?.abort()
})
</script>

<style scoped>
.live-board { font-variant-numeric: tabular-nums; }
.result-total { color: #e1ff6c; font: 700 28px/1.15 'Segoe UI', system-ui, sans-serif; }
.mode-note p { color: var(--muted); font-size: 14px; margin: 10px 0 16px; line-height: 1.7; }
.detail dd { white-space: pre-wrap; }
.board-strip, .overall, .counters, .sync, .board-heading, .board-heading small, .card-head, .card-foot, .card-foot span, .issue span, .clear, a {
  display: flex; align-items: center; gap: 8px;
}
.board-strip { justify-content: space-between; flex-wrap: wrap; gap: 12px 24px; padding-bottom: 19px; }
.overall { flex: 1; gap: 20px; }
.overall strong { font-size: 19px; color: var(--heading); }
.overall span, .counters { white-space: nowrap; }
.overall b, .counters b { font-size: 18px; color: var(--heading); margin-left: 4px; }
.meter { height: 7px; background: rgba(var(--tint-rgb),.11); overflow: hidden; border-radius: 10px; }
.overall .meter { flex: 1; min-width: 70px; max-width: 430px; }
.meter i { display: block; height: 100%; background: var(--accent); border-radius: inherit; transition: width .25s; }
.counters { gap: 0; }
.counters span { padding: 0 18px; }
.counters span + span { border-left: 1px solid var(--line); }
.sync { color: var(--muted); font-size: 13px; border: none; background: transparent; min-height: 38px; padding: 0; }
.sync:hover, a { color: var(--accent); }
.sync-error { padding: 8px 14px; background: var(--warn-bg); color: var(--warn-ink); margin-bottom: 14px; border-radius: 8px; }
.sync-error button { min-height: 36px; margin-left: 8px; }
.board-columns { display: grid; grid-template-columns: minmax(0, 1fr) minmax(300px, 26%); gap: 22px; align-items: start; }
.main-column, aside { min-width: 0; }
aside { display: grid; gap: 18px; }
.board-heading { justify-content: space-between; min-height: 32px; margin-bottom: 14px; }
.board-heading small { color: var(--muted); }
h2 { font-size: 20px; display: flex; align-items: center; gap: 10px; }
h2 span { min-width: 26px; text-align: center; border-radius: 7px; font-size: 15px; background: rgba(var(--accent-rgb),.09); color: var(--accent); padding: 2px 7px; }
.score-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px; }
.live-card, .no-games {
  display: grid; position: relative; overflow: hidden; padding: 15px 20px; border-radius: 14px; border: none;
  text-align: start; color: #fff;
  background: linear-gradient(126deg, transparent 63%, #0faa7524 63%, #0faa750c 83%, transparent 83%),
    radial-gradient(ellipse at top left, #00674d, transparent 83%), #053c33;
}
.live-card { min-width: 0; width: 100%; gap: 9px; transition: box-shadow .18s; }
.live-card:hover { box-shadow: 0 5px 16px #053c332b; }
.live-card:only-child { grid-column: 1 / -1; }
.live-card:only-child .score-line { width: min(100%, 560px); justify-self: center; }
.live-card::before {
  content: ''; position: absolute; width: 42%; height: 120%; right: -18%; bottom: -53%;
  transform: rotate(29deg); border: 1px solid #9affdb26; box-shadow: inset 0 0 0 9px #00664430, inset 0 0 0 10px #9affdb21;
}
.card-head, .card-foot { font-size: 14px; font-weight: 550; position: relative; justify-content: space-between; }
.card-head span:first-child::before { content: ''; display: inline-block; margin-right: 9px; width: 7px; height: 7px; background: #dfff64; border-radius: 50%; vertical-align: 2px; }
.score-line { display: grid; grid-template-columns: minmax(0,1fr) auto minmax(0,1fr); align-items: center; gap: 8px; min-height: 55px; }
.name {
  font-size: clamp(16px, 1.35vw, 21px); line-height: 1.35; overflow-wrap: anywhere;
  display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden;
}
.name:last-child { text-align: end; }
.name svg { vertical-align: middle; color: #e0ff72; margin-inline: 0 4px; }
.name:last-child svg { margin-inline: 4px 0; }
.points { color: #e1ff6c; display: grid; grid-template-columns: 1fr auto 1fr; gap: 8px; align-items: center; font: 700 36px/1.1 'Segoe UI', system-ui, sans-serif; text-align: center; font-variant-numeric: tabular-nums; }
.points i { font-style: normal; font-size: 25px; opacity: .7; }
.card-foot { color: #d5eeea; border-top: 1px solid #ffffff30; padding-top: 10px; font-size: 13px; }
.card-foot span:first-child { min-width: 0; overflow-wrap: anywhere; }
.card-foot span:nth-child(2) { flex: none; margin-left: auto; }
.card-foot svg { flex: none; }
.card-foot time { color: #b6d8cf; font-size: 12px; font-weight: 400; }
.no-games { padding: 26px; align-content: center; min-height: 148px; gap: 6px; }
.no-games strong { font-size: 20px; }
.no-games span { color: #c7e4de; }
.no-games svg { position: absolute; right: 16px; width: 38%; top: 0; height: 100%; }
.board-panel { min-width: 0; border-radius: 14px; padding: 18px 21px; background: var(--panel); border: 1px solid var(--line); }
.main-column .board-panel, .schedule-link { margin-top: 20px; }
.board-panel a, .schedule-link, .detail a { font-weight: 650; font-size: 14px; }
.issue, .next-row { display: grid; font-size: 14px; gap: 10px; width: 100%; text-align: left; color: var(--text); border: 0; background: transparent; }
.next-row { grid-template-columns: 1fr 2fr 1fr; align-items: center; min-height: 53px; border-top: 1px solid var(--line); padding: 9px 0; color: var(--muted); }
.next-row:hover, .next-row:hover b { color: var(--accent); }
.next-row span:last-child { text-align: right; overflow-wrap: anywhere; }
.claimed { color: var(--success); font-weight: 600; }
.pair { display: grid; grid-template-columns: minmax(0, 1fr) 48px minmax(0, 1fr); text-align: center; align-items: center; }
.pair b { overflow-wrap: anywhere; color: var(--heading); font-size: 15px; }
.pair i { color: var(--accent); font-size: 12px; font-weight: 700; }
.issue { border-radius: 9px; background: var(--warn-bg); color: var(--warn-ink); padding: 14px; gap: 6px; }
.issue + .issue { margin-top: 10px; }
.issue strong { color: var(--heading); overflow-wrap: anywhere; font-size: 17px; }
.issue span:last-child { justify-content: space-between; font-size: 13px; }
.clear { font-size: 14px; color: var(--muted); }
.clear svg { color: var(--success); }
.progress-row { display: grid; grid-template-columns: 1fr auto; gap: 9px; margin-top: 18px; font-size: 14px; }
.progress-row .meter { grid-column: 1/-1; }
.promotion { display: flex; flex-wrap: wrap; gap: 12px; justify-content: space-between; align-items: center; padding: 12px 16px; margin-bottom: 14px; background: var(--panel-solid); border-left: 4px solid var(--accent); overflow-wrap: anywhere; }
.promotion p { font-size: 14px; margin: 6px 0 0; }
.board-tools { display: flex; gap: 16px; }
.tie-alert { padding: 12px 16px; margin-bottom: 16px; border-left: 4px solid #c88124; background: var(--panel-solid); flex-wrap: wrap; }
.court-row { display: grid; width: 100%; text-align: left; padding: 12px 0; gap: 5px; border: 0; border-top: 1px solid var(--line); background: transparent; color: var(--text); overflow-wrap: anywhere; }
.court-row span { font-size: 13px; color: var(--accent); }
.court-edit { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-top: 16px; }
.court-edit input, .court-edit button { border-radius: 8px; border: 1px solid var(--line); padding: 8px; background: var(--panel-solid); color: var(--text); }
.court-edit input { width: 78px; }
.court-edit button[type=submit] { background: var(--accent); color: white; }
dialog { color: var(--text); background: var(--panel-solid); border: 1px solid var(--line); border-radius: 18px; padding: 0; width: min(440px, 92vw); }
dialog::backdrop { background: #021e1973; }
.detail { padding: 24px; }
.detail p { margin-block: 9px; }
.detail dl { margin: 0; font-size: 14px; }
.detail dl div { display: flex; justify-content: space-between; gap: 16px; padding: 10px 0; border-bottom: 1px solid var(--line); }
.detail dt { color: var(--muted); flex: none; }
.detail dd { margin: 0; text-align: right; font-weight: 550; overflow-wrap: anywhere; }
.detail a { margin-top: 18px; }
.close { position: absolute; right: 10px; top: 12px; width: 44px; height: 44px; font-size: 24px; border: 0; color: var(--muted); background: none; }
.detail-score { display: grid; grid-template-columns: minmax(0,1fr) auto minmax(0,1fr); align-items: center; text-align: center; overflow-wrap: anywhere; margin: 20px 0; gap: 10px; padding: 20px 12px; background: #063e33; color: white; border-radius: 12px; }
.detail-score b { color: #dfff64; font-size: 24px; }
@media(min-width: 1280px) {
  .score-grid:has(> :nth-child(5)) { grid-template-columns: repeat(3, minmax(0, 1fr)); }
  .score-grid:has(> :nth-child(5)) .name { font-size: 17px; }
}
@media(min-width: 1280px) and (max-width: 1510px) {
  .score-grid:has(> :nth-child(5)) { gap: 12px; }
  .score-grid:has(> :nth-child(5)) .live-card { padding-inline: 13px; }
  .score-grid:has(> :nth-child(5)) .points { font-size: 29px; gap: 4px; }
  .score-grid:has(> :nth-child(5)) .score-line { gap: 4px; }
}
@media(max-width: 1180px) {
  .board-columns { grid-template-columns: minmax(0, 1fr) 268px; gap: 16px; }
  .board-panel, .live-card { padding: 14px; }
  .points { font-size: 31px; gap: 5px; }
  .counters span { padding: 0 10px; }
}
@media(max-width: 995px) {
  .board-columns { grid-template-columns: minmax(0, 1fr); }
  aside { grid-template-columns: 1fr 1fr; }
  .board-strip { gap: 9px; }
  .overall { flex-basis: 100%; }
}
@media(max-width: 680px) {
  .score-grid, aside { grid-template-columns: minmax(0, 1fr); gap: 12px; }
  .board-columns { gap: 14px; }
  .main-column, aside { display: contents; }
  .main-column > .board-heading { margin-bottom: 0; }
  .main-column > .board-panel, .schedule-link { order: 2; }
  .attention:has(.clear), .breakdown { order: 3; }
  .card-head, .card-foot { font-size: 13px; }
  .live-card { gap: 5px; }
  .counters { font-size: 13px; }
  .counters b { font-size: 15px; }
  .counters span { padding: 0 7px; }
  .counters span:first-child { padding-left: 0; }
  .sync { font-size: 12px; gap: 4px; }
  .board-strip { padding-bottom: 10px; }
  h2 { font-size: 18px; }
  .next-row { grid-template-columns: 1fr auto; font-size: 13px; gap: 5px; }
  .pair { grid-row: 2; grid-column: 1/-1; }
  .no-games { padding: 18px; }
  .no-games svg { display: none; }
  .overall { gap: 12px; }
  .overall strong { font-size: 17px; }
}
</style>
