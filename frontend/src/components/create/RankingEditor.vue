<template>
  <view class="ranking-inline">
    <view v-if="selectedItems.length" class="rank-selected">
      <view v-for="(row, rowIndex) in selectedRows" :key="'selected-' + rowIndex" class="rank-row">
        <view
          v-for="item in row"
          :key="item.value"
          class="rank-chip"
          hover-class="choice-card--pressed"
          @tap="emit('toggle', item.value)"
        >
          <text class="rank-chip__index num">{{ pad2(item.order) }}</text>
          <text>{{ item.label }}</text>
        </view>
      </view>
    </view>
    <view v-else class="criterion-empty">
      尚未选择指标
    </view>

    <view v-for="group in groupRows" :key="group.title" class="criterion-group">
      <text class="criterion-group__title">{{ group.title }}</text>
      <view v-for="(row, rowIndex) in group.rows" :key="group.title + '-' + rowIndex" class="criterion-row">
        <view
          v-for="item in row"
          :key="item.value"
          class="criterion-chip"
          :class="{ 'is-active': priorities.includes(item.value) }"
          hover-class="choice-card--pressed"
          @tap="emit('toggle', item.value)"
        >
          {{ item.label }}
        </view>
      </view>
    </view>

    <view class="ranking-inline__foot">
      <text class="ranking-inline__count">已选 {{ selectedItems.length }} 项</text>
      <text class="text-link" @tap="emit('clear')">清空</text>
    </view>
  </view>
</template>

<script setup>
import { computed } from 'vue'
import { balancedRows } from '@/utils/balanced-rows'
import { getCriterionLabel } from '@/utils/ranking-options'
import { pad2 } from '@/utils/report-display'

const props = defineProps({
  priorities: { type: Array, default: () => [] },
  groups: { type: Array, default: () => [] },
})

const emit = defineEmits(['toggle', 'clear'])

const selectedItems = computed(() => (
  (props.priorities || []).map((value, index) => ({
    value,
    label: getCriterionLabel(value),
    order: index + 1,
  }))
))

const selectedRows = computed(() => balancedRows(selectedItems.value, 4))

const groupRows = computed(() => (
  (props.groups || []).map((group) => ({
    ...group,
    rows: balancedRows(group.items || [], 3),
  }))
))
</script>
