'use strict'

const { probes, summarize } = require('./probes.cjs')
const { setTimeout: delay } = require('node:timers/promises')

function createSession(ncm, publish, { pause = delay, timeout = 15000 } = {}) {
  let current = null

  async function request(name, args) {
    let timer
    try {
      const stop = new Promise(resolve => { timer = setTimeout(() => resolve(null), timeout) })
      return await Promise.race([ncm[name](args), stop])
    } catch (e) {
      return { status: e?.status, body: { code: e?.body?.code } }
    } finally {
      clearTimeout(timer)
    }
  }

  function update(s, phase) {
    if (current !== s) return false
    s.phase = phase
    if (phase !== 'waiting') s.image = null
    publish({ phase, verified: s.verified, results: s.results, total: s.total })
    return true
  }

  async function run(s) {
    const issue = await request('login_qr_key', {})
    const key = issue?.body?.data?.unikey
    if (current !== s) return
    if (!key) return update(s, 'qr_error')
    const qr = await request('login_qr_create', { key, qrimg: true })
    const data = qr?.body?.data
    if (!data?.qrurl?.startsWith('https://music.163.com/login?') ||
        !data.qrimg?.startsWith('data:image/png;base64,')) return update(s, 'qr_error')
    s.image = data.qrimg
    s.expires = Date.now() + 120000
    if (!update(s, 'waiting')) return
    let failures = 0
    while (current === s && Date.now() < s.expires) {
      await pause(2500)
      if (current !== s) return
      const response = await request('login_qr_check', { key, noCookie: true })
      if (current !== s) return
      const code = response?.body?.code
      if (code === 800) break
      if (code === 803) {
        if (!response.body.cookie) return update(s, 'auth_error')
        update(s, 'verifying')
        await verify(s, response.body.cookie)
        return
      }
      if (code === 802 || code === 801) {
        failures = 0
        if (code === 802) update(s, 'confirm')
      } else if (++failures >= 3) return update(s, 'qr_error')
    }
    update(s, 'expired')
  }

  async function verify(s, cookie) {
    let uid
    for (const name of ['login_status', 'user_account']) {
      if (current !== s) return
      const reply = await request(name, { cookie })
      const body = name === 'login_status' ? reply?.body?.data : reply?.body
      if (body?.code !== 200 || !body.account?.id) continue
      uid = String(body.account.id)
      if (!/^[1-9]\d*$/.test(uid) || (body.profile?.userId && String(body.profile.userId) !== uid)) {
        return update(s, 'auth_error')
      }
      break
    }
    if (!uid) return update(s, 'auth_error')
    const jobs = probes(uid)
    s.verified = true
    s.total = jobs.length
    if (!update(s, 'testing')) return
    for (const job of jobs) {
      if (current !== s) return
      const response = await request(job[1], { ...job[2], cookie })
      if (current !== s) return
      if (job[1] === 'user_detail' && response?.body?.profile?.userId &&
          String(response.body.profile.userId) !== uid) return update(s, 'auth_error')
      try {
        s.results.push(summarize(job, response))
      } catch {
        s.results.push({ label: job[0], api: job[1], status: 'unknown' })
      }
      update(s, 'testing')
      if (response?.body?.code === 429 || response?.status === 429) return update(s, 'limited')
      await pause(350)
    }
    update(s, 'complete')
    // No session credential is kept in the state or in the report.
  }

  function clear() {
    if (current) clearTimeout(current.timer)
    current = null
    publish({ phase: 'idle', results: [] })
  }
  function handle(owner, action) {
    if (current && current.owner !== owner) return { phase: 'busy' }
    if (action === 'clear') clear()
    if (action === 'start' && (!current || ['expired', 'qr_error', 'auth_error'].includes(current.phase))) {
      clear()
      const s = { owner, verified: false, results: [], total: 0 }
      current = s
      s.timer = setTimeout(clear, 15 * 60 * 1000)
      s.timer.unref()
      update(s, 'preparing')
      run(s).catch(() => update(s, 'auth_error'))
    }
    if (!current) return { phase: 'idle' }
    const { phase, image, expires, verified, results, total } = current
    return { phase, image, expires, verified, results, total }
  }
  return handle
}

module.exports = { createSession }
