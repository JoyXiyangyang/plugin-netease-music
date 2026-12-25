'use strict'

const { test } = require('node:test')
const assert = require('node:assert/strict')
const { createSession } = require('../auth/session.cjs')
const { probes, summarize } = require('../auth/probes.cjs')

const ok = data => Promise.resolve({ status: 200, body: { code: 200, ...data } })
const fixture = (overrides = {}) => ({
  login_qr_key: () => ok({ data: { unikey: 'fake-key' } }),
  login_qr_create: () => ok({ data: {
    qrimg: 'data:image/png;base64,fake', qrurl: 'https://music.163.com/login?codekey=fake-key',
  } }),
  login_qr_check: () => ok({ code: 803, cookie: 'fake-session' }),
  login_status: () => ok({ data: { code: 200, account: { id: 12345 }, profile: { userId: 12345 } } }),
  user_detail: () => ok({ profile: { userId: 12345, nickname: 'private-name' }, level: 2, listenSongs: 0 }),
  ...overrides,
})

function session(ncm) {
  const updates = []
  const handle = createSession(ncm, result => updates.push(structuredClone(result)), {
    pause: async () => {}, timeout: 100,
  })
  handle('owner', 'start')
  return { handle, updates }
}

const tick = () => new Promise(resolve => setImmediate(resolve))

test('login, owner binding, summary privacy and mixed data outcomes', async () => {
  const codes = [801, 802, 803]
  const calls = []
  const { handle, updates } = session(fixture({
    login_qr_check: () => ok({ code: codes.shift(), cookie: 'fake-session' }),
    user_record: args => {
      calls.push(args)
      return args.type === 1
        ? ok({ weekData: [{ song: { name: 'private-song', id: 12345 }, playCount: 0 }] })
        : Promise.reject({ status: 400, body: { code: -2 } })
    },
    likelist: () => ok({ ids: [] }),
  }))
  await tick()
  assert.deepEqual(calls.map(v => [v.type, v.uid, v.cookie]), [[1, '12345', 'fake-session'], [0, '12345', 'fake-session']])
  assert.ok(updates.some(item => item.phase === 'confirm'))
  const result = handle('owner', 'state')
  assert.equal(result.phase, 'complete')
  assert.equal(result.verified, true)
  assert.equal(result.results.length, 15)
  assert.deepEqual(result.results.slice(4, 7).map(item => item.status), ['available', 'denied', 'empty'])
  assert.doesNotMatch(JSON.stringify([updates, result]), /private-|fake-|12345|base64/)
  assert.equal(handle('other', 'clear').phase, 'busy')
  assert.equal(handle('owner', 'clear').phase, 'idle')
})

test('an expired QR or missing credential cannot lead to data access', async () => {
  for (const code of [800, 803]) {
    const { handle } = session(fixture({ login_qr_check: () => ok({ code }) }))
    await tick()
    assert.equal(handle('owner', 'state').phase, code === 800 ? 'expired' : 'auth_error')
    assert.equal(handle('owner', 'state').verified, false)
  }
})

test('identity conflict stops before probing', async () => {
  const { handle } = session(fixture({
    login_status: () => ok({ data: { code: 200, account: { id: 1 }, profile: { userId: 2 } } }),
  }))
  await tick()
  assert.equal(handle('owner', 'state').phase, 'auth_error')
  assert.deepEqual(handle('owner', 'state').results, [])
})

test('a cancelled session cannot resume or overwrite a new login', async () => {
  let finish
  const { handle, updates } = session(fixture({
    login_qr_check: () => new Promise(resolve => { finish = resolve }),
  }))
  await tick()
  handle('owner', 'clear')
  finish(await ok({ code: 803, cookie: 'fake-session' }))
  await tick()
  assert.equal(updates.at(-1).phase, 'idle')
  assert.equal(handle('owner', 'state').phase, 'idle')
})

test('unexpected payload and access restrictions remain distinct from empty results', async () => {
  const job = probes('12345')[4]
  assert.equal(summarize(job, await ok({})).status, 'unknown')
  assert.equal(summarize(job, await ok({ weekData: [] })).status, 'empty')
  assert.equal(summarize(job, await ok({ code: 301 })).status, 'unauthorized')
  assert.equal(summarize(job, null).status, 'failed')
})
