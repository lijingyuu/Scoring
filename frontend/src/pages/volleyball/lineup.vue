<template>
  <view class="page" :class="pageClassNames" :style="pageStyle">
    <view class="state-layer" v-if="loading">
      <text class="state-text">正在加载排球轮次填写...</text>
    </view>

    <view class="state-layer" v-else-if="isError">
      <text class="state-text state-error">{{ errorText }}</text>
      <button class="retry-btn" @click="loadMatch">重新加载</button>
    </view>

    <view class="lineup-page" v-else>
      <LockMask
        v-if="lockGuard.maskMode.value"
        :title="lockGuard.maskTitle.value"
        :message="lockGuard.maskMessage.value"
        :score="lockGuard.maskScore.value"
        :retry-label="lockGuard.maskMode.value === 'denied' ? '重试获取' : '重新获取执裁权'"
        :retry-disabled="lockGuard.retryDisabled.value"
        :retrying="lockGuard.retrying.value"
        @retry="lockGuard.retry"
        @back="lockGuard.back" />
      <view v-if="setupPage === 'main'" class="setup-page">
        <view class="page-topbar">
          <view class="page-back" @click="handlePageBack">返回</view>
          <view class="page-topbar-spacer"></view>
        </view>

        <view class="lineup-header">
          <text class="lineup-subtitle">第 {{ currentGameNo }} 局</text>
          <text class="lineup-title">轮次填写</text>
        </view>

        <view
          v-if="shouldShowReportMeta"
          class="setup-section report-meta-section">
          <view class="report-meta-card">
            <text class="setup-label report-meta-title">比赛信息</text>
            <view v-if="!reportMetaEditable" class="report-meta-tip">
              <text class="report-meta-tip-text">验证权限后可填写比赛时间和签名</text>
              <button class="report-meta-auth-btn" :disabled="isReadOnly" @click="openRefereeAuth">裁判验证</button>
            </view>
            <view class="report-meta-row">
              <text class="report-meta-label">比赛时间</text>
              <input
                class="report-meta-input"
                v-model="reportMetaDraft.matchTimeText"
                :disabled="isReadOnly || !reportMetaEditable"
                placeholder="例如 2026-06-15 19:30" />
            </view>
            <view class="report-meta-row">
              <text class="report-meta-label">主裁</text>
              <input
                class="report-meta-input"
                v-model="reportMetaDraft.chiefRefereeName"
                :disabled="isReadOnly || !reportMetaEditable"
                placeholder="请输入主裁姓名" />
            </view>
            <view class="report-meta-row">
              <text class="report-meta-label">副裁</text>
              <input
                class="report-meta-input"
                v-model="reportMetaDraft.assistantRefereeName"
                :disabled="isReadOnly || !reportMetaEditable"
                placeholder="请输入副裁姓名" />
            </view>
          </view>
        </view>

        <view class="setup-section">
          <text class="setup-label">选择发球方</text>
          <view class="serve-options">
            <view
              class="serve-option"
              :class="{ active: displayDraftServeSide === 'left', disabled: isReadOnly }"
              @click="setDraftServeSide('left')">
              {{ leftDisplayTeamName }}
            </view>
            <view
              class="serve-option"
              :class="{ active: displayDraftServeSide === 'right', disabled: isReadOnly }"
              @click="setDraftServeSide('right')">
              {{ rightDisplayTeamName }}
            </view>
          </view>
        </view>

        <view
          v-if="showStartingSideSwitch"
          class="setup-section side-switch-section">
          <button class="side-switch-btn" :disabled="isReadOnly" @click="swapStartingSides">
            换边
          </button>
        </view>

        <view class="setup-section team-entry-list">
          <view class="team-entry-btn" :class="{ disabled: isReadOnly }" @click="openLineupEditor('left')">
            <text class="team-entry-name">{{ leftDisplayTeamName }}轮次</text>
            <text class="team-entry-meta">{{ teamDraftCount("left") }}/6</text>
          </view>
          <view class="team-entry-btn" :class="{ disabled: isReadOnly }" @click="openLineupEditor('right')">
            <text class="team-entry-name">{{ rightDisplayTeamName }}轮次</text>
            <text class="team-entry-meta">{{ teamDraftCount("right") }}/6</text>
          </view>
        </view>

        <view class="lineup-footer">
          <button class="confirm-btn" :disabled="isReadOnly" @click="confirmLineup">开始比赛</button>
        </view>
      </view>

      <view v-else class="setup-page setup-editor-page">
        <view class="editor-topbar" :class="{ dimmed: isSelectingMiddlePair }">
          <view class="editor-back" @click="backToSetupHome">返回</view>
          <text class="lineup-title"
            >{{ currentEditorDisplayTeamName }}轮次填写</text
          >
          <view class="editor-topbar-spacer"></view>
        </view>

        <view class="editor-body">
          <view class="editor-main-panel">
            <view class="draft-area" :class="{ focus: isSelectingMiddlePair }">
              <view class="rotation-actions">
                <button
                  class="rotation-btn"
                  :disabled="!canRotateCurrentLineup"
                  @click="rotateCurrentEditorCourt('counterclockwise')">
                  逆时针
                </button>
                <button
                  class="rotation-btn"
                  :disabled="!canRotateCurrentLineup"
                  @click="rotateCurrentEditorCourt('clockwise')">
                  顺时针
                </button>
              </view>
              <view
                class="draft-slots editor-slots"
                :class="{ pulsing: isSelectingMiddlePair }">
                <view
                  class="draft-slot"
                  :class="{
                    active:
                      canEditCurrentLineup &&
                      draftActive.side === setupPage &&
                      draftActive.index === index,
                    selected: isMiddlePairSlot(index),
                  }"
                  v-for="(memberId, index) in currentEditorCourt"
                  :key="setupPage + '_draft_' + index"
                  @click="handleDraftSlotClick(index)">
                  <text class="draft-pos">{{ slotLabel(index) }}</text>
                  <text class="draft-no">{{
                    memberNameText(setupPage, memberId)
                  }}</text>
                </view>
              </view>

              <view class="libero-entry-row">
                <button class="libero-entry-btn" @click="startLiberoSetup">
                  {{
                    hasCurrentEditorLiberoSetup
                      ? "重新设置自由人"
                      : "开始添加自由人"
                  }}
                </button>
              </view>

              <view class="libero-focus-panel" v-if="isSelectingMiddlePair">
                <text class="libero-focus-text">请确认副攻位置</text>
                <button
                  class="focus-confirm-btn"
                  :disabled="!pendingMiddlePairIndexes.length"
                  @click="confirmMiddlePair">
                  确定
                </button>
              </view>

              <view
                class="libero-binding-card"
                v-else-if="showLiberoBindingPanel">
                <view class="libero-binding-head">
                  <text class="libero-binding-title">自由人绑定</text>
                  <text
                    class="libero-binding-link"
                    @click="resetCurrentEditorLiberoSetup"
                    >修改首发</text
                  >
                </view>
                <view
                  class="libero-binding-row"
                  v-for="item in currentEditorMiddleBlockers"
                  :key="item.liberoKey">
                  <view class="libero-binding-main">
                    <view>
                      <text class="libero-binding-name"
                        >副攻{{ item.orderNo }}</text
                      >
                      <text class="libero-binding-player"
                        >{{ item.jerseyNumber }}号 {{ item.name }}</text
                      >
                    </view>
                    <view
                      class="libero-slot"
                      :class="{ active: activeLiberoKey === item.liberoKey }"
                      @click="activateLiberoSlot(item.liberoKey)">
                      <text class="draft-pos">自由人{{ item.orderNo }}</text>
                      <text class="draft-no">{{
                        liberoMemberText(item.liberoKey)
                      }}</text>
                    </view>
                  </view>
                </view>
              </view>
            </view>

            <scroll-view
              class="draft-roster editor-roster"
              :class="{ dimmed: isSelectingMiddlePair }"
              scroll-y>
              <view
                v-if="showLiberoBindingPanel"
                class="draft-member libero-empty-option"
                :class="{
                  chosen: currentEditorLiberoValue(activeLiberoKey) === '',
                }"
                @click="handleRosterMemberClick('')">
                <text>不绑定</text>
                <text>清空当前自由人</text>
              </view>
              <view
                class="draft-member"
                :class="{
                  chosen: rosterMemberChosen(member.id),
                  active: rosterMemberActive(member.id),
                  disabled: !canPickRosterMember,
                }"
                v-for="member in currentEditorRosterMembers"
                :key="setupPage + '_draft_member_' + member.id"
                @click="handleRosterMemberClick(member.id)">
                <text>{{ member.jerseyNumber }}</text>
                <text>{{ member.name }}</text>
              </view>
              <view
                class="draft-empty"
                v-if="!currentEditorRosterMembers.length"
                >当前没有可选替补</view
              >
            </scroll-view>
          </view>
        </view>

        <view class="lineup-footer">
          <button class="confirm-btn" @click="backToSetupHome">完成</button>
        </view>
      </view>
    </view>
      <RefereeAuthPopup
        v-model:visible="showRefereeAuth"
        :loading="authLoading"
        title="裁判验证"
        description="请输入裁判密码，验证后可编辑比赛信息。"
        confirmText="验证"
        @submit="doRefereeAuth"
        @cancel="closeRefereeAuth"
      />
  </view>
</template>

<script setup>
import { computed, onUnmounted, ref, watch } from "vue";
import { onBackPress, onLoad, onUnload } from "@dcloudio/uni-app";
import RefereeAuthPopup from "@/components/RefereeAuthPopup.vue";
import { ensureAuth, guardProfileBeforeAction } from "@/store/auth";
import { navigateBackOrHome } from "@/utils/back-navigation";
import { request } from "@/utils/request";

