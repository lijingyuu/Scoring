<template>
  <section class="rule-card" :class="statusClass">
    <div class="rc-head">
      <b>{{ heading }}</b>
      <span class="rc-status mono">{{ statusText }}</span>
      <span v-if="excluded" class="rc-excluded-tag">已排除</span>
      <span class="muted rc-summary">{{ ruleSummary(rm) }}</span>
    </div>

    <div v-if="excluded" class="rc-excluded">
      这个组别已设为暂不导入，不会提交到系统；可以恢复导入，也可以改走人工建赛。
      <button class="text-action" type="button" @click="$emit('unexclude')">恢复导入</button>
    </div>

    <div v-if="reasons.length" class="rc-reasons">
      <div class="rc-reasons-title muted">{{ status === 'OK' ? '之前接受的取舍说明' : '系统给出的说明' }}</div>
      <div v-for="(reason, i) in reasons" :key="i" class="rc-reason">
        <span v-if="reason.rawText">规程原文：“{{ reason.rawText }}”</span>
        <span v-if="reason.nearestSuggestion"> · 系统按“{{ reason.nearestSuggestion }}”安排</span>
        <span v-if="!reason.rawText && !reason.nearestSuggestion" class="muted">（无补充说明）</span>
      </div>
    </div>

    <!-- NEAR_MATCH：必改确认（§6.1：人工确认修改后解除阻断） -->
    <div v-if="status === 'NEAR_MATCH' && !excluded" class="rc-confirm">
      <label class="rc-confirm-label">
        <input type="checkbox" :data-review-path="rmFieldPath('status')" :checked="nearAccepted" @change="$emit('confirm-near')" />
        我已核对，接受按最接近的赛制建赛（不勾选这个组别无法提交）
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
        <span class="rc-bad-note">这套赛制系统暂时无法自动配置，建议改走人工建赛：</span>
        <RouterLink class="text-action" to="/create">打开既有建赛页</RouterLink>
      </template>
    </div>

    <!-- 规则块即时预校验（computeReview 同源口径，卡片内联高亮） -->
    <div v-if="issues.length && !excluded" class="rc-issues">
      <div class="rc-issues-title">规则还需要修改（{{ issues.length }}）</div>
      <div v-for="(issue, i) in issues" :key="i" class="rc-issue">· {{ issue }}</div>
    </div>

    <template v-if="!excluded && rm">
      <p v-if="notice" class="rc-notice">{{ notice }}</p>
      <p v-if="noEvidence" class="rc-notice is-warn">
        这段规则在规程里没找到对应原文：一键填默认值只能补比分设置，赛制结构需要你手工填写，否则提交时会被拦下。
      </p>

      <div class="rc-actions">
        <button class="secondary-action" type="button" @click="fillDefaults">全部填入默认值</button>
        <span class="muted rc-actions-note">
          只补空缺的项，不会改动你已经填好的内容，也不会替你编造出处。
        </span>
      </div>

      <!-- ============ 赛制结构（wrapper 字段，走 fillNullValue） ============ -->
      <div class="rc-block">
        <div class="rc-block-head">
          <b>赛制结构</b>
          <span class="muted">没识别到的项灰显为系统默认值，提交时按默认值处理</span>
        </div>
        <div class="rc-struct-grid">
          <div class="rc-field">
            <span class="rc-label">赛制类型</span>
            <select :value="typeValue ?? ''" :data-review-path="rmFieldPath('tournamentType')" @change="onTypeChange">
              <option v-if="typeValue == null" value="">未识别 · 必填</option>
              <option v-for="opt in TYPE_OPTIONS" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
            </select>
            <em v-if="typeValue == null" class="rc-preview">必须先选一个赛制</em>
          </div>

          <template v-if="tNum === 1">
            <div class="rc-field">
              <span class="rc-label">淘汰签位</span>
              <input
                type="number"
                min="2"
                max="1024"
                step="1"
                :value="slotsValue ?? ''"
                placeholder="默认 8"
                :class="{ 'is-default': slotsValue == null }"
                :data-review-path="rmFieldPath('knockoutSlots')"
                @change="commitWrappedInt('knockoutSlots', $event, 2, 1024)"
              />
              <em v-if="slotsValue == null" class="rc-preview">未识别 · 默认按 8 个签位</em>
              <em class="rc-hint">只能填 2、4、8、16 这样逐轮翻倍的数量，且不超过参赛方数（共 {{ participantsCount || '—' }} 位）</em>
            </div>
            <div class="rc-field">
              <span class="rc-label">每组出线数</span>
              <select :value="qualifiersValue ?? ''" :data-review-path="rmFieldPath('qualifiersPerGroup')" @change="onQualifiersChange">
                <option v-if="qualifiersValue == null" value="">未识别 · 默认 2 名</option>
                <option v-for="value in [1, 2, 4]" :key="value" :value="value">{{ value }} 名</option>
              </select>
              <em v-if="qualifiersValue == null" class="rc-preview">未识别 · 默认每组前 2 名</em>
            </div>
          </template>

          <template v-if="tNum === 0">
            <div class="rc-field">
              <span class="rc-label">淘汰轮数</span>
              <input
                type="number"
                min="1"
                max="10"
                step="1"
                :value="roundsValue ?? ''"
                :placeholder="`默认 ${roundsPreview}`"
                :class="{ 'is-default': roundsValue == null }"
                :data-review-path="rmFieldPath('knockoutRounds')"
                @change="commitWrappedInt('knockoutRounds', $event, 1, 10)"
              />
              <em v-if="roundsValue == null" class="rc-preview">未识别 · 默认约 {{ roundsPreview }} 轮</em>
              <em class="rc-hint">轮数要和参赛方数匹配（共 {{ participantsCount || '—' }} 位）</em>
            </div>
          </template>

          <template v-if="tNum === 2">
            <div class="rc-field">
              <span class="rc-label">循环赛场次</span>
              <select :value="rrRoundsValue ?? ''" :data-review-path="rmFieldPath('roundRobinRounds')" @change="onRoundRobinChange">
                <option v-if="rrRoundsValue == null" value="">未识别 · 默认 1</option>
                <option :value="1">单循环</option>
                <option :value="2">双循环</option>
              </select>
              <em v-if="rrRoundsValue == null" class="rc-preview">未识别 · 默认单循环</em>
            </div>
          </template>

          <div class="rc-field">
            <span class="rc-label">分组方式</span>
            <select :value="drawModeValue ?? ''" :data-review-path="drawModeInfo.path || null" @change="onDrawModeChange">
              <option v-if="drawModeValue == null" value="">未识别 · 默认自动编排</option>
              <option v-for="opt in drawModeOptions" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
            </select>
            <em v-if="drawModeValue == null" class="rc-preview">未识别 · 默认由系统自动编排</em>
          </div>

          <div v-if="tNum === 1 && drawModeValue === 'manual-groups'" class="rc-field rc-field-wide">
            <span class="rc-label">分组名单（每行一组，用逗号分隔{{ participantType === 1 ? '队伍目录中的编号' : '参赛名单中的行号' }}）</span>
            <textarea
              rows="4"
              spellcheck="false"
              :value="groupsText"
              placeholder="每行一组，例如：1,2,3"
              :data-review-path="groupsInfo.path || null"
              @change="onGroupsChange"
            ></textarea>
            <em class="rc-hint">
              每行的先后就是组内排位；编号 1 ~ {{ participantsCount || '—' }} 每个都要分到组，且不能重复
            </em>
          </div>

          <div class="rc-field">
            <span class="rc-label">季军赛</span>
            <label class="rc-check">
              <input
                type="checkbox"
                :checked="thirdPlaceValue === true"
                :disabled="tNum === 2"
                :data-review-path="rmFieldPath('thirdPlaceEnabled')"
                @change="commitWrappedBool('thirdPlaceEnabled', $event)"
              />
              <span>{{ thirdPlaceValue == null ? '未识别 · 默认不设' : (thirdPlaceValue ? '设' : '不设') }}</span>
            </label>
            <em v-if="thirdPlaceValue == null" class="rc-preview">未识别 · 默认不设</em>
            <em v-if="tNum === 2" class="rc-hint">循环赛没有季军赛</em>
          </div>
        </div>
      </div>

      <!-- ============ 计分规则（裸值 rule.*，严禁套 wrapper） ============ -->
      <div class="rc-block">
        <div class="rc-block-head">
          <b>比分规则（{{ sportLabel }}）</b>
          <span class="muted">未单独设轮次时，所有比赛都用这套比分</span>
        </div>
        <RuleFieldsEditor
          :rule="mainRule"
          :sport="Number(sport)"
          scope="group"
          :disabled="false"
          :path-prefix="rmFieldPath('rule') || ''"
          @set="onMainRuleSet"
        />
      </div>

      <!-- ============ 分轮规则 roundRules ============ -->
      <div class="rc-block">
        <div class="rc-block-head">
          <b>按轮次单独设比分</b>
          <span v-if="tNum !== 2" class="muted">填了就按轮次覆盖上面的比分，每一轮都要有</span>
        </div>

        <template v-if="tNum === 2">
          <p class="muted rc-plain">循环赛不需要按轮次单独设比分。</p>
        </template>
        <template v-else>
          <div v-if="!roundRulesEnabled" class="rc-roundrules-off">
            <p class="muted rc-plain">
              未启用：所有轮次统一使用上面的比分。
            </p>
            <p class="muted rc-plain">
              需要覆盖的轮次：<b>{{ scopePlanText }}</b>
            </p>
            <div class="rc-inline-actions">
              <button class="secondary-action" type="button" @click="syncRoundRules">按轮次单独设比分</button>
            </div>
          </div>
          <template v-else>
            <div class="rc-inline-actions">
              <button class="text-action" type="button" @click="syncRoundRules">补齐缺的轮次</button>
              <button class="text-action" type="button" @click="syncRoundRules">按轮次重建</button>
              <button class="text-action" type="button" @click="disableRoundRules">停用</button>
              <span class="muted">重建会按上面的比分重新生成每一轮；需要覆盖：<b>{{ scopePlanText }}</b></span>
            </div>
            <div v-for="row in roundRuleRows.rows" :key="row.key" class="rc-round-row">
              <div class="rc-round-head">
                <b>{{ row.label }}</b>
                <span v-if="row.configured" class="rc-badge ok">已填写</span>
                <span v-else class="rc-badge bad">未填写</span>
                <button v-if="!row.configured" class="text-action" type="button" @click="syncRoundRules">补齐缺的轮次</button>
              </div>
              <RuleFieldsEditor
                v-if="row.configured"
                :rule="row.rule || {}"
                :sport="Number(sport)"
                :scope="row.stageType === 0 ? 'group' : 'knockout'"
                :path-prefix="roundRulePath(row.index) || ''"
                @set="(field, value) => onRoundRuleSet(row.index, field, value)"
              />
            </div>
            <div v-for="row in roundRuleRows.extras" :key="`extra-${row.key}`" class="rc-round-row is-extra">
              <div class="rc-round-head">
                <b>{{ row.label }}</b>
                <span class="rc-badge warn">赛程里没有这一轮</span>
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
          <b>排名规则</b>
          <span class="muted">按顺序依次比较，靠前的优先</span>
        </div>
        <p class="muted rc-plain">
          不填就按项目默认顺序：<b>{{ fallbackText }}</b><br />
          手动填写后以这里为准，系统会自动在末尾补上「得失分比」。
        </p>
        <div v-if="priorities === null" class="rc-priority-null">
          <span class="rc-preview">未识别 · 默认按：{{ fallbackText }}</span>
        </div>
        <ol v-else class="rc-priority-list">
          <li v-for="(item, i) in priorities" :key="`${item}-${i}`" class="rc-priority-item">
            <span class="rc-priority-idx mono">{{ i + 1 }}</span>
            <span class="rc-priority-label">{{ criterionLabel(item) }}</span>
            <span class="rc-priority-ops">
              <button class="text-action" type="button" :disabled="i === 0" @click="movePriority(i, -1)">上移</button>
              <button class="text-action" type="button" :disabled="i === priorities.length - 1" @click="movePriority(i, 1)">下移</button>
              <button class="text-action" type="button" @click="removePriority(i)">移除</button>
            </span>
          </li>
          <li v-if="!priorities.length" class="muted">（还没选择：按项目默认顺序）</li>
        </ol>
        <div class="rc-inline-actions">
          <select v-model="priorityPick" :data-review-path="rmFieldPath('rankingPriorities')">
            <option value="">选择比较项…</option>
            <option
              v-for="value in RANKING_CRITERIA"
              :key="value"
              :value="value"
              :disabled="Array.isArray(priorities) && priorities.includes(value)"
            >
              {{ criterionLabel(value) }}
            </option>
          </select>
          <button class="secondary-action" type="button" @click="addPriority">添加</button>
          <button v-if="priorities !== null" class="text-action" type="button" @click="unsetPriorities">清空</button>
        </div>
      </div>
    </template>

    <!-- excluded：整卡只读摘要 -->
    <template v-else-if="excluded && rm">
      <div class="rc-block">
        <div class="rc-block-head"><b>规则快照（只读）</b></div>
        <RuleFieldsEditor :rule="mainRule" :sport="Number(sport)" scope="group" :path-prefix="rmFieldPath('rule') || ''" disabled />
      </div>
    </template>

    <p v-else-if="!rm" class="rc-bad-note">这个{{ canExclude ? '组别' : '赛事' }}还没配上比赛规则，本页补录不了。</p>

    <!-- 规则子字段低置信：就地确认（Schema §2 复核语义 low→high） -->
    <div v-if="lowEntries.length" class="rc-lows">
      <div v-for="entry in lowEntries" :key="entry.path" class="rc-low-chip">
        <span>{{ entry.label }}：<b class="mono">{{ displayValue(entry.wrapper) }}</b></span>
        <button class="text-action" type="button" @click="$emit('confirm-low', entry.path)">确认无误</button>
      </div>
    </div>

    <div class="rc-foot">
      <button class="text-action" type="button" @click="open = !open">{{ open ? '收起原文' : '查看原文' }}</button>
      <span v-if="nearAccepted && status === 'OK'" class="muted">（已人工确认，按最接近的赛制提交）</span>
      <span v-if="!noEvidence && !open" class="muted">{{ rm?.evidence?.length || 0 }} 条原文摘录</span>
    </div>
    <EvidenceDrawer v-if="open" :items="[{ caption: '这段规则在规程里的原文', evidence: rm?.evidence || [] }]" />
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
  fieldCnLabel,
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
const DRAW_MODE_LABELS = { auto: '自动编排', manual: '手写签表', 'manual-groups': '手写分组' }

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
const STATUS_TEXT = { OK: '规则已匹配', NEAR_MATCH: '近似匹配 · 待确认', UNMAPPABLE: '无法自动配置' }
const statusText = computed(() => (status.value ? STATUS_TEXT[status.value] || '规则待核对' : '规则待核对'))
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
  return value == null ? '按人数自动推算' : value
})

