import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { effectScope } from 'vue'
import { flushPromises } from '@vue/test-utils'
import { mountLineup } from '../../../tests/helpers/lineup-mount'
import { useScoreboard } from './composables/useScoreboard'
import {
  normalizeMatchState,
  saveMatchState,
  loadMatchState,
  cloneCourt,
  cloneLiberoSetup,
  createEmptyMatchState,
} from './match-state'
import {
  shouldUseLocalRecoveryCache,
  computeRecoveredGameNo,
  buildRecoveredCacheFromRecord,
  shouldSeedEntryDraftFromRemoteConfig,
} from './score-recovery'

function team(prefix) {
  const members = []
  for (let i = 1; i <= 9; i++) {
    members.push({
      id: `${prefix}${i}`,
      name: `${prefix}${i}`,
      jerseyNumber: i,
      captain: i === 1,
      libero: i === 7 || i === 8,
    })
  }
  return { id: `team_${prefix}`, name: `Team${prefix}`, members }
}

const A_START = ['A4', 'A3', 'A2', 'A5', 'A6', 'A1']
const B_START = ['B4', 'B3', 'B2', 'B5', 'B6', 'B1']

function baseState(matchId) {
  return normalizeMatchState({
    matchId,
    screenLeftParticipantSide: 'left',
    currentGameNo: 1,
    lineupReady: true,
    leftCourt: [...A_START],
    rightCourt: [...B_START],
    baseLeftCourt: [...A_START],
    baseRightCourt: [...B_START],
    startingLeftCourt: [...A_START],
    startingRightCourt: [...B_START],
    draftLeftCourt: [...A_START],
    draftRightCourt: [...B_START],
    leftLiberoSetup: { pairIndexes: [2, 3], libero1Id: 'A7', libero2Id: 'A8' },
    rightLiberoSetup: { pairIndexes: [2, 3], libero1Id: 'B7', libero2Id: 'B8' },
    leftCaptainMemberId: 'A1',
    rightCaptainMemberId: 'B1',
    serveSide: 'left',
    currentGameStartServeSide: 'left',
    draftServeSide: 'left',
  })
}

const SLOT_OPPOSITE_MAP = { 0: 5, 1: 4, 2: 3, 3: 2, 4: 1, 5: 0 }
const flipSide = (s) => (s === 'right' ? 'left' : 'right')

function normalizePairIndexes(pairIndexes) {
  if (!Array.isArray(pairIndexes) || !pairIndexes.length) return []
  const anchor = Number(pairIndexes[0])
  if (!Number.isInteger(anchor) || SLOT_OPPOSITE_MAP[anchor] === undefined) return []
  return [anchor, SLOT_OPPOSITE_MAP[anchor]]
}

function buildLiberoSetupFromConfig(teamConfig) {
  return {
    pairIndexes: Array.isArray(teamConfig?.middlePairIndexes)
      ? teamConfig.middlePairIndexes.slice(0, 2).map((n) => Number(n)).filter((n) => Number.isInteger(n) && n >= 0 && n < 6)
      : [],
    libero1Id: teamConfig?.libero1Id || '',
    libero2Id: teamConfig?.libero2Id || '',
  }
}

function hasLocalLineupDraft(state, requestedGameNo) {
  if (!state || state.lineupReady) return false
  if (Number(state.currentGameNo || 1) !== Number(requestedGameNo || 1)) return false
  return Boolean(
    state.draftLeftCourt?.some(Boolean) ||
    state.draftRightCourt?.some(Boolean) ||
    (state.runtimeRecovered && (state.leftCourt?.some(Boolean) || state.rightCourt?.some(Boolean))) ||
    state.leftLiberoSetup?.pairIndexes?.length ||
    state.rightLiberoSetup?.pairIndexes?.length ||
    state.leftLiberoSetup?.libero1Id ||
    state.leftLiberoSetup?.libero2Id ||
    state.rightLiberoSetup?.libero1Id ||
    state.rightLiberoSetup?.libero2Id,
  )
}

