<template>
  <div class="app-shell">
    <AppHeader :nickname="profile?.nickname || '工作台用户'" @logout="logout" />

    <main class="content">
      <div class="topbar">
        <div>
          <p class="eyebrow">赛事编排 · 小组赛</p>
          <h1>调整分组</h1>
        </div>
        <button class="ghost-action" type="button" @click="router.push('/lobby')">返回赛事大厅</button>
      </div>

      <p v-if="loading" class="panel muted" role="status">组别加载中…</p>
      <div v-else-if="error && !bracket" class="panel editor-error" role="alert">
        <p class="error-text">{{ error }}</p>
        <button class="ghost-action small" type="button" @click="retryLoad">重新加载</button>
      </div>

      <template v-else-if="manualGroupDivisions.length">
        <section v-if="manualGroupDivisions.length > 1" class="panel">
          <div class="division-tabs" role="group" aria-label="选择组别">
            <button
              v-for="division in manualGroupDivisions"
              :key="division.divisionId"
              type="button"
              class="ghost-action small"
              :class="{ active: String(division.divisionId) === String(activeDivisionId) }"
              :aria-pressed="String(division.divisionId) === String(activeDivisionId)"
              :disabled="saving || bracketLoading"
              @click="selectDivision(division)"
            >
              {{ division.name || '未命名组别' }}
            </button>
          </div>
        </section>

        <section class="panel">
          <div class="panel-head editor-header">
            <h2>{{ activeDivisionName }}</h2>
            <span v-if="!bracketLoading" class="muted">手写分组 · {{ activeDivision?.knockoutSlots ?? '—' }} 个淘汰名额 · 每组出线 {{ activeDivision?.qualifiersPerGroup ?? '—' }} 名</span>
          </div>

          <p v-if="bracketLoading" role="status" class="editor-note">名单加载中…</p>
          <template v-else-if="roster.length || groupCount">
            <p v-if="!groupCount" class="error-text" role="alert">
              无法确定小组数量。请确认淘汰名额能被每组出线名额整除。
            </p>
            <p v-else-if="groupStageLocked" class="editor-note">
              小组赛已开赛，当前分组仅供查阅。
            </p>
            <GroupAssignmentEditor
              v-if="groupCount"
              v-model="groups"
              :roster="roster"
              :group-count="groupCount"
              :min-per-group="minPerGroup"
              :disabled="groupStageLocked || saving"
              @update:model-value="clearFeedback"
            />
            <div v-if="groupCount && !groupStageLocked" class="editor-submit">
              <p v-if="!validation.ok" class="error-text" role="alert">{{ validation.message }}</p>
              <p v-else-if="success" class="success-text" role="status">{{ success }}</p>
              <p v-else-if="error" class="error-text" role="alert">{{ error }}</p>
              <p v-else class="muted" role="status">{{ dirty ? '有未保存的更改' : '暂无更改' }}</p>
              <button v-if="dirty" class="ghost-action" type="button" :disabled="saving" @click="restore">还原</button>
              <button
                class="primary-action"
                type="button"
                :disabled="saving || !dirty || !validation.ok"
                @click="submitGroups"
              >{{ saving ? '保存中…' : '保存分组' }}</button>
            </div>
          </template>
          <p v-else class="muted">未能从签表中读取该组别的参赛名单，请确认该组别已生成小组分组。</p>
        </section>
      </template>

      <p v-else class="panel">暂无可调整的组别。仅支持已启用手写分组且未生成淘汰赛的小组赛。</p>
    </main>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import {
  clearToken,
  fetchDivisionBracket,
  fetchMe,
  fetchTournamentDivisions,
  updateDivisionGroupAssignments,
} from '../services/api'
import GroupAssignmentEditor from '../components/GroupAssignmentEditor.vue'
import AppHeader from '../components/AppHeader.vue'

const route = useRoute()
const router = useRouter()
const tournamentId = route.params.id

const profile = ref(null)
const divisions = ref([])
const activeDivisionId = ref('')
const bracket = ref(null)
const groups = ref([])
const loading = ref(true)
const bracketLoading = ref(false)
const saving = ref(false)
const error = ref('')
const success = ref('')
const dirty = computed(() => !!bracket.value && JSON.stringify(groups.value) !== JSON.stringify(deriveGroups(bracket.value)))

function clearFeedback() {
  success.value = ''
  error.value = ''
}

function restore() {
  groups.value = deriveGroups(bracket.value)
  clearFeedback()
}

