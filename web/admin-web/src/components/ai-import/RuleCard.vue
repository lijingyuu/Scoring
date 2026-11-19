<template>
  <section class="rule-card" :class="statusClass">
    <div class="rc-head">
      <b>{{ heading }}</b>
      <span class="rc-status mono">{{ statusText }}</span>
      <span v-if="excluded" class="rc-excluded-tag">已排除</span>
      <span class="muted rc-summary">{{ ruleSummary(rm) }}</span>
    </div>

    <div v-if="excluded" class="rc-excluded">
      该组别已排除：不参与本次导入与阻断计数，可走人工建赛或恢复导入。
      <button class="text-action" type="button" @click="$emit('unexclude')">恢复导入</button>
    </div>

    <div v-if="reasons.length" class="rc-reasons">
      <div class="rc-reasons-title muted">{{ status === 'OK' ? '取舍说明（已接受 · 历史记录）' : '无法映射说明' }}</div>
      <div v-for="(reason, i) in reasons" :key="i" class="rc-reason">
        <span v-if="reason.rawText">原文：“{{ reason.rawText }}”</span>
        <span v-if="reason.field"> · 字段 {{ reason.field }}</span>
        <span v-if="reason.nearestSuggestion"> · 最近似：{{ reason.nearestSuggestion }}</span>
        <span v-if="!reason.rawText && !reason.nearestSuggestion" class="muted">（无补充说明）</span>
      </div>
    </div>

    <!-- NEAR_MATCH：必改确认（§6.1：人工确认修改后解除阻断） -->
    <div v-if="status === 'NEAR_MATCH' && !excluded" class="rc-confirm">
      <label class="rc-confirm-label">
        <input type="checkbox" :checked="nearAccepted" @change="$emit('confirm-near')" />
        我已核对该取舍与原文一致，接受按最近似赛制建赛（必改确认，否则本组别阻断提交）
      </label>
      <span v-if="nearAccepted" class="rc-fixed-tag">已确认取舍</span>
    </div>

    <!-- UNMAPPABLE：转人工（§5.2 excluded / 形态 B 整单退出） -->
    <div v-if="status === 'UNMAPPABLE' && !excluded" class="rc-confirm">
      <template v-if="canExclude">
        <button class="secondary-action" type="button" @click="$emit('exclude')">
          该组别暂不导入（走人工建赛）
        </button>
        <RouterLink class="text-action" to="/create">打开既有建赛页</RouterLink>
      </template>
      <template v-else>
        <span class="rc-bad-note">本赛事规则引擎无法表达，建议整单退出走人工建赛：</span>
        <RouterLink class="text-action" to="/create">打开既有建赛页</RouterLink>
      </template>
    </div>

    <!-- 规则块即时预校验（computeReview 同源口径，卡片内联高亮） -->
    <div v-if="issues.length && !excluded" class="rc-issues">
      <div class="rc-issues-title">规则阻断（{{ issues.length }}）</div>
      <div v-for="(issue, i) in issues" :key="i" class="rc-issue">· {{ issue }}</div>
    </div>

    <template v-if="!excluded && rm">
      <p v-if="notice" class="rc-notice">{{ notice }}</p>
      <p v-if="noEvidence" class="rc-notice is-warn">
        本规则块无原文出处（evidence 空）：「全部填入默认值」只能填计分裸值，结构字段需手工补录或先补出处，
        否则写值会触发 confidence-pairing 阻断。
      </p>

      <div class="rc-actions">
        <button class="secondary-action" type="button" @click="fillDefaults">全部填入默认值</button>
        <span class="muted rc-actions-note">
          仅补「未识别（null）」项，不覆盖已有值、不改映射状态、不伪造出处；赛制类型未识别时只填计分子项。
        </span>
      </div>

      <!-- ============ 赛制结构（wrapper 字段，走 fillNullValue） ============ -->
      <div class="rc-block">
        <div class="rc-block-head">
          <b>赛制结构</b>
          <span class="muted">未识别项灰显「系统默认预览」，落库以后端兜底为准</span>
        </div>
        <div class="rc-struct-grid">
          <div class="rc-field">
            <span class="rc-label">赛制类型 tournamentType</span>
            <select :value="typeValue ?? ''" @change="onTypeChange">
              <option v-if="typeValue == null" value="">未识别 · 必填</option>
              <option v-for="opt in TYPE_OPTIONS" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
            </select>
            <em v-if="typeValue == null" class="rc-preview">未识别 · 必填（无安全默认，不猜）</em>
          </div>

          <template v-if="tNum === 1">
            <div class="rc-field">
              <span class="rc-label">淘汰签位 knockoutSlots</span>
              <input
                type="number"
                min="2"
                max="1024"
                step="1"
                :value="slotsValue ?? ''"
                placeholder="默认 8"
                :class="{ 'is-default': slotsValue == null }"
                @change="commitWrappedInt('knockoutSlots', $event, 2, 1024)"
              />
              <em v-if="slotsValue == null" class="rc-preview">未识别 · 系统默认预览 8 签</em>
              <em class="rc-hint">须为 2 的幂且 ≥2、不超过参赛方数（{{ participantsCount || '—' }}）</em>
            </div>
            <div class="rc-field">
              <span class="rc-label">每组出线 qualifiersPerGroup</span>
              <select :value="qualifiersValue ?? ''" @change="onQualifiersChange">
                <option v-if="qualifiersValue == null" value="">未识别 · 默认 2</option>
                <option v-for="value in [1, 2, 4]" :key="value" :value="value">{{ value }} 名</option>
              </select>
              <em v-if="qualifiersValue == null" class="rc-preview">未识别 · 系统默认预览 2</em>
            </div>
          </template>

          <template v-if="tNum === 0">
            <div class="rc-field">
              <span class="rc-label">淘汰轮数 knockoutRounds</span>
              <input
                type="number"
                min="1"
                max="10"
                step="1"
                :value="roundsValue ?? ''"
                :placeholder="`默认 ${roundsPreview}`"
                :class="{ 'is-default': roundsValue == null }"
                @change="commitWrappedInt('knockoutRounds', $event, 1, 10)"
              />
              <em v-if="roundsValue == null" class="rc-preview">未识别 · 系统默认预览 {{ roundsPreview }} 轮</em>
              <em class="rc-hint">须与参赛方数匹配：{{ participantsCount || '—' }} 方</em>
            </div>
          </template>

          <template v-if="tNum === 2">
            <div class="rc-field">
              <span class="rc-label">循环轮数 roundRobinRounds</span>
              <select :value="rrRoundsValue ?? ''" @change="onRoundRobinChange">
                <option v-if="rrRoundsValue == null" value="">未识别 · 默认 1</option>
                <option :value="1">单循环</option>
                <option :value="2">双循环</option>
              </select>
              <em v-if="rrRoundsValue == null" class="rc-preview">未识别 · 系统默认预览 1（单循环）</em>
            </div>
          </template>

          <div class="rc-field">
            <span class="rc-label">签表模式 drawMode</span>
            <select :value="drawModeValue ?? ''" @change="onDrawModeChange">
              <option v-if="drawModeValue == null" value="">未识别 · 默认 auto</option>
              <option v-for="opt in drawModeOptions" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
            </select>
            <em v-if="drawModeValue == null" class="rc-preview">未识别 · 系统默认预览 auto（自动编排）</em>
            <em v-if="drawModeLocation" class="rc-hint">{{ drawModeLocation }}</em>
          </div>

          <div v-if="tNum === 1 && drawModeValue === 'manual-groups'" class="rc-field rc-field-wide">
            <span class="rc-label">手写分组 groups（每行一组，组内为 0 基参赛方下标，逗号分隔）</span>
            <textarea
              rows="4"
              spellcheck="false"
              :value="groupsText"
              placeholder="每行一组，填 0 基参赛方下标，如 0,1,2"
              @change="onGroupsChange"
            ></textarea>
            <em class="rc-hint">
              顺序即组内座次；须不重不漏覆盖全部 {{ participantsCount || '—' }} 个参赛方{{ groupsLocation ? ` · ${groupsLocation}` : '' }}
            </em>
          </div>

          <div class="rc-field">
            <span class="rc-label">季军赛 thirdPlaceEnabled</span>
            <label class="rc-check">
              <input
                type="checkbox"
                :checked="thirdPlaceValue === true"
                :disabled="tNum === 2"
                @change="commitWrappedBool('thirdPlaceEnabled', $event)"
              />
              <span>{{ thirdPlaceValue == null ? '未识别 · 默认 关' : (thirdPlaceValue ? '开' : '关') }}</span>
            </label>
            <em v-if="thirdPlaceValue == null" class="rc-preview">未识别 · 系统默认预览 关</em>
            <em v-if="tNum === 2" class="rc-hint">循环赛不支持季军赛（已禁用）</em>
          </div>
        </div>
      </div>

      <!-- ============ 计分规则（裸值 rule.*，严禁套 wrapper） ============ -->
      <div class="rc-block">
        <div class="rc-block-head">
          <b>计分规则（{{ sportLabel }} · 本组别统一口径）</b>
          <span class="muted">裸值直接落库，不产生置信/出处包装</span>
        </div>
        <RuleFieldsEditor :rule="mainRule" :sport="Number(sport)" scope="group" :disabled="false" @set="onMainRuleSet" />
      </div>

      <!-- ============ 分轮规则 roundRules ============ -->
      <div class="rc-block">
        <div class="rc-block-head">
          <b>分轮规则 roundRules</b>
          <span v-if="tNum !== 2" class="muted">按作用域覆盖主规则；启用即须不重不漏</span>
        </div>

        <template v-if="tNum === 2">
          <p class="muted rc-plain">循环赛（type=2）不支持分轮规则。</p>
        </template>
        <template v-else>
          <div v-if="!roundRulesEnabled" class="rc-roundrules-off">
            <p class="muted rc-plain">
              未启用：留空表示各作用域统一沿用上方主规则。
            </p>
            <p class="muted rc-plain">
              期望作用域预览：<b>{{ scopePlanText }}</b>
            </p>
            <div class="rc-inline-actions">
              <button class="secondary-action" type="button" @click="syncRoundRules">启用 / 补齐分轮规则</button>
            </div>
          </div>
          <template v-else>
            <div class="rc-inline-actions">
              <button class="text-action" type="button" @click="syncRoundRules">补齐缺失作用域</button>
              <button class="text-action" type="button" @click="syncRoundRules">按期望作用域重置</button>
              <button class="text-action" type="button" @click="disableRoundRules">停用（清空全部）</button>
              <span class="muted">重置=以当前主规则为模板重建覆盖；期望：<b>{{ scopePlanText }}</b></span>
            </div>
            <div v-for="row in roundRuleRows.rows" :key="row.key" class="rc-round-row">
              <div class="rc-round-head">
                <b>{{ row.label }}</b>
                <span class="mono muted">(stageType={{ row.stageType }}, roundNum={{ row.roundNum }})</span>
                <span v-if="row.configured" class="rc-badge ok">已配置</span>
                <span v-else class="rc-badge bad">缺失</span>
                <button v-if="!row.configured" class="text-action" type="button" @click="syncRoundRules">补齐缺失作用域</button>
              </div>
              <RuleFieldsEditor
                v-if="row.configured"
                :rule="row.rule || {}"
                :sport="Number(sport)"
                :scope="row.stageType === 0 ? 'group' : 'knockout'"
                @set="(field, value) => onRoundRuleSet(row.index, field, value)"
              />
            </div>
            <div v-for="row in roundRuleRows.extras" :key="`extra-${row.key}`" class="rc-round-row is-extra">
              <div class="rc-round-head">
                <b>{{ row.label }}</b>
                <span class="rc-badge warn">期望之外（会阻断）</span>
                <button class="text-action" type="button" @click="removeRoundRule(row.index)">移除</button>
              </div>
            </div>
          </template>
          <p v-if="scopeError" class="rc-issue">{{ scopeError }}</p>
        </template>
      </div>

      <!-- ============ 排名优先级 rankingPriorities ============ -->
      <div class="rc-block">
        <div class="rc-block-head">
          <b>排名优先级 rankingPriorities</b>
          <span class="muted">数组顺序即比较优先级</span>
        </div>
        <p class="muted rc-plain">
          留空 ⇒ 后端按运动兜底：<b>{{ fallbackText }}</b><br />
          非空即覆盖提交设置里的排名模板（转 CUSTOM）；后端会自动在末尾补「得失分比」项，故最终落库序列可能比这里更长。<br />
          空数组也是合法值（显式留空 = 走模板兜底），不算未填。
        </p>
        <div v-if="priorities === null" class="rc-priority-null">
          <span class="rc-preview">未识别 · 系统默认预览：{{ fallbackText }}</span>
        </div>
        <ol v-else class="rc-priority-list">
          <li v-for="(item, i) in priorities" :key="`${item}-${i}`" class="rc-priority-item">
            <span class="rc-priority-idx mono">{{ i + 1 }}</span>
            <span class="rc-priority-label">{{ criterionLabel(item) }}</span>
            <span class="mono muted rc-priority-code">{{ item }}</span>
            <span class="rc-priority-ops">
              <button class="text-action" type="button" :disabled="i === 0" @click="movePriority(i, -1)">上移</button>
              <button class="text-action" type="button" :disabled="i === priorities.length - 1" @click="movePriority(i, 1)">下移</button>
              <button class="text-action" type="button" @click="removePriority(i)">移除</button>
            </span>
          </li>
          <li v-if="!priorities.length" class="muted">（空数组：显式留空，走模板兜底）</li>
        </ol>
        <div class="rc-inline-actions">
          <select v-model="priorityPick">
            <option value="">选择比较项…</option>
            <option
              v-for="value in RANKING_CRITERIA"
              :key="value"
              :value="value"
              :disabled="Array.isArray(priorities) && priorities.includes(value)"
            >
              {{ criterionLabel(value) }}（{{ value }}）
            </option>
          </select>
          <button class="secondary-action" type="button" @click="addPriority">添加</button>
          <button v-if="priorities !== null" class="text-action" type="button" @click="unsetPriorities">恢复未填（null）</button>
        </div>
      </div>
    </template>

    <!-- excluded：整卡只读摘要 -->
    <template v-else-if="excluded && rm">
      <div class="rc-block">
        <div class="rc-block-head"><b>规则快照（只读）</b></div>
        <RuleFieldsEditor :rule="mainRule" :sport="Number(sport)" scope="group" disabled />
      </div>
    </template>

    <p v-else-if="!rm" class="rc-bad-note">该{{ canExclude ? '组别' : '赛事' }}缺少规则映射（ruleMapping），无法在本页补录。</p>

    <!-- 规则子字段低置信：就地确认（Schema §2 复核语义 low→high） -->
    <div v-if="lowEntries.length" class="rc-lows">
      <div v-for="entry in lowEntries" :key="entry.path" class="rc-low-chip">
        <span>{{ entry.label }}：<b class="mono">{{ displayValue(entry.wrapper) }}</b></span>
        <button class="text-action" type="button" @click="$emit('confirm-low', entry.path)">确认无误</button>
      </div>
    </div>

    <div class="rc-foot">
      <button class="text-action" type="button" @click="open = !open">{{ open ? '收起出处' : '出处' }}</button>
      <span v-if="nearAccepted && status === 'OK'" class="muted">（NEAR_MATCH 已人工确认，按最近似映射提交）</span>
      <span v-if="!noEvidence && !open" class="muted">{{ rm?.evidence?.length || 0 }} 条出处</span>
    </div>
    <EvidenceDrawer v-if="open" :items="[{ caption: '规则原文出处（规则块共用）', evidence: rm?.evidence || [] }]" />
  </section>
