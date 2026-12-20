<template>
  <nav class="tournament-nav" aria-label="赛事功能">
    <RouterLink
      v-for="item in items"
      :key="item.key"
      :to="item.to"
      :class="{ active: active === item.key }"
      :aria-current="active === item.key ? 'page' : undefined"
    >{{ item.label }}</RouterLink>
  </nav>
</template>

<script setup>
import { computed } from 'vue'
import { RouterLink } from 'vue-router'

const props = defineProps({
  tournamentId: { type: String, required: true },
  divisionId: { type: String, default: '' },
  active: { type: String, required: true },
})

const items = computed(() => {
  const query = props.divisionId ? { divisionId: String(props.divisionId) } : {}
  const base = `/tournaments/${encodeURIComponent(props.tournamentId)}`
  return [
    { key: 'overview', label: '赛事概览', to: { path: base, query } },
    { key: 'live', label: '现场看板', to: { path: base, query: { ...query, view: 'live' } } },
    { key: 'schedule', label: '赛程与排名', to: { path: `${base}/schedule`, query } },
    { key: 'manage', label: '赛事管理', to: { path: `${base}/schedule`, query: { ...query, view: 'manage' } } },
  ]
})
</script>

<style scoped>
.tournament-nav {
  display: flex;
  align-items: center;
  gap: 32px;
  min-width: 0;
  margin-bottom: 18px;
  overflow-x: auto;
  border-bottom: 1px solid var(--line);
}
.tournament-nav a {
  position: relative;
  display: inline-flex;
  flex: none;
  align-items: center;
  min-height: 44px;
  padding: 0 2px;
  color: var(--muted);
  font-size: 16px;
  font-weight: 650;
  white-space: nowrap;
}
.tournament-nav a:hover { color: var(--accent); }
.tournament-nav a.active { color: var(--accent); }
.tournament-nav a.active::after {
  position: absolute;
  inset: auto 0 0;
  height: 3px;
  border-radius: 3px 3px 0 0;
  background: var(--accent);
  content: '';
}
@media (max-width: 599px) {
  .tournament-nav { gap: 0; margin-bottom: 14px; }
  .tournament-nav a {
    flex: 1 1 0;
    justify-content: center;
    min-width: 0;
    padding-inline: 0;
    font-size: 13px;
  }
}
</style>
