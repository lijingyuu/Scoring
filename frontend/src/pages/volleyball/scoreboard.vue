<template>
  <ScoreShell>
    <view class="vb">
      <view class="vb-top">
        <view class="vb-top__left">
          <view class="vb-icon" hover-class="vb-icon--pressed" @tap="goBack">
            <UiIcon name="back" :size="16" tone="onBlock" />
          </view>
          <view class="vb-event">
            <view class="vb-event__dot" :class="{ 'is-off': state.isReadOnly }" />
            <text class="vb-event__name">VOLLEYBALL / 记分</text>
          </view>
        </view>
        <view class="vb-top__mid">
          <view class="vb-chip">第 {{ state.currentGameNo }} 局 · {{ currentTargetPoints }} 分</view>
          <view class="vb-chip vb-chip--muted">{{ ruleText }}</view>
        </view>
        <view class="vb-top__tools">
          <text class="vb-auth" :class="{ 'is-off': state.isReadOnly }">{{ authLabel }}</text>
          <view class="vb-icon" hover-class="vb-icon--pressed" @tap="openThemeSheet">
            <UiIcon name="theme" :size="15" tone="onBlock" />
          </view>
          <view class="vb-icon" hover-class="vb-icon--pressed" @tap="menuOpen = true">
            <UiIcon name="more" :size="15" tone="onBlock" />
          </view>
        </view>
      </view>

      <view v-if="!state.lineupReady" class="vb-banner">阵容未就绪，请先完成首发阵容。</view>
      <view v-else-if="state.transitionSyncError" class="vb-banner vb-banner--alert">
        <text>{{ state.transitionSyncError }}</text>
        <view class="vb-banner__action" @tap="retryNextLineup">重试进入下一局</view>
      </view>

      <view class="vb-main">
        <aside class="vb-team vb-team--left">
          <text class="vb-team__ghost num">A</text>
          <view class="vb-team__head">
            <text class="vb-side">A SIDE / 左</text>
            <view class="vb-serve" :class="{ 'is-on': state.serveSide === 'left' }">
              <view class="vb-serve__arrow" />
              <text>发球</text>
            </view>
          </view>
          <text class="vb-team__name display-dynamic">{{ leftTeamName }}</text>
          <view class="vb-sets">
            <text class="vb-sets__label">局分</text>
            <view
              v-for="n in gamesTotal"
              :key="'ls-' + n"
              class="vb-sets__bar"
              :class="{ 'is-won': n <= state.leftGameWins }"
            />
          </view>
          <text class="vb-score num">{{ state.leftScore }}</text>
          <view class="vb-stats">
            <view class="vb-stat">
              <text class="vb-stat__label">暂停 / TIMEOUTS</text>
              <view class="vb-dots">
                <view v-for="n in 2" :key="'lt-' + n" class="vb-dot" :class="{ 'is-off': n > state.leftTimeouts }" />
              </view>
            </view>
          </view>
        </aside>

        <section class="vb-court">
          <view class="vb-court__head">
            <text>ROTATION / 轮转 · 点队员换人</text>
            <text class="vb-court__serve">发球方 · {{ state.serveSide === 'left' ? leftTeamName : rightTeamName }}</text>
          </view>

          <view class="vb-court__grid">
            <view class="vb-half">
              <view class="vb-half__label">
                <text class="vb-half__team">{{ leftTeamName }}</text>
                <text>后排 / 前排</text>
              </view>
              <view class="vb-rotation">
                <view
                  v-for="slot in slots('left')"
                  :key="'lc-' + slot.dataIndex"
                  class="vb-cell"
                  :class="{ 'is-server': slot.isServer, 'is-empty': !slot.member }"
                  hover-class="vb-cell--pressed"
                  @tap="tapSlot('left', slot.dataIndex)"
                >
                  <text class="vb-cell__no num">{{ slot.member ? slot.member.jerseyNumber : '--' }}</text>
                  <text class="vb-cell__name display-dynamic">{{ slot.member ? slot.member.name : '空位' }}</text>
                  <text class="vb-cell__pos">{{ slot.label }}</text>
                  <text v-if="slot.isCaptain" class="vb-cell__role">队长</text>
                  <text v-else-if="slot.isLibero" class="vb-cell__role">自由人</text>
                </view>
              </view>
            </view>

            <view class="vb-net"><text>NET</text></view>

            <view class="vb-half vb-half--right">
              <view class="vb-half__label">
                <text>前排 / 后排</text>
                <text class="vb-half__team">{{ rightTeamName }}</text>
              </view>
              <view class="vb-rotation">
                <view
                  v-for="slot in slots('right')"
                  :key="'rc-' + slot.dataIndex"
                  class="vb-cell"
                  :class="{ 'is-server': slot.isServer, 'is-empty': !slot.member }"
                  hover-class="vb-cell--pressed"
                  @tap="tapSlot('right', slot.dataIndex)"
                >
                  <text class="vb-cell__no num">{{ slot.member ? slot.member.jerseyNumber : '--' }}</text>
                  <text class="vb-cell__name display-dynamic">{{ slot.member ? slot.member.name : '空位' }}</text>
                  <text class="vb-cell__pos">{{ slot.label }}</text>
                  <text v-if="slot.isCaptain" class="vb-cell__role">队长</text>
                  <text v-else-if="slot.isLibero" class="vb-cell__role">自由人</text>
                </view>
              </view>
            </view>
          </view>

          <view class="vb-court__foot">
            <text class="vb-foot__set">局分 {{ state.leftGameWins }} : {{ state.rightGameWins }}</text>
            <text class="vb-foot__serve">发球方 {{ state.serveSide === 'left' ? leftTeamName : rightTeamName }}</text>
          </view>
        </section>

        <aside class="vb-team vb-team--right">
          <text class="vb-team__ghost num">B</text>
          <view class="vb-team__head">
            <text class="vb-side">B SIDE / 右</text>
            <view class="vb-serve" :class="{ 'is-on': state.serveSide === 'right' }">
              <text>发球</text>
              <view class="vb-serve__arrow" />
            </view>
          </view>
          <text class="vb-team__name display-dynamic">{{ rightTeamName }}</text>
          <view class="vb-sets">
            <text class="vb-sets__label">局分</text>
            <view
              v-for="n in gamesTotal"
              :key="'rs-' + n"
              class="vb-sets__bar"
              :class="{ 'is-won': n <= state.rightGameWins }"
            />
          </view>
          <text class="vb-score num">{{ state.rightScore }}</text>
          <view class="vb-stats">
            <view class="vb-stat">
              <text class="vb-stat__label">暂停 / TIMEOUTS</text>
              <view class="vb-dots">
                <view v-for="n in 2" :key="'rt-' + n" class="vb-dot" :class="{ 'is-off': n > state.rightTimeouts }" />
              </view>
            </view>
          </view>
        </aside>
      </view>

      <view class="vb-controls">
        <view
          class="vb-add vb-add--left"
          :class="{ 'is-disabled': !canOperate }"
          hover-class="vb-add--pressed"
          @tap="addPoint('left')"
        >
          <text class="vb-add__plus num">+1</text>
          <view class="vb-add__who">
            <text class="vb-add__name display-dynamic">{{ leftTeamName }}</text>
            <text class="vb-add__hint">LEFT SIDE</text>
          </view>
        </view>

        <view class="vb-ctrl-group">
          <view
            class="vb-ctrl"
            :class="{ 'is-disabled': !canUndo }"
            hover-class="vb-ctrl--pressed"
            @tap="undo"
          >
            <UiIcon name="undo" :size="17" tone="onBlock" />
            <text class="vb-ctrl__label">撤销</text>
          </view>
          <view
            class="vb-ctrl"
            :class="{ 'is-disabled': !canTimeout }"
            hover-class="vb-ctrl--pressed"
            @tap="openTimeout"
          >
            <UiIcon name="clock" :size="17" tone="onBlock" />
            <text class="vb-ctrl__label">暂停</text>
          </view>
          <view class="vb-ctrl" hover-class="vb-ctrl--pressed" @tap="menuOpen = true">
            <UiIcon name="more" :size="17" tone="onBlock" />
            <text class="vb-ctrl__label">更多</text>
          </view>
        </view>

        <view
          class="vb-add vb-add--right"
          :class="{ 'is-disabled': !canOperate }"
          hover-class="vb-add--pressed"
          @tap="addPoint('right')"
        >
          <view class="vb-add__who">
            <text class="vb-add__name display-dynamic">{{ rightTeamName }}</text>
            <text class="vb-add__hint">RIGHT SIDE</text>
          </view>
          <text class="vb-add__plus num">+1</text>
        </view>
      </view>

      <view v-if="state.isReadOnly && !state.isLocked" class="vb-readonly">
        <UiIcon name="lock" :size="12" tone="onBlock" />
        <text>只读模式 · 执裁权不在本机</text>
      </view>
    </view>

    <!-- #ifdef H5 -->
    <view class="vb-rotate">
      <view class="vb-rotate__mark" />
      <text class="vb-rotate__title display-dynamic">请横屏使用排球记分板</text>
      <text class="vb-rotate__desc">轮转、暂停与换人需要横向空间。</text>
    </view>
    <!-- #endif -->

    <view v-if="menuOpen" class="vb-veil" @tap="menuOpen = false">
      <view class="vb-sheet" @tap.stop>
        <view class="vb-sheet__head">
          <view>
            <text class="vb-eyebrow">MATCH / MENU</text>
            <text class="vb-sheet__title display">比赛菜单</text>
          </view>
          <view class="vb-close" hover-class="vb-icon--pressed" @tap="menuOpen = false">
            <UiIcon name="close" :size="14" tone="onBlock" />
          </view>
        </view>
        <scroll-view scroll-y class="vb-sheet__body">
          <view class="vb-row" hover-class="vb-row--pressed" @tap="openRules">
            <UiIcon name="info" :size="16" tone="muted" />
            <view class="vb-row__body">
              <text class="vb-row__title">赛制信息</text>
              <text class="vb-row__desc">{{ ruleText }}</text>
            </view>
            <text class="vb-row__arrow">→</text>
          </view>
          <view class="vb-row" hover-class="vb-row--pressed" @tap="toggleMuted">
            <UiIcon :name="state.isScoreMuted ? 'soundOff' : 'sound'" :size="16" tone="muted" />
            <view class="vb-row__body">
              <text class="vb-row__title">声音提示</text>
              <text class="vb-row__desc">{{ state.isScoreMuted ? '已静音' : '播报比分与换发球' }}</text>
            </view>
            <text class="vb-row__arrow">{{ state.isScoreMuted ? 'OFF' : 'ON' }}</text>
          </view>
          <view
            v-if="state.canAdjustStartingRotation"
            class="vb-row"
            hover-class="vb-row--pressed"
            @tap="rotationOpen = true"
          >
            <UiIcon name="refresh" :size="16" tone="muted" />
            <view class="vb-row__body">
              <text class="vb-row__title">调整首发轮次</text>
              <text class="vb-row__desc">顺时针 / 逆时针旋转场上六人</text>
            </view>
            <text class="vb-row__arrow">→</text>
          </view>
          <view
            class="vb-row"
            :class="{ 'is-disabled': !canOperate }"
            hover-class="vb-row--pressed"
            @tap="askRetire('left')"
          >
            <UiIcon name="flag" :size="16" tone="muted" />
            <view class="vb-row__body">
              <text class="vb-row__title">{{ leftTeamName }} 退赛</text>
              <text class="vb-row__desc">本场立即结束并进入结算</text>
            </view>
            <text class="vb-row__arrow">→</text>
          </view>
          <view
            class="vb-row"
            :class="{ 'is-disabled': !canOperate }"
            hover-class="vb-row--pressed"
            @tap="askRetire('right')"
          >
            <UiIcon name="flag" :size="16" tone="muted" />
            <view class="vb-row__body">
              <text class="vb-row__title">{{ rightTeamName }} 退赛</text>
              <text class="vb-row__desc">本场立即结束并进入结算</text>
            </view>
            <text class="vb-row__arrow">→</text>
          </view>
        </scroll-view>
      </view>
    </view>

    <view v-if="rulesOpen" class="vb-veil" @tap="rulesOpen = false">
      <view class="vb-sheet" @tap.stop>
        <view class="vb-sheet__head">
          <view>
            <text class="vb-eyebrow">RULES / FIVB</text>
            <text class="vb-sheet__title display">赛制信息</text>
          </view>
          <view class="vb-close" hover-class="vb-icon--pressed" @tap="rulesOpen = false">
            <UiIcon name="close" :size="14" tone="onBlock" />
          </view>
        </view>
        <view class="vb-sheet__body">
          <view class="vb-kv"><text>局制</text><text>{{ ruleText }}</text></view>
          <view class="vb-kv"><text>本局目标</text><text>{{ currentTargetPoints }} 分</text></view>
          <view class="vb-kv"><text>决胜局</text><text>{{ isDecidingGame ? '是' : '否' }}</text></view>
          <view class="vb-kv"><text>追分</text><text>{{ state.info.enableDeuce ? '需领先 2 分' : '先到即胜' }}</text></view>
        </view>
      </view>
    </view>

    <view v-if="rotationOpen" class="vb-veil" @tap="rotationOpen = false">
      <view class="vb-sheet" @tap.stop>
        <view class="vb-sheet__head">
          <view>
            <text class="vb-eyebrow">ROTATION / SETUP</text>
            <text class="vb-sheet__title display">调整首发轮次</text>
          </view>
          <view class="vb-close" hover-class="vb-icon--pressed" @tap="rotationOpen = false">
            <UiIcon name="close" :size="14" tone="onBlock" />
          </view>
        </view>
        <view class="vb-sheet__body">
          <view class="vb-kv"><text>{{ leftTeamName }}</text></view>
          <view class="vb-actions">
            <view class="vb-action" hover-class="vb-row--pressed" @tap="rotate('left', 'counterclockwise')">逆时针</view>
            <view class="vb-action" hover-class="vb-row--pressed" @tap="rotate('left', 'clockwise')">顺时针</view>
          </view>
          <view class="vb-kv vb-kv--gap"><text>{{ rightTeamName }}</text></view>
          <view class="vb-actions">
            <view class="vb-action" hover-class="vb-row--pressed" @tap="rotate('right', 'counterclockwise')">逆时针</view>
            <view class="vb-action" hover-class="vb-row--pressed" @tap="rotate('right', 'clockwise')">顺时针</view>
          </view>
        </view>
      </view>
    </view>

    <view v-if="state.pendingDecision === 'choose-timeout-side'" class="vb-veil vb-veil--center">
      <view class="vb-decision">
        <text class="vb-eyebrow">TIMEOUT / 30 SEC</text>
        <text class="vb-decision__title display">请求暂停</text>
        <text class="vb-decision__desc">选择请求暂停的一方，每局每队 2 次。</text>
        <view class="vb-choice">
          <view
            class="vb-choice__team"
            :class="{ 'is-disabled': state.leftTimeouts <= 0 }"
            @tap="chooseTimeout('left')"
          >
            <text class="vb-choice__name">{{ leftTeamName }}</text>
            <text class="vb-choice__count num">{{ state.leftTimeouts }}</text>
            <text class="vb-choice__hint">次可用</text>
          </view>
          <view
            class="vb-choice__team"
            :class="{ 'is-disabled': state.rightTimeouts <= 0 }"
            @tap="chooseTimeout('right')"
          >
            <text class="vb-choice__name">{{ rightTeamName }}</text>
            <text class="vb-choice__count num">{{ state.rightTimeouts }}</text>
            <text class="vb-choice__hint">次可用</text>
          </view>
        </view>
        <view class="vb-actions">
          <view class="vb-action" @tap="cancelDecision">取消</view>
        </view>
      </view>
    </view>

    <view v-if="timeoutLeft > 0" class="vb-countdown">
      <text class="vb-eyebrow">TIMEOUT / 30 SEC</text>
      <text class="vb-countdown__team display">{{ timeoutSide === 'left' ? leftTeamName : rightTeamName }}</text>
      <text class="vb-countdown__num num">{{ timeoutLeft }}</text>
      <UiButton variant="accent" size="lg" @tap="endTimeout">结束暂停</UiButton>
    </view>

    <view v-if="state.pendingDecision === 'confirm-retire'" class="vb-veil vb-veil--center">
      <view class="vb-decision">
        <text class="vb-eyebrow">RETIRE / DANGER</text>
        <text class="vb-decision__title display">{{ retireTeamName }} 退赛？</text>
        <text class="vb-decision__desc">退赛后本场立即结束，胜方判给对手，并进入结算。</text>
        <view class="vb-actions">
          <view class="vb-action" @tap="cancelDecision">取消</view>
          <view class="vb-action vb-action--danger" @tap="confirmRetire">确认退赛</view>
        </view>
      </view>
    </view>

    <view v-if="state.isFinalGameSideSwitchPromptActive" class="vb-veil vb-veil--center">
      <view class="vb-decision">
        <text class="vb-eyebrow">FINAL SET / SWITCH</text>
        <text class="vb-decision__title display">决胜局换边</text>
        <text class="vb-decision__desc">
          {{ state.leftScore }} : {{ state.rightScore }}，按规则在 {{ Math.ceil(currentTargetPoints / 2) }} 分交换场地。
        </text>
        <view class="vb-actions">
          <view
            class="vb-action"
            :class="{ 'is-disabled': !state.canKeepCurrentDisplaySide }"
            @tap="keepSide"
          >
            {{ state.canKeepCurrentDisplaySide ? '保持当前位置' : `保持（${keepLeft}s）` }}
          </view>
          <view class="vb-action vb-action--accent" @tap="switchSide">确定换边</view>
        </view>
      </view>
    </view>

    <view v-if="state.isCaptainPromptActive" class="vb-veil vb-veil--center">
      <view class="vb-sheet" @tap.stop>
        <view class="vb-sheet__head">
          <view>
            <text class="vb-eyebrow">CAPTAIN / SELECT</text>
            <text class="vb-sheet__title display">选择场上队长</text>
          </view>
        </view>
        <scroll-view scroll-y class="vb-sheet__body">
          <view
            v-for="candidate in captainPromptCandidates"
            :key="'cap-' + candidate.memberId"
            class="vb-row"
            :class="{ 'is-selected': state.captainCandidateMemberId === candidate.memberId }"
            @tap="selectCaptain(candidate.memberId)"
          >
            <text class="vb-row__code num">{{ candidate.jerseyNumber }}</text>
            <view class="vb-row__body">
              <text class="vb-row__title">{{ candidate.name }}</text>
              <text class="vb-row__desc">{{ candidate.positionLabel }}</text>
            </view>
          </view>
        </scroll-view>
        <view class="vb-sheet__foot">
          <UiButton variant="accent" block :disabled="!state.captainCandidateMemberId" @tap="confirmCaptain">
            确认队长
          </UiButton>
        </view>
      </view>
    </view>

    <view v-if="benchSide" class="vb-subtray">
      <view class="vb-subtray__head">
        <view>
          <text class="vb-subtray__eyebrow">SUBSTITUTION / 换人</text>
          <text class="vb-subtray__title display">
            换下 {{ benchSide === 'left' ? leftTeamName : rightTeamName }} · {{ pendingSlotLabel }}
          </text>
        </view>
        <view class="vb-close" hover-class="vb-icon--pressed" @tap="closeBench">
          <UiIcon name="close" :size="14" tone="onBlock" />
        </view>
      </view>
      <scroll-view scroll-y class="vb-subtray__list">
        <view v-for="(row, rowIndex) in benchMemberRows" :key="'bench-row-' + rowIndex" class="vb-subtray__row">
          <view
            v-for="member in row"
            :key="'bench-' + member.id"
            class="vb-bench"
            :class="{ 'is-selected': state.selectedBench.side === benchSide && state.selectedBench.memberId === member.id }"
            hover-class="vb-bench--pressed"
            @tap="pickBench(member.id)"
          >
            <text class="vb-bench__no num">{{ member.jerseyNumber }}</text>
            <text class="vb-bench__name display-dynamic">{{ member.name }}</text>
            <text v-if="isLiberoMember(benchSide, member.id)" class="vb-bench__tag">自由人</text>
          </view>
        </view>
      </scroll-view>
    </view>

    <view v-if="state.isLocked" class="vb-veil vb-veil--center">
      <view class="vb-settlement">
        <text class="vb-eyebrow">MATCH / SETTLED</text>
        <text class="vb-settlement__title display">{{ settlementTitle }}</text>
        <view class="vb-settlement__teams">
          <text class="vb-settlement__winner display-dynamic">{{ state.settlementWinnerTeamName }}</text>
          <text class="vb-settlement__vs">胜</text>
          <text class="vb-settlement__loser">{{ state.settlementLoserTeamName }}</text>
        </view>
        <text class="vb-settlement__score num">{{ state.settlementScoreText }}</text>
        <text class="vb-settlement__meta">局分 {{ state.settlementScoreSummary || '—' }}</text>
        <UiButton variant="accent" size="lg" block @tap="syncSettlement">同步结算</UiButton>
      </view>
    </view>

    <view v-if="lockVisible" class="vb-veil vb-veil--center">
      <view class="vb-decision">
        <text class="vb-eyebrow">REFEREE / LOCK</text>
        <text class="vb-decision__title display">{{ state.lockGuard.maskTitle || '无法进入执裁' }}</text>
        <text class="vb-decision__desc">{{ state.lockDeniedMessage || state.lockGuard.maskMessage || '执裁权状态异常，请重试或返回。' }}</text>
        <view class="vb-actions">
          <view class="vb-action" @tap="backFromLock">返回</view>
          <view class="vb-action vb-action--accent" @tap="retryLock">重试获取</view>
        </view>
      </view>
    </view>
  </ScoreShell>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { balancedRows } from '@/utils/balanced-rows'