</template>

<script setup>
// 规则映射卡（Schema §5.4 / §6）：三态徽标 + 字段级可审可改。
// 两类写通道严格区分：
//   · 结构字段 9 项 = Wrapped<T> → fillNullValue（high + 继承 rm.evidence）+ 分歧回填；
//   · 裸值 rule.* / roundRules[].rule.* → setRuleField / setRoundRuleField（严禁 wrapper，否则 PUT 后 Jackson 反序列化失败）。
// null 一律灰显「未识别 · 系统默认预览 X」；只有用户点「全部填入默认值」才显式写值。
import { computed, ref } from 'vue'
import { RouterLink } from 'vue-router'
import EvidenceDrawer from './EvidenceDrawer.vue'
import RuleFieldsEditor from './RuleFieldsEditor.vue'
import { getCriterionLabel, RANKING_CRITERIA } from '../../utils/rankingOptions'
import {
  ceilLog2,
  clearRoundRules,
  expectedRoundRuleScopes,
  fillNullValue,
  fillRuleDefaults,
  getWrapper,
  isWrapper,
  participantsForRuleMapping,
  resolveDisagreementByPath,
  ruleFallbackPriorities,
  ruleSummary,
  setRoundRuleField,
  setRoundRules,
  setRuleField,
  unsetWrapped,
  wrappedValue,
} from '../../utils/aiImportDraft'

