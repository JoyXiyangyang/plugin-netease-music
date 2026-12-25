import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import SyncPanel from '../views/SyncPanel.vue'
import { request } from '../account'

vi.mock('../account', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../account')>()),
  request: vi.fn<typeof request>(),
}))

const mock = vi.mocked(request)
const track = { id: '1', title: '测试曲目', artists: '演唱者', rank: 1 }
const archive = {
  minutes: 0,
  visibility: { page: [], api: [], finder: [] },
  source: 'manual',
  lastAttempt: 1000,
  profile: { data: { nickname: '用户', level: 3, listenSongs: 120 }, updatedAt: 1000 },
  week: { data: [track], updatedAt: 1000 },
  all: { data: [], updatedAt: 1000 },
  playlists: { data: [{ id: '2', title: '歌单', owned: true, trackCount: 1 }], updatedAt: 1000 },
  likes: { data: ['1'], updatedAt: 1000 },
}
const state = { account: { phase: 'bound', revision: '1' }, archive, nextRun: 0, syncing: false }
const render = () => mount(SyncPanel, { props: { revision: '1', disabled: false } })
beforeEach(() => {
  vi.useFakeTimers()
  mock.mockResolvedValueOnce(state)
})
afterEach(() => {
  vi.useRealTimers()
  mock.mockReset()
})

it('reads the local snapshot and distinguishes an empty ranking from missing play counts', async () => {
  const view = render()
  await flushPromises()
  expect(mock.mock.calls[0]?.[0]).toBe('snapshot')
  expect(view.get('.rows').text()).toContain('测试曲目')
  expect(view.get('.rows').text()).not.toContain('0 次')
  await view.findAll('.tabs button')[1]!.trigger('click')
  expect(view.text()).toContain('当前列表为空')
  await view.findAll('.tabs button')[2]!.trigger('click')
  expect(view.get('.rows').text()).toContain('自建')
  view.unmount()
  await vi.advanceTimersByTimeAsync(30000)
  expect(mock).toHaveBeenCalledTimes(1)
})

it('updates the interval without enabling weekly publishing', async () => {
  const view = render()
  await flushPromises()
  mock.mockResolvedValueOnce({ ...state, archive: { ...archive, minutes: 60 } })
  await view.get('select').setValue('60')
  await view.get('.settings .controls button').trigger('click')
  await flushPromises()
  expect(mock).toHaveBeenLastCalledWith('schedule', 'POST', '1', undefined, {
    minutes: 60,
  })
  await view.get('.settings .controls:last-child button').trigger('click')
  expect(view.text()).toContain('独立档案页')
  expect(mock).toHaveBeenCalledTimes(2)
  view.unmount()
})

it('shows partial failures while retaining the previous valid list', async () => {
  const view = render()
  await flushPromises()
  mock.mockResolvedValueOnce({
    ...state,
    archive: { ...archive, week: { ...archive.week, error: 'timeout' } },
  })
  await view.get('.primary').trigger('click')
  await flushPromises()
  expect(view.get('[role=alert]').text()).toContain('请求超时')
  expect(view.get('.rows').text()).toContain('测试曲目')
  expect(view.text()).not.toContain('快照已更新')
  view.unmount()
})
