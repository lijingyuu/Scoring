// Prepare synthetic OPC R3 accounts and the standard 8-player tournament through real local APIs.
const fs = require('node:fs')
const path = require('node:path')
const crypto = require('node:crypto')
const assert = require('node:assert/strict')

const root = path.resolve(__dirname, '../../../..')
const isolated = path.join(root, '.tools', 'opc-isolated')
const runtime = path.join(isolated, 'runtime')
const evidence = path.join(isolated, 'evidence')
const state = JSON.parse(fs.readFileSync(path.join(runtime, 'current.json'), 'utf8').replace(/^\uFEFF/, ''))
assert.equal(state.status, 'running')
assert.equal(state.root, root)
const base = `http://127.0.0.1:${state.ports.backend}`
const fixturePath = path.join(runtime, 'fixture.json')
const accountsPath = path.join(runtime, 'accounts.local.json')

async function api(apiPath, { method = 'GET', token, body } = {}) {
  const url = new URL(apiPath, base)
  assert.equal(url.hostname, '127.0.0.1')
  assert.equal(url.port, String(state.ports.backend))
  const response = await fetch(url, {
    method,
    redirect: 'manual',
    signal: AbortSignal.timeout(10000),
    headers: {
      'Content-Type': 'application/json',
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  const payload = await response.json()
  if (!response.ok || payload.code !== 0) {
    throw new Error(`${method} ${url.pathname} failed: HTTP ${response.status}, code ${payload.code}, ${payload.message}`)
  }
  return payload.data
}

function password() { return `Opc${crypto.randomBytes(18).toString('base64url')}9` }
function numericPassword() { return String(crypto.randomInt(10000000, 100000000)) }
function publicFixture(data) {
  fs.writeFileSync(fixturePath, JSON.stringify(data, null, 2))
  fs.writeFileSync(path.join(evidence, 'fixture-summary.json'), JSON.stringify({
    runId: data.runId,
    tournamentId: data.tournamentId,
    divisionId: data.divisionId,
    name: '华为 OPC 羽毛球公开赛',
    playerNames: data.playerNames,
    groups: [[0, 1, 2, 3], [4, 5, 6, 7]],
    rule: { bestOf: 1, gamesToWin: 1, pointsToWin: 5, enableDeuce: true, capPoint: 8 },
    thirdPlaceEnabled: false,
    preparationLevel: 'Real local HTTP API; no direct database writes',
  }, null, 2))
}

;(async () => {
  if (fs.existsSync(fixturePath) && fs.existsSync(accountsPath)) {
    const existing = JSON.parse(fs.readFileSync(fixturePath, 'utf8'))
    if (existing.runId === state.runId) {
      const detail = await api(`/api/v1/tournaments/${existing.tournamentId}`)
      assert.equal(detail.name, '华为 OPC 羽毛球公开赛')
      console.log(JSON.stringify({ reused: true, tournamentId: existing.tournamentId, divisionId: existing.divisionId }))
      return
    }
  }

  const accountSpecs = [
    ['creator', 'opc_r3_creator', 'OPC 主办方'],
    ['admin', 'opc_r3_admin', 'OPC 赛务管理员'],
    ['refereeA', 'opc_r3_ref_a', 'OPC 裁判甲'],
    ['refereeB', 'opc_r3_ref_b', 'OPC 裁判乙'],
    ['guest', 'opc_r3_guest', 'OPC 普通用户'],
  ]
  const localAccounts = { runId: state.runId, accounts: {}, tournamentPasswords: {} }
  const tokens = {}
  for (const [key, username, nickname] of accountSpecs) {
    const secret = password()
    const auth = await api('/api/v1/auth/register', { method: 'POST', body: { username, password: secret, nickname } })
    assert.equal(typeof auth.token, 'string')
    tokens[key] = auth.token
    const me = await api('/api/v1/users/me', { token: auth.token })
    assert.equal(me.nickname, nickname)
    assert.equal(me.profileCompleted, true, `${key} profile must be complete through normal registration`)
    localAccounts.accounts[key] = { username, password: secret, nickname }
  }

  const scorerPassword = numericPassword()
  const adminPassword = numericPassword()
  const playerNames = ['A01 林晨', 'A02 周远', 'A03 陈宇', 'A04 王宁', 'B01 李航', 'B02 张扬', 'B03 赵毅', 'B04 孙浩']
  const created = await api('/api/v1/tournaments', {
    method: 'POST', token: tokens.creator,
    body: {
      name: '华为 OPC 羽毛球公开赛',
      location: '本地隔离测试馆',
      sportType: 0,
      participantType: 0,
      playerCount: 1,
      tournamentType: 1,
      drawMode: 'manual-groups',
      knockoutSlots: 4,
      qualifiersPerGroup: 2,
      roundRobinRounds: 1,
      thirdPlaceEnabled: false,
      groups: [[0, 1, 2, 3], [4, 5, 6, 7]],
      players: playerNames.map(name => ({ name })),
      rule: { bestOf: 1, gamesToWin: 1, pointsToWin: 5, enableDeuce: true, capPoint: 8 },
      refereePassword: scorerPassword,
      adminRefereePassword: adminPassword,
    },
  })
  const tournamentId = created.tournamentId || created.id
  assert.equal(typeof tournamentId, 'string')
  localAccounts.tournamentPasswords[tournamentId] = { scorerPassword, adminPassword }
  for (const key of ['refereeA', 'refereeB']) {
    const grant = await api(`/api/v1/tournaments/${tournamentId}/referee-auth`, {
      method: 'POST', token: tokens[key], body: { password: scorerPassword },
    })
    assert.equal(grant.granted, true)
    assert.equal(grant.grantRole, 'SCORER')
  }
  const adminGrant = await api(`/api/v1/tournaments/${tournamentId}/referee-auth`, {
    method: 'POST', token: tokens.admin, body: { password: adminPassword },
  })
  assert.equal(adminGrant.granted, true)
  assert.equal(adminGrant.grantRole, 'ADMIN')

  const divisions = await api(`/api/v1/tournaments/${tournamentId}/divisions`, { token: tokens.creator })
  assert.equal(divisions.length, 1)
  const divisionId = divisions[0].divisionId || divisions[0].id
  const groups = await api(`/api/v1/tournaments/${tournamentId}/divisions/${divisionId}/groups`, { token: tokens.creator })
  const serialized = JSON.stringify(groups)
  for (const name of playerNames) assert.ok(serialized.includes(name), `Missing player ${name}`)
  const fixture = { runId: state.runId, tournamentId, divisionId, playerNames, groups }
  publicFixture(fixture)
  fs.writeFileSync(accountsPath, JSON.stringify(localAccounts, null, 2), { mode: 0o600 })
  console.log(JSON.stringify({ reused: false, tournamentId, divisionId, accounts: accountSpecs.map(item => item[1]), players: playerNames.length, groups: 2, accountsFile: accountsPath }))
})().catch(error => {
  console.error(error.message)
  process.exitCode = 1
})
