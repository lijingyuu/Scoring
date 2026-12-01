<template>
  <AppShell :padded="true">
    <view class="lp">
      <view class="lp-top">
        <AppTopbar
          :back="true"
          :brand="false"
          :title="state.setupPage === 'main' ? '首发阵容' : '编辑站位'"
          @back="goBack"
        />
      </view>

      <view v-if="state.loading" class="lp-state">
        <UiSkeleton :lines="5" />
      </view>

      <view v-else-if="state.isError" class="lp-state">
        <UiError
          code="!"
          title="阵容没有拿到"
          :description="state.errorText || '网络或服务暂时不可用，请稍后重试。'"
          action-text="重新加载"
          @action="reload"
        />
      </view>

      <template v-else-if="state.setupPage === 'main'">
        <view class="lp-hero">
          <text class="eyebrow eyebrow--ink">LINEUP / 首发</text>
          <text class="lp-hero__title display-dynamic">{{ leftTeamName }}</text>
          <text class="lp-hero__vs num">VS</text>
          <text class="lp-hero__title display-dynamic">{{ rightTeamName }}</text>
          <text class="lp-hero__meta">第 {{ state.currentGameNo }} 局 · {{ ruleText }}</text>
        </view>

        <view class="lp-section">
          <view class="lp-section__head">
            <view>
              <text class="eyebrow">SERVE / 发球</text>
              <text class="lp-section__title display">谁先发球</text>
            </view>
            <text class="lp-section__note">第 {{ state.currentGameNo }} 局</text>
          </view>
          <view class="lp-serve">
            <view
              class="lp-serve__item"
              :class="{ 'is-on': state.draftServeSide === 'left' }"
              @tap="setServe('left')"
            >
              <text class="lp-serve__name display-dynamic">{{ leftTeamName }}</text>
              <text class="lp-serve__hint">LEFT SIDE</text>
            </view>
            <view
              class="lp-serve__item"
              :class="{ 'is-on': state.draftServeSide === 'right' }"
              @tap="setServe('right')"
            >
              <text class="lp-serve__name display-dynamic">{{ rightTeamName }}</text>
              <text class="lp-serve__hint">RIGHT SIDE</text>
            </view>
          </view>
          <view v-if="state.canSwapStartingSides" class="lp-link" @tap="swapSides">⇄ 交换场地</view>
        </view>

        <view class="lp-section">
          <view class="lp-section__head">
            <view>
              <text class="eyebrow">COURTS / 站位</text>
              <text class="lp-section__title display">首发六人</text>
            </view>
            <text class="lp-section__note">双方各 6 人</text>
          </view>

          <view v-for="side in ['left', 'right']" :key="'team-' + side" class="lp-team">
            <view class="lp-team__head">
              <text class="lp-team__name display-dynamic">{{ side === 'left' ? leftTeamName : rightTeamName }}</text>
              <text class="lp-team__count num">{{ teamDraftCount(side) }}/6</text>
            </view>
            <view class="lp-team__grid">
              <view v-for="slot in teamSlots(side)" :key="'ts-' + side + slot.index" class="lp-mini" :class="{ 'is-empty': !slot.member }">
                <text class="lp-mini__pos">{{ slot.label }}</text>
                <text class="lp-mini__no num">{{ slot.member ? slot.member.jerseyNumber : '--' }}</text>
                <text class="lp-mini__name">{{ slot.member ? slot.member.name : '空位' }}</text>
              </view>
            </view>
            <view class="lp-team__edit" hover-class="lp-link--pressed" @tap="openEditor(side)">
              编辑站位 →
            </view>
          </view>
        </view>

        <view v-if="state.shouldCollectReportMeta" class="lp-section">
          <view class="lp-section__head">
            <view>
              <text class="eyebrow">REPORT / 记录</text>
              <text class="lp-section__title display">比赛信息</text>
            </view>
            <text class="lp-section__note">第 1 局</text>
          </view>
          <view v-if="state.canEditReportMeta" class="lp-meta">
            <input
              class="lp-input"
              :value="state.reportMetaDraft.matchTimeText"
              placeholder="比赛时间"
              placeholder-class="lp-placeholder"
              @input="onMetaInput('matchTimeText', $event)"
            />
            <input
              class="lp-input"
              :value="state.reportMetaDraft.chiefRefereeName"
              placeholder="主裁"
              placeholder-class="lp-placeholder"
              @input="onMetaInput('chiefRefereeName', $event)"
            />
            <input
              class="lp-input"
              :value="state.reportMetaDraft.assistantRefereeName"
              placeholder="副裁"
              placeholder-class="lp-placeholder"
              @input="onMetaInput('assistantRefereeName', $event)"
            />
          </view>
          <view v-else class="lp-auth">
            <text class="lp-auth__text">当前账号不能编辑比赛信息，请先完成裁判验证。</text>
            <view class="lp-link" @tap="refereeOpen = true">裁判验证</view>
          </view>
        </view>

        <view class="lp-foot">
          <UiButton variant="accent" size="lg" block :disabled="!canStart" @tap="startMatch">开始比赛</UiButton>
          <text class="lp-foot__hint">双方各 6 人后才能开始；开始后进入记分板。</text>
        </view>
      </template>

      <template v-else>
        <view class="lp-editor">
          <view class="lp-editor__head">
            <text class="lp-editor__title display">{{ currentEditorTeam.name }}</text>
            <text class="lp-editor__count num">{{ teamDraftCount(state.setupPage) }}/6</text>
          </view>

          <view class="lp-editor__court">
            <view
              v-for="slot in editorSlots"
              :key="'es-' + slot.index"
              class="lp-slot"
              :class="{ 'is-selected': isActiveSlot(slot.index), 'is-pair': isPairSlot(slot.index), 'is-empty': !slot.member }"
              @tap="selectSlot(slot.index)"
            >
              <text class="lp-slot__pos">{{ slot.label }}</text>
              <text class="lp-slot__no num">{{ slot.member ? slot.member.jerseyNumber : '--' }}</text>
              <text class="lp-slot__name display-dynamic">{{ slot.member ? slot.member.name : '空位' }}</text>
              <text v-if="slot.libero" class="lp-slot__tag">自由人</text>
            </view>
          </view>

          <view class="lp-editor__actions">
            <view class="lp-action" hover-class="lp-link--pressed" @tap="rotate('counterclockwise')">逆时针</view>
            <view class="lp-action" hover-class="lp-link--pressed" @tap="rotate('clockwise')">顺时针</view>
          </view>

          <view v-if="state.editorMode === 'selectPair'" class="lp-hint">
            选择两名副攻（3号位 / 6号位），再绑定自由人。
            <view class="lp-link" @tap="confirmPair">确认两名副攻</view>
          </view>
          <view v-if="state.editorMode === 'bind'" class="lp-hint">
            已选择 {{ state.activeLiberoKey === 'libero1Id' ? '自由人 1' : '自由人 2' }}，点下方替补席完成绑定。
          </view>

          <view class="lp-roster">
            <view
              v-for="member in roster"
              :key="'rm-' + member.id"
              class="lp-member"
              :class="{ 'is-on': isOnCourt(member.id), 'is-selected': state.editorMode === 'bind' && state.activeLiberoKey }"
              hover-class="lp-link--pressed"
              @tap="pickMember(member.id)"
            >
              <text class="lp-member__no num">{{ member.jerseyNumber }}</text>
              <text class="lp-member__name display-dynamic">{{ member.name }}</text>
              <text v-if="member.captain" class="lp-member__tag">队长</text>
              <text v-if="isOnCourt(member.id)" class="lp-member__tag">场上</text>
            </view>
          </view>

          <view class="lp-libero">
            <view class="lp-libero__head">
              <text class="lp-libero__title display">自由人</text>
              <view class="lp-link" @tap="startLibero">设置自由人</view>
              <view class="lp-link" @tap="resetLibero">修改首发</view>
            </view>
            <view v-for="mb in middleBlockers" :key="'mb-' + mb.orderNo" class="lp-libero__row">
              <text class="lp-libero__pos">{{ mb.orderNo }} · {{ mb.name }}</text>
              <text class="lp-libero__state">{{ boundLiberoName(mb.liberoKey) }}</text>
              <view class="lp-link" @tap="activateLibero(mb.liberoKey)">绑定</view>
            </view>
          </view>

          <view class="lp-foot">
            <UiButton variant="accent" size="lg" block @tap="backHome">完成</UiButton>
          </view>
        </view>
      </template>

      <view v-if="state.pendingDecision === 'continue-progress'" class="lp-veil">
        <view class="lp-decision">
          <text class="lp-decision__eyebrow">RESUME / 继续</text>
          <text class="lp-decision__title display">已有保存进度</text>
          <text class="lp-decision__desc">本场比赛已有保存进度，继续执裁将从当前进度进入。</text>
          <view class="lp-decision__actions">
            <view class="lp-action" @tap="cancelDecision">取消</view>
            <view class="lp-action lp-action--accent" @tap="confirmContinue">继续执裁</view>
          </view>
        </view>
      </view>

      <view v-if="refereeOpen" class="lp-veil" @tap="refereeOpen = false">
        <view class="lp-decision" @tap.stop>
          <text class="lp-decision__eyebrow">REFEREE / AUTH</text>
          <text class="lp-decision__title display">裁判验证</text>
          <text class="lp-decision__desc">输入执裁密码后即可编辑比赛信息。</text>
          <input
            class="lp-input lp-input--code"
            :value="refereePassword"
            password
            placeholder="执裁密码"
            placeholder-class="lp-placeholder"
            @input="onRefereeInput"
          />
          <view class="lp-decision__actions">
            <view class="lp-action" @tap="refereeOpen = false">取消</view>
            <view class="lp-action lp-action--accent" @tap="submitReferee">验证</view>
          </view>
        </view>
      </view>

      <view v-if="lockVisible" class="lp-veil">
        <view class="lp-decision">
          <text class="lp-decision__eyebrow">REFEREE / LOCK</text>
          <text class="lp-decision__title display">{{ state.lockGuard.maskTitle || '无法进入执裁' }}</text>
          <text class="lp-decision__desc">{{ state.lockDeniedMessage || state.lockGuard.maskMessage || '执裁权状态异常，请重试或返回。' }}</text>
          <view class="lp-decision__actions">
            <view class="lp-action" @tap="backFromLock">返回</view>
            <view class="lp-action lp-action--accent" @tap="retryLock">重试获取</view>
          </view>
        </view>
      </view>
    </view>
  </AppShell>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import AppShell from '@/components/layout/AppShell.vue'