// —— drawMode / groups 双读：规范位置（组别级/顶层）优先，ruleMapping 内为兼容兜底 ——
function locate(field, canonicalPath) {
  const rmFieldPath = props.rmPath ? `${props.rmPath}.${field}` : ''
  const canonical = canonicalPath && props.draft ? getWrapper(props.draft, canonicalPath) : null
  // 读路径与 DraftConverter:246-255 双读同口径：规范位置有值优先，null 时回退旧位
  if (isWrapper(canonical) && canonical.value != null) {
    return { wrapper: canonical, path: canonicalPath }
  }
  const fallback = rmFieldPath ? getWrapper(props.draft, rmFieldPath) : null
  return { wrapper: fallback, path: rmFieldPath || canonicalPath }
}
const drawModeInfo = computed(() => locate('drawMode', props.drawModePath))
const groupsInfo = computed(() => locate('groups', props.groupsPath))
const drawModeValue = computed(() => {
  const value = wrappedValue(drawModeInfo.value.wrapper)
  return value == null ? null : String(value)
})
const drawModeOptions = computed(() => {
  const allowed = ['auto']
  if (tNum.value === 0) allowed.push('manual')
  if (tNum.value === 1) allowed.push('manual-groups')
  const options = allowed.map((value) => ({ value, label: DRAW_MODE_LABELS[value] }))
  const current = drawModeValue.value
  if (current != null && !allowed.includes(current)) {
    options.push({ value: current, label: '当前值不适用于本赛制' })
  }
  return options
})

