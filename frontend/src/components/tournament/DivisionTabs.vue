<template>
  <view v-if="rows.length" class="division-tabs">
    <view v-for="(row, rowIndex) in rows" :key="'d-row-' + rowIndex" class="division-row">
      <view
        v-for="division in row"
        :key="division.divisionId || division.id || division.name"
        class="division-chip"
        :class="{ 'is-on': isActive(division) }"
        hover-class="division-chip--pressed"
        @tap="emit('switch', division)"
      >
        <text class="division-chip__name">{{ division.name || '组别' }}</text>
        <text class="division-chip__meta">{{ metaText(division) }}</text>
      </view>
    </view>
  </view>
</template>

<script setup>
import { computed } from 'vue'
import { balancedRows } from '@/utils/balanced-rows'
import { tournamentTypeLabel } from '@/utils/display'

const props = defineProps({
  divisions: { type: Array, default: () => [] },
  activeId: { type: [String, Number], default: '' },
})

const emit = defineEmits(['switch'])

const rows = computed(() => balancedRows(props.divisions, 4))

function isActive(division) {
  return String(division?.divisionId || division?.id || '') === String(props.activeId || '')
}

function metaText(division) {
  return [
    tournamentTypeLabel(division.tournamentType, division.roundRobinRounds),
    Number(division.playerCount) > 0 ? `${Number(division.playerCount)} 人` : '',
  ].filter(Boolean).join(' · ')
}
</script>