const props = defineProps({
  heading: { type: String, required: true },
  rm: { type: Object, default: null }, // ruleMapping（中间 Schema §5.4）
  draft: { type: Object, default: null }, // 整份草稿（结构字段 wrapper 定位用）
  rmPath: { type: String, default: '' }, // 'divisions[0].ruleMapping' | 'ruleMapping'
  sport: { type: [Number, String], default: 0 }, // 0 羽毛球 / 1 排球
  participantType: { type: [Number, String], default: null }, // 0 个人（形态 A）/ 1 团体（形态 B）
  participants: { type: Number, default: null }, // 参赛方数（缺省按 rmPath 自行推导）
  drawModePath: { type: String, default: '' }, // 规范位置：divisions[i].drawMode | drawMode
  groupsPath: { type: String, default: '' }, // 规范位置：divisions[i].groups | groups
  knockoutRoundsPath: { type: String, default: '' }, // 可选规范位置（Schema 无独立位置时留空 = rmPath 内）
  lowEntries: { type: Array, default: () => [] }, // 本规则卡范围内的低置信子项
  excluded: { type: Boolean, default: false }, // 形态 A 用户操作字段 divisions[].excluded
  canExclude: { type: Boolean, default: false }, // 仅形态 A 支持组别级排除
  nearAccepted: { type: Boolean, default: false }, // NEAR_MATCH 已确认（会话内标记，status 已翻转 OK）
  issues: { type: Array, default: () => [] }, // computeReview().ruleIssues[rmPath]
})

