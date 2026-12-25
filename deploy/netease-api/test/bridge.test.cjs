'use strict'
const { test } = require('node:test')
const assert = require('node:assert/strict')
const { execute, createBridge } = require('../bridge.cjs')
const account = { code: 200, account: { id: 123 }, profile: { userId: 123, nickname: 'Fixture' } }

test('QR lifecycle does not return any credential until the identity is verified', async () => {
  for (const [code, phase] of [[800, 'expired'], [801, 'waiting'], [802, 'confirm']]) {
    const api = { login_qr_check: async () => ({ body: { code, cookie: 'secret' } }) }
    assert.deepEqual(await execute(api, '/poll', { key: 'fixture' }), { phase })
  }
  const api = {
    login_qr_check: async () => ({ body: { code: 803, cookie: 'secret' } }),
    login_status: async () => ({ body: { data: account } }),
  }
  assert.deepEqual(await execute(api, '/poll', { key: 'fixture' }), {
    phase: 'verified', uid: '123', nickname: 'Fixture', cookie: 'secret',
  })
  api.login_status = async () => ({ body: { data: { ...account, profile: { userId: 999 } } } })
  for (const path of ['/poll', '/check', '/sync']) {
    const result = await execute(api, path, { key: 'fixture', cookie: 'secret', uid: '123' })
    assert.deepEqual(result, { phase: 'different' })
  }
})

test('status check uses fallback and distinguishes expiry from outages', async () => {
  const fail = async () => { throw Error('offline') }
  const input = { cookie: 'fixture' }
  const api = { login_status: fail, user_account: async () => ({ body: account }) }
  assert.deepEqual(await execute(api, '/check', input), { phase: 'verified', uid: '123', nickname: 'Fixture' })
  api.user_account = async () => ({ body: { code: 200, account: null } })
  assert.deepEqual(await execute(api, '/check', input), { phase: 'invalid' })
  api.user_account = async () => { throw { body: { code: 401 } } }
  assert.deepEqual(await execute(api, '/check', input), { phase: 'invalid' })
  api.user_account = fail
  await assert.rejects(execute(api, '/check', input), /unavailable/)
})

test('private bridge rejects missing or wrong tokens, arbitrary URLs and hides failures', async t => {
  const server = createBridge({ login_qr_key: async () => { throw Error('sensitive') } }, 'a'.repeat(64))
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve))
  t.after(() => server.close())
  const url = 'http://127.0.0.1:' + server.address().port
  const post = (path, token) => fetch(url + path, {
    method: 'POST', body: '{}', headers: { authorization: 'Bearer ' + token, 'content-type': 'application/json' }
  })
  assert.equal((await fetch(url + '/check')).status, 403)
  assert.equal((await post('/issue', 'b'.repeat(64))).status, 403)
  assert.equal((await post('/unexpected', 'a'.repeat(64))).status, 400)
  const error = await post('/issue', 'a'.repeat(64))
  assert.equal(error.status, 502)
  assert.deepEqual(await error.json(), { phase: 'unavailable' })
})
