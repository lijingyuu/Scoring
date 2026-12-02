<template>
  <AppShell :padded="true">
    <CreateHero
      ghost="03"
      eyebrow="RANKING / CUSTOM"
      title="自定义排名"
      topbar-title="自定义排名"
      @back="goBack"
    />

    <view class="create-body">
      <text v-if="localError" class="create-error">{{ localError }}</text>

      <view class="form-section">
        <view class="form-section__head">
          <view>
            <text class="eyebrow">PRIORITY</text>
            <text class="form-section__title display">已选优先级</text>
          </view>
          <text class="rank-mode">{{ modeLabel }}</text>
        </view>

        <view v-if="selectedCriteria.length" class="rank-selected">
          <view
            v-for="(item, index) in selectedCriteria"
            :key="item.value"
            class="rank-chip"
            hover-class="choice-card--pressed"
            @tap="toggleCriterion(item.value)"
          >
            <text class="rank-chip__index num">{{ pad2(index + 1) }}</text>
            <text>{{ item.label }}</text>
          </view>
        </view>
        <view v-else class="criterion-empty">
          尚未选择指标
        </view>
      </view>

      <view class="form-section">
        <view class="form-section__head">
          <view>
            <text class="eyebrow">CRITERIA</text>
            <text class="form-section__title display">可选指标</text>
          </view>
          <text class="form-section__count num">{{ selectedCriteria.length }} 项</text>
        </view>

        <view v-for="group in criterionGroups" :key="group.title" class="criterion-group">
          <text class="criterion-group__title">{{ group.title }}</text>
          <view class="criterion-grid">
            <view
              v-for="item in group.items"
              :key="item.value"
              class="criterion-chip"
              :class="{ 'is-active': isSelected(item.value) }"
              hover-class="choice-card--pressed"
              @tap="toggleCriterion(item.value)"
            >
              {{ item.label }}
            </view>
          </view>
        </view>
      </view>
    </view>

    <AppDock solid>
      <template #meta>
        <text>已选 {{ selectedCriteria.length }} 项</text>
      </template>
      <view class="btn btn--paper" hover-class="btn--pressed" @tap="clearSelected">
        <text class="btn__text">清空</text>
      </view>
      <view class="btn btn--accent" hover-class="btn--pressed" @tap="save">
        <text class="btn__text">保存</text>
      </view>
    </AppDock>
  </AppShell>
</template>

<script setup>
import { computed, ref } from 'vue'
import { onBackPress, onLoad } from '@dcloudio/uni-app'
import AppDock from '@/components/layout/AppDock.vue'
import AppShell from '@/components/layout/AppShell.vue'
import CreateHero from '@/components/create/CreateHero.vue'
import { useCreateRankingController } from '@/features/create-ranking/controller'
import {
  RELAY_RANKING_MODE,
  STANDARD_RANKING_MODE,
  TEAM_RANKING_MODE,
} from '@/utils/ranking-options'
import { pad2 } from '@/utils/report-display'

const controller = useCreateRankingController()
const {
  state,
  criterionGroups,
  selectedCriteria,
  actions,
} = controller

const localError = ref('')

const modeLabel = computed(() => {
  if (state.mode === TEAM_RANKING_MODE) return '团体赛'
  if (state.mode === RELAY_RANKING_MODE) return '接力赛'
  return '个人赛'
})

function isSelected(value) {
  return actions.isSelected(value)
}

function toggleCriterion(value) {
  localError.value = ''
  actions.toggleCriterion(value)
}

function clearSelected() {
  localError.value = ''
  actions.clearSelected()
}

function save() {
  localError.value = ''
  const result = actions.saveCustomRanking()
  if (result?.ok === false) {
    localError.value = result.error || '请至少选择 1 个指标'
    uni.showToast({ title: localError.value, icon: 'none' })
  }
}

function goBack() {
  actions.goBack()
}

onLoad((options = {}) => {
  controller.onLoad(options)
})

onBackPress(() => {
  actions.goBack()
  return true
})
</script>
