<template>
  <div class="team-table">
    <p v-if="!teams.length" class="muted">未抽到队伍名单（团体赛至少 2 支队伍，缺失即阻断提交）。</p>

    <!-- 批量队长仅点击触发，非加载静默自动（§5.3 不自动指定） -->
    <div v-if="teams.length" class="team-bulk-bar">
      <button class="pick bulk-action" type="button" @click="setAllCaptains">
        一键设队长（默认第一位）
      </button>
      <span class="muted">点击后每队取名单第一位为队长，其余队员取消队长；不会在加载时自动指定。</span>
    </div>

    <section v-for="(team, k) in teams" :key="k" class="team-card">
      <div class="team-head">
        <b class="team-name" :class="{ 'cell-low': nameLow(team) }">
          {{ nameValue(team) || '未抽到队名' }}
          <span v-if="nameValue(team) == null" class="badge null">缺</span>
          <span v-else-if="nameLow(team)" class="badge low">低</span>
        </b>
        <button
          v-if="nameLow(team)"
          class="text-action"
          type="button"
          @click="confirmTeamName(k)"
        >确认无误</button>
        <label v-if="nameValue(team) == null" class="fill-line">
          <input v-model.trim="teamNameFills[k]" placeholder="补录队名" @change="fillTeamName(k)" />
          <span v-if="fillErrors[`${k}.name`]" class="fill-error">{{ fillErrors[`${k}.name`] }}</span>
        </label>

        <span class="team-seed" :class="{ 'cell-low': seedLow(team) }">
          种子：{{ seedValue(team) ?? '—' }}
          <span v-if="seedLow(team)" class="badge low">低</span>
          <button v-if="seedLow(team)" class="text-action" type="button" @click="confirmTeamSeed(k)">确认无误</button>
          <template v-if="seedValue(team) == null">
            <input v-model.trim="teamSeedFills[k]" class="fill-input" placeholder="补录种子" @change="fillTeamSeed(k)" />
            <span v-if="fillErrors[`${k}.seed`]" class="fill-error">{{ fillErrors[`${k}.seed`] }}</span>
          </template>
        </span>

        <button class="text-action" type="button" @click="toggleEvidence(k)">
          {{ openTeams.has(k) ? '收起出处' : '出处' }}
        </button>
      </div>

      <EvidenceDrawer
        v-if="openTeams.has(k)"
        :items="[{ caption: `${nameValue(team) || `队伍${k + 1}`} · 队名/名册`, evidence: team?.name?.evidence || [] }]"
      />

      <table v-if="members(team).length" class="roster">
        <thead>
          <tr>
            <th class="num">#</th>
            <th>队员</th>
            <th v-if="isVolleyball" class="num">球衣号码</th>
            <th v-if="isVolleyball" class="narrow">自由人</th>
            <th class="narrow">队长</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="(member, m) in members(team)" :key="m" :class="{ 'row-low': memberNameLow(member) }">
            <td class="num">{{ m + 1 }}</td>
            <td :class="{ 'cell-low': memberNameLow(member), 'cell-null': memberNameValue(member) == null }">
              <template v-if="memberNameValue(member) != null">
                {{ memberNameValue(member) }}
                <span v-if="memberNameLow(member)" class="badge low">低</span>
                <button v-if="memberNameLow(member)" class="text-action" type="button" @click="confirmMemberName(k, m)">确认无误</button>
              </template>
              <template v-else>
                <span class="muted">—</span><span class="badge null">缺</span>
                <input v-model.trim="memberNameFills[`${k}.${m}`]" class="fill-input" placeholder="补录姓名" @change="fillMemberName(k, m)" />
                <span v-if="fillErrors[`${k}.${m}.name`]" class="fill-error">{{ fillErrors[`${k}.${m}.name`] }}</span>
              </template>
            </td>
            <td v-if="isVolleyball" class="num" :class="jerseyClass(member, k, m)">
              <template v-if="jerseyDisagreement(k, m) && !jerseyDisagreement(k, m).resolution">
                <div class="disagree">
                  <button class="pick" type="button" @click="pickJersey(k, m, 'glm')">主力：{{ jerseyDisagreement(k, m).glm ?? '—' }}</button>
                  <button class="pick" type="button" @click="pickJersey(k, m, 'ds')">交叉：{{ jerseyDisagreement(k, m).ds ?? '—' }}</button>
                </div>
                <span class="badge dis">争</span>
              </template>
              <template v-else-if="jerseyValue(member) != null">
                {{ jerseyValue(member) }}
                <span v-if="member.jerseyNumber?.confidence === 'low'" class="badge low">低</span>
                <button
                  v-if="member.jerseyNumber?.confidence === 'low'"
                  class="text-action"
                  type="button"
                  @click="confirmJersey(k, m)"
                >确认无误</button>
                <span v-if="jerseyDisagreement(k, m)?.resolution" class="badge dis">已定值</span>
              </template>
              <template v-else>
                <span class="muted">—</span><span class="badge null">缺</span>
                <input v-model.trim="jerseyFills[`${k}.${m}`]" class="fill-input" placeholder="补录号码" @change="fillJersey(k, m)" />
                <span v-if="fillErrors[`${k}.${m}.jersey`]" class="fill-error">{{ fillErrors[`${k}.${m}.jersey`] }}</span>
              </template>
            </td>
            <td v-if="isVolleyball" class="narrow">
              <template v-if="member.libero?.confidence === 'low'">
                <span class="cell-low libero-low">{{ liberoValue(member) ? '是（libero）' : '否' }}</span>
                <span class="badge low">低</span>
                <button class="text-action" type="button" @click="confirmLibero(k, m)">确认无误</button>
              </template>
              <template v-else>{{ liberoValue(member) ? '是（libero）' : '否' }}</template>
            </td>
            <td class="narrow">
              <span v-if="wrappedValue(member?.captain) === true" class="badge captain">队长</span>
              <span v-else class="muted">—</span>
            </td>
          </tr>
        </tbody>
      </table>
      <p v-else class="muted">该队没有队员（人数不足会阻断提交）。</p>

      <!-- 队长点选：0 名点选、多名收敛，均不自动指定（§5.3） -->
      <div v-if="captainCount(team) !== 1" class="captain-pick">
        <b v-if="captainCount(team) === 0">缺队长（0 名）</b>
        <b v-else>队长多于 1 名（{{ captainCount(team) }}）</b>：请{{ captainCount(team) === 0 ? '点选唯一队长' : '点选保留的唯一队长' }}（不自动指定，避免静默错）
        <div class="captain-opts">
          <button
            v-for="(member, m) in members(team)"
            :key="m"
            class="pick"
            type="button"
            @click="pickCaptain(k, m)"
          >{{ memberNameValue(member) || `队员${m + 1}` }}</button>
        </div>
      </div>
    </section>

    <div v-if="toastText" class="schedule-floating-toast">{{ toastText }}</div>
  </div>
