<template>
  <div v-if="visible" class="modal-overlay" @click.self="handleCancel">
    <section class="message-modal" :class="{ 'is-danger': danger }" role="dialog" aria-modal="true">
      <h2>{{ title }}</h2>
      <p v-for="(line, index) in messageLines" :key="index">{{ line }}</p>
      <p v-if="error" class="modal-error-text">{{ error }}</p>
      <div class="message-modal-actions">
        <button class="ghost-action" type="button" :disabled="loading" @click="handleCancel">
          {{ cancelText }}
        </button>
        <button
          class="secondary-action"
          :class="{ 'danger-action': danger }"
          type="button"
          :disabled="loading"
          @click="emit('confirm')"
        >
          {{ loading ? '处理中…' : confirmText }}
        </button>
      </div>
    </section>
  </div>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  visible: { type: Boolean, default: false },
  title: { type: String, required: true },
  /** string 或 string[]，每条一行 */
  message: { type: [String, Array], default: '' },
  confirmText: { type: String, default: '确定' },
  cancelText: { type: String, default: '取消' },
  danger: { type: Boolean, default: false },
  loading: { type: Boolean, default: false },
  /** 提交后端校验失败的原样 message */
  error: { type: String, default: '' },
})

const emit = defineEmits(['confirm', 'cancel'])

const messageLines = computed(() => {
  if (Array.isArray(props.message)) return props.message.filter(Boolean)
  return props.message ? [props.message] : []
})

function handleCancel() {
  if (props.loading) return
  emit('cancel')
}
</script>