const emit = defineEmits(['confirm-near', 'exclude', 'unexclude', 'confirm-low', 'change'])

const TYPE_OPTIONS = [
  { value: 0, label: '纯淘汰' },
  { value: 1, label: '小组 + 淘汰' },
  { value: 2, label: '循环赛' },
]
const DRAW_MODE_LABELS = { auto: '自动编排 auto', manual: '手写签表 manual', 'manual-groups': '手写分组 manual-groups' }

const open = ref(false)
const notice = ref('')
const priorityPick = ref('')

// —— 状态机与只读派生 ——
const status = computed(() => props.rm?.status || null)
const statusClass = computed(() => ({
  ok: status.value === 'OK',
  near: status.value === 'NEAR_MATCH',
  bad: status.value === 'UNMAPPABLE',
}))
const statusText = computed(() => status.value || '状态未知')
const reasons = computed(() => (Array.isArray(props.rm?.unmappableReasons) ? props.rm.unmappableReasons : []))
const noEvidence = computed(() => !(Array.isArray(props.rm?.evidence) && props.rm.evidence.length))
const issues = computed(() => (Array.isArray(props.issues) ? props.issues : []))
const mainRule = computed(() => props.rm?.rule || {})
const sportLabel = computed(() => (Number(props.sport) === 1 ? '排球' : '羽毛球'))

