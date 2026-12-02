<template>
  <AppShell :padded="true">
    <view class="rp">
      <view v-if="loading" class="rp-loading">
        <view class="rp-loading__top">
          <AppTopbar :brand="false" title="战报" :back="true" @back="goBack" />
        </view>
        <view class="rp-loading__body">
          <UiSkeleton :lines="6" />
        </view>
      </view>

      <view v-else-if="isError" class="rp-loading">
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
          ghost="SET"
          :tags="heroTags"
          :status-label="isReportSealed ? '已封存' : '未封存'"
          :status-tone="isReportSealed ? 'archive' : 'soon'"
          :title="title"
          :meta="meta"
          :left-name="leftName"
          :right-name="rightName"
          :left-score="scoreLeft"
          :right-score="scoreRight"
          :winner-side="winnerSide"
          :note="note"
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
                <text class="eyebrow">SET SCORES</text>
                <text class="rp-section__title display">局分</text>
              </view>
              <text class="rp-section__count">{{ setCount }}</text>
            </view>
            <GameScoreList :games="setGames" empty-text="比赛开始后，逐局比分会显示在这里。" />
          </view>

          <view v-if="detailGames.length" class="rp-section">
            <view class="rp-section__head">
              <view>
                <text class="eyebrow">ROTATION / TIMEOUT</text>
                <text class="rp-section__title display">局内记录</text>
              </view>
              <text class="rp-section__count">{{ detailCount }}</text>
            </view>

            <view class="rp-vb-list">
              <view
                v-for="game in detailGames"
                :key="'detail-' + game.gameNo"
                class="rp-vb"
                :class="{ 'is-pending': !game.played }"
              >
                <view class="rp-vb__head">
                  <text class="rp-vb__title display">{{ game.title || '第 ' + game.gameNo + ' 局' }}</text>
                  <UiStamp v-if="!game.played" tone="muted" :rotate="false">未进行</UiStamp>
                </view>

                <view v-if="game.coinToss" class="rp-vb__toss">{{ game.coinToss }}</view>

                <view class="rp-vb__courts">
                  <view class="rp-vb__court">
                    <text class="rp-vb__team">{{ game.leftTeamName }}</text>
                    <view class="rp-vb__grid">
                      <view
                        v-for="slot in game.leftRotationGrid"
                        :key="'l-' + game.gameNo + '-' + slot.slotIndex"
                        class="rp-vb__slot"
                        :class="{ 'is-slashed': slot.slashed }"
                      >
                        <text class="rp-vb__num num">{{ slot.primaryJerseyNumber || '--' }}</text>
                        <text v-if="slot.slashed" class="rp-vb__sub num">{{ slot.secondaryJerseyNumber || '--' }}</text>
                      </view>
                    </view>
                  </view>

                  <view class="rp-vb__court is-right">
                    <text class="rp-vb__team">{{ game.rightTeamName }}</text>
                    <view class="rp-vb__grid">
                      <view
                        v-for="slot in game.rightRotationGrid"
                        :key="'r-' + game.gameNo + '-' + slot.slotIndex"
                        class="rp-vb__slot"
                        :class="{ 'is-slashed': slot.slashed }"
                      >
                        <text class="rp-vb__num num">{{ slot.primaryJerseyNumber || '--' }}</text>
                        <text v-if="slot.slashed" class="rp-vb__sub num">{{ slot.secondaryJerseyNumber || '--' }}</text>
                      </view>
                    </view>
                  </view>
                </view>

                <view v-if="game.timeoutLines.length" class="rp-vb__timeouts">
                  <text v-for="(line, index) in game.timeoutLines" :key="'t-' + game.gameNo + '-' + index" class="rp-vb__timeout">{{ line }}</text>
                </view>
              </view>
            </view>
          </view>

          <view id="rp-sign" class="rp-section">
            <view class="rp-section__head">
              <view>
                <text class="eyebrow">SIGN-OFF / LOCK</text>
                <text class="rp-section__title display">签名确认</text>
              </view>
              <text class="rp-section__count">{{ signCount }}</text>
            </view>
            <SignatureList :items="signatureItems" @sign="onSign" />
          </view>

          <view v-if="isArchived" class="rp-foot">赛事已归档，战报仅供查看。</view>
        </view>

        <AppDock solid>
          <template #meta>
            <text>战报状态 / <text class="dock-meta__strong">{{ stateLabel }}</text></text>
            <text>{{ stateHint }}</text>
          </template>
          <template v-if="isReportSealed">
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
          :auth-active="refereeOpen"
          :auth-loading="authLoading"
          :seal-visible="pendingDecision === 'confirm-seal'"
          :sealing="sealSaving"
          @auth-cancel="cancelReferee"
          @auth-submit="submitReferee"
          @seal-confirm="confirmSeal"
          @seal-defer="deferSeal"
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
import { computed, ref } from 'vue'
import AppDock from '@/components/layout/AppDock.vue'
import AppShell from '@/components/layout/AppShell.vue'
import AppTopbar from '@/components/layout/AppTopbar.vue'
import GameScoreList from '@/components/report/GameScoreList.vue'
import ReportHero from '@/components/report/ReportHero.vue'
import ReportExportPreview from '@/components/report/ReportExportPreview.vue'
import ReportOverlays from '@/components/report/ReportOverlays.vue'
import SignatureList from '@/components/report/SignatureList.vue'
import UiButton from '@/components/ui/UiButton.vue'
import UiError from '@/components/ui/UiError.vue'
import UiIcon from '@/components/ui/UiIcon.vue'
import UiSkeleton from '@/components/ui/UiSkeleton.vue'
import UiStamp from '@/components/ui/UiStamp.vue'
import { useVolleyballRecordController } from '@/features/volleyball-record/controller'
import { useDemoVolleyballRecordController } from '@/pages/dev/mock-record'
import { useReportExport } from '@/composables/useReportExport'
import { showUiToast } from '@/composables/useUiToast'
import { openThemeSheet } from '@/store/theme'
import { MOCK_ENABLED } from '@/utils/demo'
import { buildVolleyballReportModel } from '@/utils/report-export/model'
import { buildGameStartSideMap, isSideSwappedForGame } from '@/utils/volleyball-sides'
import { toUserMessage } from '@/utils/user-message'
import {
  gameLabel,
  pad2,
  reportPrimaryLabel,
  reportStateHint,
  reportStateLabel,
  signatureCount,
  winnerText,
} from '@/utils/report-display'

