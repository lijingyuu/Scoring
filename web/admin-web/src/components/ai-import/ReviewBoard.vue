<template>
  <div class="review-board">
    <div class="review-top">
      <RouterLink class="back" to="/ai-import">← 返回我的草稿</RouterLink>
      <p class="eyebrow">AI 一键建赛 · 复核草稿</p>
    </div>
    <section v-if="!editable" class="panel end-state">
      <p class="eyebrow">AI 一键建赛</p>
      <h1>{{ createdId ? '赛事已创建' : '这份草稿暂不可编辑' }}</h1>
      <p>
        {{ name || '赛事草稿' }} ·
        {{ detail.status === 'EXPIRED' ? '草稿已过期，请重新上传文件。' : '可以返回我的草稿查看其他任务。' }}
      </p>
      <RouterLink v-if="createdId" class="primary-action" :to="`/tournaments/${createdId}/schedule`">
        打开赛事
      </RouterLink>
    </section>
    <template v-else>
      <header class="review-hero">
        <div>
          <h1>{{ name || '未命名赛事' }}</h1>
          <p class="lead">请对照原名单核对人数、归属和赛制。确认创建后才会生成赛事。</p>
        </div>
        <a href="#review-roster" class="mobile-roster-link text-action">跳到参赛名单 ↓</a>
        <div class="metrics" aria-label="本次创建范围">
          <span>{{ sportLabel }} · {{ formLabel }}</span>
          <strong>{{ counts }}</strong>
          <small>当前草稿中的数量，含人工补录</small>
        </div>
      </header>
      <fieldset class="editor" :disabled="submitting">
        <section class="panel event-panel" id="review-event" tabindex="-1" ref="eventDetails">
          <div class="section-line">
            <h2>赛事信息</h2>
          </div>
          <div class="event-form">
            <label class="event-field event-field-name">
              <span>名称</span>
              <input
                maxlength="64"
                data-review-path="tournament.name"
                :value="name"
                @input="write('tournament.name', $event.target.value || null)"
              />
            </label>
            <label class="event-field">
              <span>地点</span>
              <input
                data-review-path="tournament.location"
                :value="location"
                @input="write('tournament.location', $event.target.value || null)"
              />
            </label>
            <div class="event-field">
              <span>项目</span>
              <strong>{{ sport == null ? '待确认' : sportLabel }}</strong>
            </div>
            <div class="event-field">
              <span>形式</span>
              <strong>{{ form == null ? '待确认' : formLabel }}</strong>
            </div>
            <div class="event-field">
              <span>赛制</span>
              <strong>{{ eventFacts.type }}</strong>
            </div>
            <div class="event-field event-field-wide">
              <span>比分</span>
              <strong>{{ eventFacts.score }}</strong>
            </div>
            <div class="event-field event-field-wide">
              <span>安排</span>
              <strong>{{ eventFacts.plan }}</strong>
            </div>
            <div class="event-field event-field-wide">
              <span>安排</span>
              <strong>{{ eventFacts.plan }}</strong>
            </div>
            <label v-if="form === 1" class="event-field event-field-wide">
              <span>排名规则</span>
              <select
                class="is-wide"
                data-review-path="settings.rankingTemplate"
                v-model="settings.rankingTemplate"
              >
                <option v-for="opt in rankingTemplateChoices" :key="opt.value" :value="opt.value">
                  {{ opt.label }}
                </option>
              </select>
              <em class="event-hint">解析出排名顺序时默认用它；没有解析结果时按项目默认</em>
            </label>
            <label v-if="isBadmintonTeam" class="event-field event-field-wide">
              <span>团体对阵形式</span>
              <select
                data-review-path="settings.teamMatchTemplate"
                v-model.number="settings.teamMatchTemplate"
                @change="onTemplateChange"
              >
                <option :value="1">苏迪曼杯（默认）</option>
                <option :value="2">接力追分（暂不支持自动建赛）</option>
                <option :value="3">自定义（自选 3/5/7 项）</option>
              </select>
              <em v-if="settings.teamMatchTemplate === 2" class="event-hint is-warn">
                接力追分这种赛制暂时不能自动建赛，请改选其他形式或走人工建赛
              </em>
              <em v-else class="event-hint">排球和个人赛不需要这一项</em>
            </label>
          </div>
          <div v-if="isBadmintonTeam && settings.teamMatchTemplate === 3" class="event-custom">
            <div class="event-custom-head">
              <span>自定义对阵项目</span>
              <label class="event-custom-count">
                项数
                <select :value="customItemCount" @change="onCustomCountChange">
                  <option v-for="n in CUSTOM_COUNTS" :key="n" :value="n">{{ n }} 项</option>
                </select>
              </label>
            </div>
            <div class="event-custom-rows">
              <label v-for="(item, i) in settings.customItems" :key="i">
                <span>第 {{ i + 1 }} 项</span>
                <select :data-review-path="`settings.customItems[${i}]`" v-model="item.itemType">
                  <option v-for="t in CUSTOM_ITEM_TYPES" :key="t.value" :value="t.value">{{ t.label }}</option>
                </select>
              </label>
            </div>
            <em class="event-hint">各项比赛按上面的顺序进行；项数与类型提交时系统会再核对</em>
          </div>
          <p v-if="!teamMode && scopes.length > 1" class="event-note">
            比分与安排按当前「{{ scopes[active]?.label }}」展示，切换组别后查看其他组。
          </p>
          <p v-if="ruleNeedsAttention" class="event-note is-warn">
            赛制还有需要核对的地方，可在下方「{{ teamMode ? '整场赛事规则' : '组别规则' }}」里修改。
          </p>
          <div class="event-actions">
            <button type="button" class="text-action" @click="openRuleDetails">
              修改赛制与编排 ↓
            </button>
            <button
              v-if="hasEventEvidence"
              type="button"
              class="text-action"
              @click="openEvidence('赛事信息', eventEvidence, $event)"
            >
              查看识别出处
            </button>
            <span class="hint">
              识别不对？<RouterLink to="/ai-import">重新上传</RouterLink> 或
              <RouterLink to="/create">改用普通建赛</RouterLink>
            </span>
          </div>
          <p v-if="sport == null || form == null" class="hint">
            项目或形式未识别时无法在本页补选，请重新上传文件或使用普通建赛。
          </p>
          <ReviewChecks :items="eventChecks" @choose="choose" />
        </section>
        <details ref="settingsDetails" id="review-settings" class="panel fold" tabindex="-1">
          <summary>
            <span>操作密码设置</span>
            <small>裁判密码与赛务编排密码，选填</small>
          </summary>
          <SubmitSettings :settings="settings" />
        </details>
        <section class="panel rule-panel" id="review-rule" tabindex="-1" ref="rulePanel">
          <div class="section-line">
            <h2>{{ teamMode ? '整场赛事规则' : '组别规则' }}</h2>
            <span v-if="ruleNeedsAttention" class="rule-flag">还需核对</span>
            <span v-else-if="!teamMode" class="muted">{{ scopes[active]?.label }}</span>
          </div>
          <p v-if="!rule" class="hint">
            当前草稿没有识别出可用赛制。可重新上传含赛制的规程，或
            <RouterLink to="/create">使用普通建赛</RouterLink>
            。
          </p>
          <template v-else>
            <div class="event-form rule-grid">
              <div v-for="fact in ruleFacts" :key="fact.label" class="event-field">
                <span>{{ fact.label }}</span>
                <strong>{{ fact.value }}</strong>
              </div>
            </div>
            <ul v-if="ruleSegments.length" class="rule-lines">
              <li v-for="seg in ruleSegments" :key="seg.key">
                <b>{{ seg.label }}</b>
                <span>{{ seg.text }}</span>
              </li>
            </ul>
            <div v-for="failure in visibleFailures" :key="failure.id" class="failure-note">
              <b>原赛制需核对</b>
              <p v-if="failure.rawRuleText">原文：{{ failure.rawRuleText }}</p>
              <p v-if="failure.nearestSuggestion">可参考：{{ failure.nearestSuggestion }}</p>
            </div>
            <details ref="ruleDetails" class="rule-editor">
              <summary>需要调整？展开完整规则设置</summary>
              <RuleCard
                :key="rulePath"
                :heading="teamMode ? '团体赛规则' : '本组规则'"
                :rm="rule"
                :draft="draft"
                :rm-path="rulePath"
                :sport="sport ?? 0"
                :participant-type="form"
                :participants="teamMode ? scopes.length : entries.length"
                :draw-mode-path="rulePrefix + 'drawMode'"
                :groups-path="rulePrefix + 'groups'"
                :low-entries="[]"
                :issues="review.ruleIssues[rulePath] || []"
                :excluded="!!current?.excluded"
                :can-exclude="form === 0"
                :near-accepted="accepted.has(rulePath)"
                @confirm-near="acceptRule"
                @exclude="excludeGroup(true)"
                @unexclude="excludeGroup(false)"
                @confirm-low="confirmPath"
              />
              <ReviewChecks :items="ruleChecks" @choose="choose" />
              <RouterLink
                v-if="visibleFailures.length && rule?.status !== 'UNMAPPABLE'"
                class="text-action"
                to="/create"
              >
                使用普通建赛 →
              </RouterLink>
            </details>
          </template>
        </section>
        <div class="work-layout">
          <aside class="panel directory" id="review-directory" tabindex="-1">
            <div class="section-line">
              <h2>{{ teamMode ? '队伍目录' : '组别目录' }}</h2>
              <span class="number">{{ scopes.length }}</span>
            </div>
            <label v-if="scopes.length" class="mobile-select">
              <span>切换{{ scopeWord }}</span>
              <select :value="active" @change="onScopeSelect">
                <option v-for="(s, i) in scopes" :key="i" :value="i">
                  {{ teamMode ? `${i + 1}. ` : '' }}{{ s.label }} · {{ s.count }} {{ unit }}
                </option>
              </select>
            </label>
            <div class="directory-list">
              <button
                v-for="(s, i) in scopes"
                :key="i"
                type="button"
                :class="{ selected: active === i }"
                :aria-current="active === i ? 'true' : undefined"
                @click="selectScope(i)"
              >
                <span class="dir-name" :title="s.label">{{ teamMode ? `${i + 1}. ` : '' }}{{ s.label }}</span>
                <span class="dir-meta">{{ s.excluded ? '不导入' : `${s.count} ${unit}` }}</span>
              </button>
            </div>
            <details v-if="form === 0 && scopes.length > 1" class="bulk">
              <summary>批量设置规则</summary>
              <p>仅填入参与导入组别的空项，不覆盖已有设置。</p>
              <button type="button" class="secondary-action" @click="fillEmptyRules">为各组填入默认值</button>
            </details>
            <details v-if="bulkTargets.length" class="bulk">
              <summary>批量设置队长</summary>
              <p>有 {{ bulkTargets.length }} 支队伍未指定队长。仅当名单首位确为队长时使用。</p>
              <button type="button" class="secondary-action" @click="assignMissingCaptains">
                将这些队伍的首位队员设为队长
              </button>
            </details>
            <form v-if="teamMode && addingTeam" class="add-team" @submit.prevent="addTeam">
              <label>
                <span>新队伍名称</span>
                <input ref="teamInput" v-model.trim="newTeam" maxlength="64" required />
              </label>
              <div>
                <button class="text-action">添加</button>
                <button type="button" class="text-action" @click="cancelAddTeam">取消</button>
              </div>
            </form>
            <button v-else-if="teamMode" type="button" class="secondary-action" @click="startAddTeam">
              ＋ 添加队伍
            </button>
          </aside>
          <section class="work-area" id="review-roster" tabindex="-1">
            <section v-if="!current" class="panel empty">
              <h2>还没有可核对的{{ scopeWord }}</h2>
              <p>
                {{
                  teamMode
                    ? '可先添加一支队伍，再粘贴队员名单。'
                    : '可返回上传含组别和名单的文件，或使用普通建赛。'
                }}
              </p>
              <RouterLink to="/create" class="text-action">打开普通建赛 →</RouterLink>
            </section>
            <template v-if="current">
              <div v-if="teamMode" class="panel team-info">
                <label>
                  <span>队伍名称</span>
                  <input
                    maxlength="64"
                    :data-review-path="base + '.name'"
                    :value="wrappedValue(current.name)"
                    @input="write(`${base}.name`, $event.target.value || null)"
                  />
                </label>
                <label>
                  <span>种子号 · 选填</span>
                  <input
                    type="number"
                    min="1"
                    :data-review-path="base + '.seed'"
                    :value="wrappedValue(current.seed)"
                    @change="
                      write(`${base}.seed`, $event.target.value === '' ? null : $event.target.valueAsNumber)
                    "
                  />
                </label>
                <button
                  v-if="teamEvidence.length"
                  type="button"
                  class="text-action"
                  @click="openEvidence('队伍与名单', teamEvidence, $event)"
                >
                  查看出处
                </button>
                <button type="button" class="text-action" @click="requestRemoveTeam">移除队伍</button>
              </div>
              <ReviewChecks :items="scopeChecks" @choose="choose" />
              <section v-if="current.excluded" class="panel empty">
                <h2>该组不参与本次建赛</h2>
                <button class="text-action" type="button" @click="current.excluded = false">
                  恢复导入该组
                </button>
              </section>
              <details v-else class="panel fold roster-panel" open>
                <summary>
                  <span>队员名单</span>
                  <small>{{ scopes[active]?.label || '参赛名单' }} · {{ entries.length }} {{ unit }}</small>
                </summary>
                <RosterWorkbench
                  :key="base"
                  :entries="entries"
                  :team-mode="teamMode"
                  :doubles="doubles"
                  :sport="sport"
                  :title="scopes[active]?.label || '参赛名单'"
                  :editable="!submitting"
                  :destinations="destinations"
                  @editing="rosterEditing = $event"
                  @change="onRosterChange"
                >
                  <template #review="{ entry }">
                    <ReviewChecks :items="entry.checks" @choose="choose" />
                  </template>
                </RosterWorkbench>
              </details>
            </template>
          </section>
        </div>
        <section
          v-if="issues.length || notices.length"
          class="attention panel"
          id="review-tasks"
          tabindex="-1"
        >
          <div class="section-line">
            <div>
              <p class="eyebrow">核对提示</p>
              <h2>{{ issues.length ? `${issues.length} 项需要处理` : '请对照原文件复核' }}</h2>
            </div>
            <button
              v-if="issues.length"
              type="button"
              class="text-action"
              @click="showIssues = !showIssues"
              :aria-expanded="showIssues"
            >
              {{ showIssues ? '收起清单' : '查看清单' }}
            </button>
          </div>
          <ol v-if="showIssues && issues.length" class="issues">
            <li v-for="(issue, i) in issues" :key="i">
              <button type="button" @click="locate(issue)">
                <span>
                  <b>{{ issue.label || '创建条件' }}</b>
                  · {{ issue.message }}
                </span>
                <span>定位 →</span>
              </button>
            </li>
          </ol>
          <details v-if="notices.length">
            <summary>识别提醒（{{ notices.length }}）</summary>
            <ul>
              <li v-for="notice in notices" :key="notice">{{ notice }}</li>
            </ul>
          </details>
        </section>
      </fieldset>
      <p v-if="submitError" role="alert" class="error-text">{{ submitError }}</p>
      <footer class="review-actions">
        <div>
          <strong>{{ issues.length ? `还有 ${issues.length} 项需要处理` : '可以创建比赛' }}</strong>
          <span role="status">{{ saveText }}</span>
        </div>
        <button v-if="saveState === 'error'" class="secondary-action" type="button" @click="saver.flush">
          重试保存
        </button>
        <button type="button" class="primary-action" :disabled="submitting" @click="primaryAction">
          {{ submitting ? '正在创建…' : issues.length ? '处理下一项 →' : '创建比赛' }}
        </button>
      </footer>
      <dialog
        ref="evidenceDialog"
        class="source-dialog"
        aria-labelledby="source-heading"
        @close="restoreFocus"
      >
        <div class="section-line">
          <h2 id="source-heading">{{ sourceTitle }} · 出处</h2>
          <button autofocus type="button" class="secondary-action" @click="evidenceDialog.close()">
            关闭
          </button>
        </div>
        <EvidenceDrawer :items="sourceItems" />
      </dialog>
      <dialog ref="removeDialog" class="source-dialog" aria-labelledby="remove-heading" @close="restoreFocus">
        <h2 id="remove-heading">从草稿移除「{{ scopes[active]?.label }}」？</h2>
        <p>该队及其 {{ rawRows.length }} 名队员将不参与本次建赛。</p>
        <div class="dialog-actions">
          <button autofocus type="button" class="secondary-action" @click="removeDialog.close()">
            保留队伍
          </button>
          <button type="button" class="primary-action" @click="removeTeam">确认移除</button>
        </div>
      </dialog>
      <dialog
        ref="submitDialog"
        class="source-dialog"
        aria-labelledby="confirm-heading"
        @close="restoreFocus"
      >
        <p class="eyebrow">最后一步</p>
        <h2 id="confirm-heading">确认创建「{{ name }}」？</h2>
        <p>{{ counts }}。请确认已与实际参赛名单核对。</p>
        <p v-if="excludedCount">本次不导入 {{ excludedCount }} 个已排除组别。</p>
        <div class="dialog-actions">
          <button autofocus class="secondary-action" type="button" @click="submitDialog.close()">
            返回核对
          </button>
          <button class="primary-action" type="button" @click="submit">确认创建</button>
        </div>
      </dialog>
    </template>
    <div role="status" v-if="feedback" class="schedule-floating-toast">{{ feedback }}</div>
  </div>
