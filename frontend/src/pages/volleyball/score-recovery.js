/**
 * 排球记分恢复（Recovery）纯函数集合。
 *
 * 从 lineup.vue 提取，用于：加载赛事详情/比赛记录后判断「是否需要恢复计分」、
 * 计算当前应恢复到的局数、由后端记录重建本地恢复缓存。
 * 所有函数均为纯函数，便于单元测试。
 *
 * record 形如后端 match detail 中返回的比赛对象：
 *   { scoreDisplay, gameScores, events, lineupSnapshots, status,
 *     bestOf, pointsToWin, decidingPointsToWin, enableDeuce, capPoint,
 *     leftGameWins, rightGameWins, retiredSide, winnerSide, left, right }
 */

import { normalizeParticipantSide } from './match-state'

function parseScoreDisplay(scoreDisplay) {
  const match = String(scoreDisplay || "").match(/^(\d+):(\d+)$/);
  if (!match) return null;
  return {
    leftScore: Number(match[1] || 0),
    rightScore: Number(match[2] || 0),
  };
}

function isRecoveredGameWon(record, gameNo, score) {
  if (!score) return false;
  const capPoint = Number(record?.capPoint || 99);
  if (score.leftScore >= capPoint || score.rightScore >= capPoint) return true;
  const bestOf = Number(record?.bestOf || 3);
  const targetPoints = gameNo === bestOf && record?.decidingPointsToWin != null
    ? Number(record?.decidingPointsToWin || 15)
    : Number(record?.pointsToWin || 25);
  if (score.leftScore < targetPoints && score.rightScore < targetPoints) return false;
  return record?.enableDeuce === false
    ? score.leftScore !== score.rightScore
    : Math.abs(score.leftScore - score.rightScore) >= 2;
}

function findLatestScoredEvent(events, gameNo) {
  const targetGameNo = Number(gameNo || 0)
  return [...(Array.isArray(events) ? events : [])]
    .filter((item) => Number(item?.gameNo || 0) === targetGameNo)
    .filter((item) => Number(item?.leftScore || 0) > 0 || Number(item?.rightScore || 0) > 0)
    .sort((left, right) => Number(left?.eventSeq || 0) - Number(right?.eventSeq || 0))
    .pop() || null
}

function computeBackendRecovery(record) {
  const completedGameCount = Array.isArray(record?.gameScores) ? record.gameScores.length : 0;
  const events = Array.isArray(record?.events) ? record.events : [];
  const gameNos = [...new Set(events.map((item) => Number(item?.gameNo || 0)).filter((item) => item > 0))].sort((left, right) => left - right);
  const completedByEvents = gameNos.filter((gameNo) => {
    const gameEvents = events.filter((item) => Number(item?.gameNo || 0) === gameNo);
    const latestEvent = findLatestScoredEvent(gameEvents, gameNo);
    return isRecoveredGameWon(record, gameNo, latestEvent ? {
      leftScore: Number(latestEvent.leftScore || 0),
      rightScore: Number(latestEvent.rightScore || 0),
    } : null);
  });
  const completedCount = Math.max(completedGameCount, completedByEvents.length ? completedByEvents[completedByEvents.length - 1] : 0);
  const bestOf = Number(record?.bestOf || 3);
  const status = Number(record?.status || 0);
  if (status === 2 || status === 3) {
    return {
      currentGameNo: Math.max(1, completedCount),
      matchEnded: true,
    };
  }
  if (completedCount >= bestOf) {
    return {
      currentGameNo: bestOf,
      matchEnded: true,
    };
  }
  if (completedCount > 0) {
    return {
      currentGameNo: completedCount + 1,
      matchEnded: false,
    };
  }
  return {
    currentGameNo: 1,
    matchEnded: false,
  };
}

