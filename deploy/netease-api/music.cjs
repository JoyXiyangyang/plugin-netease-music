'use strict'

const { setTimeout: pause } = require('node:timers/promises')

class Problem extends Error {}
function requireValue(condition, reason = 'malformed') {
  if (!condition) throw new Problem(reason)
}

function id(value) {
  requireValue((typeof value === 'string' || Number.isSafeInteger(value)) && /^[1-9]\d{0,19}$/.test(value))
  return String(value)
}

function name(value) {
  requireValue(typeof value === 'string' && value.trim() && value.length <= 256)
  return value.trim()
}

function count(value) {
  if (value == null) return null
  requireValue(Number.isSafeInteger(value) && value >= 0)
  return value
}

function cover(value) {
  if (typeof value !== 'string' || value.length > 512) return null
  try {
    const url = new URL(value)
    if (!/^https?:$/.test(url.protocol) || !/^p\d+\.music\.126\.net$/.test(url.hostname)
      || url.username || url.password || url.port) return null
    return 'https://' + url.hostname + url.pathname
  } catch { return null }
}

function profile(body, uid) {
  const user = body.profile
  requireValue(id(user?.userId) === uid, 'different')
  return {
    nickname: name(user.nickname), avatar: cover(user.avatarUrl),
    level: count(body.level), listenSongs: count(body.listenSongs),
  }
}

function ranking(rows, withCredits) {
  requireValue(Array.isArray(rows) && rows.length <= 100)
  return rows.map((row, i) => {
    const song = row?.song
    const artists = song?.ar ?? song?.artists
    requireValue(Array.isArray(artists) && artists.length <= 50)
    return {
      rank: i + 1, id: id(song.id), title: name(song.name),
      artists: artists.map(a => name(a.name)).join(' / '),
      ...(withCredits ? { credits: artists.map(a => ({
        id: positiveId(a.id) ? String(a.id) : null, name: name(a.name),
      })) } : {}),
      playCount: count(row.playCount), cover: cover(song.al?.picUrl),
    }
  })
}

async function playlists(request, uid) {
  const unique = new Map()
  const limit = 50
  for (let offset = 0; offset < 1000; offset += limit) {
    const body = await request('user_playlist', { uid, limit, offset })
    requireValue(Array.isArray(body.playlist) && typeof body.more === 'boolean'
      && body.playlist.length <= limit && (!body.more || body.playlist.length > 0))
    for (const item of body.playlist) {
      const key = id(item?.id)
      if (item.privacy !== 0) {
        // A later occurrence must never reintroduce a private or unclassified playlist.
        unique.set(key, null)
      } else if (!unique.has(key)) {
        unique.set(key, {
          id: key, title: name(item.name), owned: id(item.userId) === uid,
          trackCount: count(item.trackCount), cover: cover(item.coverImgUrl),
        })
      }
    }
    if (!body.more) return [...unique.values()].filter(Boolean)
  }
  throw new Problem('limit')
}

const offset = 8 * 3600000
const day = 86400000
const date = ms => new Date(ms + offset).toISOString().slice(0, 10)
const positiveId = value => (typeof value === 'string' || Number.isSafeInteger(value)) && /^[1-9]\d{0,19}$/.test(value)

function recent(body, now) {
  const rows = body.data?.list
  requireValue(Array.isArray(rows))
  requireValue(rows.length <= 1000, 'limit')
  const plays = []
  let deferred = 0
  const today = date(now)
  for (const row of rows) {
    const song = row?.data
    const artists = song?.ar ?? song?.artists ?? []
    try {
      const track = id(row?.resourceId)
      requireValue(id(song?.id) === track && Array.isArray(artists) && artists.length <= 50)
      const time = row.playTime
      requireValue(Number.isSafeInteger(time) && time >= Date.UTC(2010, 0, 1) && time <= now + 60000)
      // A small clock skew is acceptable only within the same Beijing day.
      if (date(time) > today) {
        deferred++
        continue
      }
      plays.push({
        id: track, time, title: name(song.name),
        artists: artists.map(a => ({
          id: positiveId(a?.id) ? String(a.id) : null,
          name: a?.name?.trim() ? name(a.name) : null,
        })),
      })
    } catch {
      // An unavailable song must not invalidate the rest of the window.
    }
  }
  requireValue(!rows.length || plays.length || deferred)
  return { plays, skipped: rows.length - plays.length }
}

function monthRange(month, now) {
  const today = date(now)
  requireValue(typeof month === 'string' && /^(20\d\d)-(0[1-9]|1[0-2])$/.test(month)
    && month >= '2010-01' && month <= today.slice(0, 7))
  const start = Date.parse(month + '-01T00:00:00+08:00')
  const live = month === today.slice(0, 7)
  const end = live ? Date.parse(today + 'T00:00:00+08:00')
    : Date.UTC(Number(month.slice(0, 4)), Number(month.slice(5)), 0) - offset
  return { start, end, live }
}

