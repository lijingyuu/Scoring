import { describe, expect, it } from 'vitest'
import {
  buildIndividualReportModel,
  buildRelayReportModel,
  buildTeamReportModel,
  buildVolleyballReportModel,
} from './model'
import { A4_HEIGHT, A4_WIDTH, CONTENT_HEIGHT, computeScale } from './layout'
import { packRosterRows, packSetPairs } from './layout-volleyball'

const SIGNATURE = 'data:image/png;base64,AAAA'

function individualInput() {
  return {
    tournamentName: '2026 秋季院系羽毛球赛',
    tournamentInfo: { location: '体育馆 1 号场' },
    stageText: '淘汰赛 4 进 2',
    matchDateText: '2026-11-28',
    leftGameWins: 2,
    rightGameWins: 0,
    gameScores: [
      { gameNo: 1, leftScore: 21, rightScore: 18, winnerSide: 'left' },
      { gameNo: 2, leftScore: 21, rightScore: 15, winnerSide: 'left' },
    ],
    record: {
      left: { name: '张伟' },
      right: { name: '李四' },
      winnerSide: 'left',
      bestOf: 3,
      gamesToWin: 2,
      pointsToWin: 21,
      capPoint: 30,
      enableDeuce: true,
    },
    rule: { bestOf: 3, gamesToWin: 2, pointsToWin: 21, capPoint: 30, enableDeuce: true },
    reportSignatures: { leftPlayer: SIGNATURE, rightPlayer: SIGNATURE, referee: SIGNATURE },
  }
}

