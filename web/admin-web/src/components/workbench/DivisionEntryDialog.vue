<template>
  <dialog ref="dialog" aria-labelledby="division-title" @close="$emit('close')">
    <h2 id="division-title">选择组别</h2>
    <p>{{ item.name }}</p>
    <RouterLink v-for="d in divisions" :key="d.divisionId" :to="entryRoute(item, d)">
      <span><strong>{{ d.name || '默认组别' }}</strong>
        <small>{{ [phaseText(d), details(d), progressText(d)].filter(Boolean).join(' · ') }}</small>
      </span>
      <b>{{ actionText(d) }} ›</b>
    </RouterLink>
    <button class="ghost-action" autofocus @click="dialog.close()">取消</button>
  </dialog>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { actionText, choiceOrder, details, entryRoute, phaseText, progressText } from '../../utils/workbench'
const props = defineProps({ item: { type: Object, required: true } })
defineEmits(['close'])
const dialog = ref(null)
const divisions = computed(() => choiceOrder(props.item.divisions, props.item.state))
onMounted(() => dialog.value.showModal())
</script>

<style scoped>
dialog { width: min(480px, 92vw); margin: auto; padding: 22px; max-height: 80dvh; overflow-y: auto; border: 1px solid var(--line); background: var(--panel-solid); color: var(--text); border-radius: 16px; overflow-wrap: anywhere; }
dialog::backdrop { background: rgb(0 20 16 / 46%); }
h2 { font-size: 20px; }
p, small { display: block; color: var(--muted); margin-block: 5px 12px; }
a { display: flex; align-items: center; justify-content: space-between; padding: 12px 0 0; gap: 14px; border-top: 1px solid var(--line); color: var(--heading); }
b { flex: none; font-size: 14px; color: var(--accent); }
button { width: 100%; margin-top: 12px; min-height: 44px; }
</style>