</template>
<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { RouterLink, onBeforeRouteLeave, onBeforeRouteUpdate, useRouter } from 'vue-router'
import RuleCard from './RuleCard.vue'
import ReviewChecks from './ReviewChecks.vue'
import RosterWorkbench from './RosterWorkbench.vue'
import SubmitSettings from './SubmitSettings.vue'
import EvidenceDrawer from './EvidenceDrawer.vue'
import { saveImportDraft, submitImportDraftEnvelope } from '../../services/api'
import { getCriterionLabel } from '../../utils/rankingOptions'
import {
  acceptNearMatch,
  computeReview,
  confirmLow,
  CUSTOM_ITEM_TYPES,
  divisionDisplayName,
  fillRuleDefaults,
  getWrapper,
  locateLabel,
  passwordBlockings,
  resolveDisagreementByPath,
  ruleFallbackPriorities,
  wrappedValue,
} from '../../utils/aiImportDraft'
import {
  appendRow,
  createDraftSaver,
  editRow,
  relocateRow,
  rosterLabels,
  scopeAt,
  safeReviewNotice,
  writeManual,
} from '../../utils/aiImportReview'

const props = defineProps({ draftId: [String, Number], detail: { type: Object, required: true } })
const router = useRouter()
const copy = (data) => JSON.parse(JSON.stringify(data))
const draft = reactive(copy(props.detail.draft || {}))
const manual = reactive(copy(props.detail.manualFields || {}))
const createdId = ref(props.detail.submittedTournamentId)
const editable = computed(() => props.detail.status === 'EDITING' && !createdId.value)
const settings = reactive({
  refereePassword: '',
  adminRefereePassword: '',
  teamMatchTemplate: 1,
  customItems: [],
  rankingTemplate: '',
})
const sport = computed(() => wrappedValue(draft.sportType)),
  form = computed(() => wrappedValue(draft.participantType))