describe('report-export model', () => {
  it('A4 比例与单页缩放', () => {
    expect(A4_WIDTH / A4_HEIGHT).toBeCloseTo(210 / 297, 3)
    expect(computeScale(CONTENT_HEIGHT - 1)).toBe(1)
    expect(computeScale(CONTENT_HEIGHT * 2)).toBeCloseTo(0.5, 4)
  })

  it('个人赛 v2：单标题+单表，逐局与签名完整', () => {
    const model = buildIndividualReportModel(individualInput())
    expect(model.layout).toBe('badminton-v2')
    expect(model.variant).toBe('individual')
    expect(model.title).toBe('2026 秋季院系羽毛球赛')
    expect(model.subtitle).toBeUndefined()
    expect(model.tables).toBeUndefined()
    expect(model.infoPairs).toEqual([
      { label: '比赛时间', value: '2026-11-28' },
      { label: '比赛阶段', value: '淘汰赛 4 进 2' },
      { label: '比赛赛制', value: '3局2胜 · 21分 · 30分封顶' },
    ])
    expect(model.match.leftText).toBe('张伟（胜）')
    expect(model.match.leftScore).toBe('2')
    expect(model.sets).toHaveLength(2)
    expect(model.sets[0]).toMatchObject({ gameNo: 1, leftScore: 21, rightScore: 18 })
    expect(model.signatures).toHaveLength(3)
    expect(JSON.stringify(model)).not.toContain('封存')
    expect(JSON.stringify(model)).not.toContain('比赛地点')
    expect(JSON.stringify(model)).not.toContain('比赛信息')
  })

  it('团体赛：项目出场与小局比分完整', () => {
    const model = buildTeamReportModel({
      tournamentName: '2026 秋季院系羽毛球赛',
      stageText: '小组赛 A 组',
      matchDateText: '2026-11-28',
      tournamentInfo: { location: '体育馆 1 号场' },
      leftTeamWins: 2,
      rightTeamWins: 1,
      teamMatchTemplate: 1,
      record: {
        leftTeam: { name: '计算机学院' },
        rightTeam: { name: '软件学院' },
        winnerSide: 'left',
      },
      items: [
        {
          displayOrder: 1,
          itemName: '男子双打',
          leftMembers: [{ name: '张伟', jerseyNumber: '7' }],
          rightMembers: [{ name: '李四', jerseyNumber: '3' }],
          childScoreDisplay: '21:18 / 21:16',
          winnerSide: 'left',
        },
        {
          displayOrder: 2,
          itemName: '女子双打',
          leftMembers: [{ name: '陈晨', jerseyNumber: '2' }],
          rightMembers: [{ name: '周琳', jerseyNumber: '1' }],
          childScoreDisplay: '19:21 / 21:17 / 18:21',
          winnerSide: 'right',
        },
      ],
      reportSignatures: { leftCaptain: SIGNATURE, rightCaptain: SIGNATURE, referee: SIGNATURE },
    })
    expect(model.layout).toBe('badminton-v2')
    expect(model.variant).toBe('team')
    expect(model.detailKind).toBe('team')
    expect(model.detailRows).toHaveLength(2)
    expect(model.detailRows[0]).toEqual([
      '男子双打', 'A：7 张伟', 'B：3 李四', '21:18 / 21:16', 'A胜',
    ])
    expect(model.detailRows[1][4]).toBe('B胜')
    expect(model.infoPairs.find((row) => row.label === '团体赛制').value).toContain('苏迪曼杯式')
    expect(model.match.leftText).toBe('A队：计算机学院（胜）')
    expect(JSON.stringify(model)).not.toContain('封存')
    expect(JSON.stringify(model)).not.toContain('比赛地点')
  })

  it('接力赛：目标分、累计比分、净得分、出场成员完整', () => {
    const model = buildRelayReportModel({
      tournamentName: '2026 秋季院系羽毛球赛',
      stageText: '淘汰赛 8 进 4',
      matchDateText: '2026-11-28',
      tournamentInfo: { location: '体育馆 1 号场' },
      leftTotalScore: 20,
      rightTotalScore: 18,
      record: {
        leftTeam: { name: '计算机学院' },
        rightTeam: { name: '软件学院' },
        relayBaseScore: 10,
        relayTargetScore: 20,
      },
      segments: [
        {
          order: 1,
          target: 10,
          score: { leftScore: 10, rightScore: 7 },
          delta: { left: 10, right: 7 },
          winnerSide: 'left',
          leftMembers: [{ name: '张伟', jerseyNumber: '7' }],
          rightMembers: [{ name: '李四', jerseyNumber: '3' }],
        },
        {
          order: 2,
          target: 20,
          score: { leftScore: 20, rightScore: 18 },
          delta: { left: 10, right: 11 },
          winnerSide: 'left',
          leftMembers: [{ name: '陈晨', jerseyNumber: '2' }],
          rightMembers: [{ name: '周琳', jerseyNumber: '1' }],
        },
      ],
      reportSignatures: { leftCaptain: SIGNATURE, rightCaptain: SIGNATURE, referee: SIGNATURE },
    })
    expect(model.layout).toBe('badminton-v2')
    expect(model.variant).toBe('relay')
    expect(model.detailKind).toBe('relay')
    expect(model.detailRows[0]).toEqual([
      '第一赛段', '目标 10', '10:7', '+10/+7', 'A：7 张伟', 'B：3 李四', 'A胜',
    ])
    expect(model.detailRows[1][3]).toBe('+10/+11')
    expect(model.detailRows).toHaveLength(2)
    expect(model.match.leftScore).toBe('20')
    expect(model.match.leftText).toBe('A队：计算机学院（胜）')
    expect(JSON.stringify(model)).not.toContain('封存')
    expect(JSON.stringify(model)).not.toContain('比赛地点')
  })

  it('排球 v2：单标题+单表，A/B 称呼与发球方进备注', () => {
    const model = buildVolleyballReportModel({
      header: {
        tournamentName: '2026 院系排球联赛 · 女子组',
        matchTypeLabel: '女子组 · 半决赛',
        matchTimeText: '2026-11-29 15:20',
        leftTeamName: '计算机学院',
        rightTeamName: '软件学院',
        leftGameWins: 1,
        rightGameWins: 0,
        gameScores: [
          { gameNo: 1, leftScore: 25, rightScore: 21 },
          { gameNo: 2, leftScore: 22, rightScore: 25 },
        ],
      },
      record: {
        divisionName: '女子组',
        bestOf: 3,
        gamesToWin: 2,
        pointsToWin: 25,
        decidingPointsToWin: 15,
        winnerSide: 'left',
        events: [
          {
            eventSeq: 1,
            eventType: 'side_switch',
            gameNo: 2,
            leftScore: 0,
            rightScore: 0,
            payloadJson: JSON.stringify({ screenLeftParticipantSide: 'right' }),
          },
        ],
      },
      tournamentInfo: { location: '体育馆 1 号场' },
      roster: {
        leftRows: [[
          { id: 'v1', name: '张伟', jerseyNumber: '1', captain: true },
          { id: 'v2', name: '王强', jerseyNumber: '2' },
        ]],
        rightRows: [[{ id: 'v7', name: '李四', jerseyNumber: '7', captain: true }]],
      },
      fixedScores: [
        { gameNo: 1, leftScore: 25, rightScore: 21 },
        { gameNo: 2, leftScore: 22, rightScore: 25 },
      ],
      renderGames: [
        {
          gameNo: 1,
          title: '第 1 局',
          leftRotationGrid: [
            { slotIndex: 1, primaryJerseyNumber: '1' },
            { slotIndex: 2, primaryJerseyNumber: '2' },
            { slotIndex: 3, primaryJerseyNumber: '3' },
            { slotIndex: 4, primaryJerseyNumber: '8', secondaryJerseyNumber: '12', slashed: true },
            { slotIndex: 5, primaryJerseyNumber: '5' },
            { slotIndex: 6, primaryJerseyNumber: '6' },
          ],
          rightRotationGrid: [
            { slotIndex: 1, primaryJerseyNumber: '7' },
            { slotIndex: 2, primaryJerseyNumber: '8' },
            { slotIndex: 3, primaryJerseyNumber: '9' },
            { slotIndex: 4, primaryJerseyNumber: '10' },
            { slotIndex: 5, primaryJerseyNumber: '11' },
            { slotIndex: 6, primaryJerseyNumber: '12' },
          ],
          timeoutLines: ['计算机学院暂停 8:7 A队发球'],
        },
        {
          gameNo: 2,
          leftRotationGrid: [
            { slotIndex: 1, primaryJerseyNumber: '1' },
            { slotIndex: 2, primaryJerseyNumber: '2' },
          ],
          rightRotationGrid: [
            { slotIndex: 1, primaryJerseyNumber: '7' },
            { slotIndex: 2, primaryJerseyNumber: '8' },
          ],
          timeoutLines: [],
        },
      ],
      coinTossBlocks: [{ gameNo: 1, text: '猜边结果：计算机学院发球，软件学院选边' }],
      lineupSnapshots: [
        { gameNo: 1, serveSide: 'right' },
        { gameNo: 2, serveSide: 'left' },
      ],
      signatures: {
        aCaptainLabel: 'A队队长',
        bCaptainLabel: 'B队队长',
        chiefRefereeLabel: '主裁',
        assistantRefereeLabel: '副裁',
        chiefRefereeName: '王强',
        assistantRefereeName: '赵敏',
      },
      signatureImages: {
        leftCaptain: SIGNATURE,
        rightCaptain: SIGNATURE,
        chiefReferee: SIGNATURE,
        assistantReferee: SIGNATURE,
      },
    })
    expect(model.layout).toBe('volleyball-v2')
    expect(model.title).toBe('2026 院系排球联赛')
    expect(model.subtitle).toBeUndefined()
    expect(model.tables).toBeUndefined()
    expect(model.infoPairs).toEqual([
      { label: '比赛时间', value: '2026-11-29 15:20' },
      { label: '比赛类型', value: '女子组 · 半决赛' },
    ])
    expect(model.match).toMatchObject({
      leftName: '计算机学院',
      rightName: '软件学院',
      leftScore: '1',
      rightScore: '0',
      winnerSide: 'left',
    })
    expect(model.sets).toHaveLength(2)
    expect(model.sets[0]).toMatchObject({ gameNo: 1, leftScore: 25, rightScore: 21 })
    expect(model.rosters.left.members).toEqual([
      { number: '1', name: '张伟' },
      { number: '2', name: '王强' },
    ])
    expect(model.games[0].leftRotation[3]).toEqual({ primary: '8', secondary: '12', slashed: true })
    expect(model.games[0].notes).toEqual(['B发球', 'A队暂停 8:7'])
    expect(model.games[1].notes).toEqual(['A发球'])
    expect(model.games[0].leftLabel).toBe('A队')
    expect(model.games[1].leftLabel).toBe('B队')
    expect(model.games[1].rightLabel).toBe('A队')
    expect(model.games[1].leftRotation[0].primary).toBe('7')
    expect(model.games[1].rightRotation[0].primary).toBe('1')
    expect(model.signatures).toHaveLength(4)
    expect(model.signatures[2].name).toBe('王强')
    expect(JSON.stringify(model)).not.toContain('封存')
    expect(JSON.stringify(model)).not.toContain('比赛信息')
    expect(JSON.stringify(model)).not.toContain('第 1 页')
    expect(JSON.stringify(model)).not.toContain('体育馆 1 号场')
    expect(JSON.stringify(model)).not.toContain('比赛局制')
  })

  it('排球 v2：没有发球快照时从猜边文案取 A/B', () => {
    const model = buildVolleyballReportModel({
      header: {
        tournamentName: '2026 院系排球联赛',
        matchTypeLabel: '女子组 · 决赛',
        leftTeamName: '计算机学院',
        rightTeamName: '软件学院',
      },
      coinTossBlocks: [{ gameNo: 1, text: '猜边结果：软件学院发球，计算机学院选边' }],
      renderGames: [{ gameNo: 1, leftRotationGrid: [], rightRotationGrid: [], timeoutLines: [] }],
    })
    expect(model.games).toHaveLength(1)
    expect(model.games[0].notes).toEqual(['B发球'])
    expect(model.sets).toEqual([])
  })

  it('排球 v2：局分按 5 对一行、名单按 6 人一行打包', () => {
    const sets = Array.from({ length: 6 }, (_, index) => ({ gameNo: index + 1 }))
    expect(packSetPairs(sets).map((row) => row.length)).toEqual([5, 1])
    const members = Array.from({ length: 7 }, (_, index) => ({ number: String(index + 1), name: '队员' }))
    expect(packRosterRows(members).map((row) => row.length)).toEqual([6, 1])
  })
})