const controller = MOCK_ENABLED
  ? useDemoVolleyballRecordController()
  : useVolleyballRecordController()

const {
  loading,
  isError,
  errorText,
  record,
  tournamentInfo,
  header,
  roster,
  renderGames,
  signatures,
  coinTossBlocks,
  fixedScores,
  isReportSealed,
  reportComplete,
  reportEditAllowed,
  authLoading,
  signSaving,
  sealSaving,
  pendingDecision,
  leftCaptainSignature,
  rightCaptainSignature,
  chiefRefereeSignature,
  assistantRefereeSignature,
} = controller

const {
  generating: exportGenerating,
  previewVisible: exportPreviewVisible,
  previewPath: exportPreviewPath,
  saving: exportSaving,
  generate: generateTable,
  save: saveTableImage,
  close: closeExportPreview,
} = useReportExport(() => buildVolleyballReportModel({
  header: header.value,
  record: record.value,
  tournamentInfo: tournamentInfo.value,
  roster: roster.value,
  renderGames: renderGames.value,
  coinTossBlocks: coinTossBlocks.value,
  fixedScores: fixedScores.value,
  lineupSnapshots: record.value?.lineupSnapshots,
  signatures: signatures.value,
  signatureImages: {
    leftCaptain: leftCaptainSignature.value,
    rightCaptain: rightCaptainSignature.value,
    chiefReferee: chiefRefereeSignature.value,
    assistantReferee: assistantRefereeSignature.value,
  },
}))

const refereeOpen = ref(false)

const leftName = computed(() => header.value?.leftTeamName || 'A队')
const rightName = computed(() => header.value?.rightTeamName || 'B队')
const isArchived = computed(() => !!tournamentInfo.value?.archived)
const errorMessage = computed(() => toUserMessage(errorText.value, '加载比赛记录失败，请稍后重试'))

const title = computed(() => {
  const full = header.value?.tournamentName || tournamentInfo.value?.name || '排球比赛记录'
  const division = record.value?.divisionName || ''
  if (division) {
    const index = full.lastIndexOf(division)
    if (index > 0) {
      const trimmed = full.slice(0, index).replace(/[·・\-—\s]+$/, '').trim()
      if (trimmed) return trimmed
    }
  }
  return full
})

const heroTags = computed(() => {
  const tags = [{ label: '排球', tone: 'paper' }]
  if (header.value?.matchTypeLabel) tags.push({ label: header.value.matchTypeLabel, tone: 'sand' })
  return tags
})

const meta = computed(() => [
  header.value?.matchTimeText || '时间待补充',
  record.value?.roundNum ? '第 ' + record.value.roundNum + ' 轮' : '',
  record.value?.divisionName,
].filter(Boolean))