function canLeave() {
  return !dirty.value || window.confirm('分组调整还没有保存。确定放弃本次更改？')
}

onBeforeRouteLeave(to => to.path === '/login' || canLeave())

async function retryLoad() {
  if (activeDivision.value) {
    await loadBracket(activeDivisionId.value)
    return
  }
  loading.value = true
  clearFeedback()
  await loadDivisions()
  if (manualGroupDivisions.value.length) await selectDivision(manualGroupDivisions.value[0])
}

function isBlank(value) {
  return value === null || value === undefined || value === ''
}

/** 契约：手写分组 = type1 + drawMode=2 + 淘汰赛未生成 */
const manualGroupDivisions = computed(() => divisions.value.filter((division) => (
  Number(division.tournamentType) === 1
  && Number(division.drawMode) === 2
  && !division.knockoutGenerated
)))

const activeDivision = computed(() => manualGroupDivisions.value
  .find((division) => String(division.divisionId) === String(activeDivisionId.value)) || null)
const activeDivisionName = computed(() => activeDivision.value?.name || '小组+淘汰赛组别')

/** 服务端摘要信号：小组赛已开赛则提前禁用保存（权威判定在后端痕迹守卫，这里只做提示） */
const groupStageLocked = computed(() => activeDivision.value?.groupStageStarted === true)

/** 编辑接口以 playerId 为单位，所以 roster 的 key 直接用 playerId 字符串 */
const roster = computed(() => (bracket.value?.players || []).map((player) => ({ key: String(player.id), label: player.name || '未命名选手' })))

/** 契约：组数 = 淘汰名额 ÷ 每组出线；组别摘要缺字段时退回 bracket 里的最大组号 */
const groupCount = computed(() => {
  const slots = Number(activeDivision.value?.knockoutSlots)
  const perGroup = Number(activeDivision.value?.qualifiersPerGroup)
  if (Number.isInteger(slots) && Number.isInteger(perGroup) && perGroup > 0 && slots >= 2 && slots % perGroup === 0) {
    return slots / perGroup
  }
  const numbers = (bracket.value?.players || [])
    .map((player) => Number(player.groupNo))
    .filter((number) => Number.isInteger(number) && number > 0)
  return numbers.length ? Math.max(...numbers) : 0
})

/** 契约：每组人数下限 = max(2, 每组出线) */
const minPerGroup = computed(() => Math.max(2, Number(activeDivision.value?.qualifiersPerGroup) || 2))

const rosterKeys = computed(() => roster.value.map((item) => item.key))

// 提交前客户端校验：组数 / 每组下限 / 全覆盖 / 无重复（服务端守卫仍会兜底）
const validation = computed(() => {
  const problems = []
  const count = groupCount.value
  const list = groups.value.map((group) => (Array.isArray(group) ? group.map((key) => String(key)) : []))
  const known = new Set(rosterKeys.value)
  const seen = new Set()
  const duplicated = new Set()
  for (const group of list) {
    for (const key of group) {
      if (seen.has(key)) duplicated.add(key)
      seen.add(key)
    }
  }
  const unknownCount = [...seen].filter((key) => !known.has(key)).length
  const unplacedCount = rosterKeys.value.filter((key) => !seen.has(key)).length
  const shortGroups = list
    .map((group, index) => ({ index, size: group.length }))
    .filter((item) => item.size < minPerGroup.value)

  if (!count) problems.push('无法确定小组数量：淘汰名额需能被每组出线整除（至少 2 个小组）')
  else if (list.length !== count) problems.push(`小组数量应为 ${count} 个`)
  if (unknownCount) problems.push(`有 ${unknownCount} 个参赛单位已不在该组别名单中，请先移出`)
  if (duplicated.size) problems.push(`有 ${duplicated.size} 个参赛单位出现在多个小组`)
  if (unplacedCount) problems.push(`还有 ${unplacedCount} 个参赛单位未分组`)
  if (shortGroups.length) {
    problems.push(`第 ${shortGroups.map((item) => item.index + 1).join('、')} 组不足 ${minPerGroup.value} 人`)
  }
  return { ok: !problems.length, message: problems.join('；') }
})