function findRecoveredGameScore(record, gameNo) {
  const targetGameNo = Number(gameNo || 0);
  if (targetGameNo <= 0) return null;
  const gameScores = Array.isArray(record?.gameScores) ? record.gameScores : [];
  const exactGameScore = [...gameScores].reverse().find((item) => Number(item?.gameNo || 0) === targetGameNo);
  if (exactGameScore) {
    return {
      leftScore: Number(exactGameScore.leftScore || 0),
      rightScore: Number(exactGameScore.rightScore || 0),
    };
  }

  const events = Array.isArray(record?.events) ? record.events : [];
  const latestEvent = findLatestScoredEvent(events, targetGameNo);
  if (latestEvent) {
    return {
      leftScore: Number(latestEvent.leftScore || 0),
      rightScore: Number(latestEvent.rightScore || 0),
    };
  }

  return null;
}

function collectRecoveredGameScores(record) {
  const scoresByGameNo = new Map();
  const sourceGameScores = Array.isArray(record?.gameScores) ? record.gameScores : [];
  sourceGameScores.forEach((item) => {
    const gameNo = Number(item?.gameNo || 0);
    if (gameNo <= 0) return;
    scoresByGameNo.set(gameNo, {
      gameNo,
      leftScore: Number(item?.leftScore || 0),
      rightScore: Number(item?.rightScore || 0),
      winnerSide: item?.winnerSide === 'left' || item?.winnerSide === 'right'
        ? item.winnerSide
        : Number(item?.leftScore || 0) > Number(item?.rightScore || 0)
          ? 'left'
          : 'right',
    });
  });

  const events = Array.isArray(record?.events) ? record.events : [];
  const gameNos = [...new Set(events.map((item) => Number(item?.gameNo || 0)).filter((item) => item > 0))].sort((left, right) => left - right);
  gameNos.forEach((gameNo) => {
    if (scoresByGameNo.has(gameNo)) return;
    const latestEvent = findLatestScoredEvent(events, gameNo);
    if (!latestEvent) return;
    const score = {
      leftScore: Number(latestEvent.leftScore || 0),
      rightScore: Number(latestEvent.rightScore || 0),
    };
    if (!isRecoveredGameWon(record, gameNo, score)) return;
    scoresByGameNo.set(gameNo, {
      gameNo,
      leftScore: score.leftScore,
      rightScore: score.rightScore,
      winnerSide: score.leftScore > score.rightScore ? 'left' : 'right',
    });
  });

  return [...scoresByGameNo.values()].sort((left, right) => Number(left.gameNo || 0) - Number(right.gameNo || 0));
}

function hasSavedProgress(record) {
  const gameScores = Array.isArray(record?.gameScores) ? record.gameScores : [];
  const lineupSnapshots = Array.isArray(record?.lineupSnapshots) ? record.lineupSnapshots : [];
  const events = Array.isArray(record?.events) ? record.events : [];
  if (Number(record?.status || 0) === 2 || Number(record?.status || 0) === 3) return false;
  if (gameScores.length > 0) return true;
  if (lineupSnapshots.length > 0) return true;
  if (String(record?.scoreDisplay || "").trim()) return true;
  return events.some((item) => {
    const type = String(item?.eventType || "");
    return Number(item?.gameNo || 0) > 0 && type && type !== "roster_snapshot";
  });
}

function hasScoreProgress(record, gameNo) {
  const gameScores = Array.isArray(record?.gameScores) ? record.gameScores : [];
  const events = Array.isArray(record?.events) ? record.events : [];
  if (Number(record?.status || 0) === 2 || Number(record?.status || 0) === 3) return false;
  const targetGameNo = Number(gameNo || 0);
  if (targetGameNo <= 0 && gameScores.length > 0) return true;
  if (targetGameNo <= 0 && String(record?.scoreDisplay || "").trim()) return true;
  return events.some((item) => {
    if (targetGameNo > 0 && Number(item?.gameNo || 0) !== targetGameNo) return false;
    return Number(item?.leftScore || 0) > 0 || Number(item?.rightScore || 0) > 0;
  });
}