import ScoreShell from '@/components/layout/ScoreShell.vue'
import UiButton from '@/components/ui/UiButton.vue'
import UiIcon from '@/components/ui/UiIcon.vue'
import { showUiToast } from '@/composables/useUiToast'
import { useVolleyballScoreboardController } from '@/features/volleyball-scoreboard/controller'
import { useDemoVolleyballScoreboardController } from '@/pages/dev/mock-volleyball-scoreboard'
import { MOCK_ENABLED } from '@/utils/demo'
import { navigateBackOrHome } from '@/utils/back-navigation'
import { useTheme } from '@/store/theme'

const controller = MOCK_ENABLED
  ? useDemoVolleyballScoreboardController()
  : useVolleyballScoreboardController()
const state = reactive(controller.state)

const {
  leftTeamName,
  rightTeamName,
  currentTargetPoints,
  isDecidingGame,
  captainPromptCandidates,
  isCurrentCaptain,
  canSelectBenchPlayer,
  isLiberoMember,
  historyStack,
} = controller

const { openThemeSheet } = useTheme()

const menuOpen = ref(false)
const rulesOpen = ref(false)
const rotationOpen = ref(false)
const benchSide = ref('')
const pendingSlot = ref(-1)
const timeoutLeft = ref(0)
const timeoutSide = ref('')
const keepLeft = ref(0)