/** groupNo 有值按组号归组、组内按 groupPosition 升序；groupNo 为空/越界的选手回到「未分组」 */
function deriveGroups(data) {
  const count = groupCount.value
  const derived = Array.from({ length: Math.max(0, count) }, () => [])
  const byGroupNo = new Map()
  for (const player of data?.players || []) {
    if (isBlank(player.groupNo)) continue
    const groupNo = Number(player.groupNo)
    if (!Number.isInteger(groupNo) || groupNo < 1) continue
    if (!byGroupNo.has(groupNo)) byGroupNo.set(groupNo, [])
    byGroupNo.get(groupNo).push(player)
  }
  for (const [groupNo, list] of byGroupNo.entries()) {
    const index = groupNo - 1
    if (index < 0 || index >= derived.length) continue
    list.sort((left, right) => positionOf(left) - positionOf(right))
    derived[index] = list.map((player) => String(player.id))
  }
  return derived
}

function positionOf(player) {
  if (isBlank(player.groupPosition)) return Number.MAX_SAFE_INTEGER
  const value = Number(player.groupPosition)
  return Number.isFinite(value) ? value : Number.MAX_SAFE_INTEGER
}

async function loadDivisions() {
  try {
    const list = await fetchTournamentDivisions(tournamentId)
    divisions.value = Array.isArray(list) ? list : []
  } catch (err) {
    divisions.value = []
    error.value = err?.message || '组别加载失败'
  } finally {
    loading.value = false
  }
}

async function loadBracket(divisionId) {
  bracketLoading.value = true
  error.value = ''
  try {
    bracket.value = await fetchDivisionBracket(tournamentId, divisionId)
    groups.value = deriveGroups(bracket.value)
  } catch (err) {
    bracket.value = null
    groups.value = []
    error.value = err?.message || '参赛名单加载失败'
  } finally {
    bracketLoading.value = false
  }
}

async function selectDivision(division) {
  if (String(division.divisionId) === String(activeDivisionId.value) && bracket.value) return
  if (saving.value || bracketLoading.value || !canLeave()) return
  activeDivisionId.value = division.divisionId
  success.value = ''
  await loadBracket(division.divisionId)
}

async function submitGroups() {
  if (saving.value || !dirty.value) return
  if (groupStageLocked.value) {
    error.value = '小组赛已开赛，分组不可再调整'
    return
  }
  if (!validation.value.ok) {
    error.value = validation.value.message
    return
  }
  saving.value = true
  error.value = ''
  success.value = ''
  try {
    await updateDivisionGroupAssignments(
      tournamentId,
      activeDivisionId.value,
      groups.value.map((group) => group.map((key) => String(key))),
    )
    success.value = '分组已保存'
    await loadDivisions()
    await loadBracket(activeDivisionId.value)
  } catch (err) {
    const reason = err?.message || '保存失败'
    error.value = reason
    // 失败自愈：以服务端为准重拉分组与组别摘要（groupStageLocked/knockoutGenerated 都来自
    // divisions，不重拉会滞留可编辑态反复失败），重拉过程不覆盖原始保存错误
    try {
      await loadDivisions()
      await loadBracket(activeDivisionId.value)
    } catch {
      // 保留原保存失败信息
    }
    error.value = reason
    if (bracket.value) error.value = reason + '。已重新加载最新分组，请核对后再调整。'
  } finally {
    saving.value = false
  }
}

function logout() {
  if (!canLeave()) return
  clearToken()
  router.replace('/login')
}

onMounted(async () => {
  try {
    profile.value = await fetchMe()
  } catch {
    profile.value = null
  }
  await loadDivisions()
  const first = manualGroupDivisions.value[0]
  if (first) await selectDivision(first)
})
</script>

<style scoped>
.division-tabs, .editor-header, .editor-submit, .editor-error {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
}
.division-tabs {
  gap: 8px;
}
.division-tabs button {
  overflow-wrap: anywhere;
}
.division-tabs button.active {
  background: var(--accent);
  color: var(--ink);
  border-color: var(--accent);
}
.editor-header {
  justify-content: space-between;
  padding-bottom: 14px;
  border-bottom: 1px solid var(--line);
  margin-bottom: 16px;
}
.editor-header h2 {
  overflow-wrap: anywhere;
}
.editor-note, .editor-header span {
  color: var(--muted);
  line-height: 1.6;
  font-size: 14px;
}
.editor-submit {
  margin-top: 20px;
  padding-top: 16px;
  border-top: 1px solid var(--line);
  justify-content: flex-end;
}
.editor-submit p, .editor-error p {
  flex: 1 1 180px;
  margin: 0;
  font-size: 14px;
  line-height: 1.6;
}
@media (max-width: 540px) {
  .editor-submit p {
    flex-basis: 100%;
  }
  .editor-submit button {
    flex: 1;
  }
}
</style>
