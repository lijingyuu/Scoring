<template>
  <div class="review-board">
    <!-- ===================== 屏4 提交成功 ===================== -->
    <section v-if="submittedInfo" class="panel success-panel">
      <div class="muted">建赛完成</div>
      <div class="big">赛事已创建</div>
      <div class="tid mono">tournamentId = {{ submittedInfo.tournamentId }}</div>
      <div class="success-name">
        {{ wrappedValue(draft?.tournament?.name) || '（未命名赛事）' }}（{{ sportLabel }} · {{ participantLabel }}）
      </div>
      <div class="muted success-note">草稿已标记 SUBMITTED；失败样本已落 mapping_failure 表；原始文件与草稿 7 天后自动删除。</div>
      <div class="success-actions">
        <RouterLink class="primary-action" :to="`/tournaments/${submittedInfo.tournamentId}/schedule`">打开赛事</RouterLink>
        <RouterLink class="secondary-action" to="/ai-import">继续用秩序册建赛</RouterLink>
      </div>
    </section>

    <!-- ===================== 屏3 复核页 ===================== -->
    <template v-else-if="draft">
      <div class="review-topline">
        <span class="muted">
          草稿 #{{ draftId }} · 状态 {{ detail?.status || 'EDITING' }} · 到期 {{ detail?.expiresAt || '—' }}
          · 来源 {{ draft?.meta?.fileName || '—' }}（{{ draft?.meta?.docType || '?' }}<template v-if="draft?.meta?.pageCount"> · {{ draft.meta.pageCount }} 页</template>）
        </span>
        <RouterLink class="text-action" to="/ai-import">返回 AI 建赛向导</RouterLink>
      </div>

      <p v-if="detail?.status === 'EXPIRED'" class="error-text">
        草稿已过期：原始文件已按 7 天保留期物理删除，请返回向导重新上传秩序册。
      </p>
      <p v-else-if="detail?.status === 'SUBMITTED'" class="muted">
        该草稿已提交建赛（tournamentId = {{ detail?.submittedTournamentId ?? '—' }}），不可再次编辑。
      </p>

      <template v-if="editable">
        <!-- 规则映射失败项（mapping_failure，服务端随草稿返回） -->
        <section v-if="mappingFailures.length" class="panel failure-panel">
          <h2>规则映射失败项（{{ mappingFailures.length }}）</h2>
          <div v-for="failure in mappingFailures" :key="failure.id" class="failure-item">
            <b>{{ failure.divisionName || '整个赛事' }}</b>
            <span v-if="failure.rawRuleText"> · 原文：“{{ failure.rawRuleText }}”</span>
            <span v-if="failure.nearestSuggestion"> · 最近似：{{ failure.nearestSuggestion }}</span>
            <span class="badge" :class="failureBadgeClass(failure.resolution)">{{ failureResolutionLabel(failure.resolution) }}</span>
          </div>
          <p class="muted failure-note">
            待处理（PENDING）项存在时提交会被服务端拒绝；已在复核页确认取舍/排除组别的，等待后端回写 resolution。
          </p>
        </section>

        <!-- 赛事信息卡 -->
        <section class="panel info-panel">
          <h2>赛事信息</h2>
          <div class="kv-grid">
            <div class="kv-field">
              <span class="kv-label">赛事名称</span>
              <template v-if="nameEditing || nameValue == null">
                <input v-model.trim="nameInput" placeholder="赛事名称（必填）" />
                <span v-if="nameError" class="fill-error">{{ nameError }}</span>
                <button class="text-action" type="button" @click="saveName">保存</button>
                <button v-if="nameValue != null" class="text-action" type="button" @click="cancelName">取消</button>
              </template>
              <template v-else>
                <span :class="{ 'low-text': nameLow }">{{ nameValue }}</span>
                <span v-if="nameLow" class="badge low">低</span>
                <button v-if="nameLow" class="text-action" type="button" @click="confirmField('tournament.name')">确认无误</button>
                <button class="text-action" type="button" @click="startEditName">修正</button>
              </template>
            </div>
            <div class="kv-field">
              <span class="kv-label">运动项目</span>
              <span :class="{ 'low-text': fieldLow('sportType') }">{{ sportLabel }}</span>
              <span v-if="fieldLow('sportType')" class="badge low">低</span>
              <button v-if="fieldLow('sportType')" class="text-action" type="button" @click="confirmField('sportType')">确认无误</button>
            </div>
            <div class="kv-field">
              <span class="kv-label">参赛形态</span>
              <span :class="{ 'low-text': fieldLow('participantType') }">{{ participantLabel }}</span>
              <span v-if="fieldLow('participantType')" class="badge low">低</span>
              <button v-if="fieldLow('participantType')" class="text-action" type="button" @click="confirmField('participantType')">确认无误</button>
            </div>
            <div class="kv-field">
              <span class="kv-label">地点</span>
              <template v-if="locEditing || locValue == null">
                <input v-model.trim="locInput" placeholder="地点（选填）" />
                <button class="text-action" type="button" @click="saveLocation">保存</button>
                <button v-if="locValue != null" class="text-action" type="button" @click="cancelLocation">取消</button>
              </template>
              <template v-else>
                <span :class="{ 'low-text': locLow }">{{ locValue }}</span>
                <span v-if="locLow" class="badge low">低</span>
                <button v-if="locLow" class="text-action" type="button" @click="confirmField('tournament.location')">确认无误</button>
                <button class="text-action" type="button" @click="startEditLocation">修正</button>
              </template>
            </div>
          </div>
        </section>

        <!-- 置信摘要（实时联动） -->
        <div class="chips">
          <span class="chip chip-low">低置信 <b>{{ chips.low }}</b></span>
          <span class="chip">缺失 null <b>{{ chips.nullCount }}</b></span>
          <span class="chip chip-dis">双模型分歧 <b>{{ chips.disagreement }}</b></span>
          <span class="chip chip-bad">阻断 <b>{{ totalBlockings }}</b></span>
          <span v-if="ruleBlockingCount" class="chip chip-bad">规则阻断 <b>{{ ruleBlockingCount }}</b></span>
          <span v-if="mappingFailures.length" class="chip">映射失败 <b>{{ mappingFailures.length }}</b></span>
          <span class="muted chip-note">统计为前端即时口径；服务端提交时会复算全部校验，以服务端 blockings 为准。</span>
        </div>

        <!-- 低置信汇总：兜底确认入口（所有 low 均须人工确认，Schema §2） -->
        <section v-if="review.lows.length" class="panel low-panel">
          <h2>低置信待确认（{{ review.lows.length }}）</h2>
          <div v-for="entry in review.lows" :key="entry.path" class="low-row">
            <span>{{ entry.label }}：<b class="mono">{{ displayValue(entry.wrapper) }}</b></span>
            <button class="text-action" type="button" @click="confirmField(entry.path)">确认无误</button>
          </div>
          <p class="muted">低置信 = 值已抽取但存疑（锚定未命中/分歧/约束未过）；确认为误可就地修正（修正后自动解除）。</p>
        </section>

        <!-- 组别 tabs（形态 A） / 单块（形态 B） -->
        <div v-if="isFormA && divisions.length" class="rule-toolbar">
          <div class="tabs">
            <button
              v-for="(division, i) in divisions"
              :key="i"
              type="button"
              :class="{ active: activeDivision === i }"
              @click="activeDivision = i"
            >
              <span class="tab-dot" :class="tabDotClass(division, i)"></span>
              {{ divisionDisplayName(draft, i) }}
              <span v-if="wrappedValue(division?.playerCount) === 2" class="muted">（双打）</span>
              <span v-if="division?.excluded" class="muted">（已排除）</span>
            </button>
          </div>
          <div class="rule-toolbar-actions">
            <button class="secondary-action" type="button" @click="fillAllDivisionsDefaults">全部组别填入默认值</button>
            <span class="muted">仅补各组未识别项，跳过已排除组别；不改映射状态、不伪造出处</span>
          </div>
        </div>

        <div class="tab-body">
          <!-- 形态 A：组别级规则卡 + 名单表 -->
          <template v-if="isFormA && divisions.length">
            <RuleCard
              :heading="`${divisionDisplayName(draft, activeDivision)} · 规则映射`"
              :rm="divisions[activeDivision]?.ruleMapping"
              :draft="draft"
              :rm-path="`divisions[${activeDivision}].ruleMapping`"
              :sport="sportValue ?? 0"
              :participant-type="participantValue"
              :participants="divisionParticipantCount(activeDivision)"
              :draw-mode-path="`divisions[${activeDivision}].drawMode`"
              :groups-path="`divisions[${activeDivision}].groups`"
              :low-entries="ruleLowEntries(`divisions[${activeDivision}].ruleMapping`)"
              :issues="ruleIssuesFor(`divisions[${activeDivision}].ruleMapping`)"
              :excluded="!!divisions[activeDivision]?.excluded"
              can-exclude
              :near-accepted="nearAccepted.has(`divisions[${activeDivision}].ruleMapping`)"
              @confirm-near="acceptDivisionNear(activeDivision)"
              @exclude="setDivisionExcluded(draft, activeDivision, true)"
              @unexclude="setDivisionExcluded(draft, activeDivision, false)"
              @confirm-low="confirmField"
            />
            <template v-if="!divisions[activeDivision]?.excluded">
              <h3 class="roster-title">参赛名单（players[]）</h3>
              <PlayerTable :draft="draft" :division-index="activeDivision" />
            </template>
            <p v-else class="muted roster-title">该组别已排除，名单不再参与本次导入与阻断计数。</p>
          </template>

          <!-- 形态 B：顶层规则卡 + 队伍表 -->
          <template v-if="isFormB">
            <RuleCard
              heading="整赛 · 规则映射（团体赛单组别）"
              :rm="draft.ruleMapping"
              :draft="draft"
              rm-path="ruleMapping"
              :sport="sportValue ?? 0"
              :participant-type="participantValue"
              :participants="teamCount"
              draw-mode-path="drawMode"
              groups-path="groups"
              :low-entries="ruleLowEntries('ruleMapping')"
              :issues="ruleIssuesFor('ruleMapping')"
              :near-accepted="nearAccepted.has('ruleMapping')"
              @confirm-near="acceptTopNear"
              @confirm-low="confirmField"
            />
            <h3 class="roster-title">队伍与队员（teams[]）</h3>
            <TeamTable :draft="draft" :sport-type="sportValue" />
          </template>
        </div>

        <SubmitSettings :settings="settings" :sport-type="sportValue" :participant-type="participantValue" />

        <!-- 阻断清单（本地即时口径） -->
        <section v-if="totalBlockings" class="panel blocking-panel">
          <h2>阻断项（{{ totalBlockings }}，清零后才能提交）</h2>
          <ul class="blocking-list">
            <li v-for="group in groupedBlockings" :key="group.key">
              <template v-if="group.items.length === 1">
                <b>{{ group.items[0].label }}</b> — {{ group.items[0].message }}
              </template>
              <template v-else>
                <button class="text-action group-toggle" type="button" @click="toggleBlockGroup(group.key)">
                  <b>{{ group.message }}</b> ×{{ group.items.length }}
                  <span class="muted">{{ blockGroupsOpen.has(group.key) ? '收起明细' : '展开明细' }}</span>
                </button>
                <ul v-if="blockGroupsOpen.has(group.key)" class="blocking-detail">
                  <li v-for="(item, i) in group.items" :key="i">
                    <b>{{ item.label }}</b> — {{ item.message }}
                  </li>
                </ul>
              </template>
            </li>
          </ul>
        </section>

        <!-- 自动保存 + 底部闸门 -->
        <div class="autosave-line">
          <span class="muted">{{ autosaveText }}</span>
          <span class="muted">7 天内可返回「AI 建赛向导 → 我的草稿」续核</span>
        </div>

        <div class="actionbar">
          <span class="gate">阻断项：<b :class="{ 'gate-bad': totalBlockings > 0 }">{{ totalBlockings }}</b> 条未清零</span>
          <span class="muted">warning {{ review.warnings.length }} 条（不阻断）</span>
          <span class="spacer"></span>
          <span class="muted">{{ totalBlockings ? '存在阻断项：按钮禁用；服务端提交时仍会复算全部校验' : '阻断已清零：可提交（服务端仍会复算）' }}</span>
          <button
            class="primary-action"
            type="button"
            :disabled="totalBlockings > 0 || submitting"
            @click="onSubmit"
          >
            {{ submitting ? '提交中…' : totalBlockings ? `提交建赛（阻断 ${totalBlockings} 项未清零）` : '提交建赛' }}
          </button>
        </div>

        <p v-if="submitError" class="error-text submit-error">提交失败：{{ submitError }}</p>

        <!-- 服务端 blockings 明细（以服务端为准） -->
        <section v-if="serverBlockings.length" class="panel server-panel">
          <h2>服务端阻断明细（{{ serverBlockings.length }}）</h2>
          <ul class="blocking-list">
            <li v-for="(item, i) in serverBlockings" :key="i">
              <code class="mono">[{{ item.rule }}] {{ item.path }}</code> — {{ item.message }}
            </li>
          </ul>
        </section>
      </template>
    </template>

    <div v-if="toastText" class="schedule-floating-toast">{{ toastText }}</div>
  </div>