import { requireMatchOperator } from "@/utils/match-guard";
import LockMask from "@/components/LockMask.vue";
import { useLockGuard } from "@/composables/use-lock-guard";
import { acquireMatchLockWithRetry, createMatchLockToken, loadMatchLockToken, matchLockHeader, releaseMatchLock, saveMatchLockToken, startMatchLockHeartbeat } from "@/utils/match-lock";
import { useActionLock, useDelayedTapGate } from "@/utils/interaction-guard";
import {
  buildScoreboardUrl,
  cloneCourt,
  cloneLiberoSetup,
  createEmptyLiberoRuntime,
  createEmptyLiberoSetup,
  createEmptyMatchState,
  formatTeamName,
  loadMatchState,
  normalizeParticipantSide,
  normalizeMatchState,
  normalizeTeam,
  saveMatchState,
  shouldPersistLineupDraft,
  swapMatchStateSides,
} from "./match-state";
import { sortVolleyballMembers } from "@/utils/volleyball-team";
import {
  buildRecoveredCacheFromRecord,
  computeRecoveredGameNo,
  getMaxRecoveredEventSeq,
  hasSavedProgress,
  shouldAutoResumeScoreboard,
  shouldSeedEntryDraftFromRemoteConfig,
  shouldUseLocalRecoveryCache,
} from "./score-recovery";

const SLOT_POSITIONS = [4, 3, 2, 5, 6, 1];
const SLOT_OPPOSITE_MAP = {
  0: 5,
  1: 4,
  2: 3,
  3: 2,
  4: 1,
  5: 0,
};
const COUNTERCLOCKWISE_ROTATION_TARGETS = [3, 0, 1, 4, 5, 2];
const CLOCKWISE_ROTATION_TARGETS = [1, 2, 5, 0, 3, 4];

const loading = ref(true);
const isError = ref(false);
const errorText = ref("加载失败");
const tournamentId = ref("");
const matchId = ref("");
const info = ref({});
const leftTeam = ref({ name: "主队", members: [] });
const rightTeam = ref({ name: "客队", members: [] });
const currentGameNo = ref(1);
const draftLeftCourt = ref(Array(6).fill(""));
const draftRightCourt = ref(Array(6).fill(""));
const draftLeftLiberoSetup = ref(createEmptyLiberoSetup());
const draftRightLiberoSetup = ref(createEmptyLiberoSetup());
const draftServeSide = ref("left");
const draftActive = ref({ side: "left", index: 0 });
const setupPage = ref("main");
const editorMode = ref("idle");
const pendingMiddlePairIndexes = ref([]);
const activeLiberoKey = ref("libero1Id");
const pageQuery = ref({});
const displaySideSwapped = ref(false);
const screenLeftParticipantSide = ref("left");
const windowWidth = ref(0);
const windowHeight = ref(0);
const reportMetaDraft = ref({
  matchTimeText: "",
  chiefRefereeName: "",
  assistantRefereeName: "",
});
const tournamentInfo = ref({});
const showRefereeAuth = ref(false);
const authLoading = ref(false);
const draftPersistenceReady = ref(false);
const sessionLockToken = ref("");
const isReadOnly = ref(false);
const resumeNoticeShown = ref(false);
const lockDenied = ref(false);
const lockDeniedMessage = ref("");
const preventAutoResume = ref(false);
const forceServerRecovery = ref(false);
const lockSessionContinued = ref(false);
let stopHeartbeat = null;
let releaseLockPromise = null;
let transferringMatchLock = false;
const { locked: confirmLineupLocked, run: runConfirmLineup } = useActionLock();

const leftDisplayTeam = computed(() => leftTeam.value);
const rightDisplayTeam = computed(() => rightTeam.value);
const leftDisplayTeamName = computed(() =>
  formatTeamName(leftDisplayTeam.value.name),
);
const rightDisplayTeamName = computed(() =>
  formatTeamName(rightDisplayTeam.value.name),
);
const currentEditorTeam = computed(() => {
  const actualSide = toActualSide(setupPage.value);
  return actualSide === "right" ? rightTeam.value : leftTeam.value;
});
const currentEditorCourt = computed(() => {
  const actualSide = toActualSide(setupPage.value);
  return actualSide === "right" ? draftRightCourt.value : draftLeftCourt.value;
});
const currentEditorDisplayTeamName = computed(() =>
  formatTeamName(currentEditorTeam.value.name),
);
const currentEditorLiberoSetup = computed(() => {
  const actualSide = toActualSide(setupPage.value);
  return actualSide === "right"
    ? draftRightLiberoSetup.value
    : draftLeftLiberoSetup.value;
});
const displayDraftServeSide = computed(() => draftServeSide.value);
const currentEditorBenchMembers = computed(() => {
  const onCourt = new Set(currentEditorCourt.value.filter(Boolean));
  return sortVolleyballMembers(
    (currentEditorTeam.value.members || []).filter(
      (member) => !onCourt.has(member.id),
    ),
  );
});
const isSelectingMiddlePair = computed(() => editorMode.value === "selectPair");
const currentResolvedMiddlePairIndexes = computed(
  () => cloneLiberoSetup(currentEditorLiberoSetup.value).pairIndexes,
);
const hasCurrentEditorLiberoSetup = computed(
  () => currentResolvedMiddlePairIndexes.value.length === 2,
);
const showLiberoBindingPanel = computed(() => {
  return (
    setupPage.value !== "main" &&
    !isSelectingMiddlePair.value &&
    hasCurrentEditorLiberoSetup.value
  );
});
const canEditCurrentLineup = computed(
  () => !isReadOnly.value && setupPage.value !== "main" && editorMode.value === "idle",
);
const canPickRosterMember = computed(
  () => !isReadOnly.value && setupPage.value !== "main" && !isSelectingMiddlePair.value,
);
const canRotateCurrentLineup = computed(
  () => !isReadOnly.value && setupPage.value !== "main" && !isSelectingMiddlePair.value,
);
const showStartingSideSwitch = computed(() => {
  const bestOf = Number(info.value.bestOf || 3);
  return currentGameNo.value === 1 || currentGameNo.value === bestOf;
});
const shouldShowReportMeta = computed(() => currentGameNo.value === 1);
const reportMetaEditable = computed(() => !isReadOnly.value && !!tournamentInfo.value?.canOperateMatches && !tournamentInfo.value?.archived);
const currentEditorRosterMembers = computed(() => {
  return showLiberoBindingPanel.value
    ? currentEditorBenchMembers.value
    : sortVolleyballMembers(currentEditorTeam.value.members || []);
});
const currentEditorMiddleBlockers = computed(() => {
  if (currentResolvedMiddlePairIndexes.value.length !== 2) return [];
  return currentResolvedMiddlePairIndexes.value
    .map((slotIndex) => {
      const memberId = currentEditorCourt.value[slotIndex] || "";
      const member = memberById(setupPage.value, memberId);
      return {
        slotIndex,
        memberId,
        name: member?.name || "--",
        jerseyNumber: Number(member?.jerseyNumber || 0),
      };
    })
    .sort((a, b) => a.jerseyNumber - b.jerseyNumber)
    .map((item, index) => ({
      ...item,
      orderNo: index + 1,
      liberoKey: index === 0 ? "libero1Id" : "libero2Id",
    }));
});
const { interactive: liberoFocusInteractive } = useDelayedTapGate(
  () => isSelectingMiddlePair.value,
);
const { interactive: liberoBindingInteractive } = useDelayedTapGate(
  () => showLiberoBindingPanel.value,
);
const orientation = computed(() =>
  windowWidth.value >= windowHeight.value ? "landscape" : "portrait",
);
const isTablet = computed(
  () => Math.min(windowWidth.value || 0, windowHeight.value || 0) >= 720,
);
const sizeBand = computed(() => {
  if (!isTablet.value) return "phone";
  if (orientation.value === "portrait") {
    return windowWidth.value <= 820 ? "pad-portrait-sm" : "pad-portrait-lg";
  }
  if (windowWidth.value <= 1228) return "pad-landscape-sm";
  if (windowWidth.value <= 1400) return "pad-landscape-md";
  return "pad-landscape-lg";
});
const pageClassNames = computed(() => [
  isTablet.value ? "is-tablet" : "is-phone",
  `is-${orientation.value}`,
  sizeBand.value,
]);
const pageStyle = buildBasePortraitPageStyle();

watch(
  reportMetaDraft,
  () => {
    syncDraftToCache();
  },
  { deep: true },
);

function stopMatchLockHeartbeat() {
  if (!stopHeartbeat) return;
  stopHeartbeat();
  stopHeartbeat = null;
}

// 执裁锁遮罩守卫：锁不可得（denied）/中途丢失（lost）→ 全屏遮罩取代旧只读模式
const lockGuard = useLockGuard({
  getMatchId: () => matchId.value,
  acquire: () => acquireMatchLockWithRetry(matchId.value, sessionLockToken.value),
  onRetrySuccess: async (result) => {
    // 重抢成功必须全量重拉：绝不带遮罩期间的旧状态继续保存名单
    beginLockSession(result);
    loading.value = true;
    isError.value = false;
    await loadMatch();
  },
  onBack: () => handlePageBack(),
  // 转交锁由服务端 sameToken 权威判定：探测头带上本页 token（redirect 转交时
  // setupMatchLock 已把 query 的 lockToken 写入 sessionLockToken），不再信任
  // 「URL 带 lockToken」的页面自证（陈旧 URL 会静默顶替同账号另一设备）
  getLockToken: () => sessionLockToken.value,
})

function enterReadOnly() {
  stopMatchLockHeartbeat();
  if (isReadOnly.value) return;
  isReadOnly.value = true;
  void lockGuard.showLost();
}

function denyMatchEntry(message) {
  stopMatchLockHeartbeat();
  isReadOnly.value = true;
  lockDenied.value = true;
  lockDeniedMessage.value = message;
  loading.value = false;
  lockGuard.showDenied(message);
}

