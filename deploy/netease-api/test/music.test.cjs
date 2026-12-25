const { test } = require('node:test')
const assert = require('node:assert/strict')
const { execute } = require('../bridge.cjs')
const { collect } = require('../music.cjs')

const ok = body => ({ status: 200, body: { code: 200, ...body } })
const track = { song: { id: 9, name: 'Test', ar: [{ name: 'A' }], raw: 'private' } }
const input = { uid: '11', cookie: 'fake-credential' }
function sdk() {
  return {
    login_status: async () => ok({ data: { code: 200, account: { id: 11 } } }),
    user_detail: async () => ok({ profile: { userId: 11, nickname: 'Demo', phone: 'private' }, level: 2, listenSongs: 10 }),
    user_record: async ({ type }) => type === 1 ? ok({ weekData: [track] }) : ok({ allData: [] }),
    user_playlist: async () => ok({ playlist: [], more: false }),
    likelist: async () => ok({ ids: [9, 9, 10] }),
  }
}
const read = api => collect(api, '11', input.cookie, Date.now() + 3000, 0)
test('sync verifies login identity before requesting any data', async () => {
  const api = sdk()
  let count = 0
  api.user_detail = async () => { count++ }
  assert.deepEqual(await execute(api, '/sync', { ...input, uid: '33' }), { phase: 'different' })
  assert.equal(count, 0)
  api.user_detail = async () => ok({profile: {userId: 12}})
  assert.deepEqual(await read(api), { phase: 'different' })
})
test('separates periods, omits unknown play counts and keeps only selected metadata', async () => {
  const batch = await execute(sdk(), '/sync', input)
  assert.deepEqual(batch.errors, {})
  assert.equal(batch.week[0].playCount, null)
  assert.equal(batch.week[0].rank, 1)
  assert.deepEqual(batch.all, [])
  assert.deepEqual(batch.likes, ['9', '10'])
  assert(!JSON.stringify(batch).match(/private|credential/))
})
test('playlists use page offsets, remove duplicates, private and unclassified entries', async () => {
  const api = sdk()
  const offsets = []
  const playlist = {id: 1, privacy: 0, name: 'Test', userId: 11, trackCount: 2}
  api.user_playlist = async ({offset}) => {
    offsets.push(offset)
    return offset === 0
      ? ok({playlist:[playlist,{...playlist,id:2},{...playlist,id:3,privacy:undefined}],more:true})
      : ok({playlist:[playlist,{...playlist,id:2,privacy:10},{...playlist,id:4,userId:55}],more:false})
  }
  const batch = await read(api)
  assert.deepEqual(offsets, [0,50])
  assert.deepEqual(batch.playlists.map(p=>[p.id,p.owned]), [['1',true],['4',false]])
})
test('denials, malformed body, failed pagination and deadlines cannot produce false empty lists', async () => {
  const api = sdk()
  api.user_record = async ({type}) => type===1 ? {status:403,body:{code:-2}} : ok({})
  api.user_playlist = async ({ offset }) => offset ? {status:500} : ok({playlist:[{id:10,privacy:10}],more:true})
  const batch = await read(api)
  assert.deepEqual(batch.errors, {week:'denied',all:'malformed',playlists:'unavailable'})
  assert.equal(batch.playlists,undefined)
  assert.equal(batch.profile.level,2)
  const expired = await collect(api, '11', 'fixture', Date.now()-1, 0)
  assert.equal(expired.errors.week, 'timeout')
})
test('rate limiting prevents remaining calls', async () => {
  const api=sdk()
  api.user_detail = async()=>({status:429})
  let calls=0
  api.user_record = async()=>{calls++}
  const result=await read(api)
  assert.equal(result.errors.likes,'limited')
  assert.equal(calls,0)
})
test('structured chart credits are opt-in and never expose private artist attributes', async () => {
  const api = sdk()
  api.user_record = async () => ok({ weekData: [
    {song:{id:7,name:'Song',ar:[{id:8,name:'A / B',extra:'private'},{id:0,name:'C'}]},playCount:3},
  ], allData:[] })
  const old = await read(api)
  assert.equal(old.week[0].credits,undefined)
  const result = await collect(api,'11',input.cookie,Date.now()+3000,0,{credits:true})
  assert.deepEqual(result.week[0].credits,[{id:'8',name:'A / B'},{id:null,name:'C'}])
  assert.equal(result.week[0].artists,old.week[0].artists)
  assert.equal(result.week[0].playCount,3)
  assert.doesNotMatch(JSON.stringify(result),/extra|private|credential/)
})