</template>

<script setup>
// AI 一键建赛复核页核心（对应低保真屏3/屏4）：
// 置信摘要实时联动、组别 tabs、规则卡三态、名单表格（低置信/null/分歧/出处）、
// 提交设置、阻断闸门、约 800ms debounce 自动保存草稿、提交后成功屏。
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import RuleCard from './RuleCard.vue'
import PlayerTable from './PlayerTable.vue'
import TeamTable from './TeamTable.vue'
import SubmitSettings from './SubmitSettings.vue'
import { saveImportDraft, submitImportDraftEnvelope } from '../../services/api'
import {
  acceptNearMatch,
  computeReview,
  confirmLow,
  divisionDisplayName,
  fillNullValue,
  fillRuleDefaults,
  getWrapper,
  resolveDisagreementByPath,
  reviewChips,
  setDivisionExcluded,
  wrappedValue,
} from '../../utils/aiImportDraft'

const props = defineProps({
  draftId: { type: [Number, String], required: true },
  detail: { type: Object, required: true }, // TournamentImportDraftDetailVO
})

// —— 草稿状态：深拷贝为可变响应式对象（PUT 全量覆盖保存） ——
const draft = reactive(JSON.parse(JSON.stringify(props.detail?.draft || {})))
const settings = reactive({
  refereePassword: '',
  adminRefereePassword: '',
  teamMatchTemplate: 1,
  customItems: [],
  rankingTemplate: '',
})