const teamMode = computed(() => form.value === 1),
  scopeWord = computed(() => (teamMode.value ? '队伍' : '组别')),
  unit = computed(() => (teamMode.value ? '人' : '方'))
const sportLabel = computed(() => ['羽毛球', '排球'][sport.value] || '项目待确认'),
  formLabel = computed(() => ['个人赛', '团体赛'][form.value] || '参赛形式待确认')
const isBadmintonTeam = computed(() => sport.value === 0 && form.value === 1)
// 团体对阵形式（原 SubmitSettings 进阶项）：模板为「自定义」时按 3/5/7 项重建
const CUSTOM_COUNTS = [3, 5, 7]
const customItemCount = computed(() => {
  const size = Array.isArray(settings.customItems) ? settings.customItems.length : 0
  return CUSTOM_COUNTS.includes(size) ? size : 3
})
function resizeCustomItems(count) {
  const items = Array.isArray(settings.customItems) ? settings.customItems : []
  const next = []
  for (let i = 0; i < count; i += 1) {
    next.push({ displayOrder: i + 1, itemType: items[i]?.itemType || 'MS' })
  }
  settings.customItems = next
}
function onTemplateChange() {
  if (settings.teamMatchTemplate === 3) resizeCustomItems(3)
}
function onCustomCountChange(event) {
  resizeCustomItems(Number(event.target.value))
}
const name = computed(() => wrappedValue(draft.tournament?.name)),
  location = computed(() => wrappedValue(draft.tournament?.location))
const active = ref(0),
  accepted = reactive(new Set()),
  addingTeam = ref(false),
  newTeam = ref(''),
  teamInput = ref(null)
const scopeList = computed(
  () => (teamMode.value ? draft.teams : form.value === 0 ? draft.divisions : []) || [],
)
const scopes = computed(() =>
  scopeList.value.map((s, i) => ({
    label: teamMode.value ? wrappedValue(s?.name) || `队伍 ${i + 1}` : divisionDisplayName(draft, i),
    count: (teamMode.value ? s?.members : s?.players)?.length || 0,
    excluded: s?.excluded,
    issues: scopeIssueCounts.value.get(i) || 0,
  })),
)
const current = computed(() => scopeList.value[active.value]),
  base = computed(() => `${teamMode.value ? 'teams' : 'divisions'}[${active.value}]`)
const listPath = computed(() => base.value + (teamMode.value ? '.members' : '.players'))
const rawRows = computed(() => getWrapper(draft, listPath.value) || [])
const doubles = computed(() => !teamMode.value && wrappedValue(current.value?.playerCount) === 2)
const destinations = computed(() =>
  scopes.value.flatMap((s, i) =>
    i !== active.value &&
    !s.excluded &&
    (teamMode.value ||
      wrappedValue(scopeList.value[i]?.playerCount) === wrappedValue(current.value?.playerCount))
      ? [{ id: String(i), label: s.label }]
      : [],
  ),
)
const excludedCount = computed(() => scopes.value.filter((s) => s.excluded).length)
const counts = computed(() => {
  const kept = scopes.value.filter((s) => !s.excluded)
  return `${kept.length} ${teamMode.value ? '支队伍' : '个组别'} · ${kept.reduce((n, s) => n + s.count, 0)} ${teamMode.value ? '名队员' : '个参赛方'}`
})
const rulePrefix = computed(() => (teamMode.value ? '' : base.value + '.')),
  rulePath = computed(() => rulePrefix.value + 'ruleMapping'),
  rule = computed(() => getWrapper(draft, rulePath.value))