import AppTopbar from '@/components/layout/AppTopbar.vue'
import UiButton from '@/components/ui/UiButton.vue'
import UiError from '@/components/ui/UiError.vue'
import UiSkeleton from '@/components/ui/UiSkeleton.vue'
import { showUiToast } from '@/composables/useUiToast'
import { useVolleyballLineupController } from '@/features/volleyball-lineup/controller'
import { useDemoVolleyballLineupController } from '@/pages/dev/mock-volleyball-lineup'
import { MOCK_ENABLED } from '@/utils/demo'
import { navigateBackOrHome } from '@/utils/back-navigation'

const controller = MOCK_ENABLED
  ? useDemoVolleyballLineupController()
  : useVolleyballLineupController()
const state = reactive(controller.state)

const {
  leftTeamName,
  rightTeamName,
  currentEditorTeam,
  currentEditorCourt,
  currentEditorLiberoSetup,
  currentEditorRosterMembers,
  currentEditorMiddleBlockers,
  teamDraftCount,
  canSwapStartingSides,
  isLiberoBindingPanelActive,
} = controller

const refereeOpen = ref(false)
const refereePassword = ref('')

const COURT_LABELS = ['4号位', '3号位', '2号位', '5号位', '6号位', '1号位']
const MIDDLE_INDEXES = [1, 4]

