<template>
  <section v-if="rows.length" class="attention" aria-label="赛事动态">
    <header>
      <h2><UiIcon name="court" :size="21" />{{ urgency(rows[0].division) < 3 ? '需要关注' : '赛事进展' }}</h2>
      <button v-if="rows.length > 3" class="text-action" :aria-expanded="expanded" @click="expanded = !expanded">
        {{ expanded ? '收起' : '展开全部 ' + rows.length + ' 个组别' }}
      </button>
    </header>
    <RouterLink v-for="{ item, division: d } in visible" :key="d.divisionId" :to="entryRoute(item, d)" class="focus-row">
      <strong>{{ item.name }}</strong>
      <span class="context">{{ [d.name, phaseText(d)].filter(Boolean).join(' · ') }}</span>
      <span class="signal" :class="{ warn: urgency(d) < 2 }">
        <UiIcon v-if="urgency(d) < 2" name="alert" :size="16" />{{ details(d) }}
      </span>
      <span class="count">{{ progressText(d) }}</span>
      <span class="go">{{ d.pointMode ? '查看现场' : '查看赛况' }} <UiIcon name="arrow" :size="16" /></span>
    </RouterLink>
  </section>
</template>

<script setup>
import { computed, ref } from 'vue'
import UiIcon from '../UiIcon.vue'
import { details, entryRoute, needsAttention, phaseText, progressText, urgency } from '../../utils/workbench'

const props = defineProps({ items: { type: Array, required: true } })
const expanded = ref(false)
const rows = computed(() => props.items.flatMap(item => item.divisions
  .filter(needsAttention).map(division => ({ item, division })))
  .sort((a, b) => urgency(a.division) - urgency(b.division)))
const visible = computed(() => expanded.value ? rows.value : rows.value.slice(0, 3))
</script>

<style scoped>
.attention { margin-bottom: 20px; border-radius: 14px; border: 1px solid var(--line); overflow: hidden; background: var(--panel-solid); }
header, h2, .signal, .go { display: flex; align-items: center; gap: 8px; }
header { padding: 0 22px; min-height: 50px; justify-content: space-between; background: rgba(var(--accent-rgb), .075); }
button { min-height: 44px; }
h2 { font-size: 17px; color: var(--accent); }
.focus-row { display: grid; grid-template-columns: minmax(0, 1.5fr) 1fr 1.25fr 145px auto; gap: 16px; align-items: center; padding: 13px 22px; color: var(--text); border-top: 1px solid var(--line); overflow-wrap: anywhere; }
.focus-row:hover { background: var(--panel); }
.signal, .go { font-size: 14px; font-weight: 600; color: var(--accent); }
.signal svg { flex: none; }
.warn { color: var(--warn-ink); }
.context, .count { color: var(--muted); font-size: 14px; }
@media(max-width: 900px) {
  .focus-row { grid-template-columns: 1fr auto; gap: 4px 12px; padding: 12px 15px; }
  .focus-row strong { grid-column: 1/-1; }
  header { padding-inline: 15px; }
  .count { grid-area: 2/2; text-align: right; }
  .go { justify-self: end; }
  .context, .count, .signal, .go { font-size: 13px; }
}
</style>
