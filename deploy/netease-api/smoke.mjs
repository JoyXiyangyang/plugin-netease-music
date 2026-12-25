import assert from 'node:assert/strict'

const port = process.env.NCM_PORT || '13000'
assert.match(port, /^\d{1,5}$/)
const base = `http://127.0.0.1:${port}`
// Public example used by the upstream project's own documentation.
const uid = '32953014'
const checks = []

async function check(path, status, validate, method = 'GET') {
  const start = Date.now()
  const record = { method, path }
  checks.push(record)
  try {
    const response = await fetch(base + path, {
      method, redirect: 'error', signal: AbortSignal.timeout(16000),
    })
    record.http = response.status
    const data = await response.json()
    record.code = data.code
    assert.ok([status].flat().includes(response.status), `unexpected HTTP ${response.status}`)
    assert.equal(response.headers.has('set-cookie'), false)
    assert.doesNotMatch(JSON.stringify(data), /"(cookie|bindings|email|phone|token|password)":/i)
    if (validate) Object.assign(record, validate(data, response.status))
    record.passed = true
  } catch (error) {
    record.passed = false
    record.error = error.message.split('\n')[0].slice(0, 120)
    process.exitCode = 1
  }
  record.ms = Date.now() - start
}

await check('/healthz', 200, data => {
  assert.equal(data.status, 'ok')
  assert.equal(data.service, 'NeteaseCloudMusicApi')
  assert.equal(data.version, '4.34.1')
  return { version: data.version, mode: data.mode }
})
await check('/toplist', 200, data => {
  assert.ok(data.list.length > 0 && data.list.every(item => item.id && item.name))
  return { charts: data.list.length }
})
await check('/login/status', 200, data => {
  assert.equal(data.data.loggedIn, false)
  return { loggedIn: data.data.loggedIn }
})
await check('/user/detail?uid=' + uid, 200, data => {
  assert.equal(String(data.profile.userId), uid)
  assert.ok(data.profile.nickname && data.profile.avatarUrl)
  assert.ok(Number.isInteger(data.level) && Number.isInteger(data.listenSongs))
  return { uidMatched: true, hasStats: true, recordsVisible: data.peopleCanSeeMyPlayRecord }
})
const firstPage = new Set()
let hasMore = false
await check('/user/playlist?uid=' + uid + '&limit=5', 200, data => {
  assert.ok(data.playlist.length > 0)
  assert.ok(data.playlist.every(item => item.id && item.name && Number.isInteger(item.trackCount)))
  for (const item of data.playlist) firstPage.add(item.id)
  hasMore = data.more
  return { publicPlaylistsReturned: data.playlist.length, more: data.more }
})
if (hasMore) {
  await check('/user/playlist?uid=' + uid + '&limit=5&offset=5', 200, data => {
    assert.ok(Array.isArray(data.playlist))
    const overlappingIds = data.playlist.filter(item => firstPage.has(item.id)).length
    return { publicPlaylistsReturned: data.playlist.length, overlappingIds, more: data.more }
  })
}
for (const type of ['1', '0']) {
  const field = type === '1' ? 'weekData' : 'allData'
  await check(`/user/record?uid=${uid}&type=${type}`, [200, 401, 403], (data, status) => {
    if (status !== 200) {
      assert.ok([-2, 301, 401, 403].includes(data.code))
      assert.ok(!(field in data))
      return { outcome: 'access-denied', rankingDataVerified: false }
    }
    assert.ok(Array.isArray(data[field]))
    assert.ok(data[field].every(item => item.song.id && item.song.name))
    return { entries: data[field].length, rankingDataVerified: data[field].length > 0 }
  })
}
await check('/user/detail', 400)
await check('/user/detail?uid=invalid', 400)
await check('/user/record?uid=1&type=2', 400)
await check('/user/playlist?uid=1&limit=101', 400)
await check('/user/playlist?uid=1&uid=2', 400)
await check('/unavailable', 404)
await check('/user/detail?uid=1', 405, null, 'POST')

console.log(JSON.stringify({
  testedAt: new Date().toISOString(),
  base,
  passed: checks.filter(item => item.passed).length,
  total: checks.length,
  checks,
}, null, 2))
