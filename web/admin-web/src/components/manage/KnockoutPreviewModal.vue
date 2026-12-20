<template>
  <dialog v-if="visible" ref="dialog" aria-label="淘汰赛对阵预览" @cancel.prevent="handleClose" @click.self="handleClose">
    <section class="message-modal form-modal preview-modal">
      <h2>淘汰赛对阵预览</h2>
      <p class="muted">以下为按当前积分榜与排名规则预估的对阵，确认后才会正式生成签表。</p>

      <p v-if="error" class="error-text">{{ error }}</p>
      <p v-else-if="loading" class="muted">正在计算预览对阵…</p>

      <template v-else-if="preview">
        <!-- 预览接口会在前置校验失败时直接报错（未完赛/未决同分），能返回的 preview 必然已可生成，无需再列警示 -->
        <div v-if="matchRows.length" class="preview-match-list">
          <div v-for="row in matchRows" :key="row.slotIndex" class="preview-match-row">
            <span class="preview-slot-index">第 {{ row.slotIndex + 1 }} 场</span>
            <span class="preview-side">
              <strong>{{ row.leftName }}</strong>
              <small class="muted">{{ row.leftSource }}</small>
            </span>
            <span class="preview-vs">vs</span>
            <span class="preview-side">
              <strong>{{ row.rightName }}</strong>
              <small class="muted">{{ row.rightSource }}</small>
            </span>
          </div>
        </div>
        <p v-else class="muted">暂无可排签的出线名单。</p>

        <p class="muted preview-meta">
          签位数 {{ preview.knockoutSlots || '-' }} · 每组出线 {{ preview.qualifiersPerGroup || '-' }} 名
          · {{ preview.thirdPlaceEnabled ? '含季军赛' : '不设季军赛' }}
        </p>
      </template>

      <div class="message-modal-actions">
        <button class="ghost-action" type="button" :disabled="generating" @click="handleClose">再想想</button>
        <button
          class="secondary-action"
          type="button"
          :disabled="loading || generating || !canConfirm"
          @click="emit('confirm')"
        >
          {{ generating ? '生成中…' : '确认生成淘汰赛' }}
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
  preview: { type: Object, default: null },
  loading: { type: Boolean, default: false },
  generating: { type: Boolean, default: false },
  error: { type: String, default: '' },
})

const emit = defineEmits(['confirm', 'close'])

const dialog = ref(null)
watch(dialog, el => el?.showModal())

const matchRows = computed(() => {
  const matches = Array.isArray(props.preview?.matches) ? props.preview.matches : []
  return matches.map((match) => ({
    slotIndex: Number(match.slotIndex ?? 0),
    leftName: match.leftPlayer ? match.leftPlayer.playerName || '待定' : '轮空',
    rightName: match.rightPlayer ? match.rightPlayer.playerName || '待定' : '轮空',
    leftSource: sourceLabel(match.leftPlayer),
    rightSource: sourceLabel(match.rightPlayer),
  }))
})

const canConfirm = computed(() => {
  return !props.error && !!props.preview?.previewVersion && !!props.preview.matches?.length && !props.preview.hasUnresolvedTie && !!props.preview.allGroupMatchesFinished
})

function sourceLabel(participant) {
  if (!participant) return ''
  const seed = participant.seedRank ? ' · 种子第' + participant.seedRank + '位' : ''
  if (participant.groupNo) {
    const rankText = participant.groupRank ? `第${participant.groupRank}名` : ''
    return `${groupName(participant.groupNo)} ${rankText}`.trim() + seed
  }
  if (participant.seedRank) return `种子第${participant.seedRank}位`
  return ''
}

function handleClose() {
  if (props.generating) return
  dialog.value?.close()
  emit('close')
}
</script>

<style scoped>
dialog { padding: 0; border: none; border-radius: 16px; color: var(--text); background: var(--panel-solid); max-width: 94vw; max-height: 88vh; }
dialog::backdrop { background: #001f1980; }
.preview-modal { max-width: 92vw; }
</style>