function getMaxRecoveredEventSeq(record) {
  const events = Array.isArray(record?.events) ? record.events : [];
  return events.reduce((max, item) => {
    const seq = Number(item?.eventSeq || 0);
    return Number.isInteger(seq) && seq > max ? seq : max;
  }, 0);
}

function shouldUseLocalRecoveryCache(record, cached, sameSession) {
  if (!cached || !sameSession) return false
  const recovery = computeBackendRecovery(record)
  if (recovery.matchEnded) return false
  const eventGameNo = (Array.isArray(record?.events) ? record.events : [])
    .reduce((max, item) => Math.max(max, Number(item?.gameNo || 0)), 0)
  const lineupGameNo = (Array.isArray(record?.lineupSnapshots) ? record.lineupSnapshots : [])
    .reduce((max, item) => Math.max(max, Number(item?.gameNo || 0)), 0)
  const serverGameNo = Math.max(recovery.currentGameNo, eventGameNo, lineupGameNo)
  if (Number(cached.currentGameNo || 0) < serverGameNo) return false
  return getMaxRecoveredEventSeq(record) <= Number(cached.lastSyncedEventSeq || 0)
}

function findLatestRuntimeSnapshot(record, gameNo) {
  const targetGameNo = Number(gameNo || 0)
  const events = Array.isArray(record?.events) ? record.events : []
  const newestFirst = [...events]
    .sort((left, right) => Number(right?.eventSeq || 0) - Number(left?.eventSeq || 0))
  for (const item of newestFirst) {
    if (targetGameNo > 0 && Number(item?.gameNo || 0) !== targetGameNo) continue
    try {
      const payload = typeof item?.payloadJson === 'string' ? JSON.parse(item.payloadJson) : item?.payloadJson
      if (payload?.runtime && typeof payload.runtime === 'object') return payload.runtime
    } catch (_) {
      // Ignore malformed historical payloads and continue with score-only recovery.
    }
  }
  return null
}

function buildRecoveredMatchEvents(record) {
  return (Array.isArray(record?.events) ? record.events : []).map((item) => {
    let payload = {}
    try {
      payload = typeof item?.payloadJson === 'string'
        ? JSON.parse(item.payloadJson || '{}')
        : item?.payloadJson || {}
    } catch (_) {
      payload = {}
    }
    return {
      seq: Number(item?.eventSeq || 0),
      type: String(item?.eventType || ''),
      gameNo: Number(item?.gameNo || 1),
      leftScore: Number(item?.leftScore || 0),
      rightScore: Number(item?.rightScore || 0),
      serveSide: item?.serveSide === 'right' ? 'right' : 'left',
      payload,
      syncStatus: 'synced',
    }
  }).filter((item) => item.seq > 0 && item.type)
}

/** 服务端按局配置是否已保存完整首发（双方 6 个位置都有人）。 */
export function hasCompleteLineupConfig(lineupResponse) {
  const config = lineupResponse?.config;
  const isComplete = (teamConfig) => {
    const court = teamConfig?.court;
    return Array.isArray(court)
      && court.length >= 6
      && court.slice(0, 6).every((memberId) => !!memberId);
  };
  return isComplete(config?.left) && isComplete(config?.right);
}

function shouldAutoResumeScoreboard(record, cached, gameNo, shouldUseCachedState, preventAutoResume = false) {
  if (preventAutoResume) return false;
  return (shouldUseCachedState && cached?.lineupReady)
    || hasScoreProgress(record, gameNo);
}

function computeRecoveredGameNo(record, cached) {
  const recovery = computeBackendRecovery(record);
  const cachedGameNo = Number(cached?.currentGameNo || 0);
  if (recovery.matchEnded) {
    return recovery.currentGameNo;
  }
  return Math.max(recovery.currentGameNo, cachedGameNo);
}