function lineupBuildState(cached, lineupResponse, requestedGameNo) {
  const state = createEmptyMatchState()
  if (cached) Object.assign(state, normalizeMatchState(cached))
  const config = lineupResponse?.config || {}
  const remoteServeSide = config.serveSide === 'right' ? 'right' : 'left'
  const remoteLeftCourt = cloneCourt(config.left?.court)
  const remoteRightCourt = cloneCourt(config.right?.court)
  const remoteLeftLiberoSetup = cloneLiberoSetup(buildLiberoSetupFromConfig(config.left))
  const remoteRightLiberoSetup = cloneLiberoSetup(buildLiberoSetupFromConfig(config.right))
  const keepLocalDraft = hasLocalLineupDraft(cached, requestedGameNo)
  const screenLeft = normalizeMatchState(cached || {}).screenLeftParticipantSide
  const flip = (left, right) => (screenLeft === 'right' ? right : left)
  const remoteScreenLeftCourt = flip(remoteLeftCourt, remoteRightCourt)
  const remoteScreenRightCourt = flip(remoteRightCourt, remoteLeftCourt)
  const remoteScreenLeftLiberoSetup = flip(remoteLeftLiberoSetup, remoteRightLiberoSetup)
  const remoteScreenRightLiberoSetup = flip(remoteRightLiberoSetup, remoteLeftLiberoSetup)
  const remoteScreenServeSide = flip(remoteServeSide, flipSide(remoteServeSide))
  const seedEntryDraftFromRemote = shouldSeedEntryDraftFromRemoteConfig(cached, requestedGameNo)
  state.currentGameNo = Number(requestedGameNo || 1)
  state.baseLeftCourt = cloneCourt(remoteScreenLeftCourt)
  state.baseRightCourt = cloneCourt(remoteScreenRightCourt)
  state.leftLiberoSetup = keepLocalDraft
    ? (seedEntryDraftFromRemote ? cloneLiberoSetup(remoteScreenLeftLiberoSetup) : cloneLiberoSetup(cached.leftLiberoSetup))
    : cloneLiberoSetup(remoteScreenLeftLiberoSetup)
  state.rightLiberoSetup = keepLocalDraft
    ? (seedEntryDraftFromRemote ? cloneLiberoSetup(remoteScreenRightLiberoSetup) : cloneLiberoSetup(cached.rightLiberoSetup))
    : cloneLiberoSetup(remoteScreenRightLiberoSetup)
  state.draftLeftCourt = keepLocalDraft ? cloneCourt(cached.draftLeftCourt) : cloneCourt(remoteScreenLeftCourt)
  state.draftRightCourt = keepLocalDraft ? cloneCourt(cached.draftRightCourt) : cloneCourt(remoteScreenRightCourt)
  state.draftServeSide = keepLocalDraft
    ? (seedEntryDraftFromRemote ? remoteScreenServeSide : (cached.draftServeSide === 'right' ? 'right' : 'left'))
    : remoteScreenServeSide
  state.lineupReady = false
  return { state, keepLocalDraft, seedEntryDraftFromRemote }
}

function applyDraftAndSanitize(state, teams) {
  const draftLeftCourt = cloneCourt(state.draftLeftCourt?.some(Boolean) ? state.draftLeftCourt : state.baseLeftCourt)
  const draftRightCourt = cloneCourt(state.draftRightCourt?.some(Boolean) ? state.draftRightCourt : state.baseRightCourt)
  const screenLeft = state.screenLeftParticipantSide === 'right' ? 'right' : 'left'
  const leftMembers = screenLeft === 'right' ? teams.right.members : teams.left.members
  const rightMembers = screenLeft === 'right' ? teams.left.members : teams.right.members
  const sanitize = (court, members, setup) => {
    if (court.filter(Boolean).length !== 6) return { pairIndexes: [], libero1Id: '', libero2Id: '' }
    const onCourt = new Set(court.filter(Boolean))
    const ids = new Set(members.map((m) => m.id))
    const next = cloneLiberoSetup(setup)
    next.pairIndexes = normalizePairIndexes(next.pairIndexes)
    if (next.pairIndexes.length !== 2) return { ...next, libero1Id: '', libero2Id: '' }
    if (next.libero1Id && (!ids.has(next.libero1Id) || onCourt.has(next.libero1Id))) next.libero1Id = ''
    if (next.libero2Id && (!ids.has(next.libero2Id) || onCourt.has(next.libero2Id))) next.libero2Id = ''
    return next
  }
  return {
    draftLeftCourt,
    draftRightCourt,
    leftLibero: sanitize(draftLeftCourt, leftMembers, state.leftLiberoSetup),
    rightLibero: sanitize(draftRightCourt, rightMembers, state.rightLiberoSetup),
  }
}