const activeDivision = ref(0)
const nearAccepted = reactive(new Set()) // 会话内 NEAR_MATCH 已确认标记（status 已翻转 OK）
const nameEditing = ref(false)
const nameInput = ref('')
const nameError = ref('')
const locEditing = ref(false)
const locInput = ref('')

// —— 自动保存（约 800ms debounce，PUT 整份中间 Schema） ——
let saveTimer = null
const saveState = ref('saved') // saved | pending | saving | error
const saveError = ref('')
const lastSavedAt = ref('')
let dirty = false

const editable = computed(() => (props.detail?.status || 'EDITING') === 'EDITING')

watch(draft, () => {
  if (!editable.value) return
  dirty = true
  saveState.value = 'pending'
  clearTimeout(saveTimer)
  saveTimer = setTimeout(() => {
    flushSave()
  }, 800)
}, { deep: true })

async function flushSave() {
  clearTimeout(saveTimer)
  if (!dirty || !editable.value) return
  dirty = false
  saveState.value = 'saving'
  try {
    await saveImportDraft(props.draftId, draft)
    lastSavedAt.value = new Date().toLocaleTimeString('zh-CN', { hour12: false })
    saveState.value = 'saved'
    saveError.value = ''
  } catch (err) {
    // 保存失败：保留脏标记，稍后自动重试
    dirty = true
    saveState.value = 'error'
    saveError.value = err?.message || '网络异常'
    saveTimer = setTimeout(() => {
      flushSave()
    }, 3000)
  }
}

