import { mount, flushPromises } from '@vue/test-utils'
import { it, expect, afterEach, vi, beforeEach } from 'vitest'
import InsightsPanel from '../views/InsightsPanel.vue'
import {
  type Day,
  type Series,
  shift,
  span,
  point,
  level,
  streak,
  lines,
  paired,
  summarize,
  firstWeekday,
} from '../insights'
import { request } from '../account'
vi.mock('../account', async (original) => ({
  ...(await original<typeof import('../account')>()),
  request: vi.fn<typeof request>(),
}))
const mock = vi.mocked(request)
const today = '2024-03-04'
const rows: Day[] = [0, 1, 2, 3].map((i) => ({
  date: shift('2024-03-01', i),
  musicDurationRaw: [0, 17, null, 8][i],
  recordedPlays: i === 3 || i === 1 ? 1 : null,
  distinctSongs: i === 3 || i === 1 ? 1 : null,
  knownArtists: i === 3 ? 2 : null,
  expired: i === 1,
  provisional: i === 3,
  limited: false,
  reportSource: i !== 2 ? 'listen_data_realtime_report' : null,
}))
const calendar: Series = {
  granularity: 'month',
  version: 26,
  today,
  current: { from: '2024-03-01', through: today, days: rows },
}
const trends: Series = {
  ...calendar,
  granularity: 'range',
  comparison: {
    from: '2024-02-26',
    through: '2024-02-29',
    days: rows.map((d, i) => ({
      ...d,
      date: shift('2024-02-26', i),
      musicDurationRaw: 0,
      knownArtists: null,
    })),
  },
}
const props = { revision: 'v', disabled: false }
// jsdom exposes HTMLDialogElement without the native top-layer methods.
const dialog = HTMLDialogElement.prototype
const previous = Object.getOwnPropertyDescriptors(dialog)
beforeEach(() => {
  Object.defineProperties(dialog, {
    showModal: {
      configurable: true,
      value(this: HTMLDialogElement) {
        this.open = true
      },
    },
    close: {
      configurable: true,
      value(this: HTMLDialogElement) {
        this.open = false
      },
    },
  })
})
afterEach(() => {
  for (const key of ['showModal', 'close'] as const) {
    const original = previous[key]
    if (original) Object.defineProperty(dialog, key, original)
    else Reflect.deleteProperty(dialog, key)
  }
  vi.restoreAllMocks()
  mock.mockReset()
})
it('UTC day labels include leap day and cross years with Monday first', () => {
  expect(shift('2024-03-01', -1)).toBe('2024-02-29')
  expect(shift('2024-12-31', 1)).toBe('2025-01-01')
  expect(span('2024-01-01', '2024-12-31')).toBe(366)
  expect(firstWeekday('2024-01-01')).toBe(0)
  expect(firstWeekday('2024-12-01')).toBe(6)
})
it('does not connect gaps or exclude real zeros and still draws isolated points', () => {
  const data = rows.map((d) => point(d, 'musicDurationRaw'))
  const path = lines(data, 20, 300, 100)
  expect(path.paths).toEqual(['0,100 100,15'])
  expect(path.dots.map((p) => p.i)).toEqual([0, 1, 3])
  expect(data.map((p) => level(p, 17))).toEqual(['zero', 'heat4', 'gap', 'heat3'])
  expect(summarize(data)).toMatchObject({
    positive: 2,
    known: 3,
    missing: 1,
    mean: 25 / 3,
    provisional: 1,
  })
  expect(streak(data)).toBe(1)
  expect(lines([data[1]!], 20, 300, 100).dots[0]!.x).toBe(150)
})
it('compares only matched days and excludes capped reports only from the report metric', () => {
  const a = rows.map((d) => point(d, 'musicDurationRaw'))
  const b = [0, 10, 45, 20].map((n, i) =>
    point({ ...rows[i]!, musicDurationRaw: n, limited: i === 3 }, 'musicDurationRaw'),
  )
  expect(paired(a, b)).toEqual({ n: 2, mean: 8.5, previous: 5, difference: 3.5, percent: 70 })
  expect(paired(a, [])).toMatchObject({ n: 0, difference: null, percent: null })
  expect(point({ ...rows[3]!, limited: true }, 'distinctSongs').usable).toBe(true)
  expect(level(b[3]!, 45)).toEqual('limited')
})
it('selects metrics without fetching, fetches only retained detail and never shows an old request', async () => {
  mock.mockResolvedValueOnce(calendar)
  const view = mount(InsightsPanel, { props: { ...props, mode: 'calendar' } })
  await flushPromises()
  expect(view.findAll('.tile')).toHaveLength(4)
  await view.get('select').setValue('recordedPlays')
  expect(view.findAll('.gap.tile')).toHaveLength(2)
  await view.get('[data-date="2024-03-02"]').trigger('click')
  expect(view.get('dialog').text()).toContain('明细已过期')
  await view.get('dialog button').trigger('click')
  await view.get('[data-date="2024-03-01"]').trigger('click')
  expect(view.get('dialog').text()).toContain('仅有报表')
  await view.get('dialog button').trigger('click')
  expect(mock).toHaveBeenCalledTimes(1)
  let done!: (v: unknown) => void
  mock.mockImplementationOnce(
    () =>
      new Promise((r) => {
        done = r
      }),
  )
  await view.get('[data-date="2024-03-04"]').trigger('click')
  expect(mock).toHaveBeenLastCalledWith('day-tracks', 'GET', 'v', undefined, {
    query: { date: today, page: '1', version: '26' },
  })
  await view.get('dialog button').trigger('click')
  await view.get('[data-date="2024-03-03"]').trigger('click')
  done({ version: 26, date: today, rows: [{ title: 'old', time: 1, artists: [] }] })
  await flushPromises()
  expect(view.text()).not.toContain('old')
  expect(view.text()).toContain('当日数据缺失')
  view.unmount()
})
it('loads a year and navigates into its month', async () => {
  mock
    .mockResolvedValueOnce(calendar)
    .mockResolvedValueOnce({
      ...calendar,
      granularity: 'year',
      current: { ...calendar.current, from: '2024-01-01' },
    })
    .mockResolvedValueOnce(calendar)
  const view = mount(InsightsPanel, { props: { ...props, mode: 'calendar' } })
  await flushPromises()
  await view.findAll('.toolbar button')[1]!.trigger('click')
  await flushPromises()
  expect(mock).toHaveBeenLastCalledWith('calendar', 'GET', 'v', undefined, {
    query: { period: '2024' },
  })
  await view.get('.jump').trigger('click')
  await flushPromises()
  expect(mock).toHaveBeenLastCalledWith('calendar', 'GET', 'v', undefined, {
    query: { period: '2024-03' },
  })
  view.unmount()
})
it('keeps the year on dates that would otherwise be ambiguous', async () => {
  const days = Array.from({ length: 7 }, (_, i) => ({
    ...rows[0]!,
    date: shift('2023-12-29', i),
    musicDurationRaw: i,
  }))
  mock.mockResolvedValueOnce({
    ...trends,
    current: { from: '2023-12-29', through: '2024-01-04', days },
    comparison: null,
  })
  const view = mount(InsightsPanel, { props: { ...props, mode: 'trends' } })
  await flushPromises()
  const ticks = view.findAll('.dates span')
  expect(ticks[0]!.text()).toBe('2023-12-29')
  expect(ticks[ticks.length - 1]!.text()).toBe('2024-01-04')
  expect(view.get('.numbers').text()).toContain('2024-01-04')
  view.unmount()
})
it('shows no false growth when the prior mean is zero and no lines through missing days', async () => {
  mock.mockResolvedValueOnce(trends)
  const view = mount(InsightsPanel, { props: { ...props, mode: 'trends' } })
  await flushPromises()
  expect(view.text()).toContain('对照均值为零')
  expect(view.get('.numbers').text()).toContain('配对日均差值')
  expect(view.findAll('.primary-line polyline')).toHaveLength(1)
  expect(view.findAll('.primary-line circle')).toHaveLength(3)
  await view.get('input[type=range]').setValue('2')
  expect(view.get('.readings').text()).toContain('缺失')
  await view.get('select').setValue('knownArtists')
  expect(view.findAll('.primary-line polyline')).toHaveLength(0)
  expect(view.findAll('.primary-line circle')).toHaveLength(1)
  expect(view.text()).toContain('无法计算变化')
  await view.get('select').setValue('distinctSongs')
  expect(view.text()).toContain('共 2 对日期可比')
  expect(view.get('.coverage').text()).toContain('可比 2 / 4 对日期')
  expect(view.get('.numbers').text()).toContain('0%')
  await view.get('input[aria-label="开始日期"]').setValue('2020-01-01')
  expect(view.get('[role=alert]').text()).toContain('731')
  await view.get('form').trigger('submit')
  expect(mock).toHaveBeenCalledTimes(1)
  view.unmount()
})
