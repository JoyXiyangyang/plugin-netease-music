'use strict'

const present = value => value !== undefined && value !== null && value !== ''
const fields = (data, names) => names.filter(key => present(data?.[key]))
const list = (items, names, total) => {
  if (!Array.isArray(items)) return {}
  return {
    count: items.length,
    ...(Number.isSafeInteger(total) && total >= items.length ? { total } : {}),
    fields: fields(items[0], names),
  }
}

// For less stable listening-statistics responses only describe field names.
// Never persist values, account identifiers, dynamic keys or track titles.
function structure(body) {
  const data = body.data ?? body.result
  if (Array.isArray(data)) return list(data, [])
  if (typeof data === 'number') return { fields: ['data:number'] }
  if (!data || typeof data !== 'object') return {}
  const names = Object.keys(data).filter(key => /^[a-zA-Z]{2,45}$/.test(key)
    && !/cookie|token|secret|password|phone|nickname|email|account/i.test(key) && present(data[key]))
  const array = names.find(key => Array.isArray(data[key]))
  return {
    fields: names.slice(0, 24),
    ...(array ? { count: data[array].length, listField: array } : {}),
  }
}

function ranking(rows) {
  const summary = list(rows, ['playCount', 'score'])
  if (rows?.length) {
    summary.fields.push(...fields(rows[0]?.song, ['id', 'name', 'ar', 'al']).map(k => 'song.' + k))
    summary.withPlayCount = rows.filter(item => Number.isFinite(item.playCount)).length
  }
  return summary
}

function probes(uid) {
  const page = { limit: 30, offset: 0 }
  return [
    ['个人资料', 'user_detail', { uid }, b => {
      if (String(b.profile?.userId) !== uid) throw new Error('account mismatch')
      return { fields: [...fields(b.profile, ['nickname', 'avatarUrl']), ...fields(b, ['level', 'listenSongs'])] }
    }],
    ['用户等级', 'user_level', {}, b => ({ fields: fields(b.data, ['level', 'nowPlayCount', 'nextPlayCount', 'nowLoginCount']) })],
    ['收藏与歌单统计', 'user_subcount', {}, b => ({
      fields: fields(b, ['artistCount', 'albumCount', 'createdPlaylistCount', 'subPlaylistCount', 'programCount']),
    })],
    ['创建及收藏歌单', 'user_playlist', { uid, ...page }, b => ({
      ...list(b.playlist, ['id', 'name', 'privacy', 'trackCount', 'userId']),
      more: b.more === true,
      publicCount: b.playlist?.filter(item => item.privacy === 0).length,
    })],
    ['一周听歌排行', 'user_record', { uid, type: 1 }, b => ranking(b.weekData)],
    ['历史听歌排行', 'user_record', { uid, type: 0 }, b => ranking(b.allData)],
    ['喜欢的音乐', 'likelist', { uid }, b => list(b.ids, [])],
    ['最近播放歌曲', 'record_recent_song', page, b => list(b.data?.list, ['playTime', 'resourceId', 'data'], b.data?.total)],
    ['最近播放歌单', 'record_recent_playlist', page, b => list(b.data?.list, ['playTime', 'resourceId', 'data'], b.data?.total)],
    ['收藏歌手', 'artist_sublist', page, b => list(b.data, ['id', 'name'], b.count)],
    ['收藏专辑', 'album_sublist', page, b => list(b.data, ['id', 'name'], b.count)],
    ['累计收听统计', 'listen_data_total', {}, structure],
    ['今日收听', 'listen_data_today_song', {}, structure],
    ['足迹周排行', 'listen_data_song_play_rank', { type: 'week' }, structure],
    ['收听周报', 'listen_data_report', { type: 'week' }, structure],
  ]
}

function summarize(probe, reply) {
  const [label, api, , project] = probe
  const code = reply?.body?.code
  const result = { label, api, code: Number.isInteger(code) ? code : null }
  if (reply?.status !== 200 || code !== 200) {
    if ([-2, 403].includes(code)) return { ...result, status: 'denied' }
    if ([301, 401].includes(code)) return { ...result, status: 'unauthorized' }
    return { ...result, status: 'failed' }
  }
  const summary = project(reply.body)
  const status = summary.count === 0 ? 'empty'
    : summary.count > 0 || summary.fields?.length ? 'available' : 'unknown'
  return { ...result, status, ...summary }
}

module.exports = { probes, summarize }