const typeValue = computed(() => {
  const value = wrappedValue(props.rm?.tournamentType)
  return value == null ? null : Number(value)
})
const tNum = computed(() => typeValue.value)
const slotsValue = computed(() => {
  const value = wrappedValue(props.rm?.knockoutSlots)
  return value == null ? null : Number(value)
})
const qualifiersValue = computed(() => {
  const value = wrappedValue(props.rm?.qualifiersPerGroup)
  return value == null ? null : Number(value)
})
const roundsValue = computed(() => {
  const value = wrappedValue(props.rm?.knockoutRounds)
  return value == null ? null : Number(value)
})
const rrRoundsValue = computed(() => {
  const value = wrappedValue(props.rm?.roundRobinRounds)
  return value == null ? null : Number(value)
})
const thirdPlaceValue = computed(() => {
  const value = wrappedValue(props.rm?.thirdPlaceEnabled)
  return value == null ? null : Boolean(value)
})

const participantsCount = computed(() => {
  if (typeof props.participants === 'number') return props.participants
  if (!props.draft || !props.rmPath) return 0
  return participantsForRuleMapping(props.draft, props.rmPath)
})
const roundsPreview = computed(() => {
  const value = ceilLog2(participantsCount.value)
  return value == null ? '按人数向上取幂' : value
})

// —— drawMode / groups 双读：规范位置（组别级/顶层）优先，ruleMapping 内为兼容兜底 ——
function locate(field, canonicalPath) {
  const rmFieldPath = props.rmPath ? `${props.rmPath}.${field}` : ''
  const canonical = canonicalPath && props.draft ? getWrapper(props.draft, canonicalPath) : null
  // 读路径与 DraftConverter:246-255 双读同口径：规范位置有值优先，null 时回退旧位
  if (isWrapper(canonical) && canonical.value != null) {
    return { wrapper: canonical, path: canonicalPath, label: `${canonicalPath}（规范位置）` }
  }
  const fallback = rmFieldPath ? getWrapper(props.draft, rmFieldPath) : null
  return { wrapper: fallback, path: rmFieldPath || canonicalPath, label: canonicalPath ? `${rmFieldPath}（旧位兜底）` : rmFieldPath }
}
const drawModeInfo = computed(() => locate('drawMode', props.drawModePath))
const groupsInfo = computed(() => locate('groups', props.groupsPath))
const drawModeValue = computed(() => {
  const value = wrappedValue(drawModeInfo.value.wrapper)
  return value == null ? null : String(value)
})
const drawModeLocation = computed(() => (props.drawModePath && drawModeInfo.value.path === props.drawModePath ? '写在组别级/顶层规范位置' : ''))
const groupsLocation = computed(() => (props.groupsPath && groupsInfo.value.path === props.groupsPath ? '写在组别级/顶层规范位置' : ''))
const drawModeOptions = computed(() => {
  const allowed = ['auto']
  if (tNum.value === 0) allowed.push('manual')
  if (tNum.value === 1) allowed.push('manual-groups')
  const options = allowed.map((value) => ({ value, label: DRAW_MODE_LABELS[value] }))
  const current = drawModeValue.value
  if (current != null && !allowed.includes(current)) {
    options.push({ value: current, label: `${current}（当前类型不适用）` })
  }
  return options
})

const groupsText = computed(() => {
  const value = wrappedValue(groupsInfo.value.wrapper)
  if (!Array.isArray(value)) return ''
  return value.map((group) => (Array.isArray(group) ? group.join(',') : String(group ?? ''))).join('\n')
})

// —— 分轮规则：期望作用域 + 覆盖状态 ——
const expectedScopes = computed(() => {
  if (tNum.value == null) return { scopes: [], error: '赛制类型未识别，无法推导期望作用域' }
  if (tNum.value === 2) return { scopes: [], error: '循环赛（type=2）不支持分轮规则' }
  return expectedRoundRuleScopes(tNum.value, slotsValue.value, roundsValue.value, participantsCount.value)
})
const scopeError = computed(() => (tNum.value === 2 ? '' : expectedScopes.value.error || ''))
const scopePlanText = computed(() => {
  const expected = expectedScopes.value
  if (expected.error) return expected.error
  return expected.scopes.map((scope) => scope.label).join(' / ')
})
const roundRulesEnabled = computed(() => Array.isArray(props.rm?.roundRules) && props.rm.roundRules.length > 0)
const roundRuleRows = computed(() => {
  const list = Array.isArray(props.rm?.roundRules) ? props.rm.roundRules : []
  const rows = expectedScopes.value.scopes.map((scope) => {
    const index = list.findIndex((entry) => Number(entry?.stageType) === scope.stageType && Number(entry?.roundNum) === scope.roundNum)
    return { ...scope, index, configured: index >= 0, rule: index >= 0 ? list[index].rule : null }
  })
  const expectedKeys = new Set(rows.map((row) => row.key))
  const extras = list
    .map((entry, index) => ({ entry, index }))
    .filter(({ entry }) => !expectedKeys.has(`${Number(entry?.stageType)}:${Number(entry?.roundNum)}`))
    .map(({ entry, index }) => {
      const stageType = Number(entry?.stageType)
      const roundNum = entry?.roundNum == null ? null : Number(entry.roundNum)
      return {
        key: `${stageType}:${roundNum}`,
        stageType,
        roundNum,
        index,
        label: `非期望作用域 ${stageType}:${roundNum}`,
        rule: entry?.rule,
      }
    })
  return { rows, extras }
})