const review = computed(() => computeReview(draft, settings)),
  serverIssues = ref([]),
  submitError = ref(''),
  submitting = ref(false),
  rosterEditing = ref(false)
const feedback = ref('')
let feedbackTimer
function tell(text) {
  feedback.value = text
  clearTimeout(feedbackTimer)
  feedbackTimer = setTimeout(() => (feedback.value = ''), 4500)
}
const issues = computed(() => {
  const result = [...review.value.blockings, ...passwordBlockings(settings)]
  for (const failure of props.detail.mappingFailures || []) {
    if (failure.resolution !== 'PENDING') continue
    const i = (draft.divisions || []).findIndex(
      (d) => wrappedValue(d?.name)?.trim() === failure.divisionName?.trim(),
    )
    if (i !== -1 && draft.divisions[i].excluded) continue
    const path = i === -1 ? 'ruleMapping' : `divisions[${i}].ruleMapping`
    if (
      !result.some((item) => item.path?.startsWith(path) && getWrapper(draft, path)?.status === 'UNMAPPABLE')
    )
      result.push({
        label: failure.divisionName || '赛事规则',
        path,
        message: i < 0 ? '现有赛制无法导入，请使用普通建赛。' : '核对该组规则，或选择本次不导入。',
      })
  }
  return result.concat(serverIssues.value)
})
const scopeIssueCounts = computed(() => {
  const counts = new Map()
  for (const issue of issues.value) {
    const { scope } = scopeAt(issue.path)
    if (scope != null) counts.set(scope, (counts.get(scope) || 0) + 1)
  }
  return counts
})
const ruleNeedsAttention = computed(
  () =>
    !!(rule.value && rule.value.status !== 'OK') ||
    issues.value.some((i) => i.path?.startsWith(rulePath.value)),
)
const visibleFailures = computed(() =>
  (props.detail.mappingFailures || []).filter(
    (f) =>
      f.resolution === 'PENDING' &&
      (teamMode.value ||
        !f.divisionName ||
        wrappedValue(current.value?.name)?.trim() === f.divisionName.trim()),
  ),
)
// 赛事信息摘要：把赛制/编排拆成办赛人看得懂的几行，供顶部概览直接展示。
// 结构字段（groups / drawMode）与 RuleCard 同口径双读：规范位置优先，ruleMapping 内兜底。
const RULE_TYPE_TEXT = { 0: '纯淘汰', 1: '小组 + 淘汰', 2: '循环赛' }
const DRAW_MODE_TEXT = { auto: '自动编排', manual: '手写签表', 'manual-groups': '手写分组' }
function structuralValue(field) {
  const canonical = teamMode.value ? field : `${base.value}.${field}`
  const direct = wrappedValue(getWrapper(draft, canonical))
  if (direct != null) return direct
  return wrappedValue(getWrapper(draft, `${rulePath.value}.${field}`))
}
const eventFacts = computed(() => {
  const rm = rule.value
  if (!rm) return { type: '待核对', score: '待核对', plan: '待核对', rank: '待核对' }
  const type = wrappedValue(rm.tournamentType)
  const typeNum = type == null ? null : Number(type)
  const r = rm.rule || {}
  const score = []
  if (r.bestOf != null) score.push(r.gamesToWin != null ? `${r.bestOf} 局 ${r.gamesToWin} 胜` : `${r.bestOf} 局制`)
  else if (r.gamesToWin != null) score.push(`赢 ${r.gamesToWin} 局`)
  if (r.pointsToWin != null) score.push(`${r.pointsToWin} 分制`)
  if (r.decidingPointsToWin != null) score.push(`决胜局 ${r.decidingPointsToWin} 分`)
  if (r.enableDeuce === true) score.push('平分需净胜 2 分')
  else if (r.enableDeuce === false) score.push('平分即结束')
  if (r.capPoint != null) score.push(`封顶 ${r.capPoint} 分`)
  if (r.forceFullGames === true) score.push('打满每局')
  if (Array.isArray(rm.roundRules) && rm.roundRules.length)
    score.push(`${rm.roundRules.length} 个轮次单独设比分`)

  const plan = []
  if (typeNum === 1) {
    const groups = structuralValue('groups')
    if (Array.isArray(groups) && groups.length) plan.push(`${groups.length} 组`)
    const qualifiers = wrappedValue(rm.qualifiersPerGroup)
    if (qualifiers != null) plan.push(`每组前 ${qualifiers} 名出线`)
    const slots = wrappedValue(rm.knockoutSlots)
    if (slots != null) plan.push(`淘汰赛 ${slots} 个签位`)
  } else if (typeNum === 0) {
    const rounds = wrappedValue(rm.knockoutRounds)
    if (rounds != null) plan.push(`淘汰赛 ${rounds} 轮`)
  } else if (typeNum === 2) {
    plan.push(wrappedValue(rm.roundRobinRounds) === 2 ? '双循环' : '单循环')
  }
  const third = wrappedValue(rm.thirdPlaceEnabled)
  if (third === true) plan.push('设季军赛')
  else if (third === false && typeNum !== 2) plan.push('不设季军赛')
  const drawMode = DRAW_MODE_TEXT[structuralValue('drawMode')]
  if (drawMode) plan.push(drawMode)

  return {
    type: typeNum == null ? '待核对' : RULE_TYPE_TEXT[typeNum] || '待核对',
    score: score.join(' · ') || '未识别',
    plan: plan.join(' · ') || '未识别',
  }
})