const autosaveText = computed(() => {
  if (saveState.value === 'saving') return '草稿保存中…'
  if (saveState.value === 'pending') return '有未保存修改（约 0.8s 后自动保存）'
  if (saveState.value === 'error') return `自动保存失败：${saveError.value}（修改仍保留，将自动重试）`
  return lastSavedAt.value ? `草稿已自动保存 · ${lastSavedAt.value}` : '草稿已加载，编辑后自动保存'
})

onBeforeUnmount(() => {
  clearTimeout(saveTimer)
  if (toastTimer) clearTimeout(toastTimer)
  if (dirty && editable.value) {
    // 兜底：离开页面时同步保存一次（失败静默，草稿仍有上次快照）
    saveImportDraft(props.draftId, draft).catch(() => {})
  }
})

// —— 派生状态 ——
const sportValue = computed(() => wrappedValue(draft.sportType))
const participantValue = computed(() => wrappedValue(draft.participantType))
const isFormA = computed(() => participantValue.value === 0)
const isFormB = computed(() => participantValue.value === 1)
const divisions = computed(() => (Array.isArray(draft.divisions) ? draft.divisions : []))
const mappingFailures = computed(() => (Array.isArray(props.detail?.mappingFailures) ? props.detail.mappingFailures : []))

const sportLabel = computed(() => (sportValue.value === 0 ? '羽毛球' : sportValue.value === 1 ? '排球' : '—'))
const participantLabel = computed(() => (participantValue.value === 0 ? '个人赛' : participantValue.value === 1 ? '团体赛' : '—'))