// —— 排名优先级 ——
const priorities = computed(() => {
  const wrapper = props.rm?.rankingPriorities
  if (!isWrapper(wrapper)) return null
  const value = wrapper.value
  if (value == null) return null
  return Array.isArray(value) ? value : []
})
const fallbackText = computed(() =>
  ruleFallbackPriorities(props.sport, props.participantType).map((value) => getCriterionLabel(value)).join(' → '))

function criterionLabel(value) {
  return getCriterionLabel(value)
}
function displayValue(wrapper) {
  const value = wrappedValue(wrapper)
  if (Array.isArray(value)) return value.join(' / ')
  return value == null ? '—' : String(value)
}
function changed() {
  emit('change')
}

// —— 结构字段写通道（wrapper）——
function writeWrapped(field, value, canonicalPath) {
  if (!props.draft || !props.rmPath) return
  const info = canonicalPath ? locate(field, canonicalPath) : { path: `${props.rmPath}.${field}` }
  const path = info.path || `${props.rmPath}.${field}`
  fillNullValue(props.draft, path, value)
  resolveDisagreementByPath(props.draft, path)
  if (path !== `${props.rmPath}.${field}`) resolveDisagreementByPath(props.draft, `${props.rmPath}.${field}`)
  if (canonicalPath && info.path === canonicalPath) resolveDisagreementByPath(props.draft, canonicalPath)
  notice.value = noEvidence.value
    ? `已修改「${field}」（本规则块无出处：服务端可能报 confidence-pairing 阻断，需补录或转人工）`
    : ''
  changed()
}

function currentOf(field) {
  return wrappedValue(props.rm?.[field])
}
function commitWrappedInt(field, event, min, max, canonicalPath) {
  const raw = String(event.target.value ?? '').trim()
  if (!raw) {
    // 空输入 = 恢复未识别（value/confidence 置 null，保留 evidence 出处）
    if (!props.draft || !props.rmPath) return
    const path = canonicalPath
      ? locate(field, canonicalPath).path
      : `${props.rmPath}.${field}`
    unsetWrapped(props.draft, path)
    event.target.value = ''
    notice.value = `已清空「${field}」为未识别（提交时按系统默认预览兜底）`
    changed()
    return
  }
  const value = Number(raw)
  if (!Number.isInteger(value) || value < min || value > max) {
    notice.value = `${field} 须为 ${min}..${max} 的整数（已还原）`
    event.target.value = currentOf(field) ?? ''
    return
  }
  writeWrapped(field, value, canonicalPath)
}
function commitWrappedBool(field, event, canonicalPath) {
  writeWrapped(field, event.target.checked, canonicalPath)
}
function onTypeChange(event) {
  const raw = event.target.value
  if (raw === '') {
    clearWrappedField('tournamentType')
    event.target.value = ''
    return
  }
  writeWrapped('tournamentType', Number(raw))
}
function onQualifiersChange(event) {
  const raw = event.target.value
  if (raw === '') {
    clearWrappedField('qualifiersPerGroup')
    return
  }
  writeWrapped('qualifiersPerGroup', Number(raw))
}
function onRoundRobinChange(event) {
  const raw = event.target.value
  if (raw === '') {
    clearWrappedField('roundRobinRounds')
    return
  }
  writeWrapped('roundRobinRounds', Number(raw))
}
/** 选择项清空 = 恢复未识别（保留 evidence，不改 status） */
function clearWrappedField(field, canonicalPath) {
  if (!props.draft || !props.rmPath) return
  const path = canonicalPath
    ? locate(field, canonicalPath).path
    : `${props.rmPath}.${field}`
  unsetWrapped(props.draft, path)
  notice.value = `已清空「${field}」为未识别`
  changed()
}
function onDrawModeChange(event) {
  const value = event.target.value
  if (!value) return
  writeWrapped('drawMode', value, props.drawModePath)
}
function onGroupsChange(event) {
  const lines = String(event.target.value ?? '').split('\n').map((line) => line.trim()).filter(Boolean)
  if (!lines.length) {
    notice.value = '手写分组不能为空（如需改回自动编排，请把签表模式设为 auto）'
    event.target.value = groupsText.value
    return
  }
  const parsed = []
  for (const line of lines) {
    const members = line.split(/[,，、\s]+/).filter(Boolean)
    const group = []
    for (const token of members) {
      const value = Number(token)
      if (!Number.isInteger(value) || value < 0) {
        notice.value = `分组行「${line}」含非法下标：${token}（须为 0 基整数，已取消本次修改）`
        event.target.value = groupsText.value
        return
      }
      group.push(value)
    }
    parsed.push(group)
  }
  writeWrapped('groups', parsed, props.groupsPath)
}

// —— 裸值 rule.* 写通道 ——
function onMainRuleSet(field, value) {
  if (!props.rm) return
  setRuleField(props.rm, field, value)
  changed()
}
function onRoundRuleSet(index, field, value) {
  if (!props.rm || index < 0) return
  setRoundRuleField(props.rm, index, field, value)
  changed()
}