const ruleText = computed(() => {
  const bestOf = Number(state.info?.bestOf || 5)
  const label = bestOf === 5 ? '五局三胜' : bestOf === 3 ? '三局两胜' : '一局定胜负'
  return `${label} · ${Number(state.info?.pointsToWin || 25)} 分`
})

const canStart = computed(() => (
  teamDraftCount('left') === 6
  && teamDraftCount('right') === 6
  && !state.isReadOnly
  && !state.confirmLineupLocked
))

const lockVisible = computed(() => (
  state.lockDenied || state.lockGuard.maskMode === 'denied' || state.lockGuard.maskMode === 'lost'
))

const roster = computed(() => currentEditorRosterMembers.value || [])
const middleBlockers = computed(() => currentEditorMiddleBlockers.value || [])

const editorSlots = computed(() => {
  const court = currentEditorCourt.value || []
  const team = currentEditorTeam.value
  const libero = currentEditorLiberoSetup.value || {}
  return court.map((memberId, index) => {
    const member = team && team.members ? team.members.find((item) => item.id === memberId) : null
    return {
      index,
      label: COURT_LABELS[index] || '',
      member,
      libero: !!memberId && (libero.libero1Id === memberId || libero.libero2Id === memberId),
    }
  })
})

function teamSlots(side) {
  const court = side === 'left' ? state.draftLeftCourt : state.draftRightCourt
  const team = side === 'left' ? state.leftTeam : state.rightTeam
  const libero = side === 'left' ? state.draftLeftLiberoSetup : state.draftRightLiberoSetup
  return (court || []).map((memberId, index) => {
    const member = team && team.members ? team.members.find((item) => item.id === memberId) : null
    return {
      index,
      label: COURT_LABELS[index] || '',
      member,
      libero: !!memberId && (libero.libero1Id === memberId || libero.libero2Id === memberId),
    }
  })
}