// 抢锁成功后的会话副作用（setupMatchLock 成功分支与遮罩重试成功共用）
function beginLockSession(result) {
  lockSessionContinued.value = result?.sameSession === true && !forceServerRecovery.value;
  isReadOnly.value = false;
  lockDenied.value = false;
  lockDeniedMessage.value = "";
  saveMatchLockToken(matchId.value, sessionLockToken.value);
  stopMatchLockHeartbeat();
  stopHeartbeat = startMatchLockHeartbeat(matchId.value, sessionLockToken.value, () => {
    enterReadOnly();
  });
}

async function setupMatchLock() {
  sessionLockToken.value = pageQuery.value.lockToken || loadMatchLockToken(matchId.value) || createMatchLockToken();
  releaseLockPromise = null;
  lockDenied.value = false;
  lockDeniedMessage.value = "";
  try {
    // 带确认抢锁：同账号另一设备持锁时先弹「顶替确认」，探测接口缺失则降级直抢
    const result = await lockGuard.acquireGuarded(
      () => acquireMatchLockWithRetry(matchId.value, sessionLockToken.value),
    );
    if (result?.canceled === true) {
      denyMatchEntry("已取消顶替，当前账号另一台设备正在执裁。");
      return false;
    }
    if (result?.success === true) {
      beginLockSession(result);
      return true;
    }
    denyMatchEntry("当前比赛正由其他设备执裁，请稍后再试。");
    return false;
  } catch (_) {
    denyMatchEntry("暂时无法取得执裁权，请稍后再试。");
    return false;
  }
}

function matchLockRequestOptions(extra = {}) {
  return {
    ...extra,
    header: {
      ...(extra.header || {}),
      ...matchLockHeader(sessionLockToken.value),
    },
  };
}

function showContinueNotice(content) {
  return new Promise((resolve) => {
    uni.showModal({
      title: "继续执裁",
      content,
      showCancel: false,
      confirmText: "继续执裁",
      success: () => resolve(true),
      fail: () => resolve(true),
    });
  });
}

function buildBasePortraitPageStyle(extraTopRpx = 0) {
  let safeTopPx = 0;
  try {
    const info =
      typeof uni.getWindowInfo === "function"
        ? uni.getWindowInfo()
        : uni.getSystemInfoSync();
    const safeInsetTop = Number(info?.safeAreaInsets?.top);
    if (Number.isFinite(safeInsetTop) && safeInsetTop > 0) {
      safeTopPx = safeInsetTop;
    } else {
      const statusBarHeight = Number(info?.statusBarHeight);
      if (Number.isFinite(statusBarHeight) && statusBarHeight > 0) {
        safeTopPx = statusBarHeight;
      }
    }
  } catch (_) {
    // noop
  }

  let extraTopPx = 0;
  if (extraTopRpx > 0) {
    extraTopPx = Math.round(extraTopRpx / 2);
    try {
      if (typeof uni?.upx2px === "function") {
        const px = Number(uni.upx2px(extraTopRpx));
        if (Number.isFinite(px) && px > 0) {
          extraTopPx = px;
        }
      }
    } catch (_) {
      // noop
    }
  }

  const topPx = safeTopPx + extraTopPx;
  return {
    "--safe-top-px": `${topPx}px`,
    boxSizing: "border-box",
    paddingTop: `${topPx}px`,
  };
}

function toActualSide(side) {
  return side === "right" ? "right" : "left";
}

function toDisplaySide(side) {
  return side === "right" ? "right" : "left";
}

function getParticipantSideByScreenSide(side) {
  const normalizedSide = side === "right" ? "right" : "left";
  if (screenLeftParticipantSide.value === "right") {
    return normalizedSide === "right" ? "left" : "right";
  }
  return normalizedSide;
}

function getScreenSideByParticipantSide(side) {
  const normalizedSide = normalizeParticipantSide(side);
  if (screenLeftParticipantSide.value === "right") {
    return normalizedSide === "right" ? "left" : "right";
  }
  return normalizedSide;
}

function toParticipantLineupState(state) {
  const normalized = normalizeMatchState(state);
  if (
    normalizeParticipantSide(normalized.screenLeftParticipantSide) === "left"
  ) {
    return normalized;
  }
  return swapMatchStateSides({
    ...normalized,
    screenLeftParticipantSide: "right",
  });
}

function applyWindowMetrics(size = {}) {
  const nextWidth = Number(size.windowWidth || size.width || 0);
  const nextHeight = Number(size.windowHeight || size.height || 0);
  if (nextWidth > 0) {
    windowWidth.value = nextWidth;
  }
  if (nextHeight > 0) {
    windowHeight.value = nextHeight;
  }
}