// —— 分轮规则启停/同步（自动补缺删多，保证全覆盖）——
function cloneMainRule() {
  return JSON.parse(JSON.stringify(props.rm?.rule || {}))
}
function syncRoundRules() {
  if (!props.rm) return
  const expected = expectedScopes.value
  if (expected.error) {
    notice.value = expected.error
    return
  }
  const list = Array.isArray(props.rm.roundRules) ? props.rm.roundRules : []
  const byKey = new Map(list.map((entry) => [`${Number(entry?.stageType)}:${Number(entry?.roundNum)}`, entry]))
  const next = expected.scopes.map((scope) => byKey.get(scope.key) || {
    stageType: scope.stageType,
    roundNum: scope.roundNum,
    rule: cloneMainRule(),
  })
  const added = next.filter((entry) => !list.includes(entry)).length
  const dropped = list.length - (next.length - added)
  setRoundRules(props.rm, next)
  notice.value = `分轮规则已对齐期望作用域（共 ${next.length} 条${added ? `，新增 ${added} 条` : ''}${dropped > 0 ? `，移除 ${dropped} 条非期望作用域` : ''}）`
  changed()
}
function disableRoundRules() {
  if (!props.rm) return
  clearRoundRules(props.rm)
  notice.value = '已停用分轮规则：各作用域统一沿用主规则'
  changed()
}
function removeRoundRule(index) {
  const list = props.rm?.roundRules
  if (!Array.isArray(list) || index < 0 || index >= list.length) return
  list.splice(index, 1)
  notice.value = '已移除该作用域（补齐缺失作用域可恢复全覆盖）'
  changed()
}

// —— 排名优先级编辑 ——
function setPriorities(list) {
  writeWrapped('rankingPriorities', list)
}
function addPriority() {
  const value = priorityPick.value
  if (!value) {
    notice.value = '请先选择要追加的比较项'
    return
  }
  const current = Array.isArray(priorities.value) ? priorities.value.slice() : []
  if (current.includes(value)) {
    notice.value = `${criterionLabel(value)} 已在序列中（不能重复）`
    return
  }
  current.push(value)
  setPriorities(current)
  priorityPick.value = ''
}
function removePriority(index) {
  const current = Array.isArray(priorities.value) ? priorities.value.slice() : []
  current.splice(index, 1)
  setPriorities(current)
}
function movePriority(index, delta) {
  const current = Array.isArray(priorities.value) ? priorities.value.slice() : []
  const target = index + delta
  if (target < 0 || target >= current.length) return
  const tmp = current[index]
  current[index] = current[target]
  current[target] = tmp
  setPriorities(current)
}
function unsetPriorities() {
  if (props.draft && props.rmPath) unsetWrapped(props.draft, `${props.rmPath}.rankingPriorities`)
  notice.value = '排名优先级已恢复未填：走后端按运动兜底序列'
  changed()
}

// —— 全部填入默认值（只填 null；无出处跳过 wrapper 项；不改 status、不伪造 evidence）——
function fillDefaults() {
  if (!props.draft || !props.rmPath) return
  const result = fillRuleDefaults(props.draft, props.rmPath, props.sport, {
    drawModePath: props.drawModePath,
    groupsPath: props.groupsPath,
    knockoutRoundsPath: props.knockoutRoundsPath,
  })
  const filled = result.filled || []
  const skipped = result.skippedNoEvidence || []
  if (!filled.length && !skipped.length) {
    notice.value = '没有可填入的默认值：本规则块已识别项无需覆盖（赛制类型未识别时只补计分裸值）'
    return
  }
  const parts = []
  if (filled.length) parts.push(`已填入 ${filled.length} 项默认值：${filled.join('、')}`)
  if (skipped.length) parts.push(`${skipped.length} 项因无出处未填充，请手动补录：${skipped.join('、')}`)
  notice.value = parts.join('；')
  if (filled.length) changed()
}
</script>