// —— 赛事规则摘要：结构字段铺成表单；有分轮规则时按赛段一行一条 ——
const CN_NUM = { 1: '一', 2: '二', 3: '三', 4: '四', 5: '五', 6: '六', 7: '七', 8: '八', 9: '九' }
function cnNumber(value) {
  return CN_NUM[Number(value)] || String(value)
}
/** 一条比分规则压成一句话：21分 三局两胜 决胜局15分 追分到30分封顶 */
function ruleScoreText(r) {
  if (!r) return ''
  const parts = []
  if (r.pointsToWin != null) parts.push(`${r.pointsToWin}分`)
  if (r.bestOf != null) {
    parts.push(
      r.gamesToWin != null ? `${cnNumber(r.bestOf)}局${cnNumber(r.gamesToWin)}胜` : `${r.bestOf}局制`,
    )
  } else if (r.gamesToWin != null) {
    parts.push(`${cnNumber(r.gamesToWin)}胜`)
  }
  if (r.decidingPointsToWin != null) parts.push(`决胜局${r.decidingPointsToWin}分`)
  if (r.enableDeuce === true) parts.push(r.capPoint != null ? `追分到${r.capPoint}分封顶` : '平分需净胜2分')
  else if (r.enableDeuce === false) parts.push('平分即结束')
  if (r.forceFullGames === true) parts.push('打满每局')
  return parts.join(' ')
}
/** 无分段规则时，把比分字段拆成独立小格 */
function scoreFacts(r) {
  if (!r) return []
  const facts = []
  if (r.bestOf != null) facts.push({ label: '每场局数', value: `${cnNumber(r.bestOf)} 局` })
  if (r.gamesToWin != null) facts.push({ label: '获胜局数', value: `赢 ${cnNumber(r.gamesToWin)} 局` })
  if (r.pointsToWin != null) facts.push({ label: '每局分数', value: `${r.pointsToWin} 分` })
  if (r.decidingPointsToWin != null) facts.push({ label: '决胜局', value: `${r.decidingPointsToWin} 分` })
  if (r.enableDeuce != null) facts.push({ label: '平分', value: r.enableDeuce ? '需净胜 2 分' : '即结束' })
  if (r.capPoint != null) facts.push({ label: '封顶分', value: `${r.capPoint} 分` })
  if (r.forceFullGames === true) facts.push({ label: '赛制要求', value: '打满每局' })
  return facts
}
const ruleSegments = computed(() => {
  const list = Array.isArray(rule.value?.roundRules) ? rule.value.roundRules : []
  return list.map((entry, i) => ({
    key: `${entry.stageType}:${entry.roundNum}:${i}`,
    label: Number(entry.stageType) === 0 ? '小组赛' : `淘汰赛第 ${entry.roundNum} 轮`,
    text: ruleScoreText(entry.rule) || '未识别',
  }))
})
const ruleFacts = computed(() => {
  const rm = rule.value
  if (!rm) return []
  const type = wrappedValue(rm.tournamentType)
  const typeNum = type == null ? null : Number(type)
  const facts = [{ label: '赛制', value: typeNum == null ? '待核对' : RULE_TYPE_TEXT[typeNum] || '待核对' }]
  if (typeNum === 1) {
    const slots = wrappedValue(rm.knockoutSlots)
    if (slots != null) facts.push({ label: '淘汰签位', value: `${slots} 个` })
    const qualifiers = wrappedValue(rm.qualifiersPerGroup)
    if (qualifiers != null) facts.push({ label: '每组出线', value: `前 ${qualifiers} 名` })
    const groups = structuralValue('groups')
    if (Array.isArray(groups) && groups.length) facts.push({ label: '分组', value: `${groups.length} 组` })
  } else if (typeNum === 0) {
    const rounds = wrappedValue(rm.knockoutRounds)
    if (rounds != null) facts.push({ label: '淘汰轮数', value: `${rounds} 轮` })
  } else if (typeNum === 2) {
    facts.push({ label: '循环方式', value: wrappedValue(rm.roundRobinRounds) === 2 ? '双循环' : '单循环' })
  }
  const drawMode = DRAW_MODE_TEXT[structuralValue('drawMode')]
  if (drawMode) facts.push({ label: '编排', value: drawMode })
  const third = wrappedValue(rm.thirdPlaceEnabled)
  if (third === true) facts.push({ label: '季军赛', value: '设' })
  else if (third === false && typeNum !== 2) facts.push({ label: '季军赛', value: '不设' })
  if (!ruleSegments.value.length) facts.push(...scoreFacts(rm.rule || {}))
  return facts.filter((fact) => fact.value)
})
// 排名规则选项：有解析结果时以「解析结果」为默认，其余模板带中文顺序说明
const parsedRankingLabels = computed(() => {
  const list = wrappedValue(rule.value?.rankingPriorities)
  return Array.isArray(list) && list.length ? list.map((item) => getCriterionLabel(item)) : []
})
const defaultRankingLabels = computed(() =>
  ruleFallbackPriorities(sport.value, form.value).map((item) => getCriterionLabel(item)),
)
const rankingTemplateChoices = computed(() => {
  const options = [
    {
      value: '',
      label: parsedRankingLabels.value.length
        ? `解析结果：${parsedRankingLabels.value.join(' → ')}`
        : `按项目默认：${defaultRankingLabels.value.join(' → ')}`,
    },
  ]
  if (sport.value === 1) {
    options.push({ value: 'VOLLEYBALL_COMMON_1', label: '排球通用：胜场数 → 胜局数 → 得失分比' })
  } else {
    options.push({ value: 'BADMINTON_COMMON_1', label: '羽毛球通用：胜场数 → 净胜局 → 得失分比' })
    if (form.value === 1) {
      options.push({
        value: 'BADMINTON_TEAM_COMMON_1',
        label: '羽毛球团体：胜场数 → 胜负关系 → 净胜大分 → 净胜局 → 净胜小分',
      })
    }
    if (settings.teamMatchTemplate === 2) {
      options.push({
        value: 'BADMINTON_RELAY_COMMON_1',
        label: '羽毛球接力：胜场数 → 两队直胜 → 小分得失比',
      })
    }
  }
  // 历史值不在当前清单里时补一项，避免下拉空白
  if (settings.rankingTemplate && !options.some((opt) => opt.value === settings.rankingTemplate)) {
    options.push({ value: settings.rankingTemplate, label: `${settings.rankingTemplate}（当前值）` })
  }
  return options
})

const notices = computed(() => [
  ...new Set([
    ...(draft.extractionFailures || []).map(safeReviewNotice),
    ...review.value.warnings.map(safeReviewNotice),
  ]),
])

const checks = computed(() => {
  const map = new Map(review.value.lows.map((e) => [e.path, { ...e }]))
  for (const dis of review.value.unresolved)
    map.set(dis.path, {
      ...map.get(dis.path),
      path: dis.path,
      dis,
      label: review.value.labelByPath.get(dis.path) || '识别结果待核对',
    })
  for (const [path, e] of map) {
    const raw = getWrapper(draft, path),
      val = raw && typeof raw === 'object' && 'value' in raw ? raw.value : raw
    const label = { sportType: '运动项目', participantType: '参赛形式' }[path]
    e.display =
      path === 'sportType'
        ? sportLabel.value
        : path === 'participantType'
          ? formLabel.value
          : typeof val === 'boolean'
            ? val
              ? '是'
              : '否'
            : Array.isArray(val)
              ? val.join(' / ')
              : val && typeof val === 'object'
                ? '已显示的规则'
                : (val ?? '未填')
    if (label) e.label = label
    e.canChoose = !!e.dis && /\.(?:name|location|seed|jerseyNumber)$/.test(path)
  }
  return [...map.values()]
})
const eventChecks = computed(() =>
  checks.value.filter((c) => /^(?:tournament\.|sportType$|participantType$)/.test(c.path)),
)
const ruleChecks = computed(() =>
  checks.value.filter(
    (c) =>
      c.path.startsWith(rulePath.value + '.') ||
      [rulePrefix.value + 'groups', rulePrefix.value + 'drawMode'].includes(c.path),
  ),
)
const scopeChecks = computed(() =>
  checks.value.filter(
    (c) =>
      c.path.startsWith(base.value + '.') &&
      !c.path.startsWith(listPath.value + '[') &&
      !ruleChecks.value.includes(c),
  ),
)
const rowIssues = computed(() => {
  const map = new Map()
  for (const issue of issues.value) {
    if (!issue.path?.startsWith(listPath.value + '[')) continue
    const { row } = scopeAt(issue.path)
    if (!map.has(row)) map.set(row, [])
    map.get(row).push(issue.message)
    if (issue.relatedPaths)
      for (const other of issue.relatedPaths) {
        const peer = scopeAt(other).row
        if (peer != null && peer !== row) {
          if (!map.has(peer)) map.set(peer, [])
          map.get(peer).push(issue.message)
        }
      }
  }
  return map
})
const checkByRow = computed(() => {
  const m = new Map()
  for (const c of checks.value) {
    if (!c.path.startsWith(listPath.value + '[')) continue
    const { row } = scopeAt(c.path)
    if (!m.has(row)) m.set(row, [])
    m.get(row).push(c)
  }
  return m
})
function confirmPath(path) {
  confirmLow(draft, path)
  resolveDisagreementByPath(draft, path)
}
function choose(item, choice) {
  if (choice === 'current') {
    confirmPath(item.path)
    return
  }
  const raw = item.dis[choice]
  const numeric = /\.(seed|jerseyNumber)$/.test(item.path)
  if (numeric && raw != null && !Number.isInteger(Number(raw))) {
    tell('这个候选值不是有效整数，请编辑名单并输入正确的值。')
    return
  }
  const value = numeric && raw != null ? Number(raw) : raw
  // 选择另一候选值属于人工裁定：保留旧识别证据，不把旧引文嫁接给新值。
  if (wrappedValue(getWrapper(draft, item.path)) === value) confirmPath(item.path)
  else write(item.path, value)
  item.dis.resolution = choice
}
function write(path, value) {
  if (path.startsWith('tournament.') && !draft.tournament) draft.tournament = {}
  writeManual(draft, manual, path, value)
}
function fillEmptyRules() {
  let filled = 0,
    skipped = 0
  for (const [i, division] of scopeList.value.entries()) {
    if (division.excluded) continue
    const r = fillRuleDefaults(draft, `divisions[${i}].ruleMapping`, sport.value, {
      drawModePath: `divisions[${i}].drawMode`,
    })
    filled += r.filled.length
    skipped += r.skippedNoEvidence.length
  }
  tell(`已填入 ${filled} 项默认值${skipped ? `，另有 ${skipped} 项需核对原文件` : ''}。`)
}
function acceptRule() {
  acceptNearMatch(draft, rulePath.value)
  accepted.add(rulePath.value)
}
function excludeGroup(value) {
  if (current.value && allowSwitch()) current.value.excluded = value
}
const keys = new WeakMap()
let nextKey = 0
function rowId(row) {
  if (!keys.has(row)) keys.set(row, String(++nextKey))
  return keys.get(row)
}
function fieldEvidence(path, obj, labels) {
  return Object.entries(labels).flatMap(([key, label]) => {
    const record = manual[`${path}.${key}`],
      prev = record ? record.original : obj?.[key],
      ev = prev?.evidence || []
    if (!record && !ev.length) return []
    return [
      {
        caption: record ? `${label} · 人工录入${ev.length ? '（以下为修改前的识别出处）' : ''}` : label,
        evidence: ev,
        emptyText: '此项由办赛人补录，没有原文摘录。',
      },
    ]
  })
}
const eventEvidence = computed(() =>
    fieldEvidence('tournament', draft.tournament, { name: '赛事名称', location: '比赛地点' }),
  ),
  hasEventEvidence = computed(() => eventEvidence.value.length > 0)
