<template>
  <AppShell :padded="true">
    <view class="rp">
      <view v-if="state.loading" class="rp-loading">
        <view class="rp-loading__top">
          <AppTopbar :brand="false" title="战报" :back="true" @back="goBack" />
        </view>
        <view class="rp-loading__body">
          <UiSkeleton :lines="6" />
        </view>
      </view>

      <view v-else-if="state.error" class="rp-loading">
        <view class="rp-loading__top">
          <AppTopbar :brand="false" title="战报" :back="true" @back="goBack" />
        </view>
        <view class="rp-loading__body">
          <UiError
            code="!"
            title="战报没有拿到"
            :description="errorMessage"
            action-text="重新加载"
            @action="reload"
          />
        </view>
      </view>

      <template v-else>
        <ReportHero
          :tags="heroTags"
          :status-label="sealed ? '已封存' : '未封存'"
          :status-tone="sealed ? 'archive' : 'soon'"
          :title="title"
          :meta="meta"
          :left-name="leftName"
          :right-name="rightName"
          :left-score="scoreLeft"
          :right-score="scoreRight"
          :winner-side="state.winnerSide"
          :winner-name="winnerName"
        >
          <template #topbar>
            <AppTopbar tone="onBlock" :brand="false" :theme="false" title="战报" :back="true" @back="goBack">
              <template #right>
                <view class="icon-btn icon-btn--ink icon-btn--sm" hover-class="icon-btn--pressed" @tap="openThemeSheet">
                  <UiIcon name="theme" :size="15" tone="onBlock" />
                </view>
                <button class="icon-btn icon-btn--ink icon-btn--sm" open-type="share">
                  <UiIcon name="share" :size="15" tone="onBlock" />
                </button>
              </template>
            </AppTopbar>
          </template>
        </ReportHero>

        <view class="rp-body">
          <view class="rp-section">
            <view class="rp-section__head">
              <view>
                <text class="eyebrow">TEAM ITEMS</text>
                <text class="rp-section__title display">项目比分</text>
              </view>
              <text class="rp-section__count">{{ itemCount }}</text>
            </view>
            <TeamItemList :items="items" />
          </view>

          <view id="rp-sign" class="rp-section">
            <view class="rp-section__head">
              <view>
                <text class="eyebrow">SIGN-OFF / LOCK</text>
                <text class="rp-section__title display">签名确认</text>
              </view>
              <text class="rp-section__count">{{ signCount }}</text>
            </view>
            <SignatureList
              :items="signatureItems"
              date-label="日期"
              :date-text="state.matchDateText"
              :date-hint="dateHint"
              @sign="onSign"
              @date="onDate"
            />
          </view>

          <view v-if="isArchived" class="rp-foot">赛事已归档，战报仅供查看。</view>
        </view>

        <AppDock solid>
          <template #meta>
            <text>战报状态 / <text class="dock-meta__strong">{{ stateLabel }}</text></text>
            <text>{{ stateHint }}</text>
          </template>
          <template v-if="sealed">
            <view
              class="btn btn--accent"
              :class="{ 'btn--disabled': exportGenerating }"
              hover-class="btn--pressed"
              @tap="generateTable"
            >
              <text class="btn__text">{{ exportGenerating ? '生成中...' : '生成表格' }}</text>
            </view>
            <button class="btn btn--paper" open-type="share">
              <text class="btn__text">分享</text>
            </button>
          </template>
          <UiButton v-else variant="accent" :loading="primaryLoading" @tap="onPrimary">{{ primaryLabel }}</UiButton>
          <UiButton variant="paper" @tap="goBack">返回</UiButton>
        </AppDock>

        <ReportOverlays
          :auth-active="state.auth.active"
          :auth-loading="state.auth.loading"
          :seal-visible="state.pendingDecision === 'confirm-seal'"
          :sealing="state.sealSaving"
          :notice-visible="state.notice === 'report-sealed'"
          @auth-cancel="cancelRefereeAuth"
          @auth-submit="submitReferee"
          @seal-confirm="confirmSeal"
          @seal-defer="deferSeal"
          @notice-close="dismissNotice"
        />

        <ReportExportPreview
          :visible="exportPreviewVisible"
          :image-path="exportPreviewPath"
          :saving="exportSaving"
          @save="saveTableImage"
          @close="closeExportPreview"
        />

        <canvas id="report-export" canvas-id="report-export" class="rp-export-canvas" />
      </template>
    </view>
  </AppShell>