const nameValue = computed(() => wrappedValue(draft.tournament?.name))
const nameLow = computed(() => draft.tournament?.name?.confidence === 'low')
const locValue = computed(() => wrappedValue(draft.tournament?.location))
const locLow = computed(() => draft.tournament?.location?.confidence === 'low')

const review = computed(() => computeReview(draft, settings))
const chips = computed(() => reviewChips(review.value))
const ruleIssuesMap = computed(() => review.value.ruleIssues || {})
const ruleBlockingCount = computed(() => Object.values(ruleIssuesMap.value)
  .reduce((sum, list) => sum + (Array.isArray(list) ? list.length : 0), 0))
const teamCount = computed(() => (Array.isArray(draft.teams) ? draft.teams.length : 0))

function ruleIssuesFor(rmPath) {
  const list = ruleIssuesMap.value[rmPath]
  return Array.isArray(list) ? list : []
}
function divisionParticipantCount(index) {
  const players = divisions.value[index]?.players
  return Array.isArray(players) ? players.length : 0
}

const passwordErrors = computed(() => {
  const errors = []
  const pwd = settings.refereePassword
  const apwd = settings.adminRefereePassword
  if (pwd && !/^\d{8,}$/.test(pwd)) errors.push({ label: '裁判密码', message: '须 ≥8 位纯数字' })
  if (apwd && !/^\d{8,}$/.test(apwd)) errors.push({ label: '赛务编排密码', message: '须 ≥8 位纯数字' })
  if (apwd && !pwd) errors.push({ label: '赛务编排密码', message: '设置前须先填裁判密码' })
  if (pwd && apwd && pwd === apwd) errors.push({ label: '两级密码', message: '裁判密码与编排密码不得相同' })
  return errors
})

const allBlockings = computed(() => [...review.value.blockings, ...passwordErrors.value])
const totalBlockings = computed(() => allBlockings.value.length)

