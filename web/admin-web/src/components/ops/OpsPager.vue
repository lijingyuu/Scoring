<template>
  <div class="ops-pager">
    <span class="muted">共 {{ total }} 条 · 第 {{ page }}/{{ totalPages }} 页</span>
    <button class="ghost-action small" :disabled="page <= 1" @click="emit('change', page - 1)">上一页</button>
    <button class="ghost-action small" :disabled="page >= totalPages" @click="emit('change', page + 1)">下一页</button>
  </div>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  page: { type: Number, default: 1 },
  size: { type: Number, default: 20 },
  total: { type: Number, default: 0 },
})

const emit = defineEmits(['change'])

const totalPages = computed(() => {
  const size = props.size > 0 ? props.size : 20
  return Math.max(1, Math.ceil(props.total / size))
})
</script>

<style scoped>
.ops-pager {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 12px;
}
</style>
