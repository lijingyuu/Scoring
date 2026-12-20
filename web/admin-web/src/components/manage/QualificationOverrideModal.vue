<template>
  <dialog v-if="visible" ref="dialog" aria-label="人工确认出线名单" @cancel.prevent="handleClose" @click.self="handleClose">
    <section class="message-modal form-modal qualification-modal">
      <h2>人工确认出线名单</h2>
      <p class="muted">
        以下小组存在成绩相同的并列名次，无法自动判定出线。请为每组勾选出线选手，填满空余名额后确认，结果将覆盖自动判定。
      </p>

      <div v-for="group in unresolvedGroups" :key="group.groupNo" class="qualification-group">
        <div class="qualification-group-head">
          <strong>{{ groupName(group.groupNo) }}</strong>
          <span class="muted">
            还需选择 {{ group.remainingSlots - selectedCount(group.groupNo) }} 人（共 {{ group.remainingSlots }} 个空余名额）
          </span>
        </div>
        <div class="qualification-candidates">
          <label
            v-for="candidate in group.candidates"
            :key="candidate.playerId"
            class="qualification-candidate"
            :class="{ checked: isSelected(group.groupNo, candidate.playerId) }"
          >
            <input
              type="checkbox"
              :checked="isSelected(group.groupNo, candidate.playerId)"
              :disabled="saving"
              @change="toggleCandidate(group, candidate.playerId)"
            />
            <span class="candidate-name">{{ candidate.playerName || '未知' }}</span>
            <span class="muted candidate-stat">
              {{ candidate.matchWins ?? 0 }}胜{{ candidate.matchLosses != null ? ` ${candidate.matchLosses}负` : '' }}
              <template v-if="candidate.pointWinRate"> · 得失分比 {{ candidate.pointWinRate }}</template>
            </span>
          </label>
        </div>
      </div>

      <p v-if="!unresolvedGroups.length" class="muted">当前没有需要人工裁定的并列名次。</p>
      <p v-if="error" class="error-text">{{ error }}</p>

      <div class="message-modal-actions">
        <button class="ghost-action" type="button" :disabled="saving" @click="handleClose">取消</button>
        <button
          class="secondary-action"
          type="button"
          :disabled="saving || !selectionComplete"
          @click="emit('confirm', buildOverrides())"
        >
          {{ saving ? '提交中…' : '确认出线名单' }}
        </button>
      </div>
    </section>
  </dialog>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { groupName } from '../../utils/groupStandings'

const props = defineProps({
  visible: { type: Boolean, default: false },
  /** group-standings 响应：groups[].standings[] 含 qualified/tieUnresolved/rank */
  standingsData: { type: Object, default: () => ({ groups: [] }) },
  qualifiersPerGroup: { type: Number, default: 0 },
  saving: { type: Boolean, default: false },
  error: { type: String, default: '' },
})

const emit = defineEmits(['confirm', 'close'])

const dialog = ref(null)
watch(dialog, el => el?.showModal())
const selections = ref({})

const unresolvedGroups = computed(() => {
  const qualifiers = Number(props.qualifiersPerGroup || props.standingsData?.qualifiersPerGroup || 0)
  const source = Array.isArray(props.standingsData?.groups) ? props.standingsData.groups : []
  return source
    .map((group) => {
      const groupNo = Number(group?.groupNo ?? group?.group_no)
      const rows = Array.isArray(group?.standings) ? group.standings : []
      const candidates = rows.filter((standing) => standing?.tieUnresolved === true)
      if (!candidates.length) return null
      // 已自动占用的出线名额 = 已出线且非待裁定者的名次槽位
      const usedSlots = rows
        .filter((standing) => standing?.qualified === true && standing?.tieUnresolved !== true)
        .map((standing) => Number(standing.rank))
        .filter((rank) => Number.isFinite(rank) && rank > 0)
      const availableSlots = []
      for (let slot = 1; slot <= qualifiers; slot += 1) {
        if (!usedSlots.includes(slot)) availableSlots.push(slot)
      }
      return {
        groupNo,
        candidates,
        availableSlots,
        remainingSlots: Math.max(availableSlots.length, 1),
      }
    })
    .filter(Boolean)
})

const selectionComplete = computed(() => {
  return unresolvedGroups.value.length > 0
    && unresolvedGroups.value.every((group) => selectedIds(group.groupNo).length === group.remainingSlots)
})

function selectedIds(groupNo) {
  return selections.value[groupNo] || []
}

function selectedCount(groupNo) {
  return selectedIds(groupNo).length
}

function isSelected(groupNo, playerId) {
  return selectedIds(groupNo).includes(playerId)
}

function toggleCandidate(group, playerId) {
  if (props.saving) return
  const current = selectedIds(group.groupNo)
  if (current.includes(playerId)) {
    selections.value = { ...selections.value, [group.groupNo]: current.filter((id) => id !== playerId) }
    return
  }
  if (current.length >= group.remainingSlots) return
  selections.value = { ...selections.value, [group.groupNo]: [...current, playerId] }
}

/** 与小程序 groups.vue 同口径：被选中者按顺序填入空余名次槽位 */
function buildOverrides() {
  const overrides = []
  for (const group of unresolvedGroups.value) {
    selectedIds(group.groupNo).forEach((playerId, index) => {
      const slot = group.availableSlots[index]
      if (slot) overrides.push({ groupNo: group.groupNo, rankSlot: slot, playerId })
    })
  }
  return overrides
}

function handleClose() {
  if (props.saving) return
  dialog.value?.close()
  emit('close')
}

watch(
  () => props.visible,
  (visible) => {
    if (visible) {
      const initial = {}
      for (const group of unresolvedGroups.value) {
        initial[group.groupNo] = []
      }
      selections.value = initial
    }
  },
  { immediate: true },
)
</script>

<style scoped>
dialog { padding: 0; border: none; border-radius: 16px; color: var(--text); background: var(--panel-solid); max-width: 94vw; max-height: 88vh; }
dialog::backdrop { background: #001f1980; }
.qualification-modal { max-width: 92vw; }
</style>
