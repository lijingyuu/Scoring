<template>
  <button
    class="secondary-action small"
    type="button"
    :disabled="generating"
    @click="openPreview"
  >
    预览并生成淘汰赛
  </button>
  <!-- 淘汰赛预览 → 确认生成 -->
  <KnockoutPreviewModal
    :visible="previewVisible"
    :preview="previewData"
    :loading="previewLoading"
    :generating="generating"
    :error="previewError"
    @close="close"
    @confirm="confirmGenerateKnockout"
  />
</template>

<script setup>
import { onUnmounted, ref } from 'vue'
import KnockoutPreviewModal from './KnockoutPreviewModal.vue'
import { generateTournamentKnockout, previewTournamentKnockout } from '../../services/api'

const props = defineProps({ tournamentId: String, divisionId: String })
const emit = defineEmits(['generated', 'stale'])

let request = 0
onUnmounted(() => { request++ })
function close() {
  if (generating.value) return
  request++
  previewVisible.value = false
  if (previewError.value) emit('stale')
}

const generating = ref(false)

// 淘汰赛预览弹窗状态
const previewVisible = ref(false)
const previewLoading = ref(false)
const previewData = ref(null)
const previewError = ref('')

/** 先拉预览再弹窗确认，确认后才真正 generate */
async function openPreview() {
  if (previewVisible.value) return
  const current = ++request
  previewVisible.value = true
  previewError.value = ''
  previewData.value = null
  previewLoading.value = true
  try {
    const data = await previewTournamentKnockout(props.tournamentId, props.divisionId)
    if (request !== current) return
    if (!data?.previewVersion) throw new Error('预览版本不可用，请刷新后重试')
    previewData.value = data
  } catch (err) {
    if (request === current) previewError.value = err?.message || '获取淘汰赛预览失败'
  } finally {
    if (request === current) previewLoading.value = false
  }
}

async function confirmGenerateKnockout() {
  if (generating.value || !previewData.value?.previewVersion || previewError.value) return
  const current = request
  generating.value = true
  previewError.value = ''
  try {
    await generateTournamentKnockout(props.tournamentId, props.divisionId, previewData.value.previewVersion)
    if (current !== request) return
    previewVisible.value = false
    emit('generated')
  } catch (err) {
    previewError.value = err?.message || '生成淘汰赛失败'
  } finally {
    generating.value = false
  }
}

</script>