</template>

<script setup>
import { computed, reactive } from 'vue'
import { onBackPress, onLoad, onShareAppMessage, onShareTimeline } from '@dcloudio/uni-app'
import AppDock from '@/components/layout/AppDock.vue'
import AppShell from '@/components/layout/AppShell.vue'
import AppTopbar from '@/components/layout/AppTopbar.vue'
import ReportHero from '@/components/report/ReportHero.vue'
import ReportExportPreview from '@/components/report/ReportExportPreview.vue'
import ReportOverlays from '@/components/report/ReportOverlays.vue'
import SignatureList from '@/components/report/SignatureList.vue'
import TeamItemList from '@/components/report/TeamItemList.vue'
import UiButton from '@/components/ui/UiButton.vue'
import UiError from '@/components/ui/UiError.vue'
import UiIcon from '@/components/ui/UiIcon.vue'
import UiSkeleton from '@/components/ui/UiSkeleton.vue'
import { useTournamentTeamRecordController } from '@/features/tournament-team-record/controller'
import { useDemoTeamRecordController } from '@/pages/dev/mock-record'
import { useReportExport } from '@/composables/useReportExport'
import { openThemeSheet } from '@/store/theme'
import { MOCK_ENABLED } from '@/utils/demo'
import { buildTeamReportModel } from '@/utils/report-export/model'
import { toUserMessage } from '@/utils/user-message'
import {
  pad2,
  reportPrimaryLabel,
  reportStateHint,
  reportStateLabel,
  signatureCount,
  winnerText,
} from '@/utils/report-display'

const controller = MOCK_ENABLED
  ? useDemoTeamRecordController()
  : useTournamentTeamRecordController()
const state = reactive(controller.state)

const {
  generating: exportGenerating,
  previewVisible: exportPreviewVisible,
  previewPath: exportPreviewPath,
  saving: exportSaving,
  generate: generateTable,
  save: saveTableImage,
  close: closeExportPreview,
} = useReportExport(() => buildTeamReportModel({
  tournamentName: state.tournamentName,
  tournamentInfo: state.tournamentInfo,
  stageText: state.stageText,
  matchDateText: state.matchDateText,
  record: state.record,
  items: state.sortedItems,
  leftTeamWins: state.leftTeamWins,
  rightTeamWins: state.rightTeamWins,
  teamMatchTemplate: state.teamMatchTemplate,
  reportSignatures: state.reportSignatures,
}))

const leftName = computed(() => state.record?.leftTeam?.name || 'A队')
const rightName = computed(() => state.record?.rightTeam?.name || 'B队')
const sealed = computed(() => !!state.isReportSealed)
const isArchived = computed(() => !!state.tournamentInfo?.archived)
const errorMessage = computed(() => toUserMessage(state.error, '加载团体赛战报失败，请稍后重试'))

const title = computed(() => state.tournamentName || '羽毛球团体赛战报')

const items = computed(() => (
  (state.sortedItems || []).map((item) => ({
    key: item.id || 'item-' + item.displayOrder,
    no: item.displayOrder,
    name: item.itemName || item.itemCode || '',
    leftName: leftName.value,
    rightName: rightName.value,
    leftMembers: item.leftMembers,
    rightMembers: item.rightMembers,
    leftWins: item.childLeftGameWins,
    rightWins: item.childRightGameWins,
    scoreDisplay: item.childScoreDisplay,
    winnerSide: item.winnerSide || '',
    winnerText: winnerText(item.winnerSide, leftName.value, rightName.value),
    pending: !item.winnerSide,
  }))
))

const itemsCount = computed(() => items.value.length)

const templateShort = computed(() => {
  const template = Number(state.teamMatchTemplate || 0)
  if (template === 1) return '苏迪曼杯式'
  if (template === 2) return '人员流转追分'
  if (template === 3) return '自定义 ' + itemsCount.value + ' 项'
  return '团体赛'
})