function findGameStartingCourts(record, requestedGameNo) {
  const targetGameNo = Number(requestedGameNo || 0);
  const events = Array.isArray(record?.events) ? record.events : [];
  const candidates = [];
  for (let g = targetGameNo; g >= 1; g--) {
    candidates.push(g);
  }
  for (const gameNo of candidates) {
    // 0:0 首发轮次修正会向同一局追加多帧 lineup_snapshot（修正帧），
    // events 按时间/seq 升序，因此恢复时必须取该局最后一帧，而非首帧
    const item = [...events]
      .reverse()
      .find(
        (ev) => String(ev?.eventType) === 'lineup_snapshot' && Number(ev?.gameNo || 0) === gameNo
      );
    if (item) {
      try {
        const payload = typeof item?.payloadJson === 'string' ? JSON.parse(item.payloadJson) : item?.payloadJson;
        if (payload?.left?.court && payload?.right?.court) {
          return {
            leftCourt: payload.left.court,
            rightCourt: payload.right.court,
          };
        }
      } catch (_) {}
    }
  }
  return null;
}

/**
 * 当前局运行时快照缺失时，从更早局的运行时推导本局屏侧占位。
 * 排球每局双方互换场地，屏侧归属按局交替翻转；推导不到时返回 null（由调用方回退缺省）。
 */
function deriveScreenSideFromPreviousRuntime(record, requestedGameNo) {
  const gameNo = Number(requestedGameNo || 1);
  if (!(gameNo > 1)) return null;
  for (let g = gameNo - 1; g >= 1; g--) {
    const previous = findLatestRuntimeSnapshot(record, g);
    if (!previous || !previous.screenLeftParticipantSide) continue;
    const previousScreenLeft = normalizeParticipantSide(previous.screenLeftParticipantSide);
    return previousScreenLeft === 'right' ? 'left' : 'right';
  }
  return null;
}

/**
 * legacy 帧（无 base*Court 字段的旧客户端事件）兜底：live court 含自由人投影，
 * 直接当 base 会把自由人烙进法理阵容，轮转后成为换人/下一局草稿的漂移源。
 * 语义对齐 useScoreboard.buildCleanCourt：被自由人占据的槽位按 liberoRuntime
 * 的 roleNPlayerId 锚定还原；无锚定时置空（诚实缺员，交由上层重建），
 * 绝不保留自由人投影。
 */
function restoreBaseCourtFromRuntime(court, liberoSetup, liberoRuntime) {
  if (!Array.isArray(court)) return court;
  const libero1Id = liberoSetup?.libero1Id || '';
  const libero2Id = liberoSetup?.libero2Id || '';
  const boundLiberoIds = new Set([libero1Id, libero2Id].filter(Boolean));
  const runtime = liberoRuntime || {};
  return court.map((memberId, slotIndex) => {
    if (!boundLiberoIds.has(memberId)) return memberId;
    if (runtime.role1SlotIndex === slotIndex && runtime.role1PlayerId && !boundLiberoIds.has(runtime.role1PlayerId)) {
      return runtime.role1PlayerId;
    }
    if (runtime.role2SlotIndex === slotIndex && runtime.role2PlayerId && !boundLiberoIds.has(runtime.role2PlayerId)) {
      return runtime.role2PlayerId;
    }
    return '';
  });
}

/**
 * 进入第 N 局（N>1）首发填写页时，若本地缓存不是运行时恢复态、且不含任何
 * 自由人线索（典型场景：缓存由服务端记录重建，而携带绑定的局间过渡事件
 * 尚未同步到服务端），则应以服务端按局生效配置（上一局确认结果）补齐
 * 自由人绑定与开局发球方，避免用户被迫手动重设。
 */
function shouldSeedEntryDraftFromRemoteConfig(cached, requestedGameNo) {
  if (Number(requestedGameNo || 1) <= 1) return false;
  if (!cached || cached.runtimeRecovered) return false;
  const left = cached.leftLiberoSetup || {};
  const right = cached.rightLiberoSetup || {};
  const hasLiberoEvidence = Boolean(
    left.libero1Id || left.libero2Id || right.libero1Id || right.libero2Id
      || (Array.isArray(left.pairIndexes) && left.pairIndexes.length)
      || (Array.isArray(right.pairIndexes) && right.pairIndexes.length),
  );
  return !hasLiberoEvidence;
}