function configFrom(options = {}) {
  return {
    serveSide: options.serveSide || 'left',
    left: {
      court: [...A_START],
      middlePairIndexes: options.leftPair || [2, 3],
      libero1Id: options.leftLibero1 ?? 'A7',
      libero2Id: options.leftLibero2 ?? 'A8',
    },
    right: {
      court: [...B_START],
      middlePairIndexes: options.rightPair || [2, 3],
      libero1Id: options.rightLibero1 ?? 'B7',
      libero2Id: options.rightLibero2 ?? 'B8',
    },
  }
}

function prevConfig() {
  return configFrom()
}

function newBoard(matchId) {
  saveMatchState(matchId, baseState(matchId))
  const sb = useScoreboard()
  const leftTeam = team('A')
  const rightTeam = team('B')
  sb.leftTeam.value = leftTeam
  sb.rightTeam.value = rightTeam
  sb.info.value = {
    id: 't', bestOf: 3, gamesToWin: 2, pointsToWin: 25,
    decidingPointsToWin: 15, enableDeuce: true, capPoint: 99, forceFullGames: true,
  }
  sb.matchId.value = matchId
  sb.applyState(baseState(matchId))
  sb.lineupReady.value = true
  return { sb, leftTeam, rightTeam }
}

function putScreenLeftLiberoOnCourt(sb) {
  const snap = sb.buildSnapshot()
  snap.leftLiberoRuntime = {
    role1SlotIndex: 3, role2SlotIndex: 2,
    role1PlayerId: snap.baseLeftCourt[3], role2PlayerId: snap.baseLeftCourt[2],
  }
  snap.rightLiberoRuntime = {
    role1SlotIndex: 3, role2SlotIndex: 2,
    role1PlayerId: snap.baseRightCourt[3], role2PlayerId: snap.baseRightCourt[2],
  }
  sb.applyState(snap)
  sb.settleAllLiberoStates()
  sb.persistState()
  return sb.buildSnapshot()
}

function finish(sb, winner, leftScore, rightScore) {
  sb.leftScore.value = leftScore
  sb.rightScore.value = rightScore
  sb.finishGame(winner)
}

function recordFromCache(cache, leftTeam, rightTeam) {
  return {
    bestOf: 3, gamesToWin: 2, pointsToWin: 25, decidingPointsToWin: 15,
    enableDeuce: true, capPoint: 99, forceFullGames: true, status: 1,
    gameScores: [],
    events: (cache.matchEvents || []).map((e) => ({
      eventSeq: e.seq, eventType: e.type, gameNo: e.gameNo,
      leftScore: e.leftScore, rightScore: e.rightScore, serveSide: e.serveSide,
      payloadJson: JSON.stringify(e.payload || {}),
    })),
    lineupSnapshots: [],
    left: leftTeam,
    right: rightTeam,
  }
}