</template>

<script setup>
// 形态 B 名单表（顶层 teams[]）：队名/种子/队员低置信确认、号码补录（排球必填）、
// 分歧点选、队长 0/多名收敛点选；羽毛球形态号码与自由人由后端强制丢弃（仅提示）。
import { computed, onBeforeUnmount, reactive, ref } from 'vue'
import EvidenceDrawer from './EvidenceDrawer.vue'
import {
  applyDisagreement,
  confirmLow,
  disagreementMap,
  fillNullValue,
  resolveDisagreementByPath,
  setAllCaptainsDefault,
  setTeamCaptain,
  wrappedValue,
} from '../../utils/aiImportDraft'

const props = defineProps({
  draft: { type: Object, required: true },
  sportType: { type: Number, default: null },
})

const emit = defineEmits(['change'])

const teams = computed(() => (Array.isArray(props.draft?.teams) ? props.draft.teams : []))
const isVolleyball = computed(() => props.sportType === 1)
const disMap = computed(() => disagreementMap(props.draft))
const openTeams = reactive(new Set())
const teamNameFills = reactive({})
const teamSeedFills = reactive({})
const memberNameFills = reactive({})
const jerseyFills = reactive({})
const fillErrors = reactive({})

function members(team) {
  return Array.isArray(team?.members) ? team.members : []
}
function captainCount(team) {
  return members(team).filter((m) => wrappedValue(m?.captain) === true).length
}
function nameValue(team) {
  return wrappedValue(team?.name)
}
function nameLow(team) {
  return team?.name?.confidence === 'low'
}
function seedValue(team) {
  return wrappedValue(team?.seed)
}
function seedLow(team) {
  return team?.seed?.confidence === 'low'
}
function memberNameValue(member) {
  return wrappedValue(member?.name)
}
function memberNameLow(member) {
  return member?.name?.confidence === 'low'
}
function jerseyValue(member) {
  return wrappedValue(member?.jerseyNumber)
}
function liberoValue(member) {
  return wrappedValue(member?.libero)
}
function jerseyDisagreement(k, m) {
  return disMap.value.get(`teams[${k}].members[${m}].jerseyNumber`) || null
}
function jerseyClass(member, k, m) {
  const dis = jerseyDisagreement(k, m)
  if (dis && !dis.resolution) return 'cell-dis'
  if (jerseyValue(member) != null && member?.jerseyNumber?.confidence === 'low') return 'cell-low'
  if (jerseyValue(member) == null) return 'cell-null'
  return ''
}

