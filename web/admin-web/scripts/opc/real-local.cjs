const fs = require('node:fs')
const path = require('node:path')
const assert = require('node:assert/strict')

const root = path.resolve(__dirname, '../../../..')
const isolated = path.join(root, '.tools', 'opc-isolated')
const runtime = path.join(isolated, 'runtime')
const evidence = path.join(isolated, 'evidence')
function readJson(file) { return JSON.parse(fs.readFileSync(file, 'utf8').replace(/^\uFEFF/, '')) }
const state = readJson(path.join(runtime, 'current.json'))
assert.equal(state.status, 'running')
assert.equal(state.root, root)
const base = `http://127.0.0.1:${state.ports.backend}`
const webBase = `http://127.0.0.1:${state.ports.web}`
const h5Base = `http://127.0.0.1:${state.ports.h5}`
const fixture = readJson(path.join(runtime, 'fixture.json'))
const accounts = readJson(path.join(runtime, 'accounts.local.json'))
assert.equal(fixture.runId, state.runId)
assert.equal(accounts.runId, state.runId)

async function raw(apiPath, { method = 'GET', token, body, headers = {} } = {}) {
  const url = new URL(apiPath, base)
  assert.equal(url.protocol, 'http:')
  assert.equal(url.hostname, '127.0.0.1')
  assert.equal(url.port, String(state.ports.backend))
  const response = await fetch(url, {
    method, redirect: 'manual', signal: AbortSignal.timeout(12000),
    headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}), ...headers },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  const text = await response.text()
  let payload
  try { payload = JSON.parse(text) } catch { payload = { parseError: true } }
  return { status: response.status, ok: response.ok, payload }
}
async function api(apiPath, options = {}) {
  const result = await raw(apiPath, options)
  if (!result.ok || result.payload?.code !== 0) {
    throw new Error(`${options.method || 'GET'} ${apiPath.split('?')[0]} failed: HTTP ${result.status}, code ${result.payload?.code}, ${result.payload?.message || ''}`)
  }
  return result.payload.data
}
async function login(key) {
  const account = accounts.accounts[key]
  const data = await api('/api/v1/auth/password-login', { method: 'POST', body: { username: account.username, password: account.password } })
  assert.equal(typeof data.token, 'string')
  return data.token
}
function writeJson(name, value) {
  fs.mkdirSync(evidence, { recursive: true })
  fs.writeFileSync(path.join(evidence, name), JSON.stringify(value, null, 2))
}
function redact(value) {
  if (Array.isArray(value)) return value.map(redact)
  if (value && typeof value === 'object') return Object.fromEntries(Object.entries(value).map(([key, item]) =>
    /token|password|authorization|cookie|secret/i.test(key) ? [key, '[redacted]'] : [key, redact(item)]))
  return value
}
async function waitUntil(check, { timeout = 15000, interval = 200, label = 'condition' } = {}) {
  const deadline = Date.now() + timeout
  let lastError
  while (Date.now() < deadline) {
    try { const value = await check(); if (value) return value } catch (error) { lastError = error }
    await new Promise(resolve => setTimeout(resolve, interval))
  }
  throw new Error(`Timed out waiting for ${label}${lastError ? `: ${lastError.message}` : ''}`)
}
module.exports = { root, isolated, runtime, evidence, state, fixture, accounts, base, webBase, h5Base, readJson, raw, api, login, writeJson, redact, waitUntil }