let timeoutTimer = null
let keepTimer = null

const COURT_LABELS = ['4号位', '3号位', '2号位', '5号位', '6号位', '1号位']
const LEFT_ORDER = [3, 0, 4, 1, 5, 2]
const RIGHT_ORDER = [2, 5, 1, 4, 0, 3]

const gamesTotal = computed(() => {
  const bestOf = Number(state.info?.bestOf || 5)
  return [1, 3, 5].includes(bestOf) ? bestOf : 5
})

const ruleText = computed(() => {
  const bestOf = Number(state.info?.bestOf || 5)
  const label = bestOf === 5 ? '五局三胜' : bestOf === 3 ? '三局两胜' : '一局定胜负'
  const points = Number(state.info?.pointsToWin || 25)
  const deciding = Number(state.info?.decidingPointsToWin || 15)
  return `${label} · ${points} 分 · 决胜局 ${deciding} 分`
})

const authLabel = computed(() => {
  if (state.isReadOnly) return '只读'
  if (state.lockDenied) return '未执裁'
  return '本机执裁'
})

const canOperate = computed(() => (
  !state.isReadOnly
  && !state.isLocked
  && state.lineupReady
  && !state.pendingDecision
  && !state.isCaptainPromptActive
  && !state.isFinalGameSideSwitchPromptActive
  && !state.isTransitioningToNextGame
))