function confirmGame2(sb, cached, teams) {
  const record = recordFromCache(cached, teams.left, teams.right)
  const useCache = shouldUseLocalRecoveryCache(record, cached, true)
  const req = computeRecoveredGameNo(record, useCache ? cached : null)
  const lineupCache = useCache ? cached : buildRecoveredCacheFromRecord(record, req)
  const built = lineupBuildState(lineupCache, { config: prevConfig() }, req)
  const draft = applyDraftAndSanitize(built.state, teams)
  const g2 = normalizeMatchState({
    ...built.state,
    ...draft,
    leftCourt: cloneCourt(draft.draftLeftCourt),
    rightCourt: cloneCourt(draft.draftRightCourt),
    baseLeftCourt: cloneCourt(draft.draftLeftCourt),
    baseRightCourt: cloneCourt(draft.draftRightCourt),
    startingLeftCourt: cloneCourt(draft.draftLeftCourt),
    startingRightCourt: cloneCourt(draft.draftRightCourt),
    leftLiberoSetup: draft.leftLibero,
    rightLiberoSetup: draft.rightLibero,
    lineupReady: true,
    currentGameNo: req,
  })
  saveMatchState(sb.matchId.value, g2)
  sb.applyState(g2)
  if (g2.screenLeftParticipantSide === 'right') {
    const prevLeft = sb.leftTeam.value
    sb.leftTeam.value = sb.rightTeam.value
    sb.rightTeam.value = prevLeft
  }
  sb.lineupReady.value = true
  return { useCache, req, g2 }
}

function snapshotLibero(setup) {
  return {
    pairIndexes: [...(setup?.pairIndexes || [])].sort((a, b) => a - b),
    libero1Id: setup?.libero1Id || '',
    libero2Id: setup?.libero2Id || '',
  }
}

function snapshotPage(vm) {
  return {
    screenLeft: vm.screenLeftParticipantSide,
    currentGameNo: vm.currentGameNo,
    leftFirst: vm.leftTeam?.members?.[0]?.id || '',
    rightFirst: vm.rightTeam?.members?.[0]?.id || '',
    courtLeft: [...vm.draftLeftCourt],
    courtRight: [...vm.draftRightCourt],
    setupL: snapshotLibero(vm.draftLeftLiberoSetup),
    setupR: snapshotLibero(vm.draftRightLiberoSetup),
  }
}

async function buildGame3Cache(matchId, teams) {
  const scope = effectScope()
  const { sb } = scope.run(() => newBoard(matchId))
  putScreenLeftLiberoOnCourt(sb)
  finish(sb, 'left', 25, 20)
  await vi.advanceTimersByTimeAsync(2200)
  confirmGame2(sb, loadMatchState(matchId), teams)
  putScreenLeftLiberoOnCourt(sb)
  finish(sb, 'right', 20, 25)
  await vi.advanceTimersByTimeAsync(2200)
  const cached = loadMatchState(matchId)
  scope.stop()
  return cached
}