const entries = computed(() =>
  rawRows.value.map((r, i) => {
    const path = `${listPath.value}[${i}]`
    return {
      id: rowId(r),
      name: wrappedValue(r.name) || '',
      number: wrappedValue(r.jerseyNumber),
      captain: wrappedValue(r.captain),
      libero: wrappedValue(r.libero),
      seed: wrappedValue(r.seed),
      members: r.members,
      issues: rowIssues.value.get(i) || [],
      checks: checkByRow.value.get(i) || [],
      fieldMeta: Object.fromEntries((checkByRow.value.get(i) || []).map((c) => [c.path, { low: true }])),
      manualFields: Object.keys(rosterLabels)
        .filter((k) => manual[`${path}.${k}`])
        .map((k) => (k === 'jerseyNumber' ? 'number' : k)),
      evidence: fieldEvidence(path, r, rosterLabels),
    }
  }),
)
// 一个队伍一个出处按钮：队名/种子与全体队员的出处合并去重后一起展示
const teamEvidence = computed(() => {
  if (!current.value) return []
  const items = [
    ...fieldEvidence(base.value, current.value, { name: '队名', seed: '种子号' }),
    ...entries.value.flatMap((entry) => entry.evidence || []),
  ]
  const seen = new Set()
  const evidence = []
  for (const item of items) {
    for (const ev of item.evidence || []) {
      const key = `${ev.source}|${ev.ref}|${ev.sheet || ''}|${ev.quote || ''}`
      if (seen.has(key)) continue
      seen.add(key)
      evidence.push(ev)
    }
  }
  if (evidence.length) return [{ caption: '队伍与名单', evidence }]
  return items.filter((item) => !item.evidence?.length)
})
function allowSwitch() {
  if (!rosterEditing.value) return true
  tell('请先应用或取消正在编辑的名单。')
  return false
}function onScopeSelect(event) {
  selectScope(Number(event.target.value))
  event.target.value = active.value
}
function cancelAddTeam() {
  addingTeam.value = false
  newTeam.value = ''
}
function selectScope(i) {
  if (active.value !== i && allowSwitch()) active.value = i
}
async function startAddTeam() {
  if (!allowSwitch()) return
  addingTeam.value = true
  await nextTick()
  teamInput.value?.focus()
}
const bulkTargets = computed(() =>
  teamMode.value
    ? scopeList.value.flatMap((t, i) =>
        t.members?.length && !t.members.some((m) => wrappedValue(m?.captain) === true) ? [i] : [],
      )
    : [],
)
function assignMissingCaptains() {
  if (!allowSwitch()) return
  const targets = [...bulkTargets.value]
  for (const i of targets) editRow(draft, manual, `teams[${i}].members`, 0, { captain: true })
  tell(`已为 ${targets.length} 支队伍设置队长。`)
}
function addTeam() {
  if (!allowSwitch() || !newTeam.value) return
  const teams = (draft.teams ||= [])
  teams.push({ members: [] })
  active.value = teams.length - 1
  write(`${base.value}.name`, newTeam.value)
  addingTeam.value = false
  newTeam.value = ''
}
function onRosterChange(change) {
  if (!current.value || submitting.value) return
  const key = teamMode.value ? 'members' : 'players',
    rows = (current.value[key] ||= []),
    i = rows.findIndex((r) => rowId(r) === change.id)
  if (change.type === 'add') {
    for (const values of change.rows || [change.values]) {
      if (!values) continue
      appendRow(draft, manual, listPath.value, values)
    }
  } else if (i >= 0 && change.type === 'edit') editRow(draft, manual, listPath.value, i, change.values)
  else if (i >= 0 && change.type === 'remove') relocateRow(draft, manual, listPath.value, i)
  else if (i >= 0 && change.type === 'move' && destinations.value.some((d) => d.id === change.targetId)) {
    const dest = scopeList.value[Number(change.targetId)]
    dest[key] ||= []
    relocateRow(
      draft,
      manual,
      listPath.value,
      i,
      `${teamMode.value ? 'teams' : 'divisions'}[${change.targetId}].${key}`,
    )
    tell(`已移至${scopes.value[Number(change.targetId)].label}`)
  }
}
const removeDialog = ref(null)
function requestRemoveTeam(ev) {
  if (!allowSwitch()) return
  dialogTrigger = ev.currentTarget
  removeDialog.value.showModal()
}
function removeTeam() {
  removeDialog.value.close()
  relocateRow(draft, manual, 'teams', active.value)
  active.value = Math.max(0, Math.min(active.value, scopeList.value.length - 1))
  tell('已从草稿移除队伍。')
}
const evidenceDialog = ref(null),
  submitDialog = ref(null),
  sourceTitle = ref(''),
  sourceItems = ref([])
let dialogTrigger = null
function openEvidence(title, items, ev) {
  sourceTitle.value = title
  sourceItems.value = items?.length
    ? items.flatMap((item) =>
        !item.evidence?.length
          ? [item]
          : item.evidence.map((e) => {
              const file =
                e.file != null
                  ? draft.meta?.files?.[e.file]?.fileName
                  : draft.meta?.files?.length > 1
                    ? null
                    : draft.meta?.fileName
              return { ...item, caption: file ? `${item.caption} · ${file}` : item.caption, evidence: [e] }
            }),
      )
    : [{ caption: '识别出处', evidence: [], emptyText: '这条记录没有可查看的原文摘录。' }]
  dialogTrigger = ev?.currentTarget || document.activeElement
  evidenceDialog.value.showModal()
}
function restoreFocus() {
  dialogTrigger?.focus?.()
}
const showIssues = ref(false),
  eventDetails = ref(null),
  settingsDetails = ref(null),
  rulePanel = ref(null),
  ruleDetails = ref(null)