function isOnCourt(memberId) {
  return (currentEditorCourt.value || []).includes(memberId)
}

function isActiveSlot(index) {
  return !!state.draftActive
    && state.draftActive.side === state.setupPage
    && Number(state.draftActive.index) === Number(index)
}

function isPairSlot(index) {
  return state.editorMode === 'selectPair' && (state.pendingMiddlePairIndexes || []).includes(index)
}

function boundLiberoName(liberoKey) {
  const setup = currentEditorLiberoSetup.value || {}
  const id = setup[liberoKey]
  if (!id) return '未绑定'
  const member = (currentEditorTeam.value?.members || []).find((item) => item.id === id)
  return member ? `${member.jerseyNumber} · ${member.name}` : '未绑定'
}

function setServe(side) {
  controller.actions.setDraftServeSide(side)
}

function swapSides() {
  if (!canSwapStartingSides.value) return
  controller.actions.swapStartingSides()
}

function openEditor(side) {
  controller.actions.openLineupEditor(side)
}

function backHome() {
  controller.actions.backToSetupHome()
}

function rotate(direction) {
  controller.actions.rotateCurrentEditorCourt(direction)
}

function selectSlot(index) {
  controller.actions.selectDraftSlot(index)
}

function pickMember(memberId) {
  if (state.editorMode === 'bind') {
    controller.actions.assignRosterMember(memberId)
    return
  }
  if (isOnCourt(memberId)) return
  controller.actions.assignRosterMember(memberId)
}

function startLibero() {
  controller.actions.startLiberoSetup()
}

function confirmPair() {
  controller.actions.confirmMiddlePair()
}

function activateLibero(key) {
  controller.actions.activateLiberoSlot(key)
}

function resetLibero() {
  controller.actions.resetCurrentEditorLiberoSetup()
}

function startMatch() {
  if (!canStart.value) {
    showUiToast('请先补齐双方首发站位')
    return
  }
  controller.actions.confirmLineup()
}

function onMetaInput(key, event) {
  state.reportMetaDraft[key] = event?.detail?.value ?? ''
}

function onRefereeInput(event) {
  refereePassword.value = event?.detail?.value ?? ''
}

async function submitReferee() {
  if (!refereePassword.value) {
    showUiToast('请输入执裁密码')
    return
  }
  const result = await controller.actions.verifyRefereePassword(refereePassword.value)
  if (result === false) return
  refereeOpen.value = false
  refereePassword.value = ''
  showUiToast('执裁验证通过')
}

function confirmContinue() {
  controller.actions.confirmContinueDecision()
}

