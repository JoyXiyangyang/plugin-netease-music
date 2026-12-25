'use strict'

const http = require('node:http')
const https = require('node:https')
const { collect, monthRange } = require('./music.cjs')
const fs = require('node:fs')
const { timingSafeEqual } = require('node:crypto')

async function identify(api, cookie) {
  if (typeof cookie !== 'string' || !cookie || cookie.length > 16384 || /[\r\n]/.test(cookie)) {
    throw Error('Invalid credential')
  }
  let expired = false
  for (const method of ['login_status', 'user_account']) {
    const reply = await api[method]({ cookie }).catch(e => ({ body: { code: e?.body?.code } }))
    const data = reply?.body?.data ?? reply?.body
    if (data?.code === 301 || data?.code === 401 || (data?.code === 200 && data.account === null)) {
      expired = true
      continue
    }
    if (data?.code !== 200 || !data.account?.id) continue
    const uid = String(data.account.id)
    if (!/^[1-9]\d{0,19}$/.test(uid)) continue
    if (data.profile?.userId != null && String(data.profile.userId) !== uid) {
      return { phase: 'different' }
    }
    const nickname = typeof data.profile?.nickname === 'string' ? data.profile.nickname.slice(0, 80) : ''
    return { phase: 'verified', uid, nickname }
  }
  if (expired) return { phase: 'invalid' }
  throw Error('Account lookup unavailable')
}

async function execute(api, url, input) {
  if (url === '/issue') {
    const key = (await api.login_qr_key({}))?.body?.data?.unikey
    if (typeof key !== 'string' || !key || key.length > 512) throw Error('No key')
    const qr = (await api.login_qr_create({ key, qrimg: true }))?.body?.data
    if (!qr?.qrurl?.startsWith('https://music.163.com/login?') ||
        !qr.qrimg?.startsWith('data:image/png;base64,') || qr.qrimg.length > 48000) {
      throw Error('No QR')
    }
    return { phase: 'waiting', key, image: qr.qrimg }
  }
  if (url === '/check') return identify(api, input.cookie)
  if (url === '/sync' || url === '/backfill' || url === '/footprints') {
    if (url === '/backfill') monthRange(input.month, Date.now())
    const deadline = Date.now() + 40000
    const identity = await identify(api, input.cookie)
    if (identity.phase !== 'verified') return identity
    if (identity.uid !== input.uid) return { phase: 'different' }
    if (url === '/footprints') {
      const { footprints } = await collect(api, identity.uid, input.cookie, deadline, 180, { footprints: true })
      if (!footprints) return { phase: 'unavailable' }
      return { phase: 'verified', uid: identity.uid, footprints }
    }
    const options = url === '/backfill' ? { backfill: input.month } : { history: input.history, settle: input.settle, credits: input.credits === true }
    return collect(api, identity.uid, input.cookie, deadline, 180, options)
  }
  if (url !== '/poll' || typeof input.key !== 'string' || !input.key || input.key.length > 512) {
    throw Error('Invalid request')
  }
  const result = (await api.login_qr_check({ key: input.key, noCookie: true }))?.body
  switch (result?.code) {
    case 800: return { phase: 'expired' }
    case 801: return { phase: 'waiting' }
    case 802: return { phase: 'confirm' }
    case 803: {
      const account = await identify(api, result.cookie)
      if (account.phase !== 'verified') return account
      return { ...account, cookie: result.cookie }
    }
    default: throw Error('QR unavailable')
  }
}

function createBridge(api, token, tls) {
  if (!/^[a-f0-9]{64}$/.test(token)) throw Error('Missing bridge token')
  const expected = Buffer.from('Bearer ' + token)
  const handler = async (req, res) => {
    const send = (status, value) => {
      res.writeHead(status, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' })
      res.end(JSON.stringify(value))
    }
    if (req.method === 'GET' && req.url === '/healthz') return send(200, { ok: true })
    const supplied = Buffer.from(req.headers.authorization || '')
    if (supplied.length !== expected.length || !timingSafeEqual(supplied, expected)) return send(403, {})
    if (req.method !== 'POST' || !['/issue', '/poll', '/check', '/sync', '/backfill', '/footprints'].includes(req.url) ||
        !req.headers['content-type']?.startsWith('application/json')) return send(400, {})
    let timer
    try {
      let body = ''
      req.setEncoding('utf8')
      for await (const chunk of req) {
        body += chunk
        if (body.length > 32768) return send(413, {})
      }
      const deadline = new Promise((_, reject) => { timer = setTimeout(reject, req.url === '/sync' ? 44000 : 16000) })
      send(200, await Promise.race([execute(api, req.url, JSON.parse(body)), deadline]))
    } catch {
      send(502, { phase: 'unavailable' })
    } finally {
      clearTimeout(timer)
    }
  }
  const server = tls ? https.createServer(tls, handler) : http.createServer(handler)
  server.requestTimeout = 20000
  return server
}

function listen(api) {
  const token = fs.readFileSync('/run/secrets/netease_token', 'utf8').trim()
  const key = fs.readFileSync('/run/secrets/netease_tls_key')
  const cert = fs.readFileSync('/run/secrets/netease_cert')
  createBridge(api, token, { key, cert, minVersion: 'TLSv1.2' }).listen(13002, '0.0.0.0')
}

if (require.main === module) listen(require('NeteaseCloudMusicApi'))

module.exports = { execute, createBridge, listen }