watch(
  ruleDetails,
  (el) => {
    if (el) el.open = ruleNeedsAttention.value
  },
  { flush: 'post' },
)
// 切组别或规则状态变化后，仍需要调整的规则保持展开
watch(ruleNeedsAttention, (need) => {
  if (need && ruleDetails.value) ruleDetails.value.open = true
})
async function openRuleDetails() {
  const el = ruleDetails.value
  if (!el) return
  el.open = true
  await nextTick()
  el.scrollIntoView({ block: 'start', behavior: 'smooth' })
  el.focus?.({ preventScroll: true })
}
async function locate(issue) {
  if (!allowSwitch()) return
  const path = issue.path || '',
    { kind, scope, row } = scopeAt(path)
  if (scope != null && ['divisions', 'teams'].includes(kind) && scopeList.value[scope]) active.value = scope
  await nextTick()
  let el
  if (kind === 'settings' && /^settings\.(teamMatchTemplate|customItems)/.test(path)) {
    el = eventDetails.value
  } else if (kind === 'settings') {
    el = settingsDetails.value
  } else if (path.includes('ruleMapping') || /(^|\.)(drawMode|groups)/.test(path)) {
    if (ruleDetails.value) ruleDetails.value.open = true
    el = rulePanel.value || ruleDetails.value
  } else if (['sportType', 'participantType', 'tournament'].includes(kind)) {
    el = eventDetails.value
  } else if (row != null && entries.value[row])
    el = document.getElementById('roster-' + entries.value[row].id)
  else if (scope != null) el = document.getElementById('review-roster')
  else el = document.getElementById('review-directory')
  if (!el) el = document.getElementById('review-tasks')
  if (el?.tagName === 'DETAILS') el.open = true
  await nextTick()
  if (el) {
    const inputLabel = rosterLabels[path.split('.').pop()]
    const target =
      el.querySelector(`[data-review-path="${CSS.escape(path)}"]`) ||
      (row != null && inputLabel ? el.querySelector(`[aria-label="${inputLabel}"]`) : null) ||
      el
    if (target === el) el.setAttribute('tabindex', '-1')
    target.focus({ preventScroll: true })
    target.scrollIntoView({ block: 'center' })
  }
  tell(`${issue.label || '请核对'}：${issue.message}`)
}
const saveState = ref('saved'),
  saveError = ref(''),
  savedAt = ref('')