function cancelDecision() {
  controller.actions.cancelDecision()
}

function reload() {
  controller.actions.loadMatch()
}

function retryLock() {
  if (typeof state.lockGuard.retry === 'function') state.lockGuard.retry()
}

function backFromLock() {
  if (typeof state.lockGuard.back === 'function') state.lockGuard.back()
  else navigateBackOrHome()
}

function goBack() {
  if (state.setupPage !== 'main') {
    backHome()
    return
  }
  if (state.confirmLineupLocked) return
  navigateBackOrHome()
}
</script>

<style scoped>
.lp {
  min-height: 100vh;
  padding-bottom: 24px;
}

.lp-top {
  padding: var(--status-bar-height) 20px 0;
}

.lp-state {
  padding: 20px;
}

.lp-hero {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 20px;
  background: var(--block);
  color: var(--on-block);
  clip-path: polygon(0 0, 100% 0, 100% calc(100% - 22px), 0 100%);
}

.lp-hero__title {
  display: block;
  font-size: 30px;
  line-height: 1.05;
}

.lp-hero__vs {
  font-size: 14px;
  color: var(--accent);
}

.lp-hero__meta {
  margin-top: 6px;
  font-family: var(--font-num);
  font-style: italic;
  font-size: 10px;
  letter-spacing: 0.08em;
  color: var(--on-block-muted);
}

.lp-section {
  padding: 0 20px;
  margin-top: 22px;
}

.lp-section__head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
}

.lp-section__title {
  display: block;
  margin-top: 3px;
  font-size: 24px;
  line-height: 1.05;
  color: var(--text);
}

.lp-section__note {
  font-family: var(--font-num);
  font-style: italic;
  font-size: 9px;
  letter-spacing: 0.1em;
  color: var(--muted);
}

.lp-serve {
  display: flex;
  gap: 8px;
}

.lp-serve__item {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 2px;
  padding: 12px;
  background: var(--card);
  color: var(--text);
}

.lp-serve__item.is-on {
  background: var(--accent);
  color: var(--accent-ink);
}

.lp-serve__name {
  font-size: 17px;
}

.lp-serve__hint {
  font-family: var(--font-num);
  font-style: italic;
  font-size: 8px;
  letter-spacing: 0.14em;
  opacity: 0.6;
}

.lp-link {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin-top: 10px;
  font-size: 11px;
  font-weight: 700;
  color: var(--accent);
}

.lp-link--pressed {
  opacity: 0.7;
}

.lp-team {
  margin-bottom: 10px;
  padding: 12px;
  background: var(--card);
  color: var(--text);
}

.lp-team__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-bottom: 8px;
}

.lp-team__name {
  font-size: 18px;
}

.lp-team__count {
  font-size: 16px;
  color: var(--muted);
}

.lp-team__grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 5px;
}

.lp-mini {
  display: flex;
  flex-direction: column;
  gap: 1px;
  padding: 6px;
  background: var(--fill);
}

.lp-mini.is-empty {
  opacity: 0.55;
}

.lp-mini__pos {
  font-family: var(--font-num);
  font-style: italic;
  font-size: 7px;
  color: var(--muted);
}

.lp-mini__no {
  font-size: 16px;
  line-height: 1;
  color: var(--text);
}

.lp-mini__name {
  font-size: 9px;
  color: var(--text);
}

.lp-team__edit {
  margin-top: 8px;
  font-size: 11px;
  font-weight: 700;
  color: var(--accent);
}