const groupsText = computed(() => {
  const value = wrappedValue(groupsInfo.value.wrapper)
  if (!Array.isArray(value)) return ''
  // 存储是 0 基下标（后端口径），界面按名单表里看到的 1 基编号展示
  return value
    .map((group) => (Array.isArray(group) ? group.map((n) => (Number.isInteger(Number(n)) ? Number(n) + 1 : n)).join(',') : String(group ?? '')))
    .join('\n')
})

// —— 分轮规则：期望作用域 + 覆盖状态 ——
const expectedScopes = computed(() => {
  if (tNum.value == null) return { scopes: [], error: '赛制类型还没选定，暂时推算不出需要覆盖哪些轮次' }
  if (tNum.value === 2) return { scopes: [], error: '循环赛不需要按轮次单独设比分' }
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
        label: stageType === 0 ? '小组赛' : `淘汰赛第 ${roundNum} 轮`,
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

/** 阻断定位：控件上的 data-review-path 与 computeReview 的 blockings[].path 同形 */
function rmFieldPath(field) {
  return props.rmPath ? `${props.rmPath}.${field}` : null
}
function roundRulePath(index) {
  return props.rmPath ? `${props.rmPath}.roundRules[${index}].rule` : null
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
    ? `已修改「${fieldCnLabel(field) || field}」：这段规则没有原文出处，提交时可能被拦下，请补出处或改走人工建赛`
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
    notice.value = `已清空「${fieldCnLabel(field) || field}」，提交时按系统默认值处理`
    changed()
    return
  }
  const value = Number(raw)
  if (!Number.isInteger(value) || value < min || value > max) {
    notice.value = `「${fieldCnLabel(field) || field}」只能填 ${min} 到 ${max} 的整数（已还原原值）`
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
  notice.value = `已清空「${fieldCnLabel(field) || field}」`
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
    notice.value = '分组名单不能为空；想改回自动编排，请把分组方式选成「自动编排」'
    event.target.value = groupsText.value
    return
  }
  const parsed = []
  for (const line of lines) {
    const members = line.split(/[,，、\s]+/).filter(Boolean)
    const group = []
    for (const token of members) {
      const value = Number(token)
      if (!Number.isInteger(value) || value < 1) {
        notice.value = `「${line}」这一行的 ${token} 不是有效编号（要填 1 ~ ${participantsCount.value || '末位'} 的整数），本次修改已取消`
        event.target.value = groupsText.value
        return
      }
      group.push(value - 1) // 表格编号 1 基 → 草稿存 0 基下标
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
  notice.value = `已按赛程整理好每一轮的比分（共 ${next.length} 条${added ? `，新增 ${added} 条` : ''}${dropped > 0 ? `，删除 ${dropped} 条赛程里没有的` : ''}）`
  changed()
}
function disableRoundRules() {
  if (!props.rm) return
  clearRoundRules(props.rm)
  notice.value = '已停用：所有轮次统一使用上面的比分'
  changed()
}
function removeRoundRule(index) {
  const list = props.rm?.roundRules
  if (!Array.isArray(list) || index < 0 || index >= list.length) return
  list.splice(index, 1)
  notice.value = '已删除这一轮（可用「补齐缺的轮次」恢复）'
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
    notice.value = `「${criterionLabel(value)}」已经在列表里，不能重复`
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
  notice.value = '排名规则已清空，将按项目默认顺序执行'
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
    notice.value = '没有需要补的默认值：已识别的项保持不变（赛制类型没选定时只补比分）'
    return
  }
  const parts = []
  if (filled.length) parts.push(`已填入 ${filled.length} 项默认值：${filled.join('、')}`)
  if (skipped.length) parts.push(`${skipped.length} 项因为找不到原文没有自动填，请手工填写：${skipped.join('、')}`)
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
