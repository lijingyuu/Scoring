import { computed, reactive } from 'vue'
import { navigateBackOrHome } from '@/utils/back-navigation'
import {
  RANKING_CUSTOM_INPUT_PREFIX,
  RANKING_CUSTOM_RESULT_PREFIX,
  RELAY_RANKING_MODE,
  STANDARD_RANKING_MODE,
  TEAM_RANKING_MODE,
  defaultBaseTemplateForRankingMode,
  getCriterionLabel,
  getRankingCriterionGroups,
  rankingStorageKey,
} from '@/utils/ranking-options'

/** 自定义排名规则：优先级勾选、草稿恢复、结果持久化。 */
export function useCreateRankingController() {
  const state = reactive({
    storageKey: 'default',
    mode: STANDARD_RANKING_MODE,
    baseTemplate: '',
    selected: [],
  })

  const criterionGroups = computed(() => getRankingCriterionGroups(state.mode))
  const selectedCriteria = computed(() =>
    state.selected.map((value) => ({
      value,
      label: getCriterionLabel(value),
    })),
  )

  function goBack() {
    navigateBackOrHome()
  }

  function isSelected(value) {
    return state.selected.includes(value)
  }

  function toggleCriterion(value) {
    if (!value) return
    if (isSelected(value)) {
      state.selected = state.selected.filter((item) => item !== value)
      return
    }
    state.selected = [...state.selected, value]
  }

  function clearSelected() {
    state.selected = []
  }

  function saveCustomRanking() {
    if (!state.selected.length) {
      return { ok: false, error: '请至少选择 1 个指标' }
    }
    uni.setStorageSync(
      rankingStorageKey(RANKING_CUSTOM_RESULT_PREFIX, state.storageKey),
      {
        mode: state.mode,
        baseTemplate:
          state.baseTemplate || defaultBaseTemplateForRankingMode(state.mode),
        priorities: state.selected,
      },
    )
    navigateBackOrHome()
    return { ok: true }
  }

  function onLoad(options = {}) {
    state.storageKey = options?.key || 'default'
    state.mode = [TEAM_RANKING_MODE, RELAY_RANKING_MODE].includes(options?.mode)
      ? options.mode
      : STANDARD_RANKING_MODE

    const input =
      uni.getStorageSync(
        rankingStorageKey(RANKING_CUSTOM_INPUT_PREFIX, state.storageKey),
      ) || {}
    if (
      input.mode === TEAM_RANKING_MODE ||
      input.mode === RELAY_RANKING_MODE ||
      input.mode === STANDARD_RANKING_MODE
    ) {
      state.mode = input.mode
    }
    state.baseTemplate =
      input.baseTemplate ||
      options?.baseTemplate ||
      defaultBaseTemplateForRankingMode(state.mode)
    const systemFallbackCriterion = input.systemFallbackCriterion || null
    state.selected = Array.isArray(input.priorities)
      ? input.priorities
          .filter(Boolean)
          .filter((criterion) => criterion !== systemFallbackCriterion)
      : []
  }

  return {
    state,
    criterionGroups,
    selectedCriteria,
    actions: {
      goBack,
      isSelected,
      toggleCriterion,
      clearSelected,
      saveCustomRanking,
    },
    onLoad,
  }
}