const winnerSide = computed(() => record.value?.winnerSide || '')

const winnerName = computed(() => {
  if (winnerSide.value === 'left') return leftName.value
  if (winnerSide.value === 'right') return rightName.value
  return ''
})

const scoreLeft = computed(() => String(Number(header.value?.leftGameWins || 0)))
const scoreRight = computed(() => String(Number(header.value?.rightGameWins || 0)))

const note = computed(() => {
  const bestOf = Number(record.value?.bestOf || 0)
  if (bestOf > 0) return 'BEST OF ' + bestOf
  return header.value?.scoreSummaryText || ''
})

const setGames = computed(() => (
  (fixedScores.value || []).map((score, index) => {
    const gameNo = Number(score?.gameNo || index + 1)
    const left = score?.leftScore
    const right = score?.rightScore
    const decided = left !== null && left !== undefined && right !== null && right !== undefined && Number(left) !== Number(right)
    const side = decided ? (Number(left) > Number(right) ? 'left' : 'right') : ''
    return {
      key: 'set-' + gameNo,
      no: gameNo,
      label: gameLabel(gameNo),
      left,
      right,
      winnerSide: side,
      tag: side ? winnerText(side, leftName.value, rightName.value) : '',
    }
  })
))

const setCount = computed(() => pad2(setGames.value.length) + ' SETS')

const coinTossByGame = computed(() => {
  const map = {}
  for (const block of coinTossBlocks.value || []) {
    const gameNo = Number(block?.gameNo || 0)
    if (gameNo > 0 && block?.text) map[gameNo] = block.text
  }
  return map
})

const gameStartSideByGame = computed(() => buildGameStartSideMap(record.value?.events))

const detailGames = computed(() => (
  (renderGames.value || []).map((game) => {
    const gameNo = Number(game?.gameNo || 0)
    const swapped = isSideSwappedForGame(gameStartSideByGame.value, gameNo)
    const leftGrid = swapped ? game?.rightRotationGrid : game?.leftRotationGrid
    const rightGrid = swapped ? game?.leftRotationGrid : game?.rightRotationGrid
    return {
      gameNo,
      played: game?.played !== false,
      title: game?.title || '',
      coinToss: coinTossByGame.value[gameNo] || '',
      leftTeamName: swapped ? rightName.value : leftName.value,
      rightTeamName: swapped ? leftName.value : rightName.value,
      leftRotationGrid: Array.isArray(leftGrid) ? leftGrid : [],
      rightRotationGrid: Array.isArray(rightGrid) ? rightGrid : [],
      timeoutLines: Array.isArray(game?.timeoutLines) ? game.timeoutLines.slice(0, 4) : [],
    }
  })
))

const detailCount = computed(() => pad2(detailGames.value.length) + ' GAMES')

const signatureItems = computed(() => {
  const editable = !!reportEditAllowed.value
  const label = signatures.value || {}
  return [
    {
      key: 'leftCaptain',
      role: label.aCaptainLabel || 'A队队长',
      roleEn: 'CAPTAIN A',
      name: leftName.value,
      hint: editable ? '点击后手写签名' : '需裁判验证后签名',
      signature: leftCaptainSignature.value,
      locked: isReportSealed.value,
      editable,
    },
    {
      key: 'rightCaptain',
      role: label.bCaptainLabel || 'B队队长',
      roleEn: 'CAPTAIN B',
      name: rightName.value,
      hint: editable ? '点击后手写签名' : '需裁判验证后签名',
      signature: rightCaptainSignature.value,
      locked: isReportSealed.value,
      editable,
    },
    {
      key: 'chiefReferee',
      role: label.chiefRefereeLabel || '主裁',
      roleEn: 'CHIEF',
      name: label.chiefRefereeName || '主裁签名',
      hint: editable ? '点击后手写签名' : '需裁判验证后签名',
      signature: chiefRefereeSignature.value,
      locked: isReportSealed.value,
      editable,
    },
    {
      key: 'assistantReferee',
      role: label.assistantRefereeLabel || '副裁',
      roleEn: 'ASSISTANT',
      name: label.assistantRefereeName || '副裁签名',
      hint: editable ? '点击后手写签名' : '需裁判验证后签名',
      signature: assistantRefereeSignature.value,
      locked: isReportSealed.value,
      editable,
    },
  ]
})

const signedCount = computed(() => signatureItems.value.filter((item) => !!item.signature).length)
const signCount = computed(() => signatureCount(signedCount.value, signatureItems.value.length))