const canUndo = computed(() => canOperate.value && historyStack.value.length > 0)
const canTimeout = computed(() => canOperate.value && (state.leftTimeouts > 0 || state.rightTimeouts > 0))

const lockVisible = computed(() => (
  state.lockDenied || state.lockGuard.maskMode === 'denied' || state.lockGuard.maskMode === 'lost'
))

const retireTeamName = computed(() => (
  state.pendingRetireSide === 'right' ? rightTeamName.value : leftTeamName.value
))

const settlementTitle = computed(() => {
  if (state.retiredSide) {
    return `${state.retiredSide === 'right' ? rightTeamName.value : leftTeamName.value} 已退赛`
  }
  return '比赛结束'
})

const pendingSlotLabel = computed(() => (
  pendingSlot.value >= 0 ? COURT_LABELS[pendingSlot.value] : '场上队员'
))

function slots(side) {
  const order = side === 'left' ? LEFT_ORDER : RIGHT_ORDER
  const court = side === 'left' ? state.leftCourt : state.rightCourt
  const team = side === 'left' ? state.leftTeam : state.rightTeam
  return order.map((dataIndex) => {
    const memberId = (court && court[dataIndex]) || ''
    const member = team.members.find((item) => item.id === memberId) || null
    return {
      dataIndex,
      label: COURT_LABELS[dataIndex],
      memberId,
      member,
      isCaptain: isCurrentCaptain(side, memberId),
      isLibero: isLiberoMember(side, memberId),
      isServer: state.serveSide === side && dataIndex === 5,
    }
  })
}