let timer
const saver = createDraftSaver(
  () => copy({ draft, manualFields: manual }),
  (body) => saveImportDraft(props.draftId, body),
  (state, error) => {
    saveState.value = state
    saveError.value = error?.message || ''
    if (state === 'saved')
      savedAt.value = new Date().toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })
  },
)
const saveText = computed(
  () =>
    ({
      pending: '有尚未保存的更改',
      saving: '正在保存草稿…',
      error: `保存失败，修改仍在本页。${saveError.value}`,
      saved: savedAt.value ? `草稿已保存 · ${savedAt.value}` : '草稿已载入',
    })[saveState.value],
)
watch(
  [draft, manual],
  () => {
    if (!editable.value) return
    serverIssues.value = []
    submitError.value = ''
    saver.mark()
    clearTimeout(timer)
    timer = setTimeout(saver.flush, 650)
  },
  { deep: true },
)
watch(
  settings,
  () => {
    serverIssues.value = []
    submitError.value = ''
  },
  { deep: true },
)
function hasPendingInput() {
  return rosterEditing.value || !!(addingTeam.value && newTeam.value)
}
async function prepareToLeave() {
  if (!editable.value || createdId.value) return true
  if (submitting.value) return false
  if (hasPendingInput()) {
    tell('请先应用或取消正在编辑的名单或队伍。')
    return false
  }
  clearTimeout(timer)
  await nextTick()
  const ok = await saver.flush()
  if (!ok) tell('草稿未能保存，请重试保存后再离开。')
  return ok
}
defineExpose({ prepareToLeave })
onBeforeRouteLeave(prepareToLeave)
onBeforeRouteUpdate(prepareToLeave)
function beforeUnload(e) {
  if (saver.dirty() || hasPendingInput()) {
    e.preventDefault()
    e.returnValue = ''
  }
}
onMounted(() => window.addEventListener('beforeunload', beforeUnload))
onBeforeUnmount(() => {
  clearTimeout(timer)
  clearTimeout(feedbackTimer)
  window.removeEventListener('beforeunload', beforeUnload)
})
function primaryAction(ev) {
  if (hasPendingInput()) {
    tell('请先应用或取消正在编辑的名单或队伍。')
    return
  }
  if (issues.value.length) {
    showIssues.value = true
    locate(issues.value[0])
    return
  }
  dialogTrigger = ev.currentTarget
  submitDialog.value.showModal()
}
async function submit() {
  if (submitting.value || issues.value.length || hasPendingInput()) return
  submitting.value = true
  submitDialog.value.close()
  submitError.value = ''
  clearTimeout(timer)
  try {
    await nextTick()
    if (!(await saver.flush())) {
      submitError.value = '最新名单尚未保存，赛事没有创建。请重试保存。'
      return
    }
    const options = {}
    for (const k of ['refereePassword', 'adminRefereePassword']) if (settings[k]) options[k] = settings[k]
    if (teamMode.value && sport.value === 0) {
      options.teamMatchTemplate = settings.teamMatchTemplate
      if (settings.teamMatchTemplate === 3) options.customItems = settings.customItems
    }
    if (teamMode.value && settings.rankingTemplate) options.rankingTemplate = settings.rankingTemplate
    const envelope = await submitImportDraftEnvelope(props.draftId, options)
    if (envelope.ok && envelope.data?.tournamentId != null) {
      createdId.value = envelope.data.tournamentId
      await router.push(`/tournaments/${encodeURIComponent(createdId.value)}/schedule`)
      return
    }
    submitError.value = envelope.message || '未能创建，请检查草稿。'
    serverIssues.value = (envelope.data?.blockings || []).map((issue) => {
      const label = locateLabel(draft, issue.path, review.value.labelByPath)
      return { ...issue, label: label && label !== issue.path ? label : '请核对建赛设置' }
    })
    showIssues.value = true
  } catch (e) {
    submitError.value = e?.message || '网络连接失败，请返回草稿列表核对赛事状态后重试。'
  } finally {
    submitting.value = false
  }
}
</script>
<style scoped>
.review-board {
  display: grid;
  gap: 12px;
  min-width: 0;
  line-height: 1.55;
}
.review-top {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 12px;
  flex-wrap: wrap;
}
.review-top .eyebrow {
  margin: 0;
}
.back,
.text-action {
  color: var(--accent);
}
.back {
  text-decoration: none;
  font-size: 0.9rem;
}
.review-hero {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 20px;
  border-bottom: 1px solid var(--line);
  padding: 2px 0 14px;
}
.eyebrow {
  font-size: 0.76rem;
  font-weight: 700;
  letter-spacing: 0.08em;
  color: var(--accent);
  margin: 0 0 5px;
}
.review-board h1 {
  margin: 0;
  font-size: clamp(1.15rem, 1.7vw, 1.4rem);
  line-height: 1.25;
  overflow-wrap: anywhere;
}
.review-board h2 {
  margin: 0;
  font-size: 1.08rem;
}
.lead,
.review-board small {
  color: var(--muted);
}
.lead {
  margin: 8px 0 0;
}
.mobile-roster-link {
  display: none;
}
.metrics,
.review-actions > div {
  display: grid;
  gap: 2px;
}
.metrics {
  border-inline-start: 2px solid var(--accent);
  padding-inline-start: 16px;
  flex-shrink: 0;
}
.metrics strong {
  font-size: 1.2rem;
}
.editor,
.work-area {
  display: grid;
  gap: 14px;
  align-content: start;
  min-width: 0;
}
.editor {
  border: 0;
  padding: 0;
  margin: 0;
}
.review-board .panel {
  margin: 0;
  min-width: 0;
  padding: 16px;
}
.section-line,
.fold > summary,
.review-actions,
.dialog-actions {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  align-items: center;
}
.attention {
  border-inline-start: 3px solid var(--warn-gold);
}
.attention details,
.issues {
  margin-top: 10px;
}
.issues {
  list-style: none;
  padding: 0;
  max-height: 290px;
  overflow: auto;
}
.issues button,
.directory-list button {
  background: transparent;
  color: var(--text);
  border: 0;
  cursor: pointer;
  text-align: start;
}
.issues button {
  display: flex;
  width: 100%;
  justify-content: space-between;
  gap: 12px;
  padding: 7px;
  border-bottom: 1px solid var(--line);
}
.issues button > span:last-child {
  white-space: nowrap;
  color: var(--accent);
}
.fold > summary {
  cursor: pointer;
  justify-content: flex-start;
  flex-wrap: wrap;
  font-weight: 650;
  list-style: none;
}
.fold > summary::before {
  content: '▸';
  color: var(--accent);
}
.fold[open] > summary::before {
  content: '▾';
}
.fold[open] > summary {
  margin-bottom: 12px;
}
.fold small {
  font-weight: 400;
}
.event-panel {
  display: grid;
  gap: 12px;
}
.event-form {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: 12px 20px;
}
.event-field {
  display: grid;
  gap: 3px;
  min-width: 0;
}
.event-field > span {
  font-size: 0.76rem;
  color: var(--muted);
  letter-spacing: 0.04em;
}
.event-field > strong {
  font-size: 0.98rem;
  font-weight: 600;
  line-height: 1.45;
  overflow-wrap: anywhere;
}
.event-field > input {
  width: 100%;
}
.event-field-name,
.event-field-wide {
  grid-column: 1 / -1;
}
.rule-panel {
  display: grid;
  gap: 10px;
}
.rule-flag {
  font-size: 0.78rem;
  color: var(--warn-ink, var(--warn-gold));
  border: 1px solid var(--warn-gold);
  padding: 0 7px;
}
.rule-grid {
  grid-template-columns: repeat(auto-fit, minmax(128px, 1fr));
  gap: 10px 18px;
}
.rule-lines {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 4px;
}
.rule-lines li {
  display: flex;
  gap: 10px;
  align-items: baseline;
  padding: 5px 9px;
  border: 1px solid var(--line);
  background: var(--panel-strong);
  font-size: 0.9rem;
}
.rule-lines b {
  flex: none;
  min-width: 7.5em;
  font-size: 0.8rem;
  font-weight: 600;
  color: var(--muted);
}
.rule-editor {
  border-top: 1px dashed var(--line);
  padding-top: 8px;
  font-size: 0.85rem;
}
.rule-editor > summary {
  cursor: pointer;
  color: var(--accent);
}
.rule-editor[open] > summary {
  margin-bottom: 10px;
}
.event-note {
  margin: 0;
  font-size: 0.82rem;
  color: var(--muted);
}
.event-hint {
  font-size: 0.76rem;
  font-style: normal;
  color: var(--muted);
}
.event-hint.is-warn {
  color: var(--warn-ink, var(--warn-gold));
}
.event-field > select {
  max-width: 26rem;
}
.event-field > select.is-wide {
  width: 100%;
  max-width: 56rem;
}
.event-custom {
  border: 1px dashed var(--line);
  padding: 8px 10px;
  display: grid;
  gap: 8px;
  font-size: 0.85rem;
}
.event-custom-head {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: nowrap;
}
.event-custom-count,
.event-custom-rows label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 0.82rem;
  color: var(--muted);
  flex-wrap: nowrap;
  white-space: nowrap;
}
.event-custom-rows {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
}
/* 项目类型按 4 个汉字宽度收紧，避免撑开或换行 */
.event-custom-rows select {
  width: 5.6rem;
  min-width: 5.6rem;
  max-width: 5.6rem;
}
.event-note.is-warn {
  color: var(--warn-ink, var(--warn-gold));
}
.event-actions {
  display: flex;
  gap: 16px;
  align-items: center;
  flex-wrap: wrap;
}
.event-actions .hint {
  font-size: 0.82rem;
}
.team-info {
  display: flex;
  gap: 16px;
  align-items: end;
  flex-wrap: wrap;
}
.team-info label {
  flex: 1 1 120px;
}
.team-info label:first-child {
  flex: 3 1 200px;
}
.work-layout {
  display: grid;
  grid-template-columns: minmax(240px, 4fr) minmax(0, 6fr);
  gap: 16px;
  align-items: start;
}
.directory {
  display: grid;
  gap: 12px;
  position: sticky;
  top: 74px;
}
.directory-list {
  display: grid;
  gap: 4px;
  max-height: 55vh;
  overflow: auto;
}
.directory-list button {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 6px 10px;
  border-inline-start: 3px solid transparent;
  min-width: 0;
}
.dir-name {
  font-weight: 650;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  min-width: 0;
}
.dir-meta {
  flex: none;
  font-size: 12.5px;
  color: var(--muted);
  white-space: nowrap;
}
.directory-list button.selected {
  border-inline-start-color: var(--accent);
  background: var(--panel-strong);
}
.directory-list button strong,
.issues button span {
  overflow-wrap: anywhere;
}
.hint,
.hint a {
  color: var(--muted);
}
.failure-note {
  border-inline-start: 3px solid var(--warn-gold);
  padding-inline-start: 10px;
}
.failure-note p {
  margin: 4px 0;
}
.number {
  color: var(--muted);
}
.review-board label.mobile-select {
  display: none;
}
.review-actions {
  position: sticky;
  bottom: 0;
  z-index: 3;
  padding: 13px 16px calc(13px + env(safe-area-inset-bottom));
  border: 1px solid var(--line);
  border-radius: 12px;
  background: var(--bg-deep);
  box-shadow: 0 -5px 18px rgba(0, 0, 0, 0.13);
}
.review-actions div {
  margin-inline-end: auto;
}
.review-actions span {
  font-size: 0.84rem;
  color: var(--muted);
}
.source-dialog {
  width: min(500px, 90vw);
  max-height: 78vh;
  padding: 22px;
  border: 1px solid var(--line);
  border-radius: 14px;
  background: var(--bg-deep);
  color: var(--text);
  overflow: auto;
}
.source-dialog::backdrop {
  background: rgba(0, 0, 0, 0.55);
}
.dialog-actions {
  justify-content: end;
}
.review-board :focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: 2px;
}
.review-board :deep([id]) {
  scroll-margin: 100px;
}
.empty p {
  color: var(--muted);
}
.add-team {
  display: grid;
  gap: 8px;
}
@media (max-width: 760px) {
  .mobile-roster-link {
    display: inline-block;
    min-height: 32px;
    order: 3;
  }
  .review-board {
    gap: 10px;
  }
  .review-hero {
    padding: 0 0 10px;
    gap: 6px;
  }
  .review-hero .lead {
    margin: 4px 0;
    font-size: 0.91rem;
  }
  .metrics {
    display: flex;
    align-items: baseline;
    gap: 8px;
    flex-wrap: wrap;
  }
  .metrics small {
    font-size: 0.73rem;
  }
  .work-layout {
    grid-template-columns: 1fr;
  }
  .directory {
    position: static;
  }
  .directory-list {
    display: none;
  }
  .review-board label.mobile-select {
    display: grid;
  }
  .review-hero {
    align-items: start;
    flex-direction: column;
  }
  .metrics {
    font-size: 0.9rem;
  }
  .review-actions {
    flex-wrap: wrap;
  }
  .review-actions > div {
    flex: 1;
  }
  .review-board .panel {
    padding: 13px;
  }
  .review-actions button {
    white-space: nowrap;
  }
}
</style>