async function report(request, month, now) {
  const { start, end, live } = monthRange(month, now)
  const { data } = live
    ? await request('listen_data_realtime_report', { type: 'month' })
    : await request('listen_data_report', { type: 'month', endTime: end })
  const rows = data?.listenTimeDistributionBlock?.durationDetails
  requireValue(Array.isArray(rows) && rows.length, 'missing')
  requireValue(data.startTime === start && Number.isSafeInteger(data.endTime)
    && date(data.endTime) === date(end) && rows.length <= 31)
  const seen = new Set()
  const days = rows.map(row => {
    const label = row?.period
    requireValue(typeof label === 'string' && label.startsWith(month + '-') && !seen.has(label))
    const time = Date.parse(label + 'T00:00:00+08:00')
    requireValue(time >= start && time <= end && date(time) === label)
    seen.add(label)
    requireValue(typeof row.reachLimit === 'boolean' && row.duration != null)
    return { date: label, music: count(row.duration), podcast: count(row.podcastDuration),
      audiobook: count(row.audiobookDuration), limited: row.reachLimit }
  })
  const total = data.listenTimeBlock?.playDuration
  if (total != null && days.length === (end - start) / day + 1 && !days.some(d => d.limited)) {
    requireValue(days.reduce((v, d) => v + d.music, 0) === total, 'conflict')
  }
  return { month, live, days }
}

async function footprints(request, now) {
  const { data } = await request('listen_data_year_report', {})
  const items = data?.yearItems
  requireValue(Array.isArray(items) && items.length > 0, 'missing')
  requireValue(items.length <= 100)
  const seen = new Set()
  return items.map(item => {
    const year = String(item?.year)
    requireValue(/^20[1-9][0-9]$/.test(year) && year <= date(now).slice(0, 4) && !seen.has(year))
    seen.add(year)
    const playNum = count(item.playNum)
    const playDuration = count(item.playDuration)
    requireValue(playNum != null || playDuration != null)
    return { year, playNum, playDuration }
  })
}

async function collect(api, uid, cookie, deadline, delay = 180, options = {}) {
  let lastFailure
  async function request(method, args) {
    if (lastFailure) throw new Problem(lastFailure)
    await pause(delay)
    const remaining = deadline - Date.now()
    requireValue(remaining > 0, 'timeout')
    let timer
    let response
    try {
      const timeout = new Promise((_, reject) => {
        timer = setTimeout(() => reject(new Problem('timeout')), Math.min(remaining, 8500))
      })
      response = await Promise.race([api[method]({ ...args, cookie }).catch(e => e), timeout])
    } finally {
      clearTimeout(timer)
    }
    const code = response?.body?.code ?? response?.status
    if (code === 429 || response?.status === 429) throw new Problem('limited')
    if (code === -2 || code === 403 || response?.status === 403) throw new Problem('denied')
    if (code === 301 || code === 401) throw new Problem('unauthorized')
    requireValue(code === 200 && response?.status === 200, 'unavailable')
    return response.body
  }

  const jobs = {
    profile: async () => profile(await request('user_detail', { uid }), uid),
    week: async () => ranking((await request('user_record', { uid, type: 1 })).weekData, options.credits),
    all: async () => ranking((await request('user_record', { uid, type: 0 })).allData, options.credits),
    playlists: () => playlists(request, uid),
    likes: async () => {
      const { ids } = await request('likelist', { uid })
      requireValue(Array.isArray(ids))
      requireValue(ids.length <= 10000, 'limit')
      return [...new Set(ids.map(id))]
    },
  }

  const now = Date.now()
  const current = date(now).slice(0, 7)
  if (options.footprints === true) {
    for (const key of Object.keys(jobs)) delete jobs[key]
    jobs.footprints = () => footprints(request, now)
  } else if (options.backfill) {
    // Dedicated monthly retry never re-fetches recent plays or the account snapshot.
    for (const key of Object.keys(jobs)) delete jobs[key]
    jobs.month = () => report(request, options.backfill, now)
  } else if (options.history === true) {
    jobs.recent = async () => recent(await request('record_recent_song', { limit: 500 }), Date.now())
    jobs.month = () => report(request, current, now)
    if (options.settle === true) {
      const previous = date(monthRange(current, now).start - day).slice(0, 7)
      jobs.previous = () => report(request, previous, now)
    }
  }
  const output = { phase: 'verified', uid, errors: {} }
  for (const [key, run] of Object.entries(jobs)) {
    try {
      const data = await run()
      const budget = { profile: 4096, week: 100000, all: 100000, playlists: 200000, likes: 160000,
        recent: 512000, month: 10000, previous: 10000, footprints: 12000 }
      requireValue(Buffer.byteLength(JSON.stringify(data)) <= budget[key], 'limit')
      output[key] = data
    } catch (error) {
      const reason = error instanceof Problem ? error.message : 'malformed'
      if (reason === 'different') return { phase: 'different' }
      // A single data endpoint may lack access even when login_status is valid.
      if (reason === 'limited') lastFailure = reason
      output.errors[key] = reason === 'unauthorized' ? 'denied' : reason
    }
  }
  return output
}

module.exports = { collect, monthRange }
