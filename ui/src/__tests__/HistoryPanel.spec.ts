import { mount, flushPromises } from '@vue/test-utils'
import { expect, it, vi, afterEach } from 'vitest'
import HistoryPanel from '../views/HistoryPanel.vue'
import { request } from '../account'
vi.mock('../account', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../account')>()),
  request: vi.fn<typeof request>(),
}))
const mock = vi.mocked(request)
const data = {
  version: 5,
  retention: 90,
  today: '2026-12-25',
  page: 1,
  total: 1,
  size: 15,
  rows: [
    {
      id: '1',
      title: '测试曲目',
      time: Date.parse('2026-12-24T16:00:00Z'),
      artists: [{ name: '甲' }, { name: '乙' }],
    },
  ],
  recordedDays: 1,
  expiredDays: 0,
  lastSuccess: 500,
  coverage: { days: 0, gaps: [], issues: {} },
}
async function open() {
  mock.mockResolvedValueOnce(data)
  const view = mount(HistoryPanel, { props: { revision: 'r', disabled: false } })
  await flushPromises()
  const click = async (name: string) => {
    await view
      .findAll('button')
      .find((b) => b.text() === name)!
      .trigger('click')
    await flushPromises()
  }
  return { view, click }
}
afterEach(() => mock.mockReset())
it('renders UTC+8 observed plays and requires confirmation before shortening', async () => {
  const { view, click } = await open()
  expect(view.get('.day').text()).toBe('2026-12-25')
  expect(view.get('time').text()).toBe('00:00:00')
  expect(view.text()).toContain('甲 / 乙')
  expect(view.findAll('option')).toHaveLength(5)
  await view.get('select').setValue('30')
  await click('保存期限')
  expect(view.text()).toContain('2026-11-26')
  await click('取消')
  expect(mock).toHaveBeenCalledTimes(1)
  await view.get('select').setValue('30')
  await click('保存期限')
  mock.mockResolvedValueOnce({ ...data, retention: 30 })
  await click('确认缩短并清理')
  expect(mock).toHaveBeenLastCalledWith('retention', 'POST', 'r', undefined, {
    retention: 30,
    version: 5,
    confirmed: true,
  })
  view.unmount()
})
it('rejects overlong ranges and stops the queue at a rate limit', async () => {
  const { view, click } = await open()
  await view.get('#from-month').setValue('2025-01')
  expect(view.text()).toContain('请选择')
  await view.get('#from-month').setValue('2026-09')
  mock.mockResolvedValueOnce({ ...data, coverage: { ...data.coverage, days: 30 } })
  mock.mockResolvedValueOnce({
    ...data,
    coverage: { ...data.coverage, days: 30, issues: { '2026-10': 'limited' } },
  })
  await click('补录汇总')
  expect(mock.mock.calls.slice(1).map((c) => c[4])).toEqual([
    { month: '2026-09' },
    { month: '2026-10' },
  ])
  expect(view.text()).toContain('补录已暂停')
  expect(view.text()).toContain('新增 30 个日期')
  expect(view.text()).toContain('请求或数据受限')
  view.unmount()
})
