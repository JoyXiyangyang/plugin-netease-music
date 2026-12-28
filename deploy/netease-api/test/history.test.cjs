'use strict'
const { test } = require('node:test')
const assert = require('node:assert/strict')
const { execute } = require('../bridge.cjs')
const { collect, monthRange } = require('../music.cjs')
const ok = data => ({ status: 200, body: { code: 200, data } })
const identity = async () => ok({ code: 200, account: { id: 11 } })
const input = { uid: '11', cookie: 'fake-credential', month: '2024-02' }
const read = (api, options) => collect(api, input.uid, input.cookie, Date.now() + 4000, 0, options)
const startTime = Date.parse('2024-02-01T00:00:00+08:00')
const endTime = Date.parse('2024-02-29T00:00:00+08:00')
const daily = i => ({ period: '2024-02-' + String(i).padStart(2,'0'), duration: i,
  podcastDuration: 3, audiobookDuration: 2, reachLimit: false, extra: 'private' })
const days = Array.from({ length: 29 }, (_, i) => daily(i + 1))
const report = (list = days, total = 435) => ok({ startTime, endTime,
  listenTimeBlock: { playDuration: total }, listenTimeDistributionBlock: { durationDetails: list } })
test('backfill authenticates before reading a specific month and emits only normalized fields', async () => {
  let calls = 0
  const api = { login_status: identity, listen_data_report: async args => {
    calls++
    assert.deepEqual(args, { cookie: input.cookie, type: 'month', endTime })
    return report()
  } }
  assert.deepEqual(await execute(api, '/backfill', { ...input, uid:'33' }), { phase: 'different' })
  await assert.rejects(execute(api, '/backfill', { ...input, month:'2024-13' }))
  assert.equal(calls,0)
  const result = await execute(api, '/backfill', input)
  assert.equal(calls,1)
  assert.deepEqual(result.errors, {})
  assert.equal(result.month.days.length,29)
  assert.deepEqual(result.month.days.at(-1), { date:'2024-02-29', music:29, podcast:3, audiobook:2, limited:false })
  assert.equal(result.recent, undefined)
  assert.doesNotMatch(JSON.stringify(result), /private|credential/)
})
test('reports reject invalid dates, duplicate keys, negative data, missing months and conflicting totals', async () => {
  for (const [response, expected] of [
    [report([daily(1),daily(1)]),'malformed'],[report([daily(30)]),'malformed'],
    [report([{...daily(1), duration:-1}]),'malformed'],[report([]),'missing'],
    [report(days,9),'conflict'],[ok({}),'missing'],[{status:429},'limited'],
  ]) {
    const batch=await read({ listen_data_report:async()=>response },{ backfill:input.month })
    assert.equal(batch.errors.month,expected)
    assert.equal(batch.month,undefined)
  }
  assert.throws(()=>monthRange('2099-01', Date.now()))
  const partial=await read({ listen_data_report:async()=>report([daily(1)]) },{ backfill: input.month })
  assert.equal(partial.month.days.length,1)
})
test('sync distinguishes replays and missing artist IDs, omits unsafe fields and retains good rows', async () => {
  const track = {resourceId:7, playTime:startTime, data:{id:7,name:'Song', ar:[{id:0,name:'A'},{id:4,name:'B',extra:'private'}]}}
  const list = [track,{...track,playTime:startTime+1},{...track,resourceId:8},{...track,playTime:7}]
  const result = await read({record_recent_song:async()=>ok({list})},{history:true,settle:true})
  assert.equal(result.recent.skipped,2)
  assert.deepEqual(result.recent.plays.map(t=>t.time),[startTime,startTime+1])
  assert.deepEqual(result.recent.plays[0].artists,[{id:null,name:'A'},{id:'4',name:'B'}])
  assert.doesNotMatch(JSON.stringify(result),/private|credential/)
  assert.equal(result.errors.previous,'malformed')
  const empty = await read({record_recent_song:async()=>ok({list:[]})},{history:true})
  assert.deepEqual(empty.recent,{plays:[],skipped:0})
})
test('current month uses the realtime source with UTC+8 boundaries', async () => {
  const month = new Date(Date.now()+28800000).toISOString().slice(0,7)
  const range=monthRange(month,Date.now())
  const result=await read({listen_data_realtime_report:async()=>ok({
    startTime:range.start,endTime:Date.now(),
    listenTimeDistributionBlock:{durationDetails:[{...daily(1),period:month+'-01',reachLimit:true}]}
  })},{backfill:month})
  assert.equal(result.month.live,true)
  assert.equal(result.month.days[0].limited,true)
})

test('clock skew must not insert a play from the next Beijing day', async t => {
  for (const boundary of ['2024-03-01', '2025-01-01']) {
    const midnight = Date.parse(boundary+'T00:00:00+08:00')
    const song = time => ({ resourceId: 7, playTime: time, data: { id: 7, name: 'Song' } })
    const next = song(midnight+10000)
    const lookup = list => read({record_recent_song:async()=>ok({list})},{history:true})
    const clock = t.mock.method(Date, 'now', () => midnight-20000)
    const before = await lookup([song(midnight-1),next])
    assert.deepEqual(before.recent.plays.map(t=>t.time),[midnight-1])
    assert.equal(before.recent.skipped,1)
    assert.deepEqual((await lookup([next])).recent,{plays:[],skipped:1})
    clock.mock.restore()
    assert.equal((await lookup([next])).recent.plays[0].time,midnight+10000)
  }
})
