import { mount, flushPromises } from '@vue/test-utils'
import { it, expect, afterEach, vi } from 'vitest'
import AnnualPanel from '../views/AnnualPanel.vue'
import { request, AccountError } from '../account'
import { amount, hourRange, ranges, type Annual } from '../annual'
vi.mock('../account', async (original) => ({
  ...(await original<typeof import('../account')>()),
  request: vi.fn<typeof request>(),
}))
const mock = vi.mocked(request)
const example: Annual = {
  year: '2024',
  from: '2024-01-01',
  through: '2024-01-04',
  today: '2024-01-04',
  availableYears: ['2024', '2023'],
  footprintsAt: 0,
  musicRaw: '0',
  plays: 2,
  distinctSongs: 1,
  knownArtists: 1,
  incompleteCredits: 1,
  coverage: {
    days: 4,
    reported: 1,
    positive: 0,
    provisional: 1,
    limited: 1,
    recorded: 2,
    expired: 1,
    both: 1,
    missing: 1,
    active: 2,
  },
  months: [
    {
      month: '2024-01',
      days: 4,
      reported: [1],
      recorded: [1, 3],
      limited: [4],
      provisional: 1,
      positive: 0,
      active: 2,
      musicRaw: '0',
      plays: 2,
      reportIssue: false,
    },
  ],
  hours: Array.from({ length: 24 }, (_, i) => (i === 1 || i === 23 ? 1 : 0)),
  songs: [{ rank: 1, title: 'Example song', artists: ['A'], plays: 2 }],
  artists: [{ rank: 1, id: '4', name: 'A', plays: 2, observedDays: 2 }],
  recentIssue: false,
}
const brief: Annual = {
  ...example,
  year: '2023',
  from: '2023-01-01',
  through: '2023-12-31',
  months: [],
  musicRaw: null,
  plays: null,
  distinctSongs: null,
  knownArtists: null,
  songs: [],
  artists: [],
  hours: [],
  coverage: {
    days: 365,
    reported: 0,
    positive: 0,
    provisional: 0,
    limited: 0,
    recorded: 0,
    expired: 0,
    both: 0,
    missing: 365,
    active: null,
  },
  footprint: { year: '2023', playNum: 0, playDuration: 8641 },
  footprintsAt: 1000,
}
const create = () => mount(AnnualPanel, { props: { revision: 'r', disabled: false } })
afterEach(() => mock.mockReset())
it('keeps gaps, zero, midnight boundaries and large values distinct', () => {
  expect(amount(null)).toBe('—')
  expect(amount(0)).toBe('0')
  expect(amount('9007199254740993')).toBe('9,007,199,254,740,993')
  expect(ranges([1, 2, 4, 7, 8, 9])).toBe('1–2、4、7–9 日')
  expect(hourRange(23)).toBe('23:00–24:00')
})
it('shows observed hours, ties and local coverage without contacting the provider', async () => {
  mock.mockResolvedValueOnce(example)
  const view = create()
  await flushPromises()
  expect(view.get('.cover h4').text()).toContain('2')
  expect(view.findAll('.monthly .zero')).toHaveLength(1)
  expect(view.get('.inspect').text()).toContain('1、3 日')
  expect(view.get('.inspect').text()).toContain('受限')
  expect(view.get('.source').text()).toContain('已过期')
  expect(view.get('.songs').text()).toContain('Example song')
  expect(view.text()).toContain('01:00–02:00、23:00–24:00')
  await view.findAll('.hours button')[3]!.trigger('click')
  expect(view.text()).toContain('03:00–04:00')
  expect(mock).toHaveBeenCalledTimes(1)
  expect(mock).toHaveBeenCalledWith('annual', 'GET', 'r', undefined, { query: {} })
  view.unmount()
})
it('shows a sample, not an arbitrary favorite, when every song is tied', async () => {
  mock.mockResolvedValueOnce({
    ...example,
    distinctSongs: 12,
    plays: 12,
    songs: [{ ...example.songs[0]!, plays: 1 }],
  })
  const view = create()
  await flushPromises()
  expect(view.get('.tie-note').text()).toContain('12 首歌各有 1 条记录')
  expect(view.get('.rankings h4').text()).toBe('已记录歌曲')
  expect(view.get('.songs li span').text()).toBe('')
  view.unmount()
})

it('renders only annual counters after changing to a year without daily data', async () => {
  mock.mockResolvedValueOnce(example).mockResolvedValueOnce(brief)
  const view = create()
  await flushPromises()
  await view.get('select').setValue('2023')
  await flushPromises()
  expect(mock).toHaveBeenLastCalledWith('annual', 'GET', 'r', undefined, {
    query: { year: '2023' },
  })
  expect(view.text()).not.toContain('Example song')
  expect(view.get('.cover').text()).toContain('年度足迹简报')
  expect(view.get('.counters').text()).toContain('8,641')
  expect(view.find('.metrics').exists()).toBe(false)
  expect(view.find('.hours').exists()).toBe(false)
  view.unmount()
})
it('shows report-only years, no phantom charts, and distinguishes missing months', async () => {
  mock.mockResolvedValueOnce({
    ...example,
    coverage: { ...example.coverage, recorded: 0, active: 0, both: 0, expired: 0, missing: 2 },
    months: example.months.map((m) => ({ ...m, plays: null, recorded: [], active: 0 })),
    distinctSongs: null,
    knownArtists: null,
    plays: null,
    hours: [],
    songs: [],
    artists: [],
  })
  const view = create()
  await flushPromises()
  expect(view.text()).toContain('无法还原')
  expect(view.find('.hours').exists()).toBe(false)
  await view.findAll('.section .actions button')[1]!.trigger('click')
  expect(view.get('.inspect strong').text()).toContain('缺失')
  view.unmount()
})
it('refreshes footprints explicitly, retains a good local report on failure and clears it on lost access', async () => {
  mock
    .mockResolvedValueOnce(brief)
    .mockRejectedValueOnce(new AccountError('partial'))
    .mockResolvedValueOnce({})
    .mockResolvedValueOnce(brief)
    .mockRejectedValueOnce(new AccountError('changed'))
  const view = create()
  await flushPromises()
  const sync = async () => {
    await view.get('.footprints button').trigger('click')
    await flushPromises()
  }
  await sync()
  expect(mock).toHaveBeenLastCalledWith('footprints', 'POST', 'r')
  expect(view.get('[role=alert]').text()).toContain('保留原足迹')
  expect(view.get('.counters').text()).toContain('8,641')
  await sync()
  expect(view.text()).toContain('已更新')
  expect(mock).toHaveBeenLastCalledWith('annual', 'GET', 'r', undefined, {
    query: { year: '2023' },
  })
  await sync()
  expect(view.text()).not.toContain('8,641')
  expect(view.emitted('working')).toEqual([[true], [false], [true], [false], [true], [false]])
  view.unmount()
})
