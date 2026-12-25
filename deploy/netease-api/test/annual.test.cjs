'use strict'
const { test } = require('node:test')
const assert = require('node:assert/strict')
const { execute } = require('../bridge.cjs')
const { collect } = require('../music.cjs')

const ok = data => ({ status: 200, body: { code: 200, data } })
const input = { cookie: 'test-only-credential', uid: '16' }

test('annual request verifies identity, isolates scope, whitelists raw counters', async () => {
  let calls = 0
  const api = {
    login_status: async () => ok({ code: 200, account: { id: 16 } }),
    listen_data_year_report: async args => {
      assert.deepEqual(args, { cookie: input.cookie })
      calls++
      return ok({ yearItems: [
        { year: 2023, playNum: 0, playDuration: 2, private: true },
        { year: '2024', playDuration: 0 },
      ] })
    },
  }
  assert.deepEqual(await execute(api, '/footprints', { ...input, uid: '26' }), { phase: 'different' })
  assert.equal(calls, 0)
  const result = await execute(api, '/footprints', { ...input, history: true, month: '2019-09' })
  assert.equal(calls, 1)
  assert.deepEqual(result, { phase: 'verified', uid: '16', footprints: [
    { year: '2023', playNum: 0, playDuration: 2 },
    { year: '2024', playNum: null, playDuration: 0 },
  ] })
  api.listen_data_year_report = async () => ({ status: 429 })
  assert.deepEqual(await execute(api, '/footprints', input), { phase: 'unavailable' })
})

test('rejects malformed and duplicate years without returning a partial replacement', async () => {
  const item = { year: 2023, playNum: 7 }
  for (const yearItems of [undefined, [], [item, item], [{year: 2022}], [null],
    [{...item,year:'2020-01'}], [{...item,year:2099}], [item,{ year: 2021, playNum: -1 }],
    [{ ...item, playDuration: Number.MAX_SAFE_INTEGER + 1 }]]) {
    const result = await collect({ listen_data_year_report: async () => ok({yearItems}) },
      input.uid, input.cookie, Date.now() + 4000, 0, {footprints: true})
    assert(result.errors.footprints)
    assert.equal(result.footprints, undefined)
  }
})