function benchMembers(side) {
  const team = side === 'left' ? state.leftTeam : state.rightTeam
  if (!team) return []
  return team.members.filter((member) => canSelectBenchPlayer(side, member.id))
}

const benchMemberRows = computed(() => balancedRows(benchMembers(benchSide.value), 4))

function addPoint(side) {
  if (!canOperate.value) return
  controller.actions.addScore(side)
}

function undo() {
  if (!canUndo.value) return
  controller.actions.undo()
}

function openTimeout() {
  if (!canTimeout.value) return
  controller.actions.requestTimeout()
}

function chooseTimeout(side) {
  const remaining = side === 'left' ? state.leftTimeouts : state.rightTimeouts
  if (remaining <= 0) return
  const ok = controller.actions.requestTimeout(side)
  if (!ok) return
  timeoutSide.value = side
  timeoutLeft.value = 30
  if (timeoutTimer) clearInterval(timeoutTimer)
  timeoutTimer = setInterval(() => {
    timeoutLeft.value -= 1
    if (timeoutLeft.value <= 0) endTimeout()
  }, 1000)
}

function endTimeout() {
  timeoutLeft.value = 0
  if (timeoutTimer) {
    clearInterval(timeoutTimer)
    timeoutTimer = null
  }
}

function askRetire(side) {
  if (!canOperate.value) return
  menuOpen.value = false
  controller.actions.requestRetire(side)
}

function confirmRetire() {
  controller.actions.confirmRetire()
}

function cancelDecision() {
  controller.actions.cancelDecision()
}

function tapSlot(side, dataIndex) {
  if (state.isReadOnly || state.isLocked) return
  if (state.selectedBench.side === side && state.selectedBench.memberId) {
    const ok = controller.actions.handleCourtSlot(side, dataIndex)
    if (!ok) showUiToast('不符合排球对位换人规则')
    closeBench()
    return
  }
  benchSide.value = side
  pendingSlot.value = dataIndex
}

function pickBench(memberId) {
  if (!benchSide.value) return
  controller.actions.selectBench(benchSide.value, memberId)
  if (pendingSlot.value >= 0) {
    const ok = controller.actions.handleCourtSlot(benchSide.value, pendingSlot.value)
    if (!ok) showUiToast('不符合排球对位换人规则')
  }
  closeBench()
}

function closeBench() {
  benchSide.value = ''
  pendingSlot.value = -1
}

function selectCaptain(memberId) {
  state.captainCandidateMemberId = memberId
}

function confirmCaptain() {
  controller.actions.confirmCaptainSelection()
}

function keepSide() {
  if (!state.canKeepCurrentDisplaySide) return
  controller.actions.keepCurrentDisplaySide()
}

function switchSide() {
  controller.actions.confirmDisplaySideSwitch()
}

function rotate(side, direction) {
  controller.actions.rotateStartingLineup(side, direction)
}

function toggleMuted() {
  controller.actions.toggleScoreMuted()
  menuOpen.value = false
}

function retryNextLineup() {
  controller.actions.retryNextLineup()
}

function syncSettlement() {
  controller.actions.syncAndBack()
}

function retryLock() {
  if (typeof state.lockGuard.retry === 'function') state.lockGuard.retry()
}

function backFromLock() {
  if (typeof state.lockGuard.back === 'function') state.lockGuard.back()
  else navigateBackOrHome()
}

function goBack() {
  if (state.isFinalGameSideSwitchPromptActive) {
    showUiToast('请先处理决胜局换边')
    return
  }
  if (state.isLocked || state.isReadOnly) {
    navigateBackOrHome()
    return
  }
  if (state.leftScore || state.rightScore || state.gameScores.length) {
    showUiToast('比赛进行中，请先完成结算')
    return
  }
  navigateBackOrHome()
}

watch(() => state.isFinalGameSideSwitchPromptActive, (active) => {
  if (keepTimer) {
    clearInterval(keepTimer)
    keepTimer = null
  }
  if (!active) {
    keepLeft.value = 0
    return
  }
  keepLeft.value = 5
  keepTimer = setInterval(() => {
    keepLeft.value -= 1
    if (keepLeft.value <= 0) {
      clearInterval(keepTimer)
      keepTimer = null
    }
  }, 1000)
})
</script>

