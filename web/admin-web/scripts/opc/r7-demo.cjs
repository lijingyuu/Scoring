// Synthetic fixtures only. Run in the copy started by r7-local.cjs.
const fs = require('node:fs')
const path = require('node:path')
const assert = require('node:assert/strict')
const { randomUUID, randomInt } = require('node:crypto')
const root = path.resolve(__dirname, '../../../..')
assert(root.endsWith(path.join('.tools', 'opc-r7', 'workspace')))
const out = path.resolve(root, '..')
const web = 'http://127.0.0.1:15770'
const h5 = 'http://127.0.0.1:15771'
const save = (name, data) => fs.writeFileSync(path.join(out, name + '.json'), JSON.stringify(data, null, 2))
const run = randomUUID().slice(0, 7)
const accounts = {}
async function api(url, account = 'owner', method = 'GET', body, lock, expected = 200) {
  const headers = { 'Content-Type': 'application/json' }
  if (account) headers.Authorization = 'Bearer ' + accounts[account].token
  if (lock) headers['X-Match-Lock-Token'] = lock
  const response = await fetch(web + '/api/v1' + url, {
    method, headers, redirect: 'error', body: JSON.stringify(body), signal: AbortSignal.timeout(10000),
  })
  const payload = await response.json()
  assert.equal(response.status, expected, method + ' ' + url + ' ' + payload.message)
  if (expected === 200) assert.equal(payload.code, 0, payload.message)
  return payload.data
}
const rule = { bestOf: 3, gamesToWin: 2, pointsToWin: 21, enableDeuce: true, capPoint: 30 }
async function create(key, names, extra) {
  const refereePassword = String(randomInt(10000000, 99999999))
  const adminRefereePassword = String(randomInt(10000000, 99999999))
  const spec = { name: '男子单打', playerCount: 1, players: names.map(name => ({ name })), rule, ...extra }
  const created = await api('/tournaments', 'owner', 'POST', {
    name: key === 'A' ? '华为 OPC 羽毛球公开赛' : '青庭羽毛球邀请赛', location: '模拟赛馆',
    sportType: 0, participantType: 0, divisions: [spec], refereePassword, adminRefereePassword,
  })
  const id = created.tournamentId || created.id
  const base = '/tournaments/' + id
  const [{ divisionId }] = await api(base + '/divisions')
  const division = base + '/divisions/' + divisionId
  for (const [account, password] of [['admin', adminRefereePassword], ['scorer', refereePassword]]) {
    await api(base + '/referee-auth', account, 'POST', { password })
  }
  const groups = (await api(division + '/groups')).groups
  const matches = groups.flatMap(g => g.matches)
  const first = matches.filter(m => m.roundNum === 1)
  assert.equal(new Set(first.flatMap(m => [m.leftPlayerId, m.rightPlayerId])).size, first.length * 2)
  const fixture = { id, base, divisionId, division, display: division + '/display', matches, groups, first,
    url: web + base + '/display?divisionId=' + divisionId, board: web + base + '?view=live&divisionId=' + divisionId }
  for (const [i,m] of first.entries()) {
    const courtNo = key === 'A' ? i + 1 : [1,2,3,5,6,null,null][i]
    if (courtNo) await court(fixture, m, courtNo)
  }
  return fixture
}
const court = (f, m, courtNo) => api(f.base + '/matches/' + m.id + '/court', 'owner', 'PUT', { courtNo })
async function seed() {
  const instance = JSON.parse(fs.readFileSync(path.join(out, 'runtime/r7.json')))
  assert.equal(instance.root, root)
  for (const base of [web, h5]) {
    assert.equal(await (await fetch(base + '/r7-instance', { redirect: 'error' })).text(), instance.marker)
  }
  for (const role of ['owner', 'admin', 'scorer', 'guest']) {
    const user = { username: 'r7_' + role + '_' + run, password: 'R7x' + randomUUID(), nickname: '测试' + role }
    const { token } = await api('/auth/register', null, 'POST', user)
    accounts[role] = { ...user, token }
  }
  const a = await create('A', ['林知远','周予安','沈舟','李沐阳','陈亦航','许星野','王辰','秦朗'], {
    tournamentType: 1, drawMode: 'manual-groups', groups: [[0,1,2,3],[4,5,6,7]], knockoutSlots: 4,
    qualifiersPerGroup: 2, roundRobinRounds: 1, thirdPlaceEnabled: process.argv.includes('--bronze'),
  })
  const b = await create('B', ['沈舟','李沐阳','周予安','Ethan Wu','许星野','陈修远','Lucas Morgan',
    '张嘉宁','林一帆','秦朗','王辰','杨帆 Kai','欧阳南宫云舒','Alexander Chen'], { tournamentType: 2, roundRobinRounds: 1 })
  assert.equal(a.matches.length, 12)
  assert.equal(b.first.length, 7)
  save('runtime/accounts.local', Object.fromEntries(Object.entries(accounts).map(([k, {username, password}]) => [k,{username,password}])))
  save('runtime/fixtures', { a, b })
  console.log('A', a.board, 'B', b.board)
  return { a, b }
}
async function claim(m) {
  const key = randomUUID()
  const base = '/matches/' + m.id
  const lock = await api(base + '/lock', 'scorer', 'POST', { lockToken: key })
  assert.equal(lock.success, true)
  return { base, key, seq: 0 }
}
async function score(session, leftScore, rightScore, leftGameWins = 0, rightGameWins = 0, serveSide = 'left', matchEnded = false) {
  const gameNo = leftGameWins + rightGameWins + (matchEnded ? 0 : 1)
  const runtime = { leftScore, rightScore, leftGameWins, rightGameWins, currentGameNo: gameNo, serveSide, matchEnded }
  const event = { eventSeq: ++session.seq, eventType: 'score_snapshot', gameNo, leftScore, rightScore, serveSide,
    payloadJson: JSON.stringify({ reason: 'score', scoringSide: serveSide, runtime }) }
  await api(session.base + '/events', 'scorer', 'PUT', { events: [event] }, session.key)
}
async function finish(session, left = true, final = false) {
  const winnerSide = left ? 'left' : 'right'
  const games = final ? [[21,18],[17,21],[21,16]] : [[21,14],[21,17]]
  const gameScores = games.map(([a,b],i) => ({
    gameNo: i+1, leftScore: left ? a : b, rightScore: left ? b : a, winnerSide: a > b ? winnerSide : 'right',
  }))
  const { leftScore, rightScore } = gameScores.at(-1)
  await api(session.base + '/finish', 'scorer', 'PUT', {
    leftScore, rightScore, winnerSide, leftGameWins: left ? 2 : 0, rightGameWins: left ? +final : 2, gameScores,
  }, session.key)
}
async function advance(a, checkpoint = async () => {}) {
  for (const g of a.groups) {
    const order = g.players.map(p => p.id)
    for (const m of g.matches) await finish(await claim(m), order.indexOf(m.leftPlayerId) < order.indexOf(m.rightPlayerId))
  }
  const table = await api(a.display)
  assert.equal(table.progress.finished, 12)
  assert.equal(table.standings.filter(s => s.qualified).length, 4)
  await checkpoint('groups')
  const preview = await api(a.division + '/knockout-preview?versioned=true', 'owner', 'POST')
  assert(preview.previewVersion)
  await api(a.division + '/generate-knockout', 'owner', 'POST', { previewVersion: preview.previewVersion })
  const bracket = async () => (await api(a.division + '/bracket')).matches
  const ko = await bracket()
  assert.equal(ko.length, process.argv.includes('--bronze') ? 4 : 3)
  const semis = ko.filter(m => m.roundNum === 1 && m.matchRole !== 1)
  assert.equal(semis.length, 2)
  const sessions = []
  for (const [i,m] of semis.entries()) {
    await court(a,m,i+1)
    const session = await claim(m)
    await score(session, i ? 14 : 19, i ? 16 : 15, 1, 1, i ? 'right' : 'left')
    sessions.push(session)
  }
  await checkpoint('semis')
  for (const s of sessions) await finish(s, true, true)
  const bronze = (await bracket()).find(m => m.matchRole === 1)
  if (bronze) await finish(await claim(bronze))
  const final = (await bracket()).find(m => m.roundNum === 2 && m.matchRole !== 1)
  await court(a, final, 1)
  const s = await claim(final)
  await score(s, 18, 16, 1, 1)
  await checkpoint('final')
  return s
}
const samples = [[18,16,1,0],[7,10,0,0,'right'],[22,21,1,1],[9,6],[14,17,0,1,'right'],[2,1],[5,3]]
async function parallel(b, count, checkpoint = async () => {}) {
  for (let i=0; i<count; i++) {
    await score(await claim(b.first[i]), ...samples[i])
    await checkpoint(i+1)
  }
}
module.exports = { api, seed, advance, claim, score, finish, parallel, accounts, web, h5, out, save }
if (require.main === module) (async () => {
  const { a, b } = await seed()
  if (process.argv.includes('--final')) await advance(a)
  const count = Number(process.argv.find(arg => arg.startsWith('--courts='))?.split('=')[1] || 0)
  assert(Number.isInteger(count) && count >= 0 && count <= 7)
  await parallel(b, count)
})().catch(e => { console.error(e.message); process.exitCode = 1 })