const blockGroupsOpen = reactive(new Set())
function toggleBlockGroup(key) {
  if (blockGroupsOpen.has(key)) blockGroupsOpen.delete(key)
  else blockGroupsOpen.add(key)
}
// 同类阻断（如「双模型分歧待点选」）按 message 聚合计数，明细可展开，避免逐条刷屏
const groupedBlockings = computed(() => {
  const map = new Map()
  for (const item of allBlockings.value) {
    const key = item.message || item.label
    let group = map.get(key)
    if (!group) {
      group = { key, message: key, items: [] }
      map.set(key, group)
    }
    group.items.push(item)
  }
  return [...map.values()]
})

// —— 交互 ——
function confirmField(path) {
  confirmLow(draft, path)
  resolveDisagreementByPath(draft, path)
}

function fieldLow(path) {
  return getWrapper(draft, path)?.confidence === 'low'
}

function displayValue(wrapper) {
  const value = wrappedValue(wrapper)
  if (Array.isArray(value)) return value.join(' / ')
  return value == null ? '—' : String(value)
}

function startEditName() {
  nameInput.value = nameValue.value == null ? '' : String(nameValue.value)
  nameError.value = ''
  nameEditing.value = true
}
function cancelName() {
  nameEditing.value = false
  nameError.value = ''
}
function saveName() {
  const value = String(nameInput.value || '').trim()
  if (!value) {
    nameError.value = '赛事名称不能为空'
    return
  }
  nameError.value = ''
  fillNullValue(draft, 'tournament.name', value)
  resolveDisagreementByPath(draft, 'tournament.name')
  nameEditing.value = false
}
function startEditLocation() {
  locInput.value = locValue.value == null ? '' : String(locValue.value)
  locEditing.value = true
}
function cancelLocation() {
  locEditing.value = false
}
function saveLocation() {
  const value = String(locInput.value || '').trim()
  if (!value) {
    // 清空地点 = 置回 null（选填字段允许留空）
    const wrapper = draft.tournament?.location
    if (wrapper && typeof wrapper === 'object') {
      wrapper.value = null
      wrapper.confidence = null
      wrapper.evidence = []
    }
  } else {
    fillNullValue(draft, 'tournament.location', value)
  }
  resolveDisagreementByPath(draft, 'tournament.location')
  locEditing.value = false
}

function ruleLowEntries(prefix) {
  return review.value.lows.filter((entry) => entry.path.startsWith(prefix))
}

// —— 浮层提示（复用全局 .schedule-floating-toast）——
const toastText = ref('')
let toastTimer = null
function showToast(message) {
  toastText.value = message
  if (toastTimer) clearTimeout(toastTimer)
  toastTimer = setTimeout(() => {
    toastText.value = ''
  }, 3600)
}

/** 形态 A：遍历未排除组别调 fillRuleDefaults（只填 null），汇总 filled / skippedNoEvidence */
function fillAllDivisionsDefaults() {
  const sport = sportValue.value ?? 0
  let filledTotal = 0
  let skippedTotal = 0
  const skippedDivisions = []
  divisions.value.forEach((division, i) => {
    if (!division || division.excluded === true) return
    const result = fillRuleDefaults(draft, `divisions[${i}].ruleMapping`, sport, {
      drawModePath: `divisions[${i}].drawMode`,
    })
    filledTotal += (result.filled || []).length
    const skipped = (result.skippedNoEvidence || []).length
    if (skipped) {
      skippedTotal += skipped
      skippedDivisions.push(divisionDisplayName(draft, i))
    }
  })
  if (!filledTotal && !skippedTotal) {
    showToast('各组别无可填入的默认值（赛制类型未识别时只补计分裸值，已识别项不覆盖）')
    return
  }
  const bits = []
  if (filledTotal) bits.push(`已为 ${skippedDivisions.length ? '未排除组别' : '组别'}填入 ${filledTotal} 项默认值`)
  if (skippedTotal) bits.push(`${skippedTotal} 项因无出处未填充（${skippedDivisions.join(' / ')}），请在卡片内手动补录`)
  showToast(bits.join('；'))
}