function changed() {
  emit('change')
}

function confirmTeamName(k) {
  confirmLow(props.draft, `teams[${k}].name`)
  resolveDisagreementByPath(props.draft, `teams[${k}].name`)
  changed()
}
function confirmTeamSeed(k) {
  confirmLow(props.draft, `teams[${k}].seed`)
  resolveDisagreementByPath(props.draft, `teams[${k}].seed`)
  changed()
}
function confirmMemberName(k, m) {
  confirmLow(props.draft, `teams[${k}].members[${m}].name`)
  resolveDisagreementByPath(props.draft, `teams[${k}].members[${m}].name`)
  changed()
}
function confirmJersey(k, m) {
  confirmLow(props.draft, `teams[${k}].members[${m}].jerseyNumber`)
  resolveDisagreementByPath(props.draft, `teams[${k}].members[${m}].jerseyNumber`)
  changed()
}
function confirmLibero(k, m) {
  confirmLow(props.draft, `teams[${k}].members[${m}].libero`)
  resolveDisagreementByPath(props.draft, `teams[${k}].members[${m}].libero`)
  changed()
}
function pickJersey(k, m, pick) {
  applyDisagreement(props.draft, jerseyDisagreement(k, m), pick)
  changed()
}
function pickCaptain(k, m) {
  setTeamCaptain(props.draft, k, m)
  members(teams.value[k]).forEach((member, mi) => {
    resolveDisagreementByPath(props.draft, `teams[${k}].members[${mi}].captain`)
  })
  changed()
}

const toastText = ref('')
let toastTimer = null
function showToast(message) {
  toastText.value = message
  if (toastTimer) clearTimeout(toastTimer)
  toastTimer = setTimeout(() => {
    toastText.value = ''
  }, 2600)
}
onBeforeUnmount(() => {
  if (toastTimer) clearTimeout(toastTimer)
})

function setAllCaptains() {
  const count = setAllCaptainsDefault(props.draft)
  showToast(`已为 ${count} 队设队长（默认第一位）`)
  changed()
}

