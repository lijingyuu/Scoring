<template>
  <view class="tournament-row-lift lift" :class="{ 'lift--none': mode === 'archived' }">
    <view
      class="tournament-row"
      :class="{ 'is-archived': mode === 'archived' }"
      hover-class="tournament-row--pressed"
      @tap="emit('open')"
    >
      <view class="tournament-row__index">
        <text class="tournament-row__no num">{{ pad2(index + 1) }}</text>
        <text class="tournament-row__code">{{ indexCode }}</text>
      </view>

      <view class="tournament-row__body">
        <view class="tournament-row__tags">
          <UiTag :tone="sportTone">{{ sportLabel(item.sportType) }}</UiTag>
          <UiStatus :tone="statusToneValue" :label="statusText" :pulse="false" />
        </view>

        <text class="tournament-row__title display-dynamic">{{ item.name }}</text>

        <view v-if="metaParts.length" class="tournament-row__meta">
          <template v-for="(part, partIndex) in metaParts" :key="partIndex">
            <view v-if="partIndex > 0" class="tournament-row__dot" />
            <text class="tournament-row__meta-text">{{ part }}</text>
          </template>
        </view>

        <view class="tournament-row__foot">
          <text class="tournament-row__count">
            <text class="tournament-row__count-num num">{{ pad2(item.divisionCount || 0) }}</text> 组别
          </text>
          <text v-if="ruleText" class="tournament-row__rule num">{{ ruleText }}</text>
        </view>
      </view>

      <view class="tournament-row__side">
        <view
          v-if="mode === 'favorites'"
          class="tournament-row__star"
          hover-class="tournament-row__star--pressed"
          @tap.stop="emit('favorite')"
        >
          <UiIcon
            :name="item.favorite ? 'starFill' : 'star'"
            :size="16"
            :tone="item.favorite ? 'accent' : 'muted'"
          />
        </view>
        <view
          v-else-if="mode === 'archived'"
          class="tournament-row__unarchive"
          hover-class="tournament-row__unarchive--pressed"
          @tap.stop="emit('unarchive')"
        >
          <text>取消归档</text>
        </view>
        <UiIcon v-else name="arrowRight" :size="16" tone="muted" />
      </view>
    </view>
  </view>
</template>

<script setup>
import { computed } from 'vue'
import UiIcon from '@/components/ui/UiIcon.vue'
import UiStatus from '@/components/ui/UiStatus.vue'
import UiTag from '@/components/ui/UiTag.vue'
import {
  pad2,
  participantLabel,
  ruleSummary,
  sportLabel,
  statusLabel,
  statusTone,
  tournamentTypeLabel,
} from '@/utils/display'

const props = defineProps({
  item: { type: Object, required: true },
  mode: { type: String, default: 'favorites' },
  index: { type: Number, default: 0 },
})

const emit = defineEmits(['open', 'favorite', 'unarchive'])

const sportTone = computed(() => (Number(props.item.sportType) === 1 ? 'sand' : 'paper'))
const statusText = computed(() => (
  props.mode === 'archived' ? '已归档' : statusLabel(props.item.status)
))
const statusToneValue = computed(() => (
  props.mode === 'archived' ? 'ended' : statusTone(props.item.status)
))
const metaParts = computed(() => [
  props.item.location,
  tournamentTypeLabel(props.item.tournamentType, props.item.roundRobinRounds),
  participantLabel(props.item.participantType),
].filter(Boolean))
const ruleText = computed(() => ruleSummary(props.item))
const indexCode = computed(() => {
  if (props.mode === 'archived') return 'ARCH'
  return props.mode === 'created' ? 'OWN' : 'SAVED'
})
</script>
