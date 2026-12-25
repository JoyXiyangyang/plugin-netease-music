import { mount, flushPromises } from '@vue/test-utils'
import { it, vi, expect, afterEach } from 'vitest'
import StatisticsPanel from '../views/StatisticsPanel.vue'
import { request, AccountError } from '../account'

vi.mock('../account', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../account')>()),
  request: vi.fn<typeof request>(),
}))
const mock = vi.mocked(request)
const props = { revision: 'v1', disabled: false }
const today = '2026-12-04'
const daily = {
  today,
  month: '2026-12',
  observedDays: 2,
  reportDays: 2,
  missingDays: 1,
  days: [
    {
      date: today,
      recordedPlays: 3,
      distinctSongs: 2,
      knownArtists: 2,
      incompleteCredits: 1,
      musicDurationRaw: 61,
      reportSource: 'listen_data_realtime_report',
      provisional: true,
    },
    { date: '2026-12-03', recordedPlays: 2, distinctSongs: 1, expired: true },
    {
      date: '2026-12-02',
      musicDurationRaw: 0,
      reportSource: 'listen_data_realtime_report',
      limited: true,
    },
    { date: '2026-12-01' },
  ],
}
const rank = {
  today,
  period: '30d',
  source: 'record_recent_song',
  page: 1,
  size: 10,
  total: 12,
  maximum: 5,
  observations: {
    from: '2026-11-05',
    through: today,
    days: 2,
    plays: 5,
    expiredDays: 1,
    incompleteCredits: 1,
  },
  rows: [{ rank: 1, id: '2', name: '歌手甲', plays: 5, observedDays: 2 }],
}
afterEach(() => mock.mockReset())
it('displays observed counts, unknowns, raw zero, expiry and report flags separately', async () => {
  mock.mockResolvedValueOnce(daily)
  const view = mount(StatisticsPanel, { props: { ...props, mode: 'daily' } })
  await flushPromises()
  expect(mock).toHaveBeenCalledWith('daily', 'GET', 'v1', undefined, { query: {} })
  const rows = view.findAll('tbody tr')
  expect(rows).toHaveLength(4)
  expect(rows[0]!.text()).toContain('待结算')
  expect(rows[0]!.text()).not.toContain('分钟')
  expect(rows[1]!.text()).toContain('明细已过期')
  expect(
    rows[2]!
      .findAll('td')
      .map((c) => c.text())
      .slice(0, 4),
  ).toEqual(['—', '—', '—', '0'])
  expect(rows[2]!.text()).toContain('受限')
  expect(rows[3]!.text()).toContain('缺失')
  await view.get('input[type=checkbox]').setValue(true)
  expect(view.findAll('tbody tr')).toHaveLength(2)
  mock.mockResolvedValueOnce({ ...daily, month: '2026-11' })
  await view.get('.months button').trigger('click')
  await flushPromises()
  expect(mock).toHaveBeenLastCalledWith('daily', 'GET', 'v1', undefined, {
    query: { month: '2026-11' },
  })
  expect(view.findAll('tbody tr')).toHaveLength(4)
  view.unmount()
})
it('keeps chart scope separate and resets pagination on a source change', async () => {
  mock.mockResolvedValueOnce(rank)
  const view = mount(StatisticsPanel, { props: { ...props, mode: 'artists' } })
  await flushPromises()
  expect(view.text()).toContain('歌手甲')
  expect(view.text()).toContain('2 天有记录')
  mock.mockResolvedValueOnce({ ...rank, page: 2 })
  await view.findAll('.pager button')[1]!.trigger('click')
  await flushPromises()
  expect(mock).toHaveBeenLastCalledWith('artists', 'GET', 'v1', undefined, {
    query: { period: '30d', page: '2' },
  })
  mock.mockResolvedValueOnce({
    ...rank,
    period: 'week',
    observations: undefined,
    chart: { tracks: 20, matched: 12, countedPlays: 50, viaHistory: 12 },
  })
  await view.get('select').setValue('week')
  await flushPromises()
  expect(mock).toHaveBeenLastCalledWith('artists', 'GET', 'v1', undefined, {
    query: { period: 'week', page: '1' },
  })
  expect(view.text()).toContain('12 / 20')
  expect(view.text()).toContain('其余 8 首未计入')
  expect(view.text()).toContain('纳入曲目的播放次数')
  expect(view.text()).toContain('一周歌曲榜聚合')
  expect(view.text()).not.toContain('2026-11-05')
  view.unmount()
})
it('discards a pending response after a binding change', async () => {
  let resolve!: (value: unknown) => void
  mock.mockImplementationOnce(
    () =>
      new Promise((r) => {
        resolve = r
      }),
  )
  const view = mount(StatisticsPanel, { props: { ...props, mode: 'artists' } })
  mock.mockRejectedValueOnce(new AccountError('changed'))
  await view.setProps({ revision: 'v2' })
  resolve(rank)
  await flushPromises()
  expect(view.text()).not.toContain('歌手甲')
  expect(view.get('[role=alert]').text()).toContain('账号已变更')
  expect(view.emitted('refresh')).toHaveLength(1)
  view.unmount()
})