function fillTeamName(k) {
  const value = String(teamNameFills[k] || '').trim()
  if (!value) return
  fillNullValue(props.draft, `teams[${k}].name`, value)
  resolveDisagreementByPath(props.draft, `teams[${k}].name`)
  teamNameFills[k] = ''
  changed()
}
function fillTeamSeed(k) {
  const num = Number(String(teamSeedFills[k] || '').trim())
  if (!Number.isInteger(num) || num <= 0) {
    fillErrors[`${k}.seed`] = '种子须为正整数'
    return
  }
  fillErrors[`${k}.seed`] = ''
  fillNullValue(props.draft, `teams[${k}].seed`, num)
  resolveDisagreementByPath(props.draft, `teams[${k}].seed`)
  teamSeedFills[k] = ''
  changed()
}
function fillMemberName(k, m) {
  const value = String(memberNameFills[`${k}.${m}`] || '').trim()
  if (!value) {
    fillErrors[`${k}.${m}.name`] = '姓名不能为空'
    return
  }
  fillErrors[`${k}.${m}.name`] = ''
  fillNullValue(props.draft, `teams[${k}].members[${m}].name`, value)
  resolveDisagreementByPath(props.draft, `teams[${k}].members[${m}].name`)
  memberNameFills[`${k}.${m}`] = ''
  changed()
}
function fillJersey(k, m) {
  const num = Number(String(jerseyFills[`${k}.${m}`] || '').trim())
  if (!Number.isInteger(num) || num <= 0) {
    fillErrors[`${k}.${m}.jersey`] = '号码须为正整数'
    return
  }
  fillErrors[`${k}.${m}.jersey`] = ''
  fillNullValue(props.draft, `teams[${k}].members[${m}].jerseyNumber`, num)
  resolveDisagreementByPath(props.draft, `teams[${k}].members[${m}].jerseyNumber`)
  jerseyFills[`${k}.${m}`] = ''
  changed()
}

function toggleEvidence(k) {
  if (openTeams.has(k)) openTeams.delete(k)
  else openTeams.add(k)
}
</script>

<style scoped>
.team-card {
  border: 1px solid var(--line);
  background: var(--panel);
  padding: 10px 12px;
}
.team-card + .team-card {
  margin-top: 12px;
}
.team-bulk-bar {
  display: flex;
  gap: 10px;
  align-items: center;
  flex-wrap: wrap;
  margin-bottom: 12px;
  font-size: 13px;
}
.bulk-action {
  font-size: 13px;
  padding: 4px 10px;
}
.team-head {
  display: flex;
  gap: 12px;
  align-items: center;
  flex-wrap: wrap;
  margin-bottom: 8px;
  font-size: 13.5px;
}
.team-name {
  font-size: 14.5px;
}
.team-seed {
  font-size: 13px;
  color: var(--muted);
  padding: 2px 8px;
}
.fill-line {
  display: inline-flex;
  gap: 6px;
  align-items: center;
  font-size: 12.5px;
}
.fill-input {
  width: 88px;
  font-size: 12.5px;
}
.fill-error {
  color: var(--danger);
  font-size: 12px;
}
.roster {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
}
.roster th,
.roster td {
  border: 1px solid var(--line);
  padding: 5px 8px;
  text-align: left;
  vertical-align: top;
}
.roster th {
  background: var(--panel-strong);
  font-size: 12.5px;
}
td.num {
  font-family: Consolas, 'Courier New', monospace;
  width: 110px;
}
th.narrow,
td.narrow {
  width: 96px;
}
.cell-low {
  background: rgba(var(--warn-rgb, 250, 204, 21), 0.16);
}
.cell-null {
  background: var(--panel-strong);
}
.cell-dis {
  background: rgba(var(--focus-rgb, 96, 165, 250), 0.14);
}
.libero-low {
  padding: 0 4px;
}
.badge {
  display: inline-block;
  font-size: 11px;
  line-height: 15px;
  padding: 0 5px;
  border: 1px solid currentColor;
  background: var(--panel);
  font-family: Consolas, 'Courier New', monospace;
  margin-left: 4px;
  vertical-align: 1px;
}
.badge.low { color: var(--warn-ink); }
.badge.null { color: var(--muted); }
.badge.dis { color: var(--accent); }
.badge.captain { color: var(--accent); }
.disagree {
  display: inline-flex;
  gap: 5px;
  margin-right: 6px;
}
.pick {
  border: 1px solid var(--line);
  background: var(--panel);
  color: inherit;
  padding: 2px 8px;
  font-size: 12.5px;
  cursor: pointer;
  font-family: inherit;
}
.pick:hover {
  border-color: var(--accent);
}
.captain-pick {
  margin-top: 8px;
  border: 1px dashed var(--warn-gold);
  background: rgba(var(--warn-rgb, 250, 204, 21), 0.08);
  padding: 7px 9px;
  font-size: 13px;
}
.captain-opts {
  margin-top: 5px;
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}
</style>