describe('lineup mount: cross-game libero inheritance + side swap', () => {
  beforeEach(() => { vi.useFakeTimers() })
  afterEach(() => { vi.useRealTimers() })

  it('force-full 2:0 enters game3 with left/right libero binding intact', async () => {
    const matchId = 'm_inherit_g3'
    const { request } = await import('@/utils/request')
    const leftTeam = team('A')
    const rightTeam = team('B')
    request.mockImplementation((url) => {
      if (String(url).includes('/record')) {
        return Promise.resolve(recordFromCache(loadMatchState(matchId), leftTeam, rightTeam))
      }
      if (String(url).includes('/lineup-config')) return Promise.resolve({ config: prevConfig() })
      return Promise.resolve({})
    })

    await buildGame3Cache(matchId, { left: leftTeam, right: rightTeam })
    const wrapper = await mountLineup(matchId)
    const vm = wrapper.vm
    const page = snapshotPage(vm)

    expect(page.currentGameNo).toBe(3)
    expect(page.screenLeft).toBe('left')
    expect(page.setupL.pairIndexes).toEqual([2, 3])
    expect([page.setupL.libero1Id, page.setupL.libero2Id]).toEqual(['A7', 'A8'])
    expect(page.setupR.pairIndexes).toEqual([2, 3])
    expect([page.setupR.libero1Id, page.setupR.libero2Id]).toEqual(['B7', 'B8'])

    await vm.openLineupEditor('left')
    await flushPromises()
    expect(vm.showLiberoBindingPanel).toBe(true)
    expect(vm.currentResolvedMiddlePairIndexes.length).toBe(2)

    wrapper.unmount()
  })

  it('game2 entry (screenLeft=right) keeps both sides bound', async () => {
    const matchId = 'm_inherit_g2'
    const { request } = await import('@/utils/request')
    const leftTeam = team('A')
    const rightTeam = team('B')
    request.mockImplementation((url) => {
      if (String(url).includes('/record')) {
        return Promise.resolve(recordFromCache(loadMatchState(matchId), leftTeam, rightTeam))
      }
      if (String(url).includes('/lineup-config')) return Promise.resolve({ config: prevConfig() })
      return Promise.resolve({})
    })

    const scope = effectScope()
    const { sb } = scope.run(() => newBoard(matchId))
    putScreenLeftLiberoOnCourt(sb)
    finish(sb, 'left', 25, 20)
    await vi.advanceTimersByTimeAsync(2200)
    scope.stop()

    vi.useRealTimers()
    const wrapper = await mountLineup(matchId)
    const vm = wrapper.vm
    const page = snapshotPage(vm)

    expect(page.currentGameNo).toBe(2)
    expect(page.screenLeft).toBe('right')
    expect(page.leftFirst).toBe('B1')
    expect(page.rightFirst).toBe('A1')
    expect([page.setupL.libero1Id, page.setupL.libero2Id]).toEqual(['B7', 'B8'])
    expect([page.setupR.libero1Id, page.setupR.libero2Id]).toEqual(['A7', 'A8'])

    await vm.openLineupEditor('left')
    await flushPromises()
    expect(vm.showLiberoBindingPanel).toBe(true)
    await vm.backToSetupHome()
    await vm.openLineupEditor('right')
    await flushPromises()
    expect(vm.showLiberoBindingPanel).toBe(true)

    wrapper.unmount()
  })

  it('game3 (deciding game) side switch keeps libero ids and pair indexes', async () => {
    const matchId = 'm_swap_g3'
    const { request } = await import('@/utils/request')
    const leftTeam = team('A')
    const rightTeam = team('B')
    request.mockImplementation((url) => {
      if (String(url).includes('/record')) {
        return Promise.resolve(recordFromCache(loadMatchState(matchId), leftTeam, rightTeam))
      }
      if (String(url).includes('/lineup-config')) return Promise.resolve({ config: prevConfig() })
      return Promise.resolve({})
    })

    await buildGame3Cache(matchId, { left: leftTeam, right: rightTeam })
    const wrapper = await mountLineup(matchId)
    const vm = wrapper.vm
    const before = snapshotPage(vm)
    expect(before.screenLeft).toBe('left')
    expect(vm.showStartingSideSwitch).toBe(true)

    vm.swapStartingSides()
    await flushPromises()
    const after = snapshotPage(vm)

    expect(after.screenLeft).toBe('right')
    expect(after.currentGameNo).toBe(3)
    expect(after.leftFirst).toBe('B1')
    expect(after.rightFirst).toBe('A1')
    expect(after.courtLeft).toEqual(B_START)
    expect(after.courtRight).toEqual(A_START)
    expect(after.setupL.pairIndexes).toEqual([2, 3])
    expect([after.setupL.libero1Id, after.setupL.libero2Id]).toEqual(['B7', 'B8'])
    expect(after.setupR.pairIndexes).toEqual([2, 3])
    expect([after.setupR.libero1Id, after.setupR.libero2Id]).toEqual(['A7', 'A8'])

    const persisted = loadMatchState(matchId)
    expect(persisted?.leftLiberoSetup?.libero1Id).toBe('B7')
    expect(persisted?.rightLiberoSetup?.libero1Id).toBe('A7')

    await vm.openLineupEditor('left')
    await flushPromises()
    expect(vm.showLiberoBindingPanel).toBe(true)
    expect(vm.currentResolvedMiddlePairIndexes.length).toBe(2)

    wrapper.unmount()
  })

  it('game1 side switch keeps libero ids and pair indexes', async () => {
    const matchId = 'm_swap_g1'
    const { request } = await import('@/utils/request')
    const leftTeam = team('A')
    const rightTeam = team('B')
    request.mockImplementation((url) => {
      if (String(url).includes('/record')) {
        return Promise.resolve({
          bestOf: 3, gamesToWin: 2, pointsToWin: 25, decidingPointsToWin: 15,
          enableDeuce: true, capPoint: 99, forceFullGames: true, status: 0,
          gameScores: [], events: [], lineupSnapshots: [], scoreDisplay: '',
          left: leftTeam, right: rightTeam,
        })
      }
      if (String(url).includes('/lineup-config')) return Promise.resolve({ config: prevConfig() })
      return Promise.resolve({})
    })

    const wrapper = await mountLineup(matchId)
    const vm = wrapper.vm
    const before = snapshotPage(vm)
    expect(before.currentGameNo).toBe(1)
    expect(before.screenLeft).toBe('left')
    expect(vm.showStartingSideSwitch).toBe(true)
    expect([before.setupL.libero1Id, before.setupL.libero2Id]).toEqual(['A7', 'A8'])

    vm.swapStartingSides()
    await flushPromises()
    const after = snapshotPage(vm)

    expect(after.screenLeft).toBe('right')
    expect(after.leftFirst).toBe('B1')
    expect(after.courtLeft).toEqual(B_START)
    expect(after.courtRight).toEqual(A_START)
    expect(after.setupL.pairIndexes).toEqual([2, 3])
    expect([after.setupL.libero1Id, after.setupL.libero2Id]).toEqual(['B7', 'B8'])
    expect(after.setupR.pairIndexes).toEqual([2, 3])
    expect([after.setupR.libero1Id, after.setupR.libero2Id]).toEqual(['A7', 'A8'])

    wrapper.unmount()
  })

  it('sanitize still drops libero ids that are absent from the roster', async () => {
    const matchId = 'm_swap_ghost'
    const { request } = await import('@/utils/request')
    const leftTeam = team('A')
    const rightTeam = team('B')
    request.mockImplementation((url) => {
      if (String(url).includes('/record')) {
        return Promise.resolve({
          bestOf: 3, gamesToWin: 2, pointsToWin: 25, decidingPointsToWin: 15,
          enableDeuce: true, capPoint: 99, forceFullGames: true, status: 0,
          gameScores: [], events: [], lineupSnapshots: [], scoreDisplay: '',
          left: leftTeam, right: rightTeam,
        })
      }
      if (String(url).includes('/lineup-config')) {
        return Promise.resolve({
          config: configFrom({
            leftLibero1: 'GHOST_A',
            leftLibero2: 'GHOST_A2',
            rightLibero1: 'GHOST_B',
            rightLibero2: 'GHOST_B2',
          }),
        })
      }
      return Promise.resolve({})
    })

    const wrapper = await mountLineup(matchId)
    const vm = wrapper.vm
    const loaded = snapshotPage(vm)

    expect(loaded.setupL.pairIndexes).toEqual([2, 3])
    expect(loaded.setupL.libero1Id).toBe('')
    expect(loaded.setupL.libero2Id).toBe('')
    expect(loaded.setupR.libero1Id).toBe('')
    expect(loaded.setupR.libero2Id).toBe('')

    vm.swapStartingSides()
    await flushPromises()
    const swapped = snapshotPage(vm)

    expect(swapped.setupL.pairIndexes).toEqual([2, 3])
    expect(swapped.setupL.libero1Id).toBe('')
    expect(swapped.setupL.libero2Id).toBe('')
    expect(swapped.setupR.libero1Id).toBe('')
    expect(swapped.setupR.libero2Id).toBe('')

    wrapper.unmount()
  })
})