.lp-meta {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.lp-input {
  width: 100%;
  min-height: 44px;
  padding: 0 12px;
  background: var(--fill);
  color: var(--text);
  font-size: 13px;
  clip-path: polygon(0 0, calc(100% - 8px) 0, 100% 8px, 100% 100%, 0 100%);
}

.lp-input--code {
  margin-top: 10px;
  font-family: var(--font-num);
  font-size: 20px;
  font-style: italic;
  letter-spacing: 0.14em;
}

.lp-placeholder {
  color: var(--muted);
}

.lp-auth {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.lp-auth__text {
  font-size: 10px;
  line-height: 1.6;
  color: var(--muted);
}

.lp-foot {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 0 20px;
  margin-top: 22px;
}

.lp-foot__hint {
  font-size: 9px;
  line-height: 1.5;
  color: var(--muted);
  text-align: center;
}

.lp-editor {
  padding: 0 20px;
}

.lp-editor__head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 10px;
}

.lp-editor__title {
  flex: 1;
  font-size: 22px;
  color: var(--text);
}

.lp-editor__count {
  font-size: 14px;
  color: var(--muted);
}

.lp-editor__court {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 6px;
}

.lp-slot {
  position: relative;
  display: flex;
  min-height: 76px;
  flex-direction: column;
  justify-content: center;
  gap: 1px;
  padding: 8px;
  background: var(--card);
  color: var(--text);
}

.lp-slot.is-empty {
  opacity: 0.55;
}

.lp-slot.is-selected {
  outline: 2px solid var(--accent);
}

.lp-slot.is-pair {
  background: var(--accent-tint);
}

.lp-slot__pos {
  font-family: var(--font-num);
  font-style: italic;
  font-size: 8px;
  color: var(--muted);
}

.lp-slot__no {
  font-size: 24px;
  line-height: 0.9;
}

.lp-slot__name {
  font-size: 12px;
}

.lp-slot__tag {
  position: absolute;
  top: 6px;
  right: 6px;
  padding: 1px 4px;
  background: var(--accent);
  color: var(--accent-ink);
  font-size: 7px;
  font-weight: 700;
}

.lp-editor__actions {
  display: flex;
  gap: 8px;
  margin: 10px 0;
}

.lp-action {
  display: flex;
  min-height: 40px;
  flex: 1;
  align-items: center;
  justify-content: center;
  background: var(--fill);
  color: var(--text);
  font-size: 12px;
  font-weight: 700;
}

.lp-action--accent {
  background: var(--accent);
  color: var(--accent-ink);
}

.lp-hint {
  margin: 8px 0;
  padding: 10px;
  background: var(--fill);
  color: var(--text);
  font-size: 10px;
  line-height: 1.6;
}

.lp-roster {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 10px;
}

.lp-member {
  display: flex;
  min-width: 72px;
  flex-direction: column;
  gap: 1px;
  padding: 7px 9px;
  background: var(--card);
  color: var(--text);
}

.lp-member.is-on {
  opacity: 0.45;
}

.lp-member.is-selected {
  outline: 2px solid var(--accent);
}

.lp-member__no {
  font-size: 15px;
  line-height: 1;
}

.lp-member__name {
  font-size: 10px;
}

.lp-member__tag {
  font-size: 7px;
  color: var(--accent);
}

.lp-libero {
  margin-top: 14px;
  padding: 12px;
  background: var(--card);
  color: var(--text);
}

.lp-libero__head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 6px;
}

.lp-libero__title {
  flex: 1;
  font-size: 16px;
}

.lp-libero__row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 0;
  border-top: 1px solid var(--line-strong);
  font-size: 11px;
}

.lp-libero__pos {
  flex: 1;
  color: var(--text);
}

.lp-libero__state {
  color: var(--muted);
}

.lp-libero__row .lp-link {
  margin-top: 0;
}

.lp-veil {
  position: fixed;
  z-index: 400;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 22px;
  background: rgba(11, 11, 12, 0.78);
}

.lp-decision {
  width: 100%;
  max-width: 340px;
  padding: 16px;
  background: var(--page);
  color: var(--text);
  clip-path: polygon(0 0, calc(100% - 16px) 0, 100% 16px, 100% 100%, 0 100%);
}

.lp-decision__eyebrow {
  display: block;
  font-family: var(--font-num);
  font-style: italic;
  font-size: 8px;
  letter-spacing: 0.18em;
  color: var(--accent);
}

.lp-decision__title {
  display: block;
  margin-top: 3px;
  font-size: 24px;
  color: var(--text);
}

.lp-decision__desc {
  display: block;
  margin-top: 6px;
  font-size: 10px;
  line-height: 1.6;
  color: var(--muted);
}

.lp-decision__actions {
  display: flex;
  gap: 8px;
  margin-top: 12px;
}
</style>
