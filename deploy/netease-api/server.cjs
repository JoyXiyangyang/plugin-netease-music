'use strict'

const ncm = require('NeteaseCloudMusicApi')
const http = require('node:http')
const { version } = require('NeteaseCloudMusicApi/package.json')

// Only forward scalar metadata parameters. The client never passes through headers,
// cookies, proxy settings, an arbitrary module name or an upstream URL.
const routes = new Map([
  ['/toplist', { call: ncm.toplist, params: [] }],
  ['/user/detail', { call: ncm.user_detail, params: ['uid'] }],
  ['/user/playlist', { call: ncm.user_playlist, params: ['uid', 'limit', 'offset'] }],
  ['/user/record', { call: ncm.user_record, params: ['uid', 'type'] }],
  ['/login/status', { call: ncm.login_status, params: [] }],
])

function parameters(search, allowed) {
  for (const key of search.keys()) {
    if (!allowed.includes(key) || search.getAll(key).length !== 1) return null
  }
  const args = Object.fromEntries(search)
  if (allowed.includes('uid') && (!/^[1-9]\d{0,15}$/.test(args.uid) || !Number.isSafeInteger(+args.uid))) return null
  if (allowed.includes('type') && !['0', '1'].includes(args.type)) return null
  if (allowed.includes('limit')) {
    args.limit ??= '30'
    args.offset ??= '0'
    if (!/^(?:[1-9]|[1-9]\d|100)$/.test(args.limit) || !/^(?:0|[1-9]\d{0,5})$/.test(args.offset)) return null
  }
  return args
}

function metadata(path, body, args) {
  switch (path) {
    case '/toplist':
      return { list: body.list.map(({ id, name, updateFrequency }) => ({ id, name, updateFrequency })) }
    case '/user/detail': {
      const { userId, nickname, avatarUrl } = body.profile
      if (String(userId) !== args.uid) throw new Error('Unexpected account')
      return {
        profile: { userId, nickname, avatarUrl },
        level: body.level,
        listenSongs: body.listenSongs,
        peopleCanSeeMyPlayRecord: body.peopleCanSeeMyPlayRecord,
      }
    }
    case '/user/playlist':
      return {
        more: body.more,
        playlist: body.playlist.filter(item => item.privacy === 0)
          .map(({ id, name, userId, coverImgUrl, trackCount }) => ({ id, name, userId, coverImgUrl, trackCount })),
      }
    case '/user/record': {
      const field = args.type === '1' ? 'weekData' : 'allData'
      return {
        [field]: body[field].map(({ song, playCount, score }) => ({
          song: { id: song.id, name: song.name, ar: song.ar?.map(({ id, name }) => ({ id, name })) },
          playCount, score,
        })),
      }
    }
    case '/login/status':
      return { data: { loggedIn: Boolean(body.data.account) } }
  }
}

const info = { service: 'NeteaseCloudMusicApi', version, mode: 'anonymous-read-only' }
const server = http.createServer(async (req, res) => {
  const send = (status, data) => {
    res.writeHead(status, {
      'content-type': 'application/json; charset=utf-8',
      'cache-control': 'no-store',
      'x-content-type-options': 'nosniff',
    })
    res.end(JSON.stringify(data))
  }
  if (req.method !== 'GET') return send(405, { code: 405 })
  if (!req.url.startsWith('/') || req.url.startsWith('//') || req.url.includes('\\')) {
    return send(400, { code: 400 })
  }
  const { pathname, searchParams } = new URL(req.url, 'http://localhost')
  if (pathname === '/healthz') return send(200, { status: 'ok', ...info })
  if (pathname === '/') return send(200, { ...info, endpoints: [...routes.keys()] })
  const route = routes.get(pathname)
  if (!route) return send(404, { code: 404 })
  const args = parameters(searchParams, route.params)
  if (!args) return send(400, { code: 400, msg: 'Invalid parameters' })

  let timer
  try {
    const deadline = new Promise(resolve => {
      timer = setTimeout(() => resolve(null), 12000)
    })
    const result = await Promise.race([route.call(args).catch(error => error), deadline])
    if (!result) return send(504, { code: 504, msg: 'Upstream timeout' })
    const body = result.body
    const code = body?.code ?? body?.data?.code
    if (code === -2 || code === 403) return send(403, { code, msg: '无权限访问' })
    if (code === 301 || code === 401) return send(401, { code, msg: '需要登录' })
    if (code === 404) return send(404, { code, msg: '未找到资源' })
    if (code === 429 || result.status === 429) return send(429, { code: 429, msg: '请求过于频繁' })
    if (code !== 200 || result.status !== 200) {
      return send(502, { code: 502, upstreamCode: Number.isInteger(code) ? code : undefined })
    }
    return send(200, { code, ...metadata(pathname, body, args) })
  } catch {
    return send(502, { code: 502, msg: 'Upstream response unavailable or invalid' })
  } finally {
    clearTimeout(timer)
  }
})

server.listen(3000, '0.0.0.0', () => console.log(info.service, info.version, info.mode))