function tabDotClass(division, index) {
  if (division?.excluded) return 'dot-excluded'
  const status = division?.ruleMapping?.status
  if (status === 'OK') return 'dot-ok'
  if (status === 'NEAR_MATCH') return 'dot-near'
  if (status === 'UNMAPPABLE') return 'dot-bad'
  return 'dot-unknown'
}

function acceptDivisionNear(index) {
  acceptNearMatch(draft, `divisions[${index}].ruleMapping`)
  nearAccepted.add(`divisions[${index}].ruleMapping`)
}
function acceptTopNear() {
  acceptNearMatch(draft, 'ruleMapping')
  nearAccepted.add('ruleMapping')
}

function failureResolutionLabel(resolution) {
  return { PENDING: '待处理', MAPPED: '已映射', MANUAL: '已转人工', REJECTED: '已弃用' }[resolution] || resolution || '未知'
}
function failureBadgeClass(resolution) {
  return { PENDING: 'badge-near', MAPPED: 'badge-ok', MANUAL: 'badge-dis', REJECTED: '' }[resolution] || ''
}

// —— 提交（§8.4 注入；先冲刷自动保存，再以服务端结果为准） ——
const submitting = ref(false)
const submitError = ref('')
const serverBlockings = ref([])
const submittedInfo = ref(null)

