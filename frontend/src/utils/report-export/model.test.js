import { describe, expect, it } from 'vitest'
import {
  buildIndividualReportModel,
  buildRelayReportModel,
  buildTeamReportModel,
  buildVolleyballReportModel,
} from './model'
import { A4_HEIGHT, A4_WIDTH, CONTENT_HEIGHT, computeScale } from './layout'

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

  it('个人赛：日期只出现一次，逐局与签名完整', () => {
    const model = buildIndividualReportModel(individualInput())
    expect(model.subtitle).toBe('羽毛球个人赛比赛记录表')
    expect(model.result.scoreLeft).toBe('2')
    expect(model.result.winnerSide).toBe('left')
    expect(model.tables[0].rows).toHaveLength(2)
    expect(model.tables[0].rows[0]).toEqual(['第1局', '21', '18', '左方'])
    expect(model.signatures).toHaveLength(3)
    expect(JSON.stringify(model)).not.toContain('封存')

    const renderedText = JSON.stringify({
      info: model.info,
      tables: model.tables,
      signatures: model.signatures,
    })
    expect(renderedText.split('2026-11-28')).toHaveLength(2)
    expect(model.info.find((row) => row.label === '比赛赛制').value).toContain('3局2胜')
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
    expect(model.tables[0].rows).toHaveLength(2)
    expect(model.tables[0].rows[0][2]).toBe('7 张伟')
    expect(model.tables[0].rows[1][5]).toBe('右方')
    expect(model.info.find((row) => row.label === '团体赛制').value).toContain('苏迪曼杯式')
    expect(JSON.stringify(model)).not.toContain('封存')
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
    expect(model.tables[0].rows[0]).toEqual([
      '第一赛段', '10', '10 : 7', '+10 / +7', '7 张伟', '3 李四', '左方',
    ])
    expect(model.tables[0].rows).toHaveLength(2)
    expect(model.result.scoreLabel).toBe('最终累计比分')
    expect(JSON.stringify(model)).not.toContain('封存')
  })

  it('排球：去掉标题重复组别，保留名单/轮转/暂停/猜边/四签名', () => {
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
      },
      tournamentInfo: { location: '体育馆 1 号场' },
      roster: {
        leftRows: [[{ name: '张伟', jerseyNumber: '1', captain: true }]],
        rightRows: [[{ name: '李四', jerseyNumber: '7', captain: true }]],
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
          timeoutLines: ['计算机学院暂停 8:7'],
        },
      ],
      coinTossBlocks: [{ gameNo: 1, text: '猜边结果：计算机学院发球，软件学院选边' }],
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
    expect(model.title).toBe('2026 院系排球联赛')
    expect(model.info.find((row) => row.label === '比赛类型').value).toBe('女子组 · 半决赛')
    expect(model.tables).toHaveLength(3)
    expect(model.tables[0].rows).toHaveLength(2)
    expect(model.tables[1].rows[0][1]).toContain('张伟')
    const detail = model.tables[2].rows[0]
    expect(detail[1]).toContain('1 2 3')
    expect(detail[1]).toContain('8/12')
    expect(detail[3]).toContain('暂停 8:7')
    expect(detail[3]).toContain('猜边结果')
    expect(model.signatures).toHaveLength(4)
    expect(model.signatures[2].name).toBe('王强')
    expect(model.signatures[0].name).toBe('')
    expect(JSON.stringify(model)).not.toContain('封存')
  })
})