<style scoped>
.vb {
  position: relative;
  display: flex;
  flex-direction: column;
  height: 100vh;
  overflow: hidden;
  background: var(--block);
  color: var(--on-block);
  user-select: none;
}

.vb-top {
  position: relative;
  z-index: 5;
  display: flex;
  height: 44px;
  flex: 0 0 44px;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 0 120px 0 14px;
  background: var(--block-2);
}

.vb-top__left,
.vb-top__tools {
  display: flex;
  align-items: center;
  gap: 8px;
}

.vb-icon {
  display: flex;
  width: 30px;
  height: 30px;
  flex: 0 0 auto;
  align-items: center;
  justify-content: center;
  background: rgba(247, 247, 239, 0.1);
  color: var(--on-block);
}

.vb-icon--pressed {
  background: var(--accent);
  color: var(--accent-ink);
}

.vb-event {
  display: flex;
  align-items: center;
  gap: 7px;
}

.vb-event__dot {
  width: 6px;
  height: 6px;
  background: var(--alert);
}

.vb-event__dot.is-off {
  background: var(--on-block-muted);
}

.vb-event__name {
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 10px;
  letter-spacing: 0.14em;
  color: var(--on-block-muted);
  white-space: nowrap;
}

.vb-top__mid {
  display: flex;
  align-items: center;
  gap: 6px;
}

.vb-chip {
  padding: 4px 9px;
  background: var(--block);
  color: var(--accent);
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 9px;
  letter-spacing: 0.1em;
  white-space: nowrap;
}

.vb-chip--muted {
  color: var(--on-block-muted);
}

.vb-auth {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 9px;
  font-weight: 700;
  letter-spacing: 0.08em;
  color: var(--on-block-muted);
  white-space: nowrap;
}

.vb-auth::before {
  content: "";
  width: 5px;
  height: 5px;
  background: var(--accent);
}

.vb-auth.is-off::before {
  background: var(--on-block-muted);
}

.vb-banner {
  position: relative;
  z-index: 4;
  padding: 5px 14px;
  background: var(--alert);
  color: var(--alert-ink);
  font-size: 10px;
  font-weight: 700;
}

