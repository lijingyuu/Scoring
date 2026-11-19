<template>
  <div class="ev-drawer">
    <div v-for="(item, i) in items" :key="i" class="ev-item">
      <div class="ev-head muted">{{ item.caption }}</div>
      <blockquote v-for="(entry, k) in item.evidence" :key="k" class="ev-quote">
        <span class="ev-src mono">{{ headOf(entry) }}</span>
        <span class="ev-text">“{{ entry.quote }}”</span>
      </blockquote>
      <p v-if="!item.evidence || !item.evidence.length" class="muted ev-empty">
        {{ item.emptyText || '该字段无出处（补录或系统默认，不入锚定）' }}
      </p>
    </div>
  </div>
</template>

<script setup>
// evidence 出处抽屉：source(page/sheet/row) + ref + quote（归一化锚定，Schema §3）。
import { evidenceHead } from '../../utils/aiImportDraft'

defineProps({
  items: { type: Array, default: () => [] }, // [{ caption, evidence: [{source,ref,quote,sheet}] }]
})

function headOf(entry) {
  const head = evidenceHead(entry)
  return head ? `出处 · ${head}` : '出处'
}
</script>

<style scoped>
.ev-drawer {
  border-left: 3px solid var(--muted);
  background: var(--panel-strong);
  padding: 8px 10px;
  margin: 6px 0;
  font-size: 12.5px;
}
.ev-item + .ev-item {
  margin-top: 8px;
}
.ev-head {
  font-family: Consolas, 'Courier New', monospace;
  font-size: 11.5px;
}
.ev-quote {
  margin: 5px 0 0;
  padding: 5px 9px;
  border-left: 3px solid var(--warn-gold);
  background: var(--panel);
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.ev-src {
  font-size: 11px;
  color: var(--muted);
}
.ev-text {
  font-size: 13px;
}
.ev-empty {
  margin: 4px 0 0;
  font-size: 12px;
}
.mono {
  font-family: Consolas, 'Courier New', monospace;
}
</style>
