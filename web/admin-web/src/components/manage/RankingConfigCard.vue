<template>
  <div class="manage-block">
    <div class="manage-block-head">
      <h3>排名规则</h3>
      <span v-if="divisionName" class="muted">{{ divisionName }}</span>
    </div>

    <p v-if="loadError" class="error-text">{{ loadError }}</p>
    <p v-else-if="loading" class="muted manage-loading">正在加载排名规则…</p>

    <template v-else-if="config">
      <div class="ranking-rule-summary">
        <div class="ranking-rule-current">
          <span class="sport-badge">{{ currentTemplateLabel }}</span>
          <span class="muted">{{ currentTemplateDesc }}</span>
        </div>
        <p v-if="currentPrioritiesText" class="muted ranking-priorities">
          当前排序依据：{{ currentPrioritiesText }}
        </p>
      </div>

      <div v-if="locked" class="locked-note">
        <span class="status-badge status-0">已锁定</span>
        <span class="muted">淘汰赛已生成，小组名次已成为签表组成部分，排名规则锁定，不能修改。</span>
      </div>
      <div v-else-if="!canUpdate" class="locked-note">
        <span class="muted">你当前没有修改排名规则的权限（需创建者或赛务管理员）。</span>
      </div>
      <div v-else class="ranking-edit-area">
        <label class="ranking-select-label">
          <span>切换排名模板</span>
          <select v-model="selectedTemplate">
            <option
              v-if="config.template === 'CUSTOM'"
              value=""
              disabled
            >
              当前为自定义规则，请选择要切换的模板
            </option>
            <option v-for="option in templateOptions" :key="option.value" :value="option.value">
              {{ option.name }}
            </option>
          </select>
        </label>
        <p class="muted ranking-desc">{{ selectedOption?.desc }}</p>
        <div class="ranking-save-row">
          <button
            class="secondary-action small"
            type="button"
            :disabled="saving || !selectedTemplate || selectedTemplate === config.template"
            @click="askSave"
          >
            {{ saving ? '保存中…' : '保存排名规则' }}
          </button>
          <span v-if="selectedTemplate === config.template" class="muted">当前已使用该模板</span>
        </div>
      </div>

      <p v-if="saveError" class="error-text">{{ saveError }}</p>
    </template>

    <ConfirmDialog
      :visible="confirmVisible"
      title="确认修改排名规则"
      :message="confirmLines"
      confirm-text="确认修改"
      :loading="saving"
      :error="saveError"
      @cancel="confirmVisible = false"
      @confirm="confirmSave"
    />
  </div>
</template>

<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import ConfirmDialog from './ConfirmDialog.vue'
import { fetchRankingConfig, updateRankingConfig } from '../../services/api'
import {
  getCriterionLabel,
  getRankingTemplateOptions,
  rankingTemplateLabel,
  resolveRankingMode,
  summarizePriorities,
} from '../../utils/rankingOptions'

const props = defineProps({
  tournamentId: { type: String, required: true },
  /** 多组别赛事跟随赛程页组别切换；单组别/整体接口传空 */
  divisionId: { type: String, default: '' },
  divisionName: { type: String, default: '' },
  sportType: { type: Number, default: 0 },
  participantType: { type: Number, default: 0 },
  teamMatchTemplate: { type: Number, default: 0 },
})

const emit = defineEmits(['config-changed'])

const config = ref(null)
const loading = ref(false)
const loadError = ref('')
const selectedTemplate = ref('')
const saving = ref(false)
const saveError = ref('')
const confirmVisible = ref(false)

const templateOptions = computed(() => {
  const mode = resolveRankingMode({
    sportType: props.sportType,
    participantType: props.participantType,
    teamMatchTemplate: props.teamMatchTemplate,
  })
  return getRankingTemplateOptions(mode, props.sportType)
})

const currentTemplateLabel = computed(() => {
  return rankingTemplateLabel(config.value?.template, config.value?.priorities)
})

const currentTemplateDesc = computed(() => {
  if (config.value?.template === 'CUSTOM') {
    const desc = summarizePriorities(visiblePriorities.value)
    const fallback = config.value?.systemFallbackCriterion
    // 与小程序 groups.vue 口径一致：剔除系统兜底项后展示，并注明兜底指标
    return fallback ? `${desc}（系统兜底：${getCriterionLabel(fallback)}）` : desc
  }
  const hit = templateOptions.value.find((option) => option.value === config.value?.template)
  return hit?.desc || ''
})

/** 用户实际选择的排序依据：剔除系统自动追加的兜底项后的 priorities */
const visiblePriorities = computed(() => {
  const list = Array.isArray(config.value?.priorities) ? config.value.priorities.filter(Boolean) : []
  const fallback = config.value?.systemFallbackCriterion
  return fallback ? list.filter((criterion) => criterion !== fallback) : list
})

const currentPrioritiesText = computed(() => {
  if (!visiblePriorities.value.length) return ''
  return summarizePriorities(visiblePriorities.value)
})

const selectedOption = computed(() => {
  return templateOptions.value.find((option) => option.value === selectedTemplate.value) || null
})

const locked = computed(() => !!config.value?.locked)
const canUpdate = computed(() => !!config.value?.canUpdate)

const confirmLines = computed(() => {
  const name = selectedOption.value?.name || selectedTemplate.value
  return [
    name
      ? `将排名规则切换为「${name}」。`
      : '当前为自定义规则，请先选择要切换的排名模板。',
    '保存后小组积分榜将按新规则重新计算名次；若该组别淘汰赛已生成则无法修改。',
    '若该组别已人工确认过出线名单，保存后将一并清空，需重新确认。',
  ]
})

async function loadConfig() {
  loading.value = true
  loadError.value = ''
  confirmVisible.value = false
  saveError.value = ''
  try {
    const data = await fetchRankingConfig(props.tournamentId, props.divisionId)
    config.value = data || null
    selectedTemplate.value = data?.template && data.template !== 'CUSTOM' ? data.template : ''
  } catch (err) {
    config.value = null
    loadError.value = err?.message || '加载排名规则失败'
  } finally {
    loading.value = false
  }
}

function askSave() {
  saveError.value = ''
  confirmVisible.value = true
}

async function confirmSave() {
  if (saving.value) return
  if (!selectedTemplate.value) {
    // CUSTOM 态未选模板：不再静默 return，给出明确提示
    saveError.value = '请先选择要切换到的排名模板'
    return
  }
  saving.value = true
  saveError.value = ''
  try {
    const data = await updateRankingConfig(props.tournamentId, props.divisionId, selectedTemplate.value)
    config.value = data || config.value
    selectedTemplate.value = config.value?.template && config.value.template !== 'CUSTOM'
      ? config.value.template
      : ''
    confirmVisible.value = false
    emit('config-changed')
  } catch (err) {
    saveError.value = err?.message || '保存排名规则失败'
  } finally {
    saving.value = false
  }
}

onMounted(loadConfig)

watch(() => props.divisionId, loadConfig)

defineExpose({ reload: loadConfig })
</script>