const stateLabel = computed(() => reportStateLabel({
  sealed: !!isReportSealed.value,
  complete: !!reportComplete.value,
  editAllowed: !!reportEditAllowed.value,
}))

const stateHint = computed(() => reportStateHint({
  sealed: !!isReportSealed.value,
  complete: !!reportComplete.value,
  editAllowed: !!reportEditAllowed.value,
  archived: isArchived.value,
  hasDate: false,
}))

const primaryLabel = computed(() => reportPrimaryLabel({
  sealed: !!isReportSealed.value,
  complete: !!reportComplete.value,
  editAllowed: !!reportEditAllowed.value,
  saving: !!sealSaving.value,
}))

const primaryLoading = computed(() => !!sealSaving.value || !!signSaving.value)

function reload() {
  controller.actions.loadRecord()
}

function goBack() {
  controller.actions.goBack()
}

async function onSign(target) {
  const result = controller.actions.startSignatureCapture(target)
  if (result?.reason === 'sealed') {
    showUiToast('战报已封存，签名不可修改')
    return
  }
  if (result?.reason === 'auth-required') {
    const allowed = await controller.actions.beginRefereeAuth('signature', target)
    if (allowed) refereeOpen.value = true
  }
}

async function onPrimary() {
  if (isReportSealed.value) return
  if (!reportComplete.value) {
    uni.pageScrollTo({ selector: '#rp-sign', duration: 280 })
    return
  }
  const result = controller.actions.requestSealReport()
  if (result?.reason === 'auth-required') {
    const allowed = await controller.actions.beginRefereeAuth('seal')
    if (allowed) refereeOpen.value = true
  }
}

async function submitReferee(password) {
  const ok = await controller.actions.verifyRefereePassword(password)
  if (ok) refereeOpen.value = false
}

function cancelReferee() {
  controller.actions.cancelPendingAction()
  refereeOpen.value = false
}

function confirmSeal() {
  controller.actions.confirmSealReport()
}

function deferSeal() {
  controller.actions.cancelDecision()
}
</script>

<style scoped>
.rp-loading__top {
  padding: var(--status-bar-height) var(--gutter) 0;
}

.rp-loading__body {
  padding: 20px var(--gutter);
}

.rp-vb-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.rp-vb {
  padding: 12px;
  background: var(--card);
  color: var(--text);
  clip-path: polygon(0 0, calc(100% - 12px) 0, 100% 12px, 100% 100%, 0 100%);
}

.rp-vb.is-pending {
  opacity: 0.72;
}

.rp-vb__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.rp-vb__title {
  font-size: 18px;
  line-height: 1.1;
  color: var(--text);
}

.rp-vb__toss {
  margin-top: 7px;
  padding: 7px 9px;
  background: var(--fill);
  color: var(--text);
  font-size: 10px;
  line-height: 1.5;
}

.rp-vb__courts {
  display: flex;
  gap: 8px;
  margin-top: 10px;
}

.rp-vb__court {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  gap: 5px;
}

.rp-vb__court.is-right {
  align-items: flex-end;
}

.rp-vb__team {
  overflow: hidden;
  max-width: 100%;
  font-size: 11px;
  font-weight: 700;
  color: var(--text);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.rp-vb__grid {
  display: grid;
  width: 100%;
  grid-template-columns: repeat(3, 1fr);
  gap: 3px;
}

.rp-vb__slot {
  position: relative;
  display: flex;
  min-height: 42px;
  align-items: center;
  justify-content: center;
  gap: 2px;
  background: var(--fill);
  color: var(--text);
}

.rp-vb__slot.is-slashed {
  background-image: linear-gradient(
    to bottom right,
    transparent calc(50% - 1px),
    var(--line-strong) calc(50% - 1px),
    var(--line-strong) calc(50% + 1px),
    transparent calc(50% + 1px)
  );
}

.rp-vb__slot.is-slashed .rp-vb__num {
  position: absolute;
  top: 4px;
  left: 7px;
  font-size: 18px;
}

.rp-vb__slot.is-slashed .rp-vb__sub {
  position: absolute;
  right: 7px;
  bottom: 4px;
  font-size: 18px;
  color: var(--text);
}

.rp-vb__num {
  font-size: 18px;
  line-height: 1;
  color: var(--text);
}

.rp-vb__sub {
  font-size: 18px;
  line-height: 1;
  color: var(--text);
}

.rp-vb__timeouts {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin-top: 9px;
  padding-top: 8px;
  border-top: 1px solid var(--line);
}

.rp-vb__timeout {
  font-size: 9px;
  line-height: 1.5;
  color: var(--muted);
}
</style>