<style scoped>
.rule-card {
  border: 1px solid var(--line);
  border-left-width: 5px;
  padding: 10px 12px;
  background: var(--panel);
}
.rule-card.ok {
  border-left-color: var(--success);
  background: rgba(var(--success-rgb, 134, 239, 172), 0.08);
}
.rule-card.near {
  border-left-color: var(--warn-gold);
  background: rgba(var(--warn-rgb, 250, 204, 21), 0.1);
}
.rule-card.bad {
  border-left-color: var(--danger);
  background: rgba(var(--danger-rgb, 255, 116, 109), 0.1);
}
.rc-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
  flex-wrap: wrap;
}
.rc-status {
  font-size: 12px;
  border: 1px solid currentColor;
  padding: 0 7px;
  background: var(--panel);
}
.rule-card.ok .rc-status { color: var(--success); }
.rule-card.near .rc-status { color: var(--warn-gold); }
.rule-card.bad .rc-status { color: var(--danger); }
.rc-excluded-tag {
  font-size: 11.5px;
  color: var(--muted);
  border: 1px solid var(--muted);
  padding: 0 6px;
}
.rc-summary {
  font-size: 12.5px;
}
.rc-reasons {
  margin-top: 7px;
  font-size: 13px;
  display: grid;
  gap: 3px;
}
.rc-reasons-title {
  font-size: 12px;
}
.rc-confirm {
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px dashed var(--line);
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  font-size: 13px;
}
.rc-confirm-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.rc-fixed-tag {
  color: var(--success);
  font-size: 12px;
}
.rc-bad-note {
  color: var(--danger);
  font-size: 13px;
  margin: 8px 0 0;
}
.rc-excluded {
  margin-top: 8px;
  border: 1px dashed var(--warn-gold);
  background: rgba(var(--warn-rgb, 250, 204, 21), 0.08);
  padding: 7px 10px;
  font-size: 13px;
  display: flex;
  gap: 10px;
  align-items: center;
  flex-wrap: wrap;
}
.rc-issues {
  margin-top: 8px;
  border: 1px solid var(--danger);
  background: rgba(var(--danger-rgb, 255, 116, 109), 0.08);
  padding: 6px 9px;
  font-size: 12.5px;
  display: grid;
  gap: 2px;
}
.rc-issues-title {
  font-weight: 700;
  color: var(--danger);
}
.rc-notice {
  margin: 8px 0 0;
  font-size: 12.5px;
  border-left: 3px solid var(--accent);
  background: var(--panel-strong);
  padding: 5px 9px;
}
.rc-notice.is-warn {
  border-left-color: var(--warn-gold);
}
.rc-actions {
  margin-top: 9px;
  display: flex;
  gap: 10px;
  align-items: center;
  flex-wrap: wrap;
}
.rc-actions-note {
  font-size: 12px;
}
.rc-block {
  margin-top: 12px;
  border: 1px solid var(--line);
  background: var(--panel-strong);
  padding: 8px 10px;
}
.rc-block-head {
  display: flex;
  gap: 10px;
  align-items: baseline;
  flex-wrap: wrap;
  font-size: 13px;
  border-bottom: 1px dashed var(--line);
  padding-bottom: 5px;
}
.rc-block-head .muted {
  font-size: 11.5px;
}
.rc-struct-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(230px, 1fr));
  gap: 8px 16px;
  margin-top: 8px;
}
.rc-field {
  display: flex;
  flex-direction: column;
  gap: 3px;
  font-size: 13px;
}
.rc-field-wide {
  grid-column: 1 / -1;
}
.rc-label {
  color: var(--muted);
  font-size: 12px;
}
.rc-field select,
.rc-field input[type='number'] {
  max-width: 220px;
}
.rc-field input.is-default {
  color: var(--muted);
}
.rc-field textarea {
  font-family: Consolas, 'Courier New', monospace;
  font-size: 12.5px;
  max-width: 460px;
  resize: vertical;
}
.rc-check {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
}
.rc-preview,
.rc-hint,
.rc-plain {
  font-style: normal;
  font-size: 11.5px;
  color: var(--muted);
}
.rc-plain {
  margin: 6px 0 0;
  line-height: 1.6;
}
.rc-inline-actions {
  margin-top: 8px;
  display: flex;
  gap: 10px;
  align-items: center;
  flex-wrap: wrap;
  font-size: 12.5px;
}
.rc-roundrules-off {
  margin-top: 6px;
}
.rc-round-row {
  margin-top: 8px;
  border: 1px solid var(--line);
  background: var(--panel);
  padding: 6px 9px;
}
.rc-round-row.is-extra {
  border-color: var(--danger);
}
.rc-round-head {
  display: flex;
  gap: 8px;
  align-items: center;
  flex-wrap: wrap;
  font-size: 12.5px;
}
.rc-badge {
  font-size: 11px;
  border: 1px solid currentColor;
  padding: 0 5px;
}
.rc-badge.ok { color: var(--success); }
.rc-badge.bad { color: var(--danger); }
.rc-badge.warn { color: var(--warn-ink); }
.rc-priority-null {
  margin-top: 6px;
}
.rc-priority-list {
  margin: 8px 0 0;
  padding-left: 0;
  list-style: none;
  display: grid;
  gap: 4px;
}
.rc-priority-item {
  display: flex;
  gap: 8px;
  align-items: center;
  flex-wrap: wrap;
  font-size: 12.5px;
  border: 1px solid var(--line);
  background: var(--panel);
  padding: 3px 8px;
}
.rc-priority-idx {
  color: var(--muted);
  min-width: 16px;
  text-align: right;
}
.rc-priority-code {
  font-size: 11px;
}
.rc-priority-ops {
  margin-left: auto;
  display: flex;
  gap: 8px;
}
.rc-lows {
  margin-top: 8px;
  display: grid;
  gap: 4px;
}
.rc-low-chip {
  display: flex;
  gap: 10px;
  align-items: center;
  flex-wrap: wrap;
  font-size: 12.5px;
  background: rgba(var(--warn-rgb, 250, 204, 21), 0.12);
  border: 1px solid var(--warn-gold);
  padding: 3px 8px;
}
.rc-foot {
  margin-top: 10px;
  display: flex;
  gap: 10px;
  align-items: center;
  font-size: 12.5px;
}
.mono {
  font-family: Consolas, 'Courier New', monospace;
}
</style>