function formatNowText() {
  const now = new Date();
  const pad = (value) => String(value).padStart(2, "0");
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())} ${pad(now.getHours())}:${pad(now.getMinutes())}`;
}

function normalizeReportMeta(meta) {
  return {
    matchTimeText: meta?.matchTimeText || "",
    chiefRefereeName: meta?.chiefRefereeName || "",
    assistantRefereeName: meta?.assistantRefereeName || "",
  };
}

function ensureReportMetaDraft(base = {}) {
  const normalized = normalizeReportMeta(base);
  if (!normalized.matchTimeText) {
    normalized.matchTimeText = formatNowText();
  }
  reportMetaDraft.value = normalized;
}

function syncDraftToCache() {
  if (!draftPersistenceReady.value) return;
  const baseState = buildBaseState();
  // 比赛进行中（恢复态）禁止草稿持久化覆盖缓存：否则 reportMetaDraft watcher
  // 会在 loadMatch 恢复路径上把 base court 污染成 live court、清空 liberoRuntime。
  if (!shouldPersistLineupDraft(baseState)) return;
  persistCurrentLineupDraft(buildCurrentLineupState(baseState));
}

function syncWindowMetrics() {
  try {
    if (typeof uni.getWindowInfo === "function") {
      applyWindowMetrics(uni.getWindowInfo());
      return;
    }
    if (typeof uni.getSystemInfoSync === "function") {
      const info = uni.getSystemInfoSync();
      applyWindowMetrics({
        windowWidth: info.windowWidth,
        windowHeight: info.windowHeight,
      });
    }
  } catch (_) {
    // ignore metric errors
  }
}

function handleWindowResize(res) {
  applyWindowMetrics(res?.size || res || {});
}

function memberMap(side) {
  const actualSide = toActualSide(side);
  const team = actualSide === "right" ? rightTeam.value : leftTeam.value;
  const map = new Map();
  for (const member of team.members || []) {
    map.set(member.id, member);
  }
  return map;
}

function memberById(side, memberId) {
  if (!memberId) return null;
  return memberMap(side).get(memberId) || null;
}

function memberNameText(side, memberId) {
  const member = memberById(side, memberId);
  return member ? member.name : "--";
}

function liberoMemberText(key) {
  const memberId = currentEditorLiberoValue(key);
  if (!memberId) return "--";
  const member = memberById(setupPage.value, memberId);
  return member ? member.name : "--";
}

function teamDraftCount(side) {
  const actualSide = toActualSide(side);
  const draft =
    actualSide === "right" ? draftRightCourt.value : draftLeftCourt.value;
  return draft.filter(Boolean).length;
}

function teamDraftComplete(side) {
  return teamDraftCount(side) === 6;
}

function draftContains(side, memberId) {
  const actualSide = toActualSide(side);
  const draft =
    actualSide === "right" ? draftRightCourt.value : draftLeftCourt.value;
  return draft.includes(memberId);
}

function getLiberoSetup(side) {
  const actualSide = toActualSide(side);
  return actualSide === "right"
    ? draftRightLiberoSetup.value
    : draftLeftLiberoSetup.value;
}

function setLiberoSetup(side, setup) {
  const normalized = cloneLiberoSetup(setup);
  const actualSide = toActualSide(side);
  if (actualSide === "right") {
    draftRightLiberoSetup.value = normalized;
  } else {
    draftLeftLiberoSetup.value = normalized;
  }
}

function clearLiberoSetup(side) {
  setLiberoSetup(side, createEmptyLiberoSetup());
}

function normalizePairIndexes(pairIndexes) {
  if (!Array.isArray(pairIndexes) || !pairIndexes.length) return [];
  const anchor = Number(pairIndexes[0]);
  if (!Number.isInteger(anchor) || SLOT_OPPOSITE_MAP[anchor] === undefined) {
    return [];
  }
  return [anchor, SLOT_OPPOSITE_MAP[anchor]];
}

function samePair(left, right) {
  return (
    JSON.stringify(normalizePairIndexes(left)) ===
    JSON.stringify(normalizePairIndexes(right))
  );
}

function sanitizeLiberoSetup(side, rosterMembers = null) {
  if (!teamDraftComplete(side)) {
    clearLiberoSetup(side);
    return;
  }
  const actualSide = toActualSide(side);
  const draft =
    actualSide === "right" ? draftRightCourt.value : draftLeftCourt.value;
  const onCourt = new Set(draft.filter(Boolean));
  const members = Array.isArray(rosterMembers)
    ? rosterMembers
    : actualSide === "right"
      ? rightTeam.value.members || []
      : leftTeam.value.members || [];
  const memberIds = new Set(members.map((member) => member.id));
  const normalized = cloneLiberoSetup(getLiberoSetup(side));
  normalized.pairIndexes = normalizePairIndexes(normalized.pairIndexes);
  if (normalized.pairIndexes.length !== 2) {
    normalized.libero1Id = "";
    normalized.libero2Id = "";
    setLiberoSetup(side, normalized);
    return;
  }
  if (
    normalized.libero1Id &&
    (!memberIds.has(normalized.libero1Id) || onCourt.has(normalized.libero1Id))
  ) {
    normalized.libero1Id = "";
  }
  if (
    normalized.libero2Id &&
    (!memberIds.has(normalized.libero2Id) || onCourt.has(normalized.libero2Id))
  ) {
    normalized.libero2Id = "";
  }
  setLiberoSetup(side, normalized);
}

function currentEditorLiberoValue(key) {
  return currentEditorLiberoSetup.value?.[key] || "";
}

function activeLiberoKeyExists() {
  return currentEditorMiddleBlockers.value.some(
    (item) => item.liberoKey === activeLiberoKey.value,
  );
}

function ensureActiveLiberoKey() {
  if (activeLiberoKeyExists()) return;
  activeLiberoKey.value =
    currentEditorMiddleBlockers.value[0]?.liberoKey || "libero1Id";
}

function activateDraftSlot(side, index) {
  draftActive.value = { side, index };
}

function setDraftServeSide(side) {
  if (isReadOnly.value) return;
  draftServeSide.value = toActualSide(side);
}

function openLineupEditor(side) {
  if (isReadOnly.value) return;
  const actualSide = toActualSide(side);
  const draft =
    actualSide === "right" ? draftRightCourt.value : draftLeftCourt.value;
  const firstEmptyIndex = draft.findIndex((item) => !item);
  draftActive.value = {
    side,
    index: firstEmptyIndex >= 0 ? firstEmptyIndex : 0,
  };
  setupPage.value = side;
  sanitizeLiberoSetup(side);
  pendingMiddlePairIndexes.value = [];
  editorMode.value =
    getLiberoSetup(side).pairIndexes.length === 2 ? "bind" : "idle";
  activeLiberoKey.value = "libero1Id";
  ensureActiveLiberoKey();
}

function backToSetupHome() {
  if (confirmLineupLocked.value) return;
  setupPage.value = "main";
  editorMode.value = "idle";
  pendingMiddlePairIndexes.value = [];
  activeLiberoKey.value = "libero1Id";
}

function handlePageBack() {
  // 返回 false 表示「没离页」：遮罩的「返回」按钮据此决定是否恢复遮罩，
  // 避免「遮罩已清 + isReadOnly 全禁」的无出口死页（提交中会锁住返回）
  if (confirmLineupLocked.value) return false;
  navigateBackOrHome();
  return true;
}

function slotLabel(index) {
  return `${SLOT_POSITIONS[index] || index + 1}号位`;
}

function rotationTargetIndexes(direction) {
  return direction === "clockwise"
    ? CLOCKWISE_ROTATION_TARGETS
    : COUNTERCLOCKWISE_ROTATION_TARGETS;
}

function rotateCourtDraft(court, direction) {
  const source = cloneCourt(court);
  const targetIndexes = rotationTargetIndexes(direction);
  const rotated = Array(6).fill("");
  source.forEach((memberId, index) => {
    rotated[targetIndexes[index]] = memberId;
  });
  return rotated;
}

function rotatePairIndexes(pairIndexes, direction, court = null, rotatedCourt = null) {
  const normalized = normalizePairIndexes(pairIndexes);
  if (normalized.length !== 2) return [];
  if (Array.isArray(court) && Array.isArray(rotatedCourt)) {
    const member0 = court[normalized[0]];
    const member1 = court[normalized[1]];
    if (member0 && member1) {
      const idx0 = rotatedCourt.indexOf(member0);
      const idx1 = rotatedCourt.indexOf(member1);
      if (idx0 >= 0 && idx1 >= 0) {
        return normalizePairIndexes([idx0, idx1]);
      }
    }
  }
  const targetIndexes = rotationTargetIndexes(direction);
  return normalizePairIndexes(normalized.map((index) => targetIndexes[index]));
}

function rotateCurrentEditorCourt(direction) {
  if (isReadOnly.value || !canRotateCurrentLineup.value) return;
  const side = setupPage.value;
  const actualSide = toActualSide(side);
  const currentCourt = currentEditorCourt.value;
  const rotatedCourt = rotateCourtDraft(currentCourt, direction);
  const currentSetup = cloneLiberoSetup(getLiberoSetup(side));
  const rotatedSetup = {
    ...currentSetup,
    pairIndexes: rotatePairIndexes(currentSetup.pairIndexes, direction, currentCourt, rotatedCourt),
  };

  if (actualSide === "right") {
    draftRightCourt.value = rotatedCourt;
  } else {
    draftLeftCourt.value = rotatedCourt;
  }

  setLiberoSetup(side, rotatedSetup);
  sanitizeLiberoSetup(side);
  ensureActiveLiberoKey();
}

function assignDraftMember(side, memberId) {
  const actualSide = toActualSide(side);
  const draft =
    actualSide === "right" ? draftRightCourt.value : draftLeftCourt.value;
  const activeIndex =
    draftActive.value.side === side
      ? draftActive.value.index
      : draft.findIndex((item) => !item);
  const targetIndex = activeIndex >= 0 ? activeIndex : 0;
  const existingIndex = draft.indexOf(memberId);
  if (existingIndex >= 0) {
    draft.splice(existingIndex, 1, "");
  }
  draft.splice(targetIndex, 1, memberId);
  draftActive.value = {
    side,
    index: Math.min(5, targetIndex + 1),
  };
  clearLiberoSetup(side);
  if (setupPage.value === side) {
    editorMode.value = "idle";
    pendingMiddlePairIndexes.value = [];
  }
}

function handleDraftSlotClick(index) {
  if (isReadOnly.value) return;
  if (isSelectingMiddlePair.value) {
    if (!liberoFocusInteractive.value) return;
    pendingMiddlePairIndexes.value = normalizePairIndexes([index]);
    return;
  }
  if (!canEditCurrentLineup.value) return;
  activateDraftSlot(setupPage.value, index);
}

function handleRosterMemberClick(memberId) {
  if (isReadOnly.value) return;
  if (!canPickRosterMember.value) return;
  if (showLiberoBindingPanel.value) {
    if (!liberoBindingInteractive.value) return;
    ensureActiveLiberoKey();
    assignLibero(activeLiberoKey.value, memberId);
    return;
  }
  assignDraftMember(setupPage.value, memberId);
}

function isMiddlePairSlot(index) {
  const source = isSelectingMiddlePair.value
    ? pendingMiddlePairIndexes.value
    : currentResolvedMiddlePairIndexes.value;
  return source.includes(index);
}

function activateLiberoSlot(key) {
  if (isReadOnly.value) return;
  if (!liberoBindingInteractive.value) return;
  activeLiberoKey.value = key;
}

function rosterMemberChosen(memberId) {
  if (showLiberoBindingPanel.value) {
    return currentEditorMiddleBlockers.value.some(
      (item) => currentEditorLiberoValue(item.liberoKey) === memberId,
    );
  }
  return canEditCurrentLineup.value && draftContains(setupPage.value, memberId);
}

function rosterMemberActive(memberId) {
  if (!showLiberoBindingPanel.value) return false;
  return currentEditorLiberoValue(activeLiberoKey.value) === memberId;
}

function startLiberoSetup() {
  if (isReadOnly.value) return;
  if (confirmLineupLocked.value) return;
  if (!teamDraftComplete(setupPage.value)) {
    uni.showToast({ title: "请先将以上六个位置填写完整", icon: "none" });
    return;
  }
  sanitizeLiberoSetup(setupPage.value);
  pendingMiddlePairIndexes.value = currentResolvedMiddlePairIndexes.value.slice(
    0,
    2,
  );
  editorMode.value = "selectPair";
}

function confirmMiddlePair() {
  if (isReadOnly.value) return;
  if (!liberoFocusInteractive.value) return;
  const pairIndexes = normalizePairIndexes(pendingMiddlePairIndexes.value);
  if (pairIndexes.length !== 2) return;
  const current = cloneLiberoSetup(getLiberoSetup(setupPage.value));
  setLiberoSetup(setupPage.value, {
    pairIndexes,
    libero1Id: samePair(current.pairIndexes, pairIndexes)
      ? current.libero1Id
      : "",
    libero2Id: samePair(current.pairIndexes, pairIndexes)
      ? current.libero2Id
      : "",
  });
  sanitizeLiberoSetup(setupPage.value);
  editorMode.value = "bind";
  pendingMiddlePairIndexes.value = [];
  activeLiberoKey.value =
    currentEditorMiddleBlockers.value[0]?.liberoKey || "libero1Id";
}

function advanceActiveLiberoKey(key) {
  if (key !== "libero1Id") return;
  const nextKey = currentEditorMiddleBlockers.value[1]?.liberoKey;
  if (nextKey) {
    activeLiberoKey.value = nextKey;
  }
}

function assignLibero(key, memberId) {
  const next = cloneLiberoSetup(getLiberoSetup(setupPage.value));
  next[key] = memberId || "";
  setLiberoSetup(setupPage.value, next);
  sanitizeLiberoSetup(setupPage.value);
  ensureActiveLiberoKey();
  advanceActiveLiberoKey(key);
}

function resetCurrentEditorLiberoSetup() {
  if (isReadOnly.value) return;
  if (!liberoBindingInteractive.value) return;
  clearLiberoSetup(setupPage.value);
  editorMode.value = "idle";
  pendingMiddlePairIndexes.value = [];
  activeLiberoKey.value = "libero1Id";
}

function applyDraftFromState(state, rosters = null) {
  const normalized = normalizeMatchState(state);
  displaySideSwapped.value = false;
  screenLeftParticipantSide.value = normalizeParticipantSide(
    normalized.screenLeftParticipantSide,
  );
  currentGameNo.value = Number(normalized.currentGameNo || 1);
  const leftDraft = normalized.draftLeftCourt?.some(Boolean)
    ? normalized.draftLeftCourt
    : normalized.baseLeftCourt;
  const rightDraft = normalized.draftRightCourt?.some(Boolean)
    ? normalized.draftRightCourt
    : normalized.baseRightCourt;
  draftLeftCourt.value = cloneCourt(leftDraft);
  draftRightCourt.value = cloneCourt(rightDraft);
  draftLeftLiberoSetup.value = cloneLiberoSetup(normalized.leftLiberoSetup);
  draftRightLiberoSetup.value = cloneLiberoSetup(normalized.rightLiberoSetup);
  draftServeSide.value =
    normalized.draftServeSide === "right" ? "right" : "left";
  draftActive.value = { side: "left", index: 0 };
  setupPage.value = "main";
  editorMode.value = "idle";
  pendingMiddlePairIndexes.value = [];
  activeLiberoKey.value = "libero1Id";
  ensureReportMetaDraft(normalized.reportMetaDraft);
  sanitizeLiberoSetup("left", rosters?.leftMembers || null);
  sanitizeLiberoSetup("right", rosters?.rightMembers || null);
}

function buildBaseState() {
  const cached = loadMatchState(matchId.value);
  return cached ? normalizeMatchState(cached) : createEmptyMatchState();
}

function buildCurrentLineupState(baseState = buildBaseState()) {
  const state = baseState;
  // 恢复语境（比赛进行中的恢复态）：live 字段（court/base/liberoRuntime/发球方）
  // 由记分板维护，草稿派生重置只允许发生在真正的开局确认。
  const resumingLiveMatch = Boolean(state.runtimeRecovered && state.lineupReady);
  state.displaySideSwapped = false;
  state.screenLeftParticipantSide = screenLeftParticipantSide.value;
  state.currentGameNo = Number(currentGameNo.value || 1);
  state.draftLeftCourt = cloneCourt(draftLeftCourt.value);
  state.draftRightCourt = cloneCourt(draftRightCourt.value);
  if (!resumingLiveMatch) {
    state.leftCourt = cloneCourt(draftLeftCourt.value);
    state.rightCourt = cloneCourt(draftRightCourt.value);
    state.baseLeftCourt = cloneCourt(draftLeftCourt.value);
    state.baseRightCourt = cloneCourt(draftRightCourt.value);
    state.startingLeftCourt = cloneCourt(draftLeftCourt.value);
    state.startingRightCourt = cloneCourt(draftRightCourt.value);
  }
  state.leftLiberoSetup = cloneLiberoSetup(draftLeftLiberoSetup.value);
  state.rightLiberoSetup = cloneLiberoSetup(draftRightLiberoSetup.value);
  if (!resumingLiveMatch) {
    state.leftLiberoRuntime = createEmptyLiberoRuntime();
    state.rightLiberoRuntime = createEmptyLiberoRuntime();
  }
  state.draftServeSide = draftServeSide.value;
  if (!resumingLiveMatch) {
    state.currentGameStartServeSide = draftServeSide.value;
    state.serveSide = draftServeSide.value;
  }
  state.reportMetaDraft = normalizeReportMeta(reportMetaDraft.value);
  // 保留恢复态标记，避免 loadMatch 的异步草稿 watcher 将其覆盖为 false。
  state.lineupReady = Boolean(state.lineupReady);
  state.finalGameSideSwitchPending = false;
  state.finalGameSideSwitchHandled = false;
  return state;
}

function persistCurrentLineupDraft(state = buildCurrentLineupState()) {
  saveMatchState(matchId.value, state);
}

function swapStartingSides() {
  if (isReadOnly.value) return;
  const previousLeftTeam = leftTeam.value;
  const previousRightTeam = rightTeam.value;
  const swappedState = swapMatchStateSides(buildCurrentLineupState());
  leftTeam.value = previousRightTeam;
  rightTeam.value = previousLeftTeam;
  applyDraftFromState(swappedState, {
    leftMembers: previousRightTeam?.members,
    rightMembers: previousLeftTeam?.members,
  });
  backToSetupHome();
  persistCurrentLineupDraft(swappedState);
}

async function goToScoreboard() {
  transferringMatchLock = true;
  uni.redirectTo({
    url: buildScoreboardUrl({ ...pageQuery.value, lockToken: sessionLockToken.value }),
  });
}

function releaseCurrentMatchLock() {
  if (!releaseLockPromise) {
    releaseLockPromise = releaseMatchLock(matchId.value, sessionLockToken.value);
  }
  return releaseLockPromise;
}

function normalizeLineupServeSide(side) {
  return side === "right" ? "right" : "left";
}

function buildLiberoSetupFromConfig(teamConfig) {
  return {
    pairIndexes: Array.isArray(teamConfig?.middlePairIndexes)
      ? teamConfig.middlePairIndexes
          .slice(0, 2)
          .map((item) => Number(item))
          .filter((item) => Number.isInteger(item) && item >= 0 && item < 6)
      : [],
    libero1Id: teamConfig?.libero1Id || "",
    libero2Id: teamConfig?.libero2Id || "",
  };
}

function hasLocalLineupDraft(state, requestedGameNo) {
  if (!state || state.lineupReady) return false;
  if (Number(state.currentGameNo || 1) !== Number(requestedGameNo || 1))
    return false;
  return (
    state.draftLeftCourt?.some(Boolean) ||
    state.draftRightCourt?.some(Boolean) ||
    (state.runtimeRecovered && (state.leftCourt?.some(Boolean) || state.rightCourt?.some(Boolean))) ||
    state.leftLiberoSetup?.pairIndexes?.length ||
    state.rightLiberoSetup?.pairIndexes?.length ||
    state.leftLiberoSetup?.libero1Id ||
    state.leftLiberoSetup?.libero2Id ||
    state.rightLiberoSetup?.libero1Id ||
    state.rightLiberoSetup?.libero2Id
  );
}

function buildStateFromLineupConfig(cached, lineupResponse, requestedGameNo) {
  const state = createEmptyMatchState();
  if (cached) {
    Object.assign(state, normalizeMatchState(cached));
  }

  const config = lineupResponse?.config || {};
  const remoteServeSide = normalizeLineupServeSide(config.serveSide);
  const remoteLeftCourt = cloneCourt(config.left?.court);
  const remoteRightCourt = cloneCourt(config.right?.court);
  const remoteLeftLiberoSetup = cloneLiberoSetup(
    buildLiberoSetupFromConfig(config.left),
  );
  const remoteRightLiberoSetup = cloneLiberoSetup(
    buildLiberoSetupFromConfig(config.right),
  );
  const keepLocalDraft = hasLocalLineupDraft(cached, requestedGameNo);
  const remoteScreenLeftCourt =
    getScreenSideByParticipantSide("left") === "left"
      ? remoteLeftCourt
      : remoteRightCourt;
  const remoteScreenRightCourt =
    getScreenSideByParticipantSide("right") === "right"
      ? remoteRightCourt
      : remoteLeftCourt;
  const remoteScreenLeftLiberoSetup =
    getScreenSideByParticipantSide("left") === "left"
      ? remoteLeftLiberoSetup
      : remoteRightLiberoSetup;
  const remoteScreenRightLiberoSetup =
    getScreenSideByParticipantSide("right") === "right"
      ? remoteRightLiberoSetup
      : remoteLeftLiberoSetup;
  const remoteScreenServeSide = getScreenSideByParticipantSide(remoteServeSide);
  // 重建缓存（无运行时快照、无自由人线索）时，自由人绑定与开局发球方
  // 以服务端按局生效配置（上一局确认结果）补齐，避免跨局进入填写页时
  // 绑定丢失被迫手动重设。
  const seedEntryDraftFromRemote = shouldSeedEntryDraftFromRemoteConfig(
    cached,
    requestedGameNo,
  );

  state.currentGameNo = Number(requestedGameNo || 1);
  // 恢复语境：base 含局中轮转相位，由记分板维护；服务端按局配置只有开局阵
  // （phase-0）。跨设备恢复（runtimeRecovered）之外，同会话活局缓存也可能已
  // 丢失该标志（记分板 buildSnapshot 不序列化 runtimeRecovered），凡 lineupReady
  // 且 base 有成员的活局缓存一律保留 cache 的 base——否则 settle 会按开局阵
  // 重锚自由人角色，live court 出现重复球员（2026-11-07 生产事故根因）。
  const keepRecoveredLiveBase = cached?.runtimeRecovered
    || (cached?.lineupReady
      && ((Array.isArray(cached?.baseLeftCourt) && cached.baseLeftCourt.some(Boolean))
        || (Array.isArray(cached?.baseRightCourt) && cached.baseRightCourt.some(Boolean))));
  state.baseLeftCourt = keepRecoveredLiveBase
    ? cloneCourt(cached.baseLeftCourt)
    : cloneCourt(remoteScreenLeftCourt);
  state.baseRightCourt = keepRecoveredLiveBase
    ? cloneCourt(cached.baseRightCourt)
    : cloneCourt(remoteScreenRightCourt);
  state.leftLiberoSetup = keepLocalDraft
    ? (seedEntryDraftFromRemote
        ? cloneLiberoSetup(remoteScreenLeftLiberoSetup)
        : cloneLiberoSetup(cached.leftLiberoSetup))
    : cloneLiberoSetup(remoteScreenLeftLiberoSetup);
  state.rightLiberoSetup = keepLocalDraft
    ? (seedEntryDraftFromRemote
        ? cloneLiberoSetup(remoteScreenRightLiberoSetup)
        : cloneLiberoSetup(cached.rightLiberoSetup))
    : cloneLiberoSetup(remoteScreenRightLiberoSetup);
  state.draftLeftCourt = keepLocalDraft
    ? cloneCourt(cached.draftLeftCourt)
    : cloneCourt(remoteScreenLeftCourt);
  state.draftRightCourt = keepLocalDraft
    ? cloneCourt(cached.draftRightCourt)
    : cloneCourt(remoteScreenRightCourt);
  state.draftServeSide = keepLocalDraft
    ? (seedEntryDraftFromRemote
        ? remoteScreenServeSide
        : normalizeLineupServeSide(cached.draftServeSide))
    : remoteScreenServeSide;
  // 发球方同属 live 字段：活局恢复（含标志已丢的同会话缓存）保留 cache 当前值，
  // 仅真正的（下一局）填写语境才采用服务端开局/平移发球方；
  // cache 缺该字段时回落远端值，避免被 normalize 静默折成 'left'。
  state.currentGameStartServeSide = keepRecoveredLiveBase && cached.currentGameStartServeSide
    ? normalizeLineupServeSide(cached.currentGameStartServeSide)
    : remoteScreenServeSide;
  state.serveSide = keepRecoveredLiveBase && cached.serveSide
    ? normalizeLineupServeSide(cached.serveSide)
    : remoteScreenServeSide;
  state.reportMetaDraft = normalizeReportMeta(
    cached?.reportMetaDraft?.matchTimeText ||
      cached?.reportMetaDraft?.chiefRefereeName ||
      cached?.reportMetaDraft?.assistantRefereeName
      ? cached.reportMetaDraft
      : lineupResponse?.reportMeta,
  );
  state.lineupReady = false;
  state.finalGameSideSwitchPending = false;
  state.finalGameSideSwitchHandled = false;
  return state;
}

function buildLineupPayload() {
  const participantState = toParticipantLineupState({
    screenLeftParticipantSide: screenLeftParticipantSide.value,
    draftLeftCourt: cloneCourt(draftLeftCourt.value),
    draftRightCourt: cloneCourt(draftRightCourt.value),
    leftLiberoSetup: cloneLiberoSetup(draftLeftLiberoSetup.value),
    rightLiberoSetup: cloneLiberoSetup(draftRightLiberoSetup.value),
    draftServeSide: draftServeSide.value,
  });
  return {
    gameNo: Number(currentGameNo.value || 1),
    serveSide: normalizeLineupServeSide(participantState.draftServeSide),
    left: {
      court: cloneCourt(participantState.draftLeftCourt),
      middlePairIndexes: [
        ...(participantState.leftLiberoSetup?.pairIndexes || []),
      ],
      libero1Id: participantState.leftLiberoSetup?.libero1Id || "",
      libero2Id: participantState.leftLiberoSetup?.libero2Id || "",
    },
    right: {
      court: cloneCourt(participantState.draftRightCourt),
      middlePairIndexes: [
        ...(participantState.rightLiberoSetup?.pairIndexes || []),
      ],
      libero1Id: participantState.rightLiberoSetup?.libero1Id || "",
      libero2Id: participantState.rightLiberoSetup?.libero2Id || "",
    },
  };
}

async function loadTournamentInfo(tid) {
  if (!tid) return;
  try {
    tournamentInfo.value = await request("/api/v1/tournaments/" + tid, { method: "GET" });
  } catch (_) {
    tournamentInfo.value = {};
  }
}

function openRefereeAuth() {
  if (isReadOnly.value) return;
  showRefereeAuth.value = true;
}

function closeRefereeAuth() {
  showRefereeAuth.value = false;
}

async function doRefereeAuth(password) {
  if (!tournamentId.value) {
    uni.showToast({ title: "缺少赛事ID", icon: "none" });
    return;
  }
  if (!password) {
    uni.showToast({ title: "请输入裁判密码", icon: "none" });
    return;
  }
  authLoading.value = true;
  try {
    await ensureAuth();
    const res = await request("/api/v1/tournaments/" + tournamentId.value + "/referee-auth", {
      method: "POST",
      data: { password },
    });
    await loadTournamentInfo(tournamentId.value);
    showRefereeAuth.value = false;
    if (res?.grantRole === "ADMIN") {
      uni.showToast({ title: "已获得赛务管理权限（可出线与排签）", icon: "success" });
    } else {
      uni.showToast({ title: "已获得现场执裁权限", icon: "success" });
    }
  } catch (error) {
    uni.showToast({ title: error?.message || "验证失败", icon: "none" });
  } finally {
    authLoading.value = false;
  }
}

function buildReportMetaPayload() {
  return {
    matchTimeText: reportMetaDraft.value.matchTimeText?.trim() || "",
    chiefRefereeName: reportMetaDraft.value.chiefRefereeName?.trim() || "",
    assistantRefereeName:
      reportMetaDraft.value.assistantRefereeName?.trim() || "",
  };
}

async function confirmLineup() {
  if (isReadOnly.value) {
    uni.showToast({ title: "执裁权已丢失，不能开始比赛", icon: "none" });
    return;
  }
  await runConfirmLineup(async () => {
    const reportMetaPayload = shouldShowReportMeta.value && reportMetaEditable.value
      ? buildReportMetaPayload()
      : null;
    if (shouldShowReportMeta.value && reportMetaEditable.value) {
      if (
        !reportMetaPayload.matchTimeText ||
        !reportMetaPayload.chiefRefereeName ||
        !reportMetaPayload.assistantRefereeName
      ) {
        uni.showToast({ title: "请先填写比赛时间、主裁、副裁", icon: "none" });
        return;
      }
    }

    if (
      draftLeftCourt.value.some((item) => !item) ||
      draftRightCourt.value.some((item) => !item)
    ) {
      uni.showToast({ title: "请先补齐双方首发站位", icon: "none" });
      return;
    }

    sanitizeLiberoSetup("left");
    sanitizeLiberoSetup("right");
    uni.showLoading({ title: "保存中...", mask: true });
    try {
      if (reportMetaPayload) {
        await request("/api/v1/matches/" + matchId.value + "/report-meta", matchLockRequestOptions({
          method: "PUT",
          data: reportMetaPayload,
        }));
      }
      await request("/api/v1/matches/" + matchId.value + "/lineup-config", matchLockRequestOptions({
        method: "PUT",
        data: buildLineupPayload(),
      }));
    } catch (_) {
      uni.hideLoading();
      return;
    }
    const state = buildCurrentLineupState();
    state.lineupReady = true;
    if (reportMetaPayload) {
      state.reportMetaDraft = normalizeReportMeta(reportMetaPayload);
    }
    saveMatchState(matchId.value, state);
    uni.hideLoading();
    goToScoreboard();
  });
}

async function loadMatch() {
  if (!tournamentId.value || !matchId.value) {
    isError.value = true;
    errorText.value = "缺少比赛参数";
    loading.value = false;
    return;
  }

  loading.value = true;
  isError.value = false;

  try {
    const data = await request("/api/v1/matches/" + matchId.value + "/record", { method: "GET" });
    info.value = {
      id: data.tournamentId,
      bestOf: Number(data.bestOf || 3),
      gamesToWin: Number(data.gamesToWin || 2),
      pointsToWin: Number(data.pointsToWin || 25),
      decidingPointsToWin: data.decidingPointsToWin == null ? 15 : Number(data.decidingPointsToWin),
      enableDeuce: data.enableDeuce !== false,
      capPoint: Number(data.capPoint || 99),
    };
    await loadTournamentInfo(data.tournamentId);
    if (!data.left?.id || !data.right?.id) {
      throw new Error("对阵未确定");
    }

    const participantLeftTeam = normalizeTeam(data.left) || { name: "主队", members: [] };
    const participantRightTeam = normalizeTeam(data.right) || { name: "客队", members: [] };

    if (
      participantLeftTeam.members.length < 6 ||
      participantRightTeam.members.length < 6
    ) {
      throw new Error("双方队伍都至少需要 6 名队员");
    }

    const cached = loadMatchState(matchId.value);
    const progressExists = hasSavedProgress(data);
    const shouldUseCachedState = shouldUseLocalRecoveryCache(data, cached, lockSessionContinued.value);
    const requestedGameNo = computeRecoveredGameNo(data, shouldUseCachedState ? cached : null);
    const lineupCache = shouldUseCachedState ? cached : (progressExists ? buildRecoveredCacheFromRecord(data, requestedGameNo) : null);
    displaySideSwapped.value = false;
    screenLeftParticipantSide.value = normalizeParticipantSide(
      lineupCache?.screenLeftParticipantSide,
    );
    leftTeam.value =
      screenLeftParticipantSide.value === "right"
        ? participantRightTeam
        : participantLeftTeam;
    rightTeam.value =
      screenLeftParticipantSide.value === "right"
        ? participantLeftTeam
        : participantRightTeam;

    const shouldResumeScoreboard = shouldAutoResumeScoreboard(
      data,
      cached,
      requestedGameNo,
      shouldUseCachedState,
      preventAutoResume.value,
    );
    const lineupResponse = await request(
      "/api/v1/matches/" +
        matchId.value +
        "/lineup-config?gameNo=" +
        requestedGameNo,
      { method: "GET" },
    );
    const recoveredState = buildStateFromLineupConfig(
      lineupCache,
      lineupResponse,
      requestedGameNo,
    );
    const serverMaxEventSeq = getMaxRecoveredEventSeq(data);
    recoveredState.lastSyncedEventSeq = Math.max(
      Number(recoveredState.lastSyncedEventSeq || 0),
      serverMaxEventSeq,
    );
    recoveredState.nextEventSeq = Math.max(
      Number(recoveredState.nextEventSeq || 1),
      serverMaxEventSeq + 1,
    );
    if (shouldResumeScoreboard) {
      recoveredState.lineupReady = true;
    }
    if (!isReadOnly.value && !shouldUseCachedState && progressExists && !resumeNoticeShown.value) {
      resumeNoticeShown.value = true;
      await showContinueNotice(
        "本场比赛已有保存的比赛进度，继续执裁将从当前进度进入。",
      );
    }
    saveMatchState(matchId.value, recoveredState);
    applyDraftFromState(recoveredState);
    draftPersistenceReady.value = true;
    if (shouldResumeScoreboard && !isReadOnly.value) {
      await goToScoreboard();
      return;
    }
  } catch (error) {
    isError.value = true;
    errorText.value = error?.message || "加载排球轮次填写失败";
  } finally {
    loading.value = false;
  }
}

onLoad(async (options) => {
  tournamentId.value = options?.tournamentId || "";
  matchId.value = options?.matchId || "";
  preventAutoResume.value = options?.resumeFromScoreboard === "1";
  forceServerRecovery.value = options?.forceServerRecovery === "1";
  pageQuery.value = {
    tournamentId: options?.tournamentId || "",
    matchId: options?.matchId || "",
    leftName: options?.leftName || "",
    rightName: options?.rightName || "",
    bestOf: options?.bestOf || "",
    gamesToWin: options?.gamesToWin || "",
    pointsToWin: options?.pointsToWin || "",
    decidingPointsToWin: options?.decidingPointsToWin || "",
    enableDeuce: options?.enableDeuce || "",
    capPoint: options?.capPoint || "",
    lockToken: options?.lockToken || "",
  };
  if (!(await guardProfileBeforeAction("请先完善个人资料，再填写出场名单"))) {
    navigateBackOrHome();
    return;
  }
  const allowed = await requireMatchOperator(matchId.value)
  if (!allowed) {
    setTimeout(() => navigateBackOrHome(), 1500)
    return
  }
  if (!(await setupMatchLock())) return;
  syncWindowMetrics();
  if (typeof uni.onWindowResize === "function") {
    uni.onWindowResize(handleWindowResize);
  }
  loadMatch();
});

onUnmounted(() => {
  stopMatchLockHeartbeat();
  lockGuard.stop();
  if (typeof uni.offWindowResize === "function") {
    uni.offWindowResize(handleWindowResize);
  }
});

onUnload(() => {
  stopMatchLockHeartbeat();
  lockGuard.stop();
  if (!transferringMatchLock) {
    void releaseCurrentMatchLock();
  }
});
onBackPress(() => {
  if (isReadOnly.value) return false;
  if (setupPage.value !== "main") {
    backToSetupHome();
    return true;
  }
  return false;
});
</script>

<style scoped>
.page {
  --safe-top-px: 0px;
  --lineup-bottom-padding: 36rpx;
  --pad-page-max-width: 100%;
  --pad-gap: 24rpx;
  min-height: 100vh;
  box-sizing: border-box;
  background: linear-gradient(180deg, #13202d 0%, #0f1822 100%);
  color: #ffffff;
}

.page.is-tablet {
  --lineup-bottom-padding: clamp(18px, 2.2vmin, 32px);
  --pad-gap: clamp(14px, 1.6vmin, 24px);
}

.state-layer {
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 24rpx;
  padding: 40rpx;
  box-sizing: border-box;
}

.state-text {
  color: rgba(255, 255, 255, 0.76);
  font-size: 28rpx;
}

.state-error {
  color: #ff8c00;
}

.retry-btn {
  width: 260rpx;
  height: 72rpx;
  line-height: 72rpx;
  border-radius: 14rpx;
  border: none;
  background: #ff8c00;
  color: #13202d;
  font-size: 26rpx;
  font-weight: 700;
}

.serve-option.disabled,
.team-entry-btn.disabled {
  opacity: 0.55;
}

.page.is-tablet .lineup-page {
  min-height: calc(100vh - var(--safe-top-px));
  padding: 0 clamp(18px, 2.2vmin, 32px) var(--lineup-bottom-padding);
}

.setup-page {
  min-height: calc(100vh - var(--safe-top-px) - var(--lineup-bottom-padding));
  display: flex;
  flex-direction: column;
}

.page-topbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-height: 44rpx;
}

.page-back {
  min-width: 88rpx;
  font-size: 24rpx;
  color: #ffb347;
}

.page-topbar-spacer {
  min-width: 88rpx;
}

.page.is-tablet .page-topbar,
.page.is-tablet .editor-topbar {
  min-height: clamp(32px, 4vmin, 44px);
}

.page.is-tablet .page-back,
.page.is-tablet .editor-back {
  min-width: clamp(64px, 7vmin, 88px);
  font-size: clamp(17px, 1.8vmin, 24px);
}

.lineup-header {
  text-align: center;
  margin-top: 8rpx;
}

.page.is-tablet .lineup-header {
  margin-bottom: clamp(8px, 1.2vmin, 16px);
}

.lineup-subtitle {
  display: block;
  color: rgba(255, 255, 255, 0.65);
  font-size: 24rpx;
}

.lineup-title {
  display: block;
  margin-top: 12rpx;
  font-size: 42rpx;
  font-weight: 800;
}

.page.is-tablet .lineup-title {
  font-size: clamp(30px, 3vmin, 40px);
}

.page.is-tablet .lineup-subtitle {
  font-size: clamp(15px, 1.5vmin, 20px);
}

.setup-section {
  margin-top: 32rpx;
}

.page.is-tablet .setup-section {
  margin-top: clamp(16px, 1.8vmin, 26px);
}

.setup-label {
  display: block;
  text-align: center;
  color: rgba(255, 255, 255, 0.72);
  font-size: 24rpx;
  font-weight: 700;
}

.page.is-tablet .setup-label {
  font-size: clamp(15px, 1.5vmin, 19px);
}

.report-meta-section {
  margin-top: 24rpx;
}

.report-meta-card {
  padding: 20rpx 22rpx;
  border-radius: 18rpx;
  background: rgba(255, 255, 255, 0.06);
  border: 1rpx solid rgba(255, 255, 255, 0.12);
}

.report-meta-title {
  text-align: left;
}

.report-meta-row {
  display: flex;
  align-items: center;
  gap: 18rpx;
  margin-top: 14rpx;
}

.report-meta-label {
  width: 112rpx;
  flex-shrink: 0;
  color: rgba(255, 255, 255, 0.7);
  font-size: 22rpx;
  font-weight: 700;
}

.report-meta-input {
  flex: 1;
  min-width: 0;
  height: 64rpx;
  padding: 0 18rpx;
  border-radius: 14rpx;
  background: rgba(11, 24, 35, 0.55);
  border: 1rpx solid rgba(255, 255, 255, 0.1);
  color: #ffffff;
  font-size: 24rpx;
  box-sizing: border-box;
}

.page.is-tablet .report-meta-section {
  margin-top: clamp(14px, 1.5vmin, 22px);
}

.page.is-tablet .report-meta-card {
  padding: clamp(16px, 1.8vmin, 22px);
  border-radius: clamp(16px, 1.6vmin, 20px);
}

.page.is-tablet .report-meta-row {
  gap: clamp(12px, 1.2vmin, 18px);
  margin-top: clamp(10px, 1.1vmin, 14px);
}

.page.is-tablet .report-meta-label {
  width: clamp(72px, 7vw, 100px);
  font-size: clamp(14px, 1.35vmin, 18px);
}

.page.is-tablet .report-meta-input {
  height: clamp(44px, 4.8vmin, 58px);
  padding: 0 clamp(12px, 1.2vmin, 18px);
  border-radius: clamp(12px, 1.2vmin, 16px);
  font-size: clamp(14px, 1.4vmin, 18px);
}

.serve-options {
  display: flex;
  justify-content: center;
  gap: 10rpx;
  margin-top: 16rpx;
}

.page.is-tablet .serve-options {
  gap: clamp(12px, 1.4vmin, 18px);
}

.side-switch-section {
  display: flex;
  justify-content: center;
}

.side-switch-btn {
  min-width: 220rpx;
  height: 64rpx;
  line-height: 64rpx;
  border-radius: 14rpx;
  border: 1rpx solid rgba(255, 179, 71, 0.6);
  background: rgba(255, 179, 71, 0.12);
  color: #ffb347;
  font-size: 24rpx;
  font-weight: 700;
}

.page.is-tablet .side-switch-btn {
  min-width: clamp(180px, 20vw, 240px);
  height: clamp(52px, 5.6vmin, 66px);
  line-height: clamp(52px, 5.6vmin, 66px);
  border-radius: clamp(14px, 1.6vmin, 18px);
  font-size: clamp(16px, 1.6vmin, 20px);
}

.side-switch-btn::after {
  border: none;
}

.serve-option {
  min-width: 180rpx;
  height: 64rpx;
  line-height: 64rpx;
  text-align: center;
  border-radius: 14rpx;
  background: rgba(255, 255, 255, 0.06);
  color: rgba(255, 255, 255, 0.72);
  font-size: 24rpx;
  white-space: nowrap;
}

.page.is-tablet .serve-option {
  min-width: clamp(180px, 24vw, 280px);
  height: clamp(56px, 6vmin, 74px);
  line-height: clamp(56px, 6vmin, 74px);
  border-radius: clamp(14px, 1.6vmin, 20px);
  font-size: clamp(16px, 1.6vmin, 20px);
}

.serve-option.active {
  background: #ff8c00;
  color: #13202d;
  font-weight: 700;
}

.team-entry-list {
  flex: none;
  display: flex;
  flex-direction: column;
  justify-content: flex-start;
  gap: 20rpx;
}

.side-switch-section + .team-entry-list {
  margin-top: 16rpx;
}

.page.is-tablet .team-entry-list {
  flex: 1;
  flex-direction: row;
  align-items: stretch;
  justify-content: center;
  gap: clamp(14px, 1.6vmin, 24px);
}

.page.is-tablet .side-switch-section + .team-entry-list {
  margin-top: clamp(16px, 1.8vmin, 26px);
}

.team-entry-btn {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 28rpx;
  height: 96rpx;
  border-radius: 20rpx;
  background: rgba(255, 255, 255, 0.07);
  border: 1rpx solid rgba(255, 255, 255, 0.12);
}

.page.is-tablet .team-entry-btn {
  flex: 1;
  min-height: clamp(120px, 18vmin, 180px);
  padding: clamp(18px, 2.2vmin, 28px);
  border-radius: clamp(18px, 1.9vmin, 26px);
  flex-direction: column;
  justify-content: center;
  align-items: flex-start;
  gap: clamp(10px, 1.2vmin, 16px);
}

.team-entry-name {
  font-size: 30rpx;
  font-weight: 800;
  white-space: nowrap;
}

.page.is-tablet .team-entry-name {
  font-size: clamp(20px, 2.1vmin, 28px);
}

.team-entry-meta {
  color: #ffb347;
  font-size: 24rpx;
  font-weight: 700;
  white-space: nowrap;
}

.page.is-tablet .team-entry-meta {
  font-size: clamp(16px, 1.6vmin, 20px);
}

.lineup-footer {
  margin-top: auto;
  padding-top: 24rpx;
}

.page.is-tablet .lineup-footer {
  margin-top: 0;
  padding-top: clamp(16px, 1.8vmin, 24px);
}

.confirm-btn {
  width: 100%;
  height: 72rpx;
  line-height: 72rpx;
  border: none;
  border-radius: 16rpx;
  background: linear-gradient(135deg, #ff9b1a, #ff6d00);
  color: #13202d;
  font-size: 26rpx;
  font-weight: 800;
}

.page.is-tablet .confirm-btn {
  height: clamp(56px, 6vmin, 74px);
  line-height: clamp(56px, 6vmin, 74px);
  border-radius: clamp(16px, 1.7vmin, 22px);
  font-size: clamp(18px, 1.7vmin, 22px);
}

.confirm-btn::after {
  border: none;
}

.setup-editor-page {
  min-height: calc(100vh - var(--safe-top-px) - var(--lineup-bottom-padding));
}

.editor-topbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16rpx;
  transition: opacity 0.2s ease;
}

.editor-topbar.dimmed {
  opacity: 0.18;
}

.editor-back {
  min-width: 88rpx;
  font-size: 24rpx;
  color: #ffb347;
}

.editor-topbar-spacer {
  min-width: 88rpx;
}

.editor-body {
  flex: 1;
  min-height: 0;
  margin-top: 24rpx;
  display: flex;
  flex-direction: column;
  gap: 20rpx;
}

.editor-main-panel {
  display: contents;
}

.page.is-tablet.is-portrait .editor-body {
  flex-direction: row;
  align-items: stretch;
  gap: clamp(14px, 1.6vmin, 24px);
}

.page.is-tablet.is-portrait .editor-main-panel {
  display: flex;
  flex: 1;
  min-width: 0;
  min-height: 0;
  gap: clamp(14px, 1.6vmin, 24px);
}

.draft-area {
  position: relative;
}

.page.is-tablet.is-portrait .draft-area {
  flex: 1.15;
  min-width: 0;
  min-height: 0;
  padding: clamp(16px, 1.9vmin, 24px);
  border-radius: clamp(18px, 1.8vmin, 24px);
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(255, 255, 255, 0.1);
}

.draft-area.focus {
  z-index: 2;
}

.rotation-actions {
  display: flex;
  gap: 12rpx;
  margin-bottom: 16rpx;
}

.page.is-tablet .rotation-actions {
  gap: clamp(10px, 1.1vmin, 16px);
  margin-bottom: clamp(12px, 1.4vmin, 18px);
}

.rotation-btn {
  flex: 1;
  height: 60rpx;
  line-height: 60rpx;
  border: none;
  border-radius: 14rpx;
  background: rgba(255, 140, 0, 0.12);
  color: #ffb347;
  font-size: 22rpx;
  font-weight: 700;
}

.rotation-btn::after {
  border: none;
}

.rotation-btn[disabled] {
  opacity: 0.45;
}

.page.is-tablet .rotation-btn {
  height: clamp(46px, 4.8vmin, 58px);
  line-height: clamp(46px, 4.8vmin, 58px);
  border-radius: clamp(12px, 1.3vmin, 16px);
  font-size: clamp(15px, 1.4vmin, 18px);
}

.draft-slots {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12rpx;
  width: 100%;
}

.page.is-tablet .draft-slots {
  gap: clamp(10px, 1.1vmin, 16px);
}

.draft-slots.pulsing .draft-slot {
  animation: slotPulse 1.8s ease-in-out infinite;
}

.draft-slot {
  width: auto;
  min-height: 88rpx;
  border-radius: 14rpx;
  background: rgba(255, 255, 255, 0.06);
  border: 1rpx solid rgba(255, 255, 255, 0.12);
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  transition:
    background 0.2s ease,
    border-color 0.2s ease,
    transform 0.2s ease;
}

.page.is-tablet .draft-slot {
  min-height: clamp(92px, 9.5vmin, 126px);
  border-radius: clamp(14px, 1.5vmin, 18px);
}

.draft-slot.active {
  border-color: rgba(255, 140, 0, 0.5);
  background: rgba(255, 140, 0, 0.14);
}

.draft-slot.selected {
  border-color: rgba(255, 140, 0, 0.76);
  background: rgba(255, 140, 0, 0.22);
}

.draft-pos {
  color: rgba(255, 255, 255, 0.5);
  font-size: 20rpx;
  white-space: nowrap;
}

.page.is-tablet .draft-pos {
  font-size: clamp(13px, 1.3vmin, 16px);
}

.draft-no {
  margin-top: 6rpx;
  width: 100%;
  padding: 0 8rpx;
  box-sizing: border-box;
  text-align: center;
  font-size: 28rpx;
  font-weight: 800;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.page.is-tablet .draft-no {
  font-size: clamp(18px, 1.9vmin, 24px);
}

.libero-entry-row {
  margin-top: 18rpx;
}

.page.is-tablet .libero-entry-row {
  margin-top: clamp(14px, 1.5vmin, 20px);
}

.libero-entry-btn,
.focus-confirm-btn {
  width: 100%;
  height: 68rpx;
  line-height: 68rpx;
  border: none;
  border-radius: 16rpx;
  background: rgba(255, 140, 0, 0.16);
  color: #ffb347;
  font-size: 24rpx;
  font-weight: 700;
}

.page.is-tablet .libero-entry-btn,
.page.is-tablet .focus-confirm-btn {
  height: clamp(52px, 5.6vmin, 68px);
  line-height: clamp(52px, 5.6vmin, 68px);
  border-radius: clamp(14px, 1.5vmin, 18px);
  font-size: clamp(16px, 1.5vmin, 20px);
}

.libero-entry-btn::after,
.focus-confirm-btn::after {
  border: none;
}

.focus-confirm-btn[disabled] {
  opacity: 0.45;
}

.libero-focus-panel {
  margin-top: 18rpx;
  padding: 22rpx 20rpx 0;
  border-radius: 16rpx;
  background: rgba(255, 255, 255, 0.05);
  border: 1rpx solid rgba(255, 140, 0, 0.24);
}

.page.is-tablet .libero-focus-panel,
.page.is-tablet .libero-binding-card {
  margin-top: clamp(14px, 1.5vmin, 20px);
  padding: clamp(16px, 1.8vmin, 22px);
  border-radius: clamp(16px, 1.6vmin, 20px);
}

.libero-focus-text {
  display: block;
  text-align: center;
  color: #ffffff;
  font-size: 24rpx;
  font-weight: 700;
  margin-bottom: 16rpx;
}

.libero-binding-card {
  margin-top: 18rpx;
  padding: 20rpx;
  border-radius: 16rpx;
  background: rgba(255, 255, 255, 0.05);
  border: 1rpx solid rgba(255, 140, 0, 0.22);
}

.libero-binding-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12rpx;
}

.libero-binding-title {
  color: #ffffff;
  font-size: 26rpx;
  font-weight: 700;
}

.libero-binding-link {
  color: #ffb347;
  font-size: 22rpx;
}

.libero-binding-row {
  margin-top: 18rpx;
}

.libero-binding-main {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12rpx;
}

.libero-binding-name {
  display: block;
  color: rgba(255, 255, 255, 0.72);
  font-size: 22rpx;
  font-weight: 700;
}

.libero-binding-player {
  display: block;
  margin-top: 6rpx;
  color: #ffffff;
  font-size: 24rpx;
  font-weight: 700;
}

.libero-slot {
  width: 168rpx;
  min-height: 88rpx;
  border-radius: 14rpx;
  background: rgba(255, 255, 255, 0.06);
  border: 1rpx solid rgba(255, 255, 255, 0.12);
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.page.is-tablet .libero-slot {
  width: clamp(128px, 12vw, 180px);
  min-height: clamp(86px, 8vmin, 112px);
}

.libero-slot.active {
  border-color: rgba(255, 140, 0, 0.76);
  background: rgba(255, 140, 0, 0.2);
}

.editor-roster {
  flex: 1;
  min-height: 0;
  border-radius: 14rpx;
  background: rgba(255, 255, 255, 0.04);
  padding: 8rpx;
  box-sizing: border-box;
  transition: opacity 0.2s ease;
}

.page.is-tablet.is-portrait .editor-roster {
  flex: 0.85;
  min-width: 0;
  min-height: 0;
  padding: clamp(10px, 1.2vmin, 16px);
  border-radius: clamp(16px, 1.6vmin, 20px);
  background: rgba(255, 255, 255, 0.05);
}

.editor-roster.dimmed {
  opacity: 0.18;
  pointer-events: none;
}

.draft-member {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8rpx;
  min-height: 54rpx;
  padding: 14rpx 16rpx;
  border-radius: 12rpx;
  background: rgba(255, 255, 255, 0.05);
  margin-bottom: 8rpx;
  font-size: 30rpx;
  box-sizing: border-box;
}

.page.is-tablet .draft-member {
  align-items: stretch;
  box-sizing: content-box;
  min-height: 0;
  padding: clamp(12px, 1.25vmin, 16px) clamp(14px, 1.35vmin, 18px);
  margin-bottom: clamp(8px, 0.9vmin, 12px);
  border-radius: clamp(12px, 1.25vmin, 16px);
  font-size: clamp(15px, 1.4vmin, 18px);
}

.draft-member.chosen {
  background: rgba(255, 140, 0, 0.16);
  color: #ffb347;
}

.draft-member.active {
  border: 1rpx solid rgba(255, 140, 0, 0.5);
}

.draft-member.disabled {
  opacity: 0.72;
}

.libero-empty-option {
  border: 1rpx dashed rgba(255, 255, 255, 0.18);
}

.draft-empty {
  padding: 24rpx 12rpx;
  text-align: center;
  color: rgba(255, 255, 255, 0.48);
  font-size: 22rpx;
}

@keyframes slotPulse {
  0%,
  100% {
    transform: scale(1);
    opacity: 0.88;
  }
  50% {
    transform: scale(0.985);
    opacity: 1;
  }
}
</style>