const heroTags = computed(() => {
  const tags = [{ label: '羽毛球', tone: 'paper' }]
  if (state.stageText) tags.push({ label: state.stageText, tone: 'sand' })
  tags.push({ label: templateShort.value, tone: 'sand' })
  return tags
})

const meta = computed(() => [
  state.matchDateText || '日期待确认',
  state.stageText,
  state.tournamentInfo?.location,
].filter(Boolean))

const scoreLeft = computed(() => String(Number(state.leftTeamWins || 0)))
const scoreRight = computed(() => String(Number(state.rightTeamWins || 0)))

const winnerName = computed(() => {
  if (state.winnerSide === 'left') return leftName.value
  if (state.winnerSide === 'right') return rightName.value
  return ''
})

const itemCount = computed(() => pad2(itemsCount.value) + ' ITEMS')

const signatureItems = computed(() => {
  const editable = !!state.reportEditAllowed
  return [
    {
      key: 'leftCaptain',
      role: 'A队队长',
      roleEn: 'CAPTAIN A',
      name: leftName.value,
      hint: sideHint('left'),
      signature: state.reportSignatures.leftCaptain,
      locked: sealed.value,
      editable,
    },
    {
      key: 'rightCaptain',
      role: 'B队队长',
      roleEn: 'CAPTAIN B',
      name: rightName.value,
      hint: sideHint('right'),
      signature: state.reportSignatures.rightCaptain,
      locked: sealed.value,
      editable,
    },
    {
      key: 'referee',
      role: '裁判',
      roleEn: 'REFEREE',
      name: '裁判签名',
      hint: editable ? '点击后手写签名' : '需裁判验证后签名',
      signature: state.reportSignatures.referee,
      locked: sealed.value,
      editable,
    },
  ]
})

const signedCount = computed(() => signatureItems.value.filter((item) => !!item.signature).length)
const signCount = computed(() => signatureCount(signedCount.value, signatureItems.value.length))

const dateHint = computed(() => {
  if (sealed.value) return '战报已封存，日期已锁定'
  if (state.matchDateText) return '日期已确认，不能修改'
  return '点击填入今天，确认后锁定'
})

const stateLabel = computed(() => reportStateLabel({
  sealed: sealed.value,
  complete: !!state.reportComplete,
  editAllowed: !!state.reportEditAllowed,
}))

const stateHint = computed(() => reportStateHint({
  sealed: sealed.value,
  complete: !!state.reportComplete,
  editAllowed: !!state.reportEditAllowed,
  archived: isArchived.value,
}))

const primaryLabel = computed(() => reportPrimaryLabel({
  sealed: sealed.value,
  complete: !!state.reportComplete,
  editAllowed: !!state.reportEditAllowed,
  saving: !!state.sealSaving,
}))

const primaryLoading = computed(() => !!state.sealSaving || !!state.signSaving)

function sideHint(side) {
  if (!state.winnerSide) return '胜方待确认'
  return state.winnerSide === side ? '胜方' : '负方'
}

function reload() {
  controller.actions.loadRecord()
}

function goBack() {
  controller.actions.goBack()
}

function onSign(key) {
  controller.actions.openSignature(key)
}

function onDate() {
  controller.actions.fillTodayDate()
}

function onPrimary() {
  if (sealed.value) return
  if (!state.reportComplete) {
    uni.pageScrollTo({ selector: '#rp-sign', duration: 280 })
    return
  }
  controller.actions.promptSealReport(true)
}

function submitReferee(password) {
  controller.actions.doRefereeAuth(password)
}

function cancelRefereeAuth() {
  controller.actions.cancelRefereeAuth()
}

function confirmSeal() {
  controller.actions.confirmSealReport()
}

function deferSeal() {
  controller.actions.deferSealReport()
}

function dismissNotice() {
  controller.actions.dismissNotice()
}

onLoad((options = {}) => {
  controller.onLoad(options)
})

onBackPress(() => controller.onBackPress())

onShareAppMessage(() => controller.actions.buildShareAppMessage())

onShareTimeline(() => controller.actions.buildShareTimeline())
</script>

<style scoped>
.rp-loading__top {
  padding: var(--status-bar-height) var(--gutter) 0;
}

.rp-loading__body {
  padding: 20px var(--gutter);
}
</style>