async function onSubmit() {
  if (totalBlockings.value > 0 || submitting.value) return
  submitError.value = ''
  serverBlockings.value = []
  await flushSave()
  submitting.value = true
  try {
    const options = {}
    if (settings.refereePassword) options.refereePassword = settings.refereePassword
    if (settings.adminRefereePassword) options.adminRefereePassword = settings.adminRefereePassword
    if (sportValue.value === 0 && participantValue.value === 1) {
      options.teamMatchTemplate = Number(settings.teamMatchTemplate) || 1
      if (options.teamMatchTemplate === 3) options.customItems = settings.customItems
      if (settings.rankingTemplate) options.rankingTemplate = settings.rankingTemplate
    }
    const envelope = await submitImportDraftEnvelope(props.draftId, options)
    if (envelope.ok && envelope.data?.tournamentId != null) {
      submittedInfo.value = envelope.data
      return
    }
    submitError.value = envelope.message || '提交失败'
    const blockings = envelope.data?.blockings
    if (Array.isArray(blockings) && blockings.length) serverBlockings.value = blockings
  } catch (err) {
    submitError.value = err?.message || '网络异常'
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.review-board {
  display: grid;
  gap: 14px;
}
.review-topline {
  display: flex;
  gap: 14px;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  font-size: 12.5px;
}
.failure-panel .failure-item {
  font-size: 13px;
  margin: 6px 0;
}
.failure-note {
  margin: 8px 0 0;
  font-size: 12px;
}
.info-panel .kv-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(260px, 1fr));
  gap: 8px 18px;
  margin-top: 8px;
}
.kv-field {
  display: flex;
  gap: 8px;
  align-items: center;
  flex-wrap: wrap;
  font-size: 13.5px;
}
.kv-label {
  color: var(--muted);
  font-size: 12.5px;
  min-width: 64px;
}
.kv-field input {
  max-width: 240px;
}
.low-text {
  background: rgba(var(--warn-rgb, 250, 204, 21), 0.16);
  border-bottom: 1px solid var(--warn-gold);
  padding: 0 3px;
}
.fill-error {
  color: var(--danger);
  font-size: 12px;
}
.chips {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  align-items: center;
}
.chip {
  border: 1px solid var(--line);
  background: var(--panel);
  padding: 4px 10px;
  font-size: 12.5px;
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.chip b {
  font-family: Consolas, 'Courier New', monospace;
  font-size: 14px;
}
.chip-low {
  background: rgba(var(--warn-rgb, 250, 204, 21), 0.14);
  border-color: var(--warn-gold);
}
.chip-dis {
  background: rgba(var(--focus-rgb, 96, 165, 250), 0.12);
  border-color: var(--focus-rgb, #60a5fa);
}
.chip-bad {
  background: rgba(var(--danger-rgb, 255, 116, 109), 0.12);
  border-color: var(--danger);
}
.chip-note {
  font-size: 12px;
}
.low-panel .low-row {
  display: flex;
  gap: 12px;
  align-items: center;
  flex-wrap: wrap;
  font-size: 13px;
  margin: 4px 0;
}
.tabs {
  display: flex;
  gap: 4px;
  flex-wrap: wrap;
}
.tabs button {
  border: 1px solid var(--line);
  border-bottom: 0;
  background: var(--panel-strong);
  color: inherit;
  padding: 5px 14px;
  font-size: 13px;
  cursor: pointer;
  font-family: inherit;
}
.tabs button.active {
  background: var(--panel);
  font-weight: 600;
  border-color: var(--accent);
}
.tab-dot {
  display: inline-block;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  margin-right: 6px;
  vertical-align: 1px;
}
.dot-ok { background: var(--success); }
.dot-near { background: var(--warn-gold); }
.dot-bad { background: var(--danger); }
.dot-excluded { background: var(--muted); }
.dot-unknown { background: var(--muted); }
.rule-toolbar {
  display: flex;
  gap: 12px;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
}
.rule-toolbar-actions {
  display: flex;
  gap: 10px;
  align-items: center;
  flex-wrap: wrap;
  font-size: 12px;
}
.tab-body {
  border: 1px solid var(--line);
  background: var(--panel);
  padding: 12px;
  display: grid;
  gap: 12px;
}
.roster-title {
  margin: 4px 0 0;
  font-size: 14px;
}
.blocking-panel .blocking-list,
.server-panel .blocking-list {
  margin: 8px 0 0;
  padding-left: 20px;
  font-size: 13px;
  display: grid;
  gap: 3px;
}
.group-toggle {
  border: 0;
  background: none;
  padding: 0;
  color: inherit;
  font-size: 13px;
  font-family: inherit;
  cursor: pointer;
  text-align: left;
}
.group-toggle .muted {
  margin-left: 6px;
  font-size: 12px;
}
.blocking-detail {
  margin: 3px 0 0;
  padding-left: 18px;
  display: grid;
  gap: 2px;
  color: var(--muted);
}
.autosave-line {
  display: flex;
  gap: 16px;
  flex-wrap: wrap;
  font-size: 12.5px;
}
.actionbar {
  position: sticky;
  bottom: 0;
  z-index: 20;
  display: flex;
  gap: 14px;
  align-items: center;
  flex-wrap: wrap;
  background: var(--bg-deep);
  border: 1px solid var(--line);
  padding: 10px 12px;
}
.actionbar .gate {
  font-size: 13px;
}
.gate-bad {
  color: var(--danger);
}
.actionbar .spacer {
  flex: 1;
}
.submit-error {
  margin: 0;
}
.success-panel {
  text-align: center;
  padding: 26px 18px;
}
.success-panel .big {
  font-size: 20px;
  font-weight: 700;
  margin: 6px 0;
}
.success-panel .tid {
  font-size: 15px;
  background: var(--panel-strong);
  border: 1px solid var(--line);
  padding: 3px 10px;
  display: inline-block;
  margin: 8px 0;
}
.success-name {
  font-size: 14px;
}
.success-note {
  margin-top: 8px;
  font-size: 12.5px;
}
.success-actions {
  margin-top: 16px;
  display: flex;
  gap: 12px;
  justify-content: center;
  flex-wrap: wrap;
}
.mono {
  font-family: Consolas, 'Courier New', monospace;
}
.badge {
  display: inline-block;
  font-size: 11px;
  line-height: 15px;
  padding: 0 5px;
  border: 1px solid currentColor;
  background: var(--panel);
  font-family: Consolas, 'Courier New', monospace;
  vertical-align: 1px;
}
.badge.low { color: var(--warn-ink); }
.badge-near { color: var(--warn-gold); }
.badge-ok { color: var(--success); }
.badge-dis { color: var(--accent); }
</style>