function buildRecoveredCacheFromRecord(record, requestedGameNo) {
  const score = findRecoveredGameScore(record, requestedGameNo) || parseScoreDisplay(record?.scoreDisplay) || { leftScore: 0, rightScore: 0 };
  const recoveredGameScores = collectRecoveredGameScores(record);
  const leftGameWins = recoveredGameScores.filter((item) => item.winnerSide === 'left').length;
  const rightGameWins = recoveredGameScores.filter((item) => item.winnerSide === 'right').length;
  const recovery = computeBackendRecovery(record);
  const fallbackWinnerSide = leftGameWins > rightGameWins
    ? 'left'
    : rightGameWins > leftGameWins
      ? 'right'
      : '';
  const runtime = findLatestRuntimeSnapshot(record, requestedGameNo)
  // 无当前局运行时快照（局间过渡事件常在确认后才补传到服务端）时，
  // 从上一局运行时推导屏侧：排球每局双方互换场地，屏侧占位按局交替翻转，
  // 缺省 'left' 会在偶数局把双方半场显示反。
  const fallbackScreenLeftParticipantSide = runtime
    ? null
    : deriveScreenSideFromPreviousRuntime(record, requestedGameNo);

  const screenLeftParticipantSide = normalizeParticipantSide(
    runtime?.screenLeftParticipantSide || fallbackScreenLeftParticipantSide,
  );

  const startingCourts = findGameStartingCourts(record, requestedGameNo);
  let startingDraftLeftCourt = startingCourts?.leftCourt;
  let startingDraftRightCourt = startingCourts?.rightCourt;
  if (screenLeftParticipantSide === 'right' && startingCourts) {
    startingDraftLeftCourt = startingCourts.rightCourt;
    startingDraftRightCourt = startingCourts.leftCourt;
  }

  let cachedLeftGameWins = leftGameWins || Number(record?.leftGameWins || 0);
  let cachedRightGameWins = rightGameWins || Number(record?.rightGameWins || 0);
  let cachedGameScores = recoveredGameScores.length > 0
    ? recoveredGameScores.map((item) => ({ ...item }))
    : Array.isArray(record?.gameScores) ? record.gameScores.map((item) => ({ ...item })) : [];
  let cachedLeftScore = score.leftScore ?? 0;
  let cachedRightScore = score.rightScore ?? 0;
  let cachedRetiredSide = record?.retiredSide || "";

  if (screenLeftParticipantSide === 'right') {
    const tempWins = cachedLeftGameWins;
    cachedLeftGameWins = cachedRightGameWins;
    cachedRightGameWins = tempWins;

    cachedGameScores = cachedGameScores.map((item) => ({
      ...item,
      leftScore: Number(item.rightScore || 0),
      rightScore: Number(item.leftScore || 0),
      winnerSide: item.winnerSide === 'left' ? 'right' : item.winnerSide === 'right' ? 'left' : item.winnerSide,
      screenLeftParticipantSide: 'right',
    }));

    const tempScore = cachedLeftScore;
    cachedLeftScore = cachedRightScore;
    cachedRightScore = tempScore;

    cachedRetiredSide = cachedRetiredSide === 'left' ? 'right' : cachedRetiredSide === 'right' ? 'left' : cachedRetiredSide;
  } else {
    cachedGameScores = cachedGameScores.map((item) => ({
      ...item,
      screenLeftParticipantSide: 'left',
    }));
  }

  // legacy 帧缺 base 字段时按自由人锚定去投影还原，绝不把含自由人投影的 live court 当 base
  // （runtime 为 null 的重建路径下两值为 undefined，与非 runtime 分支的字段缺席语义一致）
  const recoveredBaseLeftCourt = runtime?.baseLeftCourt
    || restoreBaseCourtFromRuntime(runtime?.leftCourt, runtime?.leftLiberoSetup, runtime?.leftLiberoRuntime);
  const recoveredBaseRightCourt = runtime?.baseRightCourt
    || restoreBaseCourtFromRuntime(runtime?.rightCourt, runtime?.rightLiberoSetup, runtime?.rightLiberoRuntime);

  return {
    currentGameNo: Number(requestedGameNo || 1),
    leftScore: cachedLeftScore,
    rightScore: cachedRightScore,
    leftGameWins: cachedLeftGameWins,
    rightGameWins: cachedRightGameWins,
    gameScores: cachedGameScores,
    retiredSide: cachedRetiredSide,
    matchEnded: recovery.matchEnded,
    winnerName: record?.winnerSide === "left"
      ? (record?.left?.name || "")
      : record?.winnerSide === "right"
        ? (record?.right?.name || "")
        : fallbackWinnerSide === "left"
          ? (record?.left?.name || "")
          : fallbackWinnerSide === "right"
            ? (record?.right?.name || "")
            : "",
    nextEventSeq: getMaxRecoveredEventSeq(record) + 1,
    lastSyncedEventSeq: getMaxRecoveredEventSeq(record),
    matchEvents: buildRecoveredMatchEvents(record),
    ...(runtime ? {
      runtimeRecovered: true,
      screenLeftParticipantSide: runtime.screenLeftParticipantSide,
      serveSide: runtime.serveSide,
      currentGameStartServeSide: runtime.currentGameStartServeSide,
      leftTimeouts: runtime.leftTimeouts,
      rightTimeouts: runtime.rightTimeouts,
      leftCourt: runtime.leftCourt,
      rightCourt: runtime.rightCourt,
      leftLiberoSetup: runtime.leftLiberoSetup,
      rightLiberoSetup: runtime.rightLiberoSetup,
      leftLiberoRuntime: runtime.leftLiberoRuntime,
      rightLiberoRuntime: runtime.rightLiberoRuntime,
      leftCaptainMemberId: runtime.leftCaptainMemberId,
      rightCaptainMemberId: runtime.rightCaptainMemberId,
      baseLeftCourt: recoveredBaseLeftCourt,
      baseRightCourt: recoveredBaseRightCourt,
      startingLeftCourt: runtime.startingLeftCourt || startingDraftLeftCourt || recoveredBaseLeftCourt,
      startingRightCourt: runtime.startingRightCourt || startingDraftRightCourt || recoveredBaseRightCourt,
      // 阵容草稿必须从局初开局首发阵容派生，严禁使用含局中轮转的 live/base court：
      draftLeftCourt: runtime.startingLeftCourt || startingDraftLeftCourt || recoveredBaseLeftCourt,
      draftRightCourt: runtime.startingRightCourt || startingDraftRightCourt || recoveredBaseRightCourt,
      // 草稿发球方取该局开局发球方（与 goToNextLineup 的语义一致），
      // runtime.serveSide 是“当前”发球方，只属于现场恢复，不属于开局。
      draftServeSide: runtime.currentGameStartServeSide || runtime.serveSide,
    } : fallbackScreenLeftParticipantSide ? {
      // 无当前局运行时：只回填推导出的屏侧，保证远端按局生效配置能按正确
      // 半场映射（发球方/自由人由 lineup 页用服务端配置补齐，见
      // shouldSeedEntryDraftFromRemoteConfig）。
      screenLeftParticipantSide: fallbackScreenLeftParticipantSide,
    } : {}),
  };
}

export {
  parseScoreDisplay,
  isRecoveredGameWon,
  computeBackendRecovery,
  findRecoveredGameScore,
  collectRecoveredGameScores,
  hasSavedProgress,
  hasScoreProgress,
  getMaxRecoveredEventSeq,
  shouldUseLocalRecoveryCache,
  findLatestRuntimeSnapshot,
  shouldAutoResumeScoreboard,
  computeRecoveredGameNo,
  buildRecoveredCacheFromRecord,
  deriveScreenSideFromPreviousRuntime,
  shouldSeedEntryDraftFromRemoteConfig,
};