.vb-banner--alert {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.vb-banner__action {
  padding: 3px 8px;
  background: var(--block);
  color: var(--on-block);
}

.vb-main {
  display: flex;
  min-height: 0;
  flex: 1;
}

.vb-team {
  position: relative;
  display: flex;
  width: 23%;
  min-width: 0;
  flex-direction: column;
  justify-content: center;
  gap: 3px;
  padding: 10px 16px;
  overflow: hidden;
}

.vb-team--left {
  align-items: flex-end;
  text-align: right;
}

.vb-team--right {
  align-items: flex-start;
  background: var(--accent);
  color: var(--accent-ink);
}

.vb-team__ghost {
  position: absolute;
  right: 6px;
  bottom: 0;
  font-size: 120px;
  line-height: 0.8;
  color: rgba(247, 247, 239, 0.05);
  pointer-events: none;
}

.vb-team--right .vb-team__ghost {
  right: auto;
  left: 6px;
  color: rgba(11, 11, 12, 0.08);
}

.vb-team__head {
  display: flex;
  align-items: center;
  gap: 8px;
}

.vb-team--right .vb-team__head {
  flex-direction: row-reverse;
}

.vb-side {
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 8px;
  letter-spacing: 0.14em;
  color: var(--on-block-muted);
}

.vb-team--right .vb-side {
  color: rgba(11, 11, 12, 0.58);
}

.vb-serve {
  display: flex;
  align-items: center;
  gap: 4px;
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 9px;
  letter-spacing: 0.12em;
  color: var(--on-block-muted);
  opacity: 0;
}

.vb-serve.is-on {
  opacity: 1;
}

.vb-team--right .vb-serve {
  flex-direction: row-reverse;
  color: var(--accent-ink);
}

.vb-serve__arrow {
  width: 0;
  height: 0;
  border-top: 4px solid transparent;
  border-bottom: 4px solid transparent;
  border-left: 7px solid var(--accent);
}

.vb-team--right .vb-serve__arrow {
  border-right: 7px solid var(--accent-ink);
  border-left: 0;
}

.vb-team__name {
  display: block;
  max-width: 100%;
  overflow: hidden;
  font-size: 5.2vh;
  line-height: 1.05;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.vb-sets {
  display: flex;
  align-items: center;
  gap: 4px;
}

.vb-team--right .vb-sets {
  flex-direction: row-reverse;
}

.vb-sets__label {
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 8px;
  letter-spacing: 0.1em;
  color: var(--on-block-muted);
}

.vb-team--right .vb-sets__label {
  color: rgba(11, 11, 12, 0.58);
}

.vb-sets__bar {
  width: 14px;
  height: 5px;
  background: rgba(247, 247, 239, 0.18);
}

.vb-sets__bar.is-won {
  background: var(--accent);
}

.vb-team--right .vb-sets__bar {
  background: rgba(11, 11, 12, 0.2);
}

.vb-team--right .vb-sets__bar.is-won {
  background: var(--accent-ink);
}

.vb-score {
  display: block;
  margin: 2px 0;
  font-size: 20vh;
  line-height: 0.78;
}

.vb-team--right .vb-score {
  color: var(--accent-ink);
}

.vb-stat {
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.vb-team--left .vb-stat {
  align-items: flex-end;
}

.vb-stat__label {
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 8px;
  letter-spacing: 0.12em;
  color: var(--on-block-muted);
}

.vb-team--right .vb-stat__label {
  color: rgba(11, 11, 12, 0.58);
}

.vb-dots {
  display: flex;
  gap: 4px;
}

.vb-dot {
  width: 12px;
  height: 6px;
  background: var(--accent);
}

.vb-dot.is-off {
  background: rgba(247, 247, 239, 0.18);
}

.vb-team--right .vb-dot {
  background: var(--accent-ink);
}

.vb-team--right .vb-dot.is-off {
  background: rgba(11, 11, 12, 0.2);
}

.vb-court {
  position: relative;
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  padding: 4px 8px 2px;
  background: var(--block);
}

.vb-court__head,
.vb-court__foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 8px;
  letter-spacing: 0.1em;
  color: var(--on-block-muted);
}

.vb-court__head {
  flex: 0 0 auto;
}

.vb-court__serve {
  color: var(--accent);
}

.vb-court__grid {
  display: flex;
  min-height: 0;
  flex: 1;
  gap: 5px;
  margin: 4px 0;
}

.vb-half {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
}

.vb-half__label {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 5px;
  margin-bottom: 3px;
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 8px;
  color: var(--on-block-muted);
}

.vb-half__team {
  font-family: var(--font-body);
  font-style: normal;
  font-size: 10px;
  font-weight: 700;
  color: var(--on-block);
}

.vb-rotation {
  display: grid;
  min-height: 0;
  flex: 1;
  grid-template-columns: 1fr 1fr;
  grid-template-rows: repeat(3, 1fr);
  gap: 3px;
}

.vb-cell {
  position: relative;
  display: flex;
  min-height: 0;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 1px;
  padding: 2px;
  background: rgba(247, 247, 239, 0.07);
  color: var(--on-block);
}

.vb-cell--pressed {
  opacity: 0.82;
}

.vb-cell.is-empty {
  opacity: 0.5;
}

.vb-cell.is-server {
  background: var(--accent);
  color: var(--accent-ink);
}

.vb-cell__no {
  font-size: 18px;
  line-height: 0.9;
}

.vb-cell__name {
  display: block;
  max-width: 100%;
  overflow: hidden;
  font-size: 9px;
  line-height: 1.1;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.vb-cell__pos {
  font-family: var(--font-num);
  font-style: italic;
  font-size: 7px;
  color: var(--on-block-muted);
}

.vb-cell.is-server .vb-cell__pos {
  color: rgba(11, 11, 12, 0.58);
}

.vb-cell__role {
  position: absolute;
  right: 2px;
  bottom: 1px;
  padding: 1px 2px;
  background: rgba(247, 247, 239, 0.12);
  color: var(--accent);
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 700;
  font-size: 7px;
  line-height: 1;
}

.vb-cell.is-server .vb-cell__role {
  background: rgba(11, 11, 12, 0.14);
  color: var(--accent-ink);
}

.vb-net {
  display: flex;
  width: 20px;
  flex: 0 0 20px;
  align-items: center;
  justify-content: center;
  background: repeating-linear-gradient(
    180deg,
    rgba(247, 247, 239, 0.22) 0 3px,
    transparent 3px 6px
  );
}

.vb-net text {
  font-family: var(--font-num);
  font-style: italic;
  font-size: 7px;
  letter-spacing: 0.2em;
  color: var(--on-block-muted);
}

.vb-court__foot {
  flex: 0 0 auto;
}

.vb-foot__set {
  color: var(--on-block);
}

.vb-controls {
  position: relative;
  z-index: 6;
  display: flex;
  height: 80px;
  flex: 0 0 80px;
  background: var(--block);
  padding-bottom: env(safe-area-inset-bottom);
}

.vb-add {
  display: flex;
  min-width: 0;
  flex: 1;
  align-items: center;
  justify-content: center;
  gap: 10px;
  padding: 0 12px;
}

.vb-add--left {
  background: var(--accent);
  color: var(--accent-ink);
}

.vb-add--right {
  background: var(--card);
  color: var(--text);
}

.vb-add--pressed {
  opacity: 0.86;
}

.vb-add.is-disabled {
  opacity: 0.38;
}

.vb-add__plus {
  font-size: 36px;
  line-height: 1;
}

.vb-add__who {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 1px;
}

.vb-add__name {
  display: block;
  max-width: 20vw;
  overflow: hidden;
  font-size: 16px;
  line-height: 1.1;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.vb-add__hint {
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 8px;
  letter-spacing: 0.14em;
  opacity: 0.58;
}

.vb-ctrl-group {
  display: flex;
  flex: 0 0 auto;
  background: var(--block);
}

.vb-ctrl {
  display: flex;
  width: 58px;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 3px;
  color: var(--on-block-muted);
}

.vb-ctrl--pressed {
  background: var(--block-2);
  color: var(--accent);
}

.vb-ctrl.is-disabled {
  opacity: 0.34;
}

.vb-ctrl__label {
  font-size: 9px;
  font-weight: 700;
}

.vb-readonly {
  position: absolute;
  z-index: 7;
  right: 0;
  bottom: 80px;
  left: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 4px 10px;
  background: var(--alert);
  color: var(--alert-ink);
  font-size: 9px;
  font-weight: 700;
}

.vb-rotate {
  display: none;
}

.vb-veil {
  position: fixed;
  z-index: 400;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 12px;
  background: rgba(11, 11, 12, 0.88);
}

.vb-veil--center {
  padding: 14px;
}

.vb-sheet {
  display: flex;
  width: 100%;
  max-width: 520px;
  max-height: calc(100vh - 24px);
  flex-direction: column;
  background: var(--block-2);
  color: var(--on-block);
}

.vb-sheet__head {
  display: flex;
  flex: 0 0 auto;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 14px;
  background: var(--block);
}

.vb-eyebrow {
  display: block;
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 8px;
  letter-spacing: 0.2em;
  color: var(--accent);
}

.vb-sheet__title {
  display: block;
  margin-top: 2px;
  font-size: 22px;
  line-height: 1.05;
}

.vb-sheet__body {
  min-height: 0;
  max-height: 58vh;
  flex: 1;
  padding: 12px 14px;
}

.vb-sheet__foot {
  padding: 10px 14px 14px;
}

.vb-close {
  display: flex;
  width: 28px;
  height: 28px;
  flex: 0 0 auto;
  align-items: center;
  justify-content: center;
  background: rgba(247, 247, 239, 0.12);
}

.vb-row {
  display: flex;
  align-items: center;
  gap: 10px;
  min-height: 50px;
  padding: 8px 10px;
  background: var(--block);
}

.vb-row + .vb-row {
  margin-top: 6px;
}

.vb-row--pressed {
  opacity: 0.82;
}

.vb-row.is-disabled {
  opacity: 0.38;
}

.vb-row.is-selected {
  background: var(--accent);
  color: var(--accent-ink);
}

.vb-row__body {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  gap: 2px;
}

.vb-row__title {
  font-size: 13px;
  font-weight: 700;
}

.vb-row__desc {
  font-size: 9px;
  line-height: 1.5;
  color: var(--on-block-muted);
}

.vb-row.is-selected .vb-row__desc {
  color: rgba(11, 11, 12, 0.58);
}

.vb-row__arrow {
  font-family: var(--font-num);
  font-style: italic;
  font-size: 15px;
  color: var(--on-block-muted);
}

.vb-row__code {
  width: 26px;
  font-size: 16px;
  text-align: center;
}

.vb-kv {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 7px 0;
  border-bottom: 1px solid rgba(247, 247, 239, 0.1);
  font-size: 11px;
  color: var(--on-block);
}

.vb-kv--gap {
  margin-top: 10px;
}

.vb-actions {
  display: flex;
  gap: 8px;
  margin-top: 10px;
}

.vb-action {
  display: flex;
  min-height: 38px;
  flex: 1;
  align-items: center;
  justify-content: center;
  background: rgba(247, 247, 239, 0.12);
  color: var(--on-block);
  font-size: 12px;
  font-weight: 700;
}

.vb-action--accent {
  background: var(--accent);
  color: var(--accent-ink);
}

.vb-action--danger {
  background: var(--alert);
  color: var(--alert-ink);
}

.vb-action.is-disabled {
  opacity: 0.4;
}

.vb-decision {
  width: 100%;
  max-width: 380px;
  padding: 16px;
  background: var(--block-2);
  color: var(--on-block);
}

.vb-decision__title {
  display: block;
  margin-top: 4px;
  font-size: 26px;
  line-height: 1.1;
}

.vb-decision__desc {
  display: block;
  margin-top: 8px;
  font-size: 10px;
  line-height: 1.6;
  color: var(--on-block-muted);
}

.vb-choice {
  display: flex;
  gap: 8px;
  margin-top: 12px;
}

.vb-choice__team {
  display: flex;
  flex: 1;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  padding: 10px 6px;
  background: rgba(247, 247, 239, 0.08);
}

.vb-choice__team.is-disabled {
  opacity: 0.35;
}

.vb-choice__name {
  font-size: 11px;
  font-weight: 700;
}

.vb-choice__count {
  font-size: 30px;
  line-height: 1;
  color: var(--accent);
}

.vb-choice__hint {
  font-size: 8px;
  color: var(--on-block-muted);
}

.vb-countdown {
  position: fixed;
  z-index: 410;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  background: rgba(11, 11, 12, 0.94);
  color: var(--on-block);
}

.vb-countdown__team {
  font-size: 26px;
}

.vb-countdown__num {
  font-size: 90px;
  line-height: 1;
  color: var(--accent);
}

.vb-subtray {
  position: fixed;
  z-index: 420;
  right: 0;
  bottom: 0;
  left: 0;
  padding: 10px 14px calc(12px + env(safe-area-inset-bottom));
  background: var(--block-2);
  color: var(--on-block);
}

.vb-subtray__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 8px;
}

.vb-subtray__eyebrow {
  display: block;
  font-family: var(--font-num);
  font-style: italic;
  font-size: 8px;
  letter-spacing: 0.18em;
  color: var(--accent);
}

.vb-subtray__title {
  display: block;
  margin-top: 2px;
  font-size: 16px;
}

.vb-subtray__list {
  width: 100%;
  max-height: 200px;
}

.vb-subtray__row {
  display: flex;
  gap: 6px;
}

.vb-subtray__row + .vb-subtray__row {
  margin-top: 6px;
}

.vb-bench {
  display: flex;
  width: auto;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  padding: 8px 4px;
  background: rgba(247, 247, 239, 0.08);
}

.vb-bench--pressed {
  opacity: 0.82;
}

.vb-bench.is-selected {
  background: var(--accent);
  color: var(--accent-ink);
}

.vb-bench__no {
  font-size: 18px;
  line-height: 1;
}

.vb-bench__name {
  font-size: 11px;
}

.vb-bench__tag {
  font-size: 8px;
  color: var(--accent);
}

.vb-bench.is-selected .vb-bench__tag {
  color: var(--accent-ink);
}

.vb-settlement {
  width: 100%;
  max-width: 400px;
  padding: 16px;
  background: var(--block-2);
  color: var(--on-block);
}

.vb-settlement__title {
  display: block;
  margin-top: 4px;
  font-size: 26px;
}

.vb-settlement__teams {
  display: flex;
  align-items: baseline;
  gap: 8px;
  margin-top: 10px;
}

.vb-settlement__winner {
  font-size: 22px;
  color: var(--accent);
}

.vb-settlement__vs {
  font-size: 10px;
  color: var(--on-block-muted);
}

.vb-settlement__loser {
  font-size: 13px;
  color: var(--on-block-muted);
}

.vb-settlement__score {
  display: block;
  margin-top: 6px;
  font-size: 44px;
  line-height: 0.9;
}

.vb-settlement__meta {
  display: block;
  margin: 6px 0 14px;
  font-size: 9px;
  color: var(--on-block-muted);
}

@media (orientation: portrait) and (max-width: 700px) {
  .vb {
    display: none;
  }

  .vb-rotate {
    display: flex;
    height: 100vh;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 10px;
    padding: 24px;
    background: var(--block);
    color: var(--on-block);
    text-align: center;
  }

  .vb-rotate__mark {
    width: 26px;
    height: 40px;
    border: 3px solid var(--accent);
    transform: rotate(-90deg);
  }

  .vb-rotate__title {
    font-size: 22px;
  }

  .vb-rotate__desc {
    font-size: 11px;
    line-height: 1.6;
    color: var(--on-block-muted);
  }
}
</style>
